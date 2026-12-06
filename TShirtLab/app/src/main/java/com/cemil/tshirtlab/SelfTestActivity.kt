package com.cemil.tshirtlab

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.cemil.tshirtlab.ai.HumanParsingEngine
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.cemil.tshirtlab.ai.MobileSamEngine
import com.cemil.tshirtlab.ai.PromptPoint
import com.cemil.tshirtlab.image.CutoutComposer
import com.cemil.tshirtlab.image.ImageComposer
import com.cemil.tshirtlab.image.ImageLoader
import com.cemil.tshirtlab.image.MaskProcessor
import com.cemil.tshirtlab.image.GarmentWarper
import com.cemil.tshirtlab.mannequin.LandmarkEstimator
import com.cemil.tshirtlab.mannequin.MannequinRenderer
import com.cemil.tshirtlab.mannequin.Mannequins
import com.cemil.tshirtlab.ui.theme.TShirtLabTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

/**
 * Head-less-on-UI self test that can be started on a real phone with:
 *
 * ```
 * adb shell am start -n com.cemil.tshirtlab/.SelfTestActivity \
 *     --es photo /sdcard/Download/tee.jpg
 * ```
 *
 * It performs the *whole* pipeline with the real model and prints timings / mask statistics, so a
 * device test does not depend on a human tapping around. Without an extra the bundled sample
 * photo (`assets/sample/tee_sample.jpg`) is used.
 */
class SelfTestActivity : ComponentActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var log by mutableStateOf("Test başlıyor…\n")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val photoPath = intent.getStringExtra("photo")
        setContent {
            TShirtLabTheme {
                ReportScreen(log)
            }
        }
        scope.launch {
            runCatching { runPipeline(photoPath) }
                .onFailure { append("HATA: ${it.message}\n${it.stackTraceToString().take(1500)}") }
                .also { append("Bitti.\n") }
        }
    }

    private fun append(line: String) {
        Log.i(TAG, line.trim())
        log += line
    }

    private suspend fun runPipeline(photoPath: String?) {
        // The parser runs first: it is the only path a worn-garment photo uses in v0.5.0, and it must
        // still report even if the SAM half fails.
        runCatching { parseSelfTest() }
            .onFailure { append("AYRIŞTIRMA HATASI: ${it.message}\n") }
        samSelfTest(photoPath)
    }

    /**
     * v0.5.0 worn-garment path: the human parser, measured on the device.
     *
     * This is the number that matters. It logs engine load time, both passes, per-pixel class
     * statistics (how much of the frame the model called shirt / skin / hair / trousers) and the
     * quality verdict. Nothing here uses MobileSAM.
     */
    private suspend fun parseSelfTest() {
        val models = (application as TShirtLabApp).models
        val file = runCatching { models.parsingFile }.getOrNull()
        if (file == null) {
            append("AYRIŞTIRMA: model dosyası yok — parsing_lip_qdq.onnx bulunamadı\n")
            return
        }
        append("ayrıştırma modeli: ${file.name} ${file.length() / 1_000_000} MB\n")
        val photo = loadPhotoForParsing()
        append("ayrıştırma fotoğrafı: ${photo.width}×${photo.height}\n")

        val engine = HumanParsingEngine(file)
        var t = System.currentTimeMillis()
        engine.load()
        append("ayrıştırma model yükleme: ${System.currentTimeMillis() - t} ms\n")

        t = System.currentTimeMillis()
        val result = engine.extract(photo)
        val millis = System.currentTimeMillis() - t
        val total = (result.width * result.height).toFloat()
        var shirt = 0
        var skin = 0
        var hair = 0
        var pants = 0
        for (i in result.parse.classIds.indices) {
            when (result.parse.classIds[i].toInt() and 0xFF) {
                5 -> shirt++
                13 -> skin++
                2 -> hair++
                9 -> pants++
            }
        }
        val maskPixels = result.mask.count { it.toInt() != 0 }
        append("ayrıştırma: %d ms, geçiş=%d\n".format(millis, result.quality.passCount))
        append("sınıf oranları: tişört=%.3f yüz=%.3f saç=%.3f pantolon=%.3f\n".format(
            shirt / total, skin / total, hair / total, pants / total))
        append("maske: %.3f kapsama, güven=%.2f, tür=%s\n".format(
            result.quality.areaFraction, result.quality.meanConfidence, result.quality.garmentType))
        append("maske pikselleri: $maskPixels / ${result.width * result.height}\n")
        append("uyarılar: ${result.quality.warnings.ifEmpty { listOf("yok") }.joinToString(" | ")}\n")
        append("bulunan sınıflar: ${result.quality.classesPresent.joinToString(",")}\n")
        // Sanity checks that encode the device complaints: no skin/hair/pants inside the mask.
        var skinInMask = 0
        var hairInMask = 0
        var pantsInMask = 0
        for (i in result.mask.indices) {
            if (result.mask[i].toInt() != 0) {
                when (result.parse.classIds[i].toInt() and 0xFF) {
                    13 -> skinInMask++
                    2 -> hairInMask++
                    9 -> pantsInMask++
                }
            }
        }
        append("maske içi yabancı: yüz=$skinInMask saç=$hairInMask pantolon=$pantsInMask\n")
        append(
            if (skinInMask == 0 && pantsInMask == 0 && hairInMask == 0)
                "KONTROL: maskede yüz/saç/pantolon YOK\n"
            else "KONTROL: maskede yabancı sınıf VAR\n"
        )
        // Save what the *device* produced so a human can look at it: the class map, the mask and the
        // RGBA cutout. Numbers alone are not evidence that the cutout is clean.
        runCatching { saveParseOutputs(photo, result) }
            .onSuccess { append("çıktı dosyaları: $it\n") }
            .onFailure { append("çıktı yazılamadı: ${it.message}\n") }
        engine.close()
    }

    private fun saveParseOutputs(photo: Bitmap, result: HumanParsingEngine.MaskResult): String {
        val out = java.io.File(getExternalFilesDir(null), "parse")
        out.mkdirs()
        val palette = intArrayOf(
            0x000000, 0x800000, 0xFF0000, 0x005500, 0xAA0033, 0xFF5500, 0x00AA00, 0x5500AA,
            0x00FF00, 0xAA5500, 0x000055, 0xFFAA00, 0x005555, 0x55AA00, 0x0000FF, 0xAAFF00,
            0x00AAAA, 0xFFFF00, 0x00FFFF, 0xFFFFFF, 0x5555FF,
        )
        // class map
        val classes = IntArray(result.width * result.height) {
            val c = result.parse.classIds[it].toInt() and 0xFF
            palette.getOrElse(c) { 0x808080 } or (0xFF shl 24)
        }
        Bitmap.createBitmap(classes, result.width, result.height, Bitmap.Config.ARGB_8888)
            .compress(Bitmap.CompressFormat.PNG, 100, java.io.FileOutputStream(java.io.File(out, "classes.png")))
        // mask overlay on the photo
        val overlay = photo.copy(Bitmap.Config.ARGB_8888, true)
        val pixels = IntArray(result.width * result.height)
        overlay.getPixels(pixels, 0, result.width, 0, 0, result.width, result.height)
        for (i in pixels.indices) {
            if (result.mask[i].toInt() != 0) {
                val p = pixels[i]
                val r = ((p shr 16 and 0xFF) * 0.45f + 255 * 0.55f).toInt()
                val g = ((p shr 8 and 0xFF) * 0.45f + 40 * 0.55f).toInt()
                val b = ((p and 0xFF) * 0.45f + 40 * 0.55f).toInt()
                pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        overlay.setPixels(pixels, 0, result.width, 0, 0, result.width, result.height)
        overlay.compress(Bitmap.CompressFormat.PNG, 100, java.io.FileOutputStream(java.io.File(out, "overlay.png")))
        // RGBA cutout — transparent everywhere the parser did not say "upper-clothes".
        // A plain Bitmap.createBitmap is used (not photo.copy): copy() inherits hasAlpha=false from
        // the decoded JPEG and PNG then silently drops the alpha channel. The first version of this
        // test wrote a "cutout" that was 100 % opaque — caught by looking at the file.
        val cut = Bitmap.createBitmap(result.width, result.height, Bitmap.Config.ARGB_8888)
        cut.setHasAlpha(true)
        // the photo must be *drawn* into the new bitmap; createBitmap starts blank
        android.graphics.Canvas(cut).drawBitmap(photo, 0f, 0f, null)
        cut.getPixels(pixels, 0, result.width, 0, 0, result.width, result.height)
        var transparent = 0
        for (i in pixels.indices) {
            if (result.mask[i].toInt() == 0) {
                pixels[i] = 0
                transparent++
            }
        }
        cut.setPixels(pixels, 0, result.width, 0, 0, result.width, result.height)
        append("cutout: ${transparent} saydam piksel (%.1f%%)".format(100.0 * transparent / pixels.size) + "\n")
        cut.compress(Bitmap.CompressFormat.PNG, 100, java.io.FileOutputStream(java.io.File(out, "cutout.png")))
        return out.absolutePath
    }

    /**
     * A *real* photo of a person is required: a synthesised rectangle proves nothing about a parser.
     * The emulator run pushes `worn_sample.jpg` into the app's files dir; if it is missing the parse
     * test is skipped with an explicit message instead of inventing a fake input.
     */
    private fun loadPhotoForParsing(): Bitmap {
        val external = java.io.File(getExternalFilesDir(null), "worn_sample.jpg")
        if (external.isFile) {
            return BitmapFactory.decodeFile(external.absolutePath)
                ?: error("worn_sample.jpg okunamadı")
        }
        runCatching {
            assets.open("sample/worn_sample.jpg").use { return BitmapFactory.decodeStream(it) }
        }
        error("giyilmiş tişört fotoğrafı yok (worn_sample.jpg)")
    }

    /**
     * Wraps a measurement block so a formatting/IO mistake in one line can never abort the whole
     * device report again. The v0.6.0 emulator run lost everything after 15 lines to a single
     * `IllegalFormatConversionException`; a device report that stops early is worse than a report
     * with one failed line, because the missing lines look like passes.
     */
    private inline fun section(name: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            append("HATA ($name): ${t::class.java.simpleName}: ${t.message}\n")
        }
    }

    private suspend fun samSelfTest(photoPath: String?) {
        val models = (application as TShirtLabApp).models
        append("model dosyaları: ${models.installedBytes() / 1_000_000} MB\n")
        val encoder = models.encoderFile
        val decoder = models.decoderFile
        append("encoder=${encoder.name} decoder=${decoder.name}\n")

        val photo = loadPhoto(photoPath)
        append("fotoğraf: ${photo.width}×${photo.height}\n")

        val engine = MobileSamEngine(encoder, decoder)
        var t = System.currentTimeMillis()
        engine.load()
        append("model yükleme: ${System.currentTimeMillis() - t} ms\n")

        t = System.currentTimeMillis()
        val encMillis = engine.prepare(photo)
        append("encoder: $encMillis ms\n")

        // Crop the photograph to its content before prompting: on a white-background product shot the
        // person is centred, and a full-frame tap at 50 %/50 % can sit on the trousers instead of the
        // shirt. Cropping to the non-white bounding box matches how a user frames the garment.
        val cropRect = contentBounds(photo)
        val cropped = if (cropRect != null && (cropRect.width() < photo.width || cropRect.height() < photo.height)) {
            Bitmap.createBitmap(photo, cropRect.left, cropRect.top, cropRect.width(), cropRect.height())
        } else {
            photo
        }
        append("içerik kırpma: ${cropped.width}×${cropped.height} (tam kare ${photo.width}×${photo.height})\n")

        t = System.currentTimeMillis()
        val result = engine.segment(listOf(PromptPoint(cropped.width * 0.5f, cropped.height * 0.5f, true)), null, true)
        append("decoder: ${result.decoderMillis} ms, adaylar=${result.scores.joinToString { "%.2f".format(it) }} seçilen=${result.selected}\n")
        t = System.currentTimeMillis()

        t = System.currentTimeMillis()
        val samMask = result.renderCandidate(result.selected)
        val alpha = MaskProcessor.toAlpha(
            samMask, MobileSamEngine.SAM_SIZE, MobileSamEngine.SAM_SIZE,
            cropped.width, cropped.height, cropped.width, cropped.height,
        )
        val binary = Mat()
        Imgproc.threshold(alpha, binary, 127.0, 255.0, Imgproc.THRESH_BINARY)
        alpha.release()
        val coverage = org.opencv.core.Core.countNonZero(binary) / (cropped.width * cropped.height).toFloat()
        val cleaned = MaskProcessor.clean(binary)
        val cleanedCoverage = org.opencv.core.Core.countNonZero(cleaned) / (cropped.width * cropped.height).toFloat()
        append("maske: kapsama %.3f → temizlik sonrası %.3f (%d ms)\n".format(coverage, cleanedCoverage, System.currentTimeMillis() - t))

        val photoMat = Mat()
        org.opencv.android.Utils.bitmapToMat(cropped, photoMat)
        val refined = com.cemil.tshirtlab.image.GarmentRefiner.refine(photoMat, cleaned)
        photoMat.release()
        append("tişört arıtma: kapsama %.3f, ten=%s, pantolon=%s, %s, %d ms\n".format(
            refined.coverage, if (refined.skinRemoved) "çıkarıldı" else "yok",
            if (refined.hipCut) "kesildi" else "yok",
            if (refined.plausible) "makul" else "GÜVENSİZ",
            System.currentTimeMillis() - t,
        ))

        val feathered = MaskProcessor.featherEdges(refined.mask, 2)
        val cutout = CutoutComposer.applyAlpha(cropped, feathered)
        var transparent = 0L
        var total = 0L
        val pixels = IntArray(cropped.width * cropped.height)
        cutout.getPixels(pixels, 0, cropped.width, 0, 0, cropped.width, cropped.height)
        for (p in pixels) { total++; if ((p ushr 24) == 0) transparent++ }
        append("şeffaf PNG: %d/%d piksel saydam (%.1f%%) — alpha kanalı %s\n".format(
            transparent, total, 100.0 * transparent / total,
            if (transparent > total / 10) "DOĞRULANDI" else "SORUNLU",
        ))

        // stage 5: landmarks + warp + composition
        t = System.currentTimeMillis()
        val silhouette = CutoutComposer.silhouetteMask(cutout)
        val shape = LandmarkEstimator.estimate(silhouette)
        append("landmark: yaka=${shape.collar.x.toInt()},${shape.collar.y.toInt()} " +
            "omuz=%.0f..%.0f kol=%.0f,%.0f etek=%.0f,%.0f\n".format(
                shape.leftShoulder.x, shape.rightShoulder.x,
                shape.leftSleeveEnd.x, shape.leftSleeveEnd.y,
                shape.leftHem.x, shape.leftHem.y))
        silhouette.recycle()
        val mannequin = Mannequins.ALL[1]
        val placement = com.cemil.tshirtlab.mannequin.GarmentPlacer.place(shape, mannequin)
        append("kaynak landmark: ${shape.toTeeShape().toArray().toList()}\n")
        append("hedef landmark: ${placement.target.toArray().toList()}\n")
        // v0.6.0: "%%d" printed a literal "%d" on the device instead of a number
        append("otomatik yerleşim: ölçek ×%.2f, genişlik ×%.2f, sapma %d%% (%s)\n".format(
            placement.scale, placement.widthCorrection, (placement.distortion * 100).toInt(),
            if (placement.acceptable) "makul" else "yüksek",
        ))
        section("warp + kompozisyon") {
            val tWarp = System.currentTimeMillis()
            val warp = GarmentWarper.warp(
                cutout, shape, com.cemil.tshirtlab.mannequin.GarmentShape.derive(placement.target),
                mannequin.canvasWidth, mannequin.canvasHeight,
            )
            val body = MannequinRenderer.renderBody(mannequin)
            val fg = MannequinRenderer.renderForeground(mannequin)
            val composed = ImageComposer.compose(mannequin.canvasWidth, mannequin.canvasHeight, body, warp.bitmap, fg)
            // Kotlin's "%d" rejects a Float (the emulator run of v0.6.0 died on exactly that), so the
            // numbers are rendered with explicit conversions instead of a format string.
            append(
                "warp + kompozisyon: ${warp.millis} ms " +
                    "(ölçek ×${"%.2f".format(warp.scale)}, gövde daraltma ×${"%.2f".format(warp.bodySqueeze)}), " +
                    "kumaş korunumu ${"%.1f".format(100 * warp.fabricRetention)}% " +
                    // top-left fabric check is a *pixel* claim, so it is reported in pixels
                    "(${warp.paintedFabricPx}/${warp.expectedFabricPx} px beklenen), " +
                    "tuval ${mannequin.canvasWidth}×${mannequin.canvasHeight}\n",
            )

            // alpha of the warped garment must not be empty
            val warpedPixels = IntArray(warp.bitmap.width * warp.bitmap.height)
            warp.bitmap.getPixels(warpedPixels, 0, warp.bitmap.width, 0, 0, warp.bitmap.width, warp.bitmap.height)
            val warpedOpaque = warpedPixels.count { (it ushr 24) > 128 }
            append("warped tişört: %d opak piksel (%.1f%% tuval), katmanlı çıktı %d×%d\n".format(
                warpedOpaque, 100.0 * warpedOpaque / warpedPixels.size, composed.width, composed.height,
            ))
        }

        // memory probe: decode the same photo at three lower resolutions
        for (edge in listOf(3840, 2048, 1024)) {
            val before = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()
            val small = ImageLoader.scaleToFit(photo, edge, edge)
            val after = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()
            append("bellek: %d px kenar → %d×%d, Δ %.0f MB (heap max %.0f MB)\n".format(
                edge, small.width, small.height, (after - before) / 1_000_000.0,
                Runtime.getRuntime().maxMemory() / 1_000_000.0,
            ))
            if (small !== photo) small.recycle()
        }

        engine.close()
        append("TAMAM: uçtan uca akış cihazda tamamlandı.\n")
    }

    /**
     * Bounding box of the non-near-white pixels: the person on a studio/white-background shot.
     * Returns null for a photo without a white background (nothing to crop).
     */
    private fun contentBounds(bitmap: Bitmap): android.graphics.Rect? {
        val scale = 320f / maxOf(bitmap.width, bitmap.height)
        val w = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        small.recycle()
        var left = w; var top = h; var right = -1; var bottom = -1
        for (y in 0 until h) for (x in 0 until w) {
            val p = px[y * w + x]
            val lum = (((p shr 16) and 0xFF) * 30 + ((p shr 8) and 0xFF) * 59 + (p and 0xFF) * 11) / 100
            if (lum < 235) {
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        if (right <= left || bottom <= top) return null
        // a tiny margin so the silhouette is not clipped
        val m = 0.01f
        val sx = bitmap.width.toFloat() / w
        val sy = bitmap.height.toFloat() / h
        return android.graphics.Rect(
            ((left - w * m).coerceAtLeast(0f) * sx).toInt(),
            ((top - h * m).coerceAtLeast(0f) * sy).toInt(),
            ((right + w * m).coerceAtMost(w.toFloat()) * sx).toInt(),
            ((bottom + h * m).coerceAtMost(h.toFloat()) * sy).toInt(),
        )
    }

    private fun loadPhoto(path: String?): Bitmap {
        if (path != null) {
            val file = java.io.File(path)
            require(file.isFile) { "fotoğraf bulunamadı: $path" }
            val bounds = ImageLoader.readBounds(file)
            val loaded = com.cemil.tshirtlab.image.LoadedImage(
                uri = android.net.Uri.EMPTY,
                localCopy = file,
                width = bounds.first,
                height = bounds.second,
                byteSize = file.length(),
                rotationDegrees = ImageLoader.readExifRotation(file),
                mimeType = "image/*",
            )
            return ImageLoader.decode(loaded, com.cemil.tshirtlab.image.DecodeRequest(2048))
        }
        return assets.open("sample/tee_sample.jpg").use { BitmapFactory.decodeStream(it) }
            ?: throw IllegalStateException("örnek fotoğraf açılamadı")
    }

    companion object {
        private const val TAG = "TShirtLabSelfTest"
    }
}

@Composable
private fun ReportScreen(text: String) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("TShirtLab · cihaz içi test", style = MaterialTheme.typography.titleLarge)
        Text(
            text,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
    }
}
