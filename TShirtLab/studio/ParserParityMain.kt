import com.cemil.tshirtlab.ai.ParserLogits
import com.cemil.tshirtlab.ai.LogitSampling
import com.cemil.tshirtlab.ai.ParserChannelOrder
import com.cemil.tshirtlab.ai.ParserInputChannels
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp

private fun floats(file: File): FloatArray {
    val buffer = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    return FloatArray(buffer.remaining()).also { buffer.get(it) }
}

fun main(args: Array<String>) {
    require(args.size == 2) { "Usage: parity.jar stored-logits.bin reference-directory" }
    val source = floats(File(args[0]))
    val dir = File(args[1])
    check(source.size == 20 * 119 * 119)
    val pixels = intArrayOf(0xFFFF0000.toInt(), 0xFF0000FF.toInt(), 0xFF4080C0.toInt())
    val rgb = FloatArray(9)
    val bgr = FloatArray(9)
    ParserInputChannels.pack(pixels, rgb, ParserChannelOrder.RGB)
    ParserInputChannels.pack(pixels, bgr, ParserChannelOrder.BGR)
    val expectedRgb = floatArrayOf(1f,-1f,-0.4980392f,-1f,-1f,0.00392157f,-1f,1f,0.5058824f)
    check(rgb.indices.all { abs(rgb[it]-expectedRgb[it]) <= 1e-6f })
    check((0..2).all { bgr[it] == rgb[it+6] && bgr[it+3] == rgb[it+3] && bgr[it+6] == rgb[it] })
    val singleton = ByteArray(1)
    val conf = FloatArray(1)
    val small = floatArrayOf(0f,4f,1f,1f)
    ParserLogits.upsampleArgmax(small,2,2,1,1,1,singleton,conf,LogitSampling.OPENCV_HALF_PIXEL)
    check(singleton[0].toInt() == 0 && abs(conf[0] - 1f/(1f+exp(-1f))) <= 1e-6f)
    ParserLogits.upsampleArgmax(small,2,2,1,1,1,singleton,conf)
    check(singleton[0].toInt() == 1)
    for ((w,h) in listOf(160 to 120,43 to 77,1 to 1,1 to 59,173 to 1)) {
        val expected = File(dir,"classes-${w}x${h}.bin").readBytes()
        val confExpected = floats(File(dir,"confidence-${w}x${h}.bin"))
        check(expected.size == w*h && confExpected.size == w*h)
        val actual = ByteArray(w*h)
        val confidence = FloatArray(w*h)
        ParserLogits.upsampleArgmax(source,20,119,119,w,h,actual,confidence,LogitSampling.OPENCV_HALF_PIXEL)
        val agreement = actual.indices.count { actual[it] == expected[it] }.toDouble()/actual.size
        val maxError = confidence.indices.maxOf { abs(confidence[it]-confExpected[it]) }
        val legacy = ByteArray(w*h)
        ParserLogits.upsampleArgmax(source,20,119,119,w,h,legacy,FloatArray(w*h))
        val legacyAgreement = legacy.indices.count { legacy[it] == expected[it] }.toDouble()/legacy.size
        println("LOGIT_PARITY ${w}x${h} halfPixel=$agreement legacy=$legacyAgreement maxConfidenceError=$maxError")
        check(agreement >= 0.9999) { "OpenCV class agreement $agreement" }
        check(maxError <= 0.0001f) { "Confidence max error $maxError" }
    }
    println("PURE_KOTLIN_PARITY_OK cases=5")
}
