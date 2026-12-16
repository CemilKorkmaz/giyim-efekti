package com.cemil.tshirtlab.tools

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import com.cemil.tshirtlab.ai.HumanParsingEngine
import com.cemil.tshirtlab.ai.LogitSampling
import com.cemil.tshirtlab.ai.ParserChannelOrder
import com.cemil.tshirtlab.engine.GarmentPreviewSession
import com.cemil.tshirtlab.engine.LocalGarmentBridge
import android.net.Uri
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import android.os.SystemClock

/** Debug-only, fixed local research inputs; never used by the production UI. */
class ParserParityActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val tag = "ParserParity"
    private val expected = "3edc6f37e70692cb3c5cf69fdc099e6dba7f19cc7de5e4602ddbe690560763e0"
    private val names = listOf("3a896173f5", "8b45605140", "adfe43bd2d")

    @Volatile private var configurationRelaunch = false

    private companion object {
        // A boot-time configuration change can recreate the debug Activity. Never
        // let the old and new instances write to the same fixture files at once.
        val fixtureRun = Mutex()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = "Local Android parser comparison" })
        scope.launch {
            try {
                fixtureRun.withLock {
                    compare()
                    renderFlatFits()
                    verifyLocalGarmentBridge()
                    coroutineContext.ensureActive()
                    Log.i(tag, "ANDROID_PARITY_OK cases=9")
                }
            } catch (cancelled: CancellationException) {
                if (configurationRelaunch) {
                    Log.i(tag, "ANDROID_PARITY_CONFIGURATION_RELAUNCH")
                } else {
                    Log.e(tag, "ANDROID_PARITY_FAILED", cancelled)
                }
                throw cancelled
            } catch (t: Throwable) {
                Log.e(tag, "ANDROID_PARITY_FAILED", t)
            }
        }
    }

    override fun onDestroy() {
        configurationRelaunch = isChangingConfigurations
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun renderFlatFits() {
        val out=File(filesDir,"parity-output")
        val photo=assets.open("sample/tee_sample.jpg").use { checkNotNull(BitmapFactory.decodeStream(it)) }
        val models=com.cemil.tshirtlab.ai.ModelRepository(this)
        val sam=com.cemil.tshirtlab.ai.MobileSamEngine(models.encoderFile,models.decoderFile)
        val extractor=com.cemil.tshirtlab.engine.GarmentExtractionEngine(promptable=sam)
        val extracted=try {
            check(digest(models.encoderFile)==com.cemil.tshirtlab.ai.ModelRepository.ENCODER_SHA256)
            check(digest(models.decoderFile)==com.cemil.tshirtlab.ai.ModelRepository.DECODER_SHA256)
            extractor.extractStandalone(photo,listOf(
                com.cemil.tshirtlab.ai.PromptPoint(photo.width*.5f,photo.height*.5f,true),
                com.cemil.tshirtlab.ai.PromptPoint(photo.width*.02f,photo.height*.02f,false)
            ))
        } finally {extractor.close();photo.recycle()}
        val cut=extracted.bitmap
        val diag=checkNotNull(extracted.flatDiagnostics)
        File(out,"flat-android-mask.bin").writeBytes(extracted.mask)
        val row=JSONObject().put("width",extracted.width).put("height",extracted.height)
            .put("encoder_ms",diag.encoderMillis).put("decoder_ms",diag.decoderMillis)
            .put("mask_pixels",extracted.mask.count{(it.toInt() and 255)>127})
            .put("candidate",diag.candidate).put("scores",JSONArray(diag.scores))
        File(out,"flat-android-sam.json").writeText(row.toString(2))
        Log.i(tag,"ANDROID_NATIVE_SAM $row")
        val preview=com.cemil.tshirtlab.engine.GarmentPreviewEngine()
        val rows=JSONArray()
        fun save(b:Bitmap,name:String) {
            File(out,name).outputStream().use { check(b.compress(Bitmap.CompressFormat.PNG,100,it)) }
        }
        try {
            val pixels=IntArray(cut.width*cut.height)
            cut.getPixels(pixels,0,cut.width,0,0,cut.width,cut.height)
            val alpha=ByteArray(pixels.size){ (pixels[it] ushr 24).toByte() }
            val gate=com.cemil.tshirtlab.engine.FrontalFitGate.assess(alpha,cut.width,cut.height)
            check(gate.allowed) { "Flat fixture blocked: ${gate.reasons}" }
            // Explicitly verify that the bridge rejects an empty cutout without rendering.
            val blank=Bitmap.createBitmap(cut.width,cut.height,Bitmap.Config.ARGB_8888)
            try {
                val blocked=preview.preview(extracted.copy(bitmap=blank,mask=ByteArray(extracted.mask.size)),"m_regular")
                check(blocked is com.cemil.tshirtlab.engine.GarmentPreviewEngine.Outcome.Blocked &&
                    "empty-mask" in blocked.reasons)
            } finally {blank.recycle()}
            Log.i(tag,"ANDROID_PREVIEW_API_BLOCK_OK")
            save(cut,"flat-cutout.png")
            // Exercise the actual renderer for every selectable body, not just two fit cases.
            for(m in com.cemil.tshirtlab.mannequin.Mannequins.ALL){
                val body=com.cemil.tshirtlab.mannequin.MannequinRenderer.renderBody(m)
                try {
                    save(body,"body-${m.id}.png")
                    val centerX=m.canvasWidth/2
                    val hipY=m.anchors.leftHem.y.toInt()
                    val sample=body.getPixel(centerX+10,hipY)
                    check((sample ushr 24)==255) { "Transparent pelvis: ${m.id}" }
                    check(android.graphics.Color.blue(sample)>android.graphics.Color.red(sample)) { "Missing trouser pelvis: ${m.id}" }
                } finally {body.recycle()}
            }
            Log.i(tag,"ANDROID_BODY_RENDER_OK cases=6")
            for(id in listOf("m_regular","f_regular")){
                val mannequin=com.cemil.tshirtlab.mannequin.Mannequins.byId(id)
                val body=com.cemil.tshirtlab.mannequin.MannequinRenderer.renderBody(mannequin)
                try { save(body,"flat-$id-body.png") } finally {body.recycle()}
                for(shaped in listOf(false,true)){
                    val mode=if(shaped) "shaped" else "uniform"
                    val result=preview.preview(extracted,id,bodyOnlyCorrection=shaped)
                    check(result is com.cemil.tshirtlab.engine.GarmentPreviewEngine.Outcome.Ready) { "Preview API blocked: $result" }
                    val fitted=result.fit
                    val warp=fitted.raster
                    try {
                        save(fitted.warped,"flat-$id-$mode-warp.png")
                        save(fitted.composed,"flat-$id-$mode-fit.png")
                        val item=JSONObject().put("mannequin",id).put("mode",mode)
                            .put("source_pixels",warp.sourceFabricPx).put("painted_pixels",warp.paintedFabricPx)
                            .put("expected_area",warp.expectedFabricPx).put("forward_coverage",warp.fabricRetention.toDouble())
                            .put("scale",warp.scale.toDouble()).put("squeeze",warp.bodySqueeze.toDouble())
                            .put("millis",warp.millis).put("warnings",JSONArray(fitted.warnings))
                        rows.put(item)
                        Log.i(tag,"ANDROID_FLAT_FIT $item")
                        check(warp.sourceFabricPx>0 && warp.paintedFabricPx>0 && warp.fabricRetention>=.99f)
                    } finally {fitted.composed.recycle();fitted.warped.recycle()}
                }
            }
            check(rows.length()==4)
            File(out,"flat-fit-summary.json").writeText(rows.toString(2))
            Log.i(tag,"ANDROID_PREVIEW_API_OK cases=4 inference_sessions_closed=true")
            val session = GarmentPreviewSession(applicationContext)
            try {
                val handle = session.keep(extracted)
                val cutoutPng = File(checkNotNull(Uri.parse(handle.cutoutUri).path))
                check(cutoutPng.isFile && handle.width == cut.width && handle.height == cut.height)
                val previews = listOf("m_regular", "f_regular").map { id ->
                    val result = session.preview(handle.id, id, shaped = true)
                    check(result is GarmentPreviewSession.Preview.Ready && result.coverage >= .99f)
                    File(checkNotNull(Uri.parse(result.imageUri).path)).also { file ->
                        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(file.path, options)
                        check(options.outMimeType == "image/png" && options.outWidth > 0 && options.outHeight > 0)
                    }
                }
                check(previews.distinct().size == 2)
                val repeated = session.preview(handle.id, "m_regular", shaped = true)
                check(repeated is GarmentPreviewSession.Preview.Ready &&
                    File(checkNotNull(Uri.parse(repeated.imageUri).path)) == previews.first())
                try {
                    session.preview(handle.id, "../invalid", shaped = true)
                    error("Invalid mannequin ID was accepted")
                } catch (_: IllegalArgumentException) { }
                check(session.release(handle.id) && !session.release(handle.id))
                check(cut.isRecycled && !cutoutPng.exists() && previews.none { it.exists() })
                try {
                    session.preview(handle.id, "m_regular", shaped = true)
                    error("Released handle was accepted")
                } catch (_: IllegalArgumentException) { }
                Log.i(tag, "ANDROID_PREVIEW_SESSION_OK mannequins=2 release=true")
            } finally {
                session.close()
            }
            Log.i(tag,"ANDROID_FLAT_FIT_OK cases=4")
        } finally {if (!cut.isRecycled) cut.recycle()}
    }

    private suspend fun verifyLocalGarmentBridge() {
        val bridge = LocalGarmentBridge(applicationContext)
        val source = File.createTempFile("bridge-fixture-", ".jpg", cacheDir)
        val points = listOf(LocalGarmentBridge.Point(.5, .5, true), LocalGarmentBridge.Point(.02, .02, false))
        try {
            assets.open("sample/tee_sample.jpg").use { input ->
                source.outputStream().use { input.copyTo(it) }
            }
            try {
                bridge.extractFlat("https://example.invalid/photo.jpg", points)
                error("A remote URI was accepted")
            } catch (_: IllegalArgumentException) { }
            val extracted = bridge.extractFlat(Uri.fromFile(source).toString(), points)
            val cutout = File(checkNotNull(Uri.parse(extracted.cutoutUri).path))
            check(extracted.width == 612 && extracted.height == 612 && cutout.isFile)
            check(extracted.bounds.width > 0 && extracted.bounds.height > 0)
            val previews = listOf("m_regular", "f_regular").map { id ->
                val result = bridge.preview(extracted.id, id, shaped = true)
                check(result is GarmentPreviewSession.Preview.Ready && result.coverage >= .99f)
                File(checkNotNull(Uri.parse(result.imageUri).path)).also { check(it.isFile) }
            }
            check(previews[0] != previews[1])
            check(bridge.release(extracted.id) && !cutout.exists() && previews.none { it.exists() })
            check(cacheDir.listFiles().orEmpty().none { it.name.startsWith("garment-source-") })
            Log.i(tag, "ANDROID_LOCAL_GARMENT_BRIDGE_OK mannequins=2 remote_rejected=true")
        } finally {
            bridge.close()
            source.delete()
        }
    }

    private fun digest(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val b = ByteArray(1024*1024)
            while (true) {
                val n = stream.read(b)
                if (n < 0) break
                md.update(b,0,n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private suspend fun compare() {
        val input = File(filesDir,"parity-input")
        val model = File(input,"model.onnx")
        check(model.length()==67247236L && digest(model)==expected) { "Wrong research model" }
        val out = File(filesDir,"parity-output").apply { deleteRecursively(); mkdirs() }
        val rows = JSONArray()
        val settings = listOf(
            Triple("rgb-legacy",ParserChannelOrder.RGB,LogitSampling.LEGACY_ALIGN_CORNERS),
            Triple("rgb-half",ParserChannelOrder.RGB,LogitSampling.OPENCV_HALF_PIXEL),
            Triple("bgr-half",ParserChannelOrder.BGR,LogitSampling.OPENCV_HALF_PIXEL)
        )
        for ((label,channels,sampling) in settings) {
            val engine = HumanParsingEngine(model, if (label=="bgr-half")
                HumanParsingEngine.EngineOptions.experimentalBgr()
                else HumanParsingEngine.EngineOptions(channelOrder=channels,logitSampling=sampling))
            try {
                val loadStart = SystemClock.elapsedRealtime()
                engine.load()
                val loadMs = SystemClock.elapsedRealtime()-loadStart
                for (name in names) {
                    val source=File(input,"$name.png")
                    val bitmap=checkNotNull(BitmapFactory.decodeFile(source.path,BitmapFactory.Options().apply {
                        inPreferredConfig=Bitmap.Config.ARGB_8888; inScaled=false
                    }))
                    try {
                        check(bitmap.width==1024 && bitmap.height==683)
                        val start=SystemClock.elapsedRealtime()
                        val result=engine.extract(bitmap)
                        val ms=SystemClock.elapsedRealtime()-start
                        val stem="$name-$label"
                        check(result.parse.classIds.size==bitmap.width*bitmap.height)
                        check(result.mask.size==result.parse.classIds.size)
                        File(out,"$stem-classes.bin").writeBytes(result.parse.classIds)
                        File(out,"$stem-mask.bin").writeBytes(result.mask)
                        val rgba=IntArray(result.mask.size)
                        bitmap.getPixels(rgba,0,bitmap.width,0,0,bitmap.width,bitmap.height)
                        for (i in rgba.indices) rgba[i]=if ((result.mask[i].toInt() and 255)>127) rgba[i] or 0xFF000000.toInt() else 0
                        val cut=Bitmap.createBitmap(rgba,bitmap.width,bitmap.height,Bitmap.Config.ARGB_8888)
                        try {
                            File(out,"$stem-cutout.png").outputStream().use { check(cut.compress(Bitmap.CompressFormat.PNG,100,it)) }
                        } finally { cut.recycle() }
                        val gate=com.cemil.tshirtlab.engine.FrontalFitGate.assess(result.mask,result.width,result.height)
                        val row=JSONObject().put("image",name+".jpg").put("config",label)
                            .put("fit_gate_allowed",gate.allowed)
                            .put("fit_gate_reasons",JSONArray(gate.reasons))
                            .put("width",bitmap.width).put("height",bitmap.height)
                            .put("input_sha256",digest(source)).put("model_sha256",expected)
                            .put("crop",result.parse.crop?.let { r -> JSONArray().apply { r.forEach { put(it) } } } ?: JSONObject.NULL)
                            .put("load_ms",loadMs).put("inference_ms",ms)
                            .put("mask_pixels",result.mask.count { (it.toInt() and 255)>127 })
                            .put("raw_upper_pixels",result.parse.classIds.count { it.toInt()==5 })
                        rows.put(row)
                        Log.i(tag,"ANDROID_PARITY_ROW $row")
                    } finally { bitmap.recycle() }
                }
            } finally { engine.close() }
        }
        check(rows.length()==9)
        File(out,"android-summary.json").writeText(rows.toString(2))
    }
}
