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
                Log.i(tag, "ANDROID_PARITY_OK cases=9")
            } catch (t: Throwable) {
                Log.e(tag, "ANDROID_PARITY_FAILED", t)
            }
        }
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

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
