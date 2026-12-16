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
import kotlinx.coroutines.*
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = "Local Android parser comparison" })
        scope.launch {
            try {
                compare()
                renderFlatFits()
                Log.i(tag, "ANDROID_PARITY_OK cases=9")
            } catch (t: Throwable) {
                Log.e(tag, "ANDROID_PARITY_FAILED", t)
            }
        }
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private suspend fun renderFlatFits() {
        val out=File(filesDir,"parity-output")
        val photo=assets.open("sample/tee_sample.jpg").use { checkNotNull(BitmapFactory.decodeStream(it)) }
        val models=com.cemil.tshirtlab.ai.ModelRepository(this)
        val sam=com.cemil.tshirtlab.ai.MobileSamEngine(models.encoderFile,models.decoderFile)
        val cut:Bitmap
        try {
            check(digest(models.encoderFile)==com.cemil.tshirtlab.ai.ModelRepository.ENCODER_SHA256)
            check(digest(models.decoderFile)==com.cemil.tshirtlab.ai.ModelRepository.DECODER_SHA256)
            sam.load()
            val encoderMs=sam.prepare(photo)
            val seg=sam.segment(listOf(
                com.cemil.tshirtlab.ai.PromptPoint(photo.width*.5f,photo.height*.5f,true),
                com.cemil.tshirtlab.ai.PromptPoint(photo.width*.02f,photo.height*.02f,false)
            ),null,true)
            val refined=com.cemil.tshirtlab.image.FlatGarmentMask.fromCandidate(seg,seg.selected,photo.width,photo.height)
            try {
                val bytes=ByteArray(photo.width*photo.height)
                refined.mask.get(0,0,bytes)
                File(out,"flat-android-mask.bin").writeBytes(bytes)
                val alpha=com.cemil.tshirtlab.image.MaskProcessor.featherEdges(refined.mask,blurPx=2)
                try {cut=com.cemil.tshirtlab.image.CutoutComposer.applyAlpha(photo,alpha)}
                finally {alpha.release()}
                val row=JSONObject().put("width",photo.width).put("height",photo.height)
                    .put("encoder_ms",encoderMs).put("decoder_ms",seg.decoderMillis)
                    .put("mask_pixels",bytes.count{(it.toInt() and 255)>127})
                    .put("candidate",seg.selected).put("scores",JSONArray(seg.scores.toList()))
                File(out,"flat-android-sam.json").writeText(row.toString(2))
                Log.i(tag,"ANDROID_NATIVE_SAM $row")
            } finally {refined.mask.release()}
        } finally {sam.close();photo.recycle()}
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
            val shape=com.cemil.tshirtlab.mannequin.LandmarkEstimator.estimate(cut)
            val sourceBox=com.cemil.tshirtlab.image.GarmentWarper.sourceBoxOf(cut,shape)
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
                val placement=com.cemil.tshirtlab.mannequin.GarmentPlacer.place(shape,mannequin)
                val target=com.cemil.tshirtlab.image.GarmentWarper.targetBoxOf(com.cemil.tshirtlab.mannequin.GarmentShape.derive(placement.target))
                val body=com.cemil.tshirtlab.mannequin.MannequinRenderer.renderBody(mannequin)
                val fg=com.cemil.tshirtlab.mannequin.MannequinRenderer.renderForeground(mannequin)
                try {
                    save(body,"flat-$id-body.png")
                    for(shaped in listOf(false,true)){
                        val mode=if(shaped) "shaped" else "uniform"
                        val warp=com.cemil.tshirtlab.image.GarmentWarper.warp(cut,sourceBox,target,mannequin.canvasWidth,mannequin.canvasHeight,shaped)
                        val composite=com.cemil.tshirtlab.image.ImageComposer.compose(mannequin.canvasWidth,mannequin.canvasHeight,body,warp.bitmap,fg)
                        try {
                            save(warp.bitmap,"flat-$id-$mode-warp.png")
                            save(composite,"flat-$id-$mode-fit.png")
                            val row=JSONObject().put("mannequin",id).put("mode",mode)
                                .put("source_pixels",warp.sourceFabricPx).put("painted_pixels",warp.paintedFabricPx)
                                .put("expected_area",warp.expectedFabricPx).put("forward_coverage",warp.fabricRetention.toDouble())
                                .put("scale",warp.scale.toDouble()).put("squeeze",warp.bodySqueeze.toDouble())
                                .put("millis",warp.millis)
                            rows.put(row)
                            Log.i(tag,"ANDROID_FLAT_FIT $row")
                            check(warp.sourceFabricPx>0 && warp.paintedFabricPx>0 && warp.fabricRetention>=.99f)
                        } finally { composite.recycle();warp.bitmap.recycle() }
                    }
                } finally { body.recycle();fg.recycle() }
            }
            check(rows.length()==4)
            File(out,"flat-fit-summary.json").writeText(rows.toString(2))
            Log.i(tag,"ANDROID_FLAT_FIT_OK cases=4")
        } finally {cut.recycle()}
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
