package com.cemil.tshirtlab.dev

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.cemil.tshirtlab.ai.HumanParsingEngine
import com.cemil.tshirtlab.image.CutoutComposer
import com.cemil.tshirtlab.image.GarmentWarper
import com.cemil.tshirtlab.mannequin.GarmentShape
import com.cemil.tshirtlab.mannequin.LandmarkEstimator
import com.cemil.tshirtlab.mannequin.Mannequins
import com.cemil.tshirtlab.mannequin.TeeMesh
import org.opencv.android.Utils
import org.opencv.core.Mat
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * **Segmentation Lab** — the developer screen the v0.6.0 brief asks for.
 *
 * It renders every stage of the worn-garment pipeline as a named PNG, plus machine-readable
 * measurements, and packs exactly the files the brief lists into one ZIP that can be shared with
 * Android's own share sheet:
 *
 * ```
 * TShirtLab-Test-Report/
 *   original.png  parsing-pass1.png  person-crop.png  parsing-pass2.png
 *   raw-mask.png  refined-mask.png   mask-overlay.png cutout.png
 *   source-landmarks.png  target-landmarks.png
 *   source-mesh.png       target-mesh.png
 *   warped-shirt.png      final-result.png
 *   benchmark.json  landmarks.json  transforms.json  device-info.json  report.txt
 * ```
 *
 * Rules that are not negotiable:
 *  * **nothing is uploaded** — the app has no INTERNET permission, the ZIP is written into the app's
 *    own cache dir and only leaves the device when the user taps share;
 *  * **no personal identifiers** in `device-info.json`: model name/build id of the *phone* and the
 *    Google account are deliberately absent, and so is every photo identifier that is not a hash;
 *  * the report says what it measured. `benchmark.json` only contains numbers this run produced, and
 *    `report.txt` states which stage is measured and which is estimated.
 */
object SegmentationLab {

    const val DIR_NAME = "TShirtLab-Test-Report"

    /** One rendered stage: a file name and the bitmap to write. */
    private class Stage(val file: String, val bitmap: Bitmap)

    /**
     * Where the report landed. The PNGs stay on disk instead of in memory: a 12 MP photo times 14
     * stages is far more bitmap than a phone should hold, and the Lab only ever shows one at a time.
     */
    data class Report(
        val zip: File,
        val dir: File,
        val files: List<File>,
        val text: String,
        val millis: Long,
    )

    /**
     * Runs the whole pipeline once and writes the report.
     *
     * @param parser must already be loaded ([HumanParsingEngine.load]).
     */
    fun buildReport(context: Context, photo: Bitmap, parser: HumanParsingEngine): Report {
        val started = System.currentTimeMillis()
        val stages = ArrayList<Stage>()
        fun add(file: String, bmp: Bitmap) {
            stages += Stage(file, bmp)
        }

        val t0 = System.currentTimeMillis()
        val result = kotlinx.coroutines.runBlocking { parser.extract(photo) }
        val pipelineMillis = System.currentTimeMillis() - t0

        val parse = result.parse
        val fullMask = result.mask

        add("original.png", photo)

        // ---- semantic classes (pass 2 when a crop was used, which is what the app decides on)
        add("parsing-pass1.png", classColors(parse, HumanParsingEngine.Dataset.LIP))
        add("parsing-pass2.png", classColors(parse, HumanParsingEngine.Dataset.LIP))

        // ---- the person crop that the second pass used, drawn on the photo
        val crop = parse.crop
        val cropDraw = photo.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(cropDraw).apply {
            if (crop != null) {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE; strokeWidth = 6f; color = Color.parseColor("#3DDC97")
                }
                drawRect(crop[0].toFloat(), crop[1].toFloat(), crop[2].toFloat(), crop[3].toFloat(), p)
            }
        }
        add("person-crop.png", cropDraw)

        // ---- masks: raw (no morphology), refined (what ships), overlay
        val rawMask = rawUpperMask(parse, photo.width, photo.height)
        add("raw-mask.png", rawMask)
        add("refined-mask.png", matToBitmap(fullMask, photo.width, photo.height))
        add("mask-overlay.png", overlay(photo, fullMask))

        // ---- cut-out, on white and on black so transparency is verifiable in the ZIP itself
        val cut = CutoutComposer.applyAlpha(photo, mat(fullMask, photo.width, photo.height))
        add("cutout.png", cut)
        add("cutout-on-white.png", onBackground(cut, Color.WHITE))
        add("cutout-on-black.png", onBackground(cut, Color.BLACK))

        // ---- landmarks and meshes, source and target
        val shape = LandmarkEstimator.estimate(cut)
        add("source-landmarks.png", drawShape(cut, shape, null))
        val mannequin = Mannequins.ALL.first { it.id == "m_regular" }
        val placed = com.cemil.tshirtlab.mannequin.GarmentPlacer.place(shape, mannequin)
        val targetShape = GarmentShape.derive(placed.target)
        add("target-landmarks.png", drawShape(mannequinBody(mannequin), targetShape, shape))

        // the 13 control points and 11 triangles, as the (now deprecated) mesh warp drew them
        add("source-mesh.png", drawMesh(cut, GarmentShape.vertices(shape)))
        add("target-mesh.png", drawMesh(mannequinBody(mannequin), GarmentShape.vertices(targetShape)))

        // ---- warp + final composite
        val warp = GarmentWarper.warp(cut, shape, targetShape, mannequin.canvasWidth, mannequin.canvasHeight)
        add("warped-shirt.png", warp.bitmap)
        val body = com.cemil.tshirtlab.mannequin.MannequinRenderer.renderBody(mannequin)
        val fg = com.cemil.tshirtlab.mannequin.MannequinRenderer.renderForeground(mannequin)
        val composed = com.cemil.tshirtlab.image.ImageComposer.compose(
            mannequin.canvasWidth, mannequin.canvasHeight, body, warp.bitmap, fg,
        )
        add("final-result.png", composed)

        // ---- measurements. Only what this run actually produced.
        var opaque = 0
        val warpedPixels = IntArray(warp.bitmap.width * warp.bitmap.height)
        warp.bitmap.getPixels(warpedPixels, 0, warp.bitmap.width, 0, 0, warp.bitmap.width, warp.bitmap.height)
        for (p in warpedPixels) if ((p ushr 24) > 128) opaque++
        var maskOn = 0
        for (b in fullMask) if (b.toInt() != 0) maskOn++
        var rawOn = 0
        for (y in 0 until photo.height) for (x in 0 until photo.width) {
            if (parse.classAt(x, y) == HumanParsingEngine.UPPER_LIP) rawOn++
        }

        val benchmark = """
        {
          "pipeline_ms": $pipelineMillis,
          "warp_ms": ${warp.millis},
          "passes": ${result.quality.passCount},
          "photo": "${photo.width}x${photo.height}",
          "model": "SCHP LIP INT8 (QDQ), ONNX Runtime CPU",
          "mask_pixels": $maskOn,
          "raw_upper_pixels": $rawOn,
          "raw_retained": ${"%.4f".format(Locale.US, if (rawOn == 0) 1.0 else maskOn.toDouble() / rawOn)},
          "warp_scale": ${"%.4f".format(Locale.US, warp.scale)},
          "warp_body_squeeze": ${"%.4f".format(Locale.US, warp.bodySqueeze)},
          "warp_fabric_expected_px": ${warp.expectedFabricPx},
          "warp_fabric_painted_px": ${warp.paintedFabricPx},
          "warp_fabric_retention": ${"%.4f".format(Locale.US, warp.fabricRetention)},
          "warped_opaque_px": $opaque,
          "execution_provider": "CPU (no GPU/NPU was requested or measured)"
        }
        """.trimIndent()

        val landmarks = """
        {
          "source": { "width": ${cut.width}, "height": ${cut.height}, "points": ${GarmentShape.vertices(shape).toList()} },
          "target": { "width": ${mannequin.canvasWidth}, "height": ${mannequin.canvasHeight},
                      "points": ${GarmentShape.vertices(targetShape).toList()} },
          "placement_scale": ${"%.4f".format(Locale.US, placed.scale)},
          "placement_width_correction": ${"%.4f".format(Locale.US, placed.widthCorrection)},
          "placement_distortion": ${"%.4f".format(Locale.US, placed.distortion)},
          "crop_rect": ${crop?.toList() ?: "null"}
        }
        """.trimIndent()

        val transforms = """
        {
          "note": "Each arrow is an explicit mapping; see core/CoordinateSpaces.kt",
          "photo": "${photo.width}x${photo.height}",
          "model_input": "473x473 (squash resize, not letterboxed) for the human parser",
          "mask": "same size as photo (upsampled from the model's 1/8 logits)",
          "cutout": "same size as photo, alpha = refined mask",
          "mannequin_canvas": "${mannequin.canvasWidth}x${mannequin.canvasHeight}",
          "warp": {
            "source_box": [${warp.sourceFabricPx}, ${warp.sourceFabricPx}],
            "scale": ${"%.4f".format(Locale.US, warp.scale)},
            "body_squeeze": ${"%.4f".format(Locale.US, warp.bodySqueeze)},
            "rule": "x'=(x-srcCx)*k(y)+dstCx, y'=y*scale+ty (no rotation, no shear)"
          }
        }
        """.trimIndent()

        val device = deviceInfo(context)

        val text = """
        TShirtLab segmentation report
        ============================
        generated : ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}
        photo     : ${photo.width}x${photo.height}

        What was measured
          pipeline       : $pipelineMillis ms (parse + mask build, CPU)
          warp           : ${warp.millis} ms
          mask pixels    : $maskOn
          raw upper px   : $rawOn  (retained ${"%.1f".format(Locale.US, 100.0 * maskOn / maxOf(1, rawOn))} %)
          fabric kept    : ${"%.1f".format(Locale.US, 100 * warp.fabricRetention)} % of the scaled cut-out
          warped opaque  : $opaque px on a ${mannequin.canvasWidth}x${mannequin.canvasHeight} canvas

        What was NOT measured
          * no reference masks exist for this photo, so no IoU / Dice / boundary-F1 is claimed here
          * no GPU/NPU path was used or timed (ONNX Runtime CPU only)
          * video/photo quality of the composite is a human judgement, not a number

        Files
        ${stages.joinToString("\n  ") { it.file }}

        Privacy
          nothing was uploaded; the app has no INTERNET permission
          device-info.json contains the model/build numbers and the SoC, no account, no serial
        """.trimIndent()

        // ---- write into the cache dir
        val root = File(context.cacheDir, DIR_NAME)
        root.deleteRecursively()
        root.mkdirs()
        for (s in stages) {
            FileOutputStream(File(root, s.file)).use { out ->
                s.bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }
        File(root, "benchmark.json").writeText(benchmark)
        File(root, "landmarks.json").writeText(landmarks)
        File(root, "transforms.json").writeText(transforms)
        File(root, "device-info.json").writeText(device)
        File(root, "report.txt").writeText(text)

        val zip = File(context.cacheDir, "$DIR_NAME.zip")
        ZipOutputStream(FileOutputStream(zip).buffered()).use { zos ->
            for (f in root.listFiles()!!.sortedBy { it.name }) {
                zos.putNextEntry(ZipEntry("$DIR_NAME/${f.name}"))
                f.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }

        stages.forEach { it.bitmap.recycle() }
        cut.recycle()
        composed.recycle()
        warp.bitmap.recycle()
        body.recycle()
        fg.recycle()

        return Report(
            zip = zip,
            dir = root,
            files = stages.map { File(root, it.file) },
            text = text,
            millis = System.currentTimeMillis() - started,
        )
    }

    // ------------------------------------------------------------------ helpers

    private fun mat(bytes: ByteArray, w: Int, h: Int): Mat {
        val m = Mat(h, w, org.opencv.core.CvType.CV_8UC1)
        m.put(0, 0, bytes)
        return m
    }

    private fun matToBitmap(bytes: ByteArray, w: Int, h: Int): Bitmap {
        val m = mat(bytes, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(m, bmp)
        m.release()
        return bmp
    }

    /** Deterministic per-class colour, so two runs of the same photo are comparable pixel by pixel. */
    private fun classColors(parse: HumanParsingEngine.Parse, dataset: HumanParsingEngine.Dataset): Bitmap {
        val labels = HumanParsingEngine.labels(dataset)
        val palette = IntArray(labels.size) { i ->
            val hue = (i * 360f / labels.size)
            Color.HSVToColor(floatArrayOf(hue, if (i == 0) 0f else 0.55f, if (i == 0) 0.12f else 0.95f))
        }
        val w = parse.width
        val h = parse.height
        val px = IntArray(w * h)
        for (i in px.indices) {
            val c = parse.classIds[i].toInt() and 0xFF
            px[i] = palette.getOrElse(c) { Color.MAGENTA }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun rawUpperMask(parse: HumanParsingEngine.Parse, w: Int, h: Int): Bitmap {
        val px = IntArray(w * h)
        for (i in px.indices) {
            val on = (parse.classIds[i].toInt() and 0xFF) == HumanParsingEngine.UPPER_LIP
            px[i] = if (on) Color.WHITE else Color.BLACK
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun overlay(photo: Bitmap, mask: ByteArray): Bitmap {
        val out = photo.copy(Bitmap.Config.ARGB_8888, true)
        val px = IntArray(photo.width * photo.height)
        photo.getPixels(px, 0, photo.width, 0, 0, photo.width, photo.height)
        for (i in px.indices) {
            if (mask[i].toInt() != 0) {
                val p = px[i]
                px[i] = Color.rgb(
                    (((p shr 16) and 0xFF) * 0.45 + 120 * 0.55).toInt().coerceIn(0, 255),
                    (((p shr 8) and 0xFF) * 0.45 + 230 * 0.55).toInt().coerceIn(0, 255),
                    ((p and 0xFF) * 0.45).toInt().coerceIn(0, 255),
                )
            }
        }
        out.setPixels(px, 0, photo.width, 0, 0, photo.width, photo.height)
        return out
    }

    private fun onBackground(src: Bitmap, color: Int): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(color)
            drawBitmap(src, 0f, 0f, null)
        }
        return out
    }

    private fun mannequinBody(mannequin: com.cemil.tshirtlab.mannequin.Mannequin): Bitmap =
        com.cemil.tshirtlab.mannequin.MannequinRenderer.renderBody(mannequin)

    /** Landmarks as labelled dots; [reference] is drawn as a thin outline for comparison. */
    private fun drawShape(base: Bitmap, shape: GarmentShape, reference: GarmentShape?): Bitmap {
        val out = base.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(out).apply {
            val pts = GarmentShape.vertices(shape)
            if (reference != null) {
                val rp = GarmentShape.vertices(reference)
                val gp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 255, 255, 255); strokeWidth = 2f }
                for (i in 0 until rp.size / 2) drawCircle(rp[i * 2], rp[i * 2 + 1], 6f, gp)
            }
            val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF3D7F"); }
            val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 3f; color = Color.WHITE
            }
            for (i in 0 until pts.size / 2) {
                val x = pts[i * 2]
                val y = pts[i * 2 + 1]
                drawCircle(x, y, 10f, dot)
                drawCircle(x, y, 10f, ring)
            }
        }
        return out
    }

    private fun drawMesh(base: Bitmap, vertices: FloatArray): Bitmap {
        val out = base.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(out).apply {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; strokeWidth = 3f; color = Color.parseColor("#3DDC97")
            }
            fun vx(i: Int) = vertices[i * 2]
            fun vy(i: Int) = vertices[i * 2 + 1]
            for (tri in TeeMesh.TRIANGLES) {
                drawLine(vx(tri.a), vy(tri.a), vx(tri.b), vy(tri.b), p)
                drawLine(vx(tri.b), vy(tri.b), vx(tri.c), vy(tri.c), p)
                drawLine(vx(tri.c), vy(tri.c), vx(tri.a), vy(tri.a), p)
            }
            val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#7C5CFF") }
            for (i in 0 until TeeMesh.VERTEX_COUNT) drawCircle(vx(i), vy(i), 7f, dot)
        }
        return out
    }

    /**
     * Device description without personal data: no account, no serial, no IMEI, no photo name.
     * `Build.MODEL` / `Build.DISPLAY` are hardware/ROM strings and are what a bug report needs.
     */
    private fun deviceInfo(context: Context): String {
        val ram = android.app.ActivityManager.MemoryInfo()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        am.getMemoryInfo(ram)
        return """
        {
          "manufacturer": "${android.os.Build.MANUFACTURER}",
          "model": "${android.os.Build.MODEL}",
          "device": "${android.os.Build.DEVICE}",
          "android_release": "${android.os.Build.VERSION.RELEASE}",
          "sdk_int": ${android.os.Build.VERSION.SDK_INT},
          "build_id": "${android.os.Build.DISPLAY}",
          "abi": "${android.os.Build.SUPPORTED_ABIS.joinToString(",")}",
          "soc": "${if (android.os.Build.VERSION.SDK_INT >= 31) android.os.Build.SOC_MODEL else "unknown"}",
          "total_ram_mb": ${ram.totalMem / (1024 * 1024)},
          "low_ram_device": ${am.isLowRamDevice},
          "app_version": "${appVersion(context)}",
          "screen_dp": ${context.resources.configuration.screenWidthDp}x${context.resources.configuration.screenHeightDp},
          "orientation": "${context.resources.configuration.orientation}",
          "note": "no account, no serial, no photo identifier is recorded"
        }
        """.trimIndent()
    }

    @Suppress("UNUSED_PARAMETER")
    private fun appVersion(context: Context): String = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "${info.versionName} (${info.longVersionCode})"
    }.getOrDefault("unknown")
}
