package com.cemil.tshirtlab

import com.cemil.tshirtlab.ai.HumanParsingEngine
import com.cemil.tshirtlab.ai.LogitSampling
import com.cemil.tshirtlab.ai.ParserLogits
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp

class ParserLogitsTest {
    private fun floats(file: File): FloatArray {
        val buffer = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(buffer.remaining()).also { buffer.get(it) }
    }

    @Test fun singletonUsesPixelCenterInOpenCvMode() {
        // class 0: [0,4]; class 1: [1,1]. At centre, class 0 logit is 2, class 1 is 1.
        val logits = floatArrayOf(0f,4f,1f,1f)
        val classes = ByteArray(1)
        val confidence = FloatArray(1)
        ParserLogits.upsampleArgmax(logits,2,2,1,1,1,classes,confidence,LogitSampling.OPENCV_HALF_PIXEL)
        assertEquals(0,classes[0].toInt())
        assertEquals(1f/(1f+exp(-1f)),confidence[0],1e-6f)
        ParserLogits.upsampleArgmax(logits,2,2,1,1,1,classes,confidence)
        assertEquals(1,classes[0].toInt())
        assertEquals(LogitSampling.LEGACY_ALIGN_CORNERS,HumanParsingEngine.EngineOptions().logitSampling)
    }

    @Test fun bothModesPreserveIdentityAndStableSoftmax() {
        val logits=floatArrayOf(1000f,999f,998f,1001f)
        for (mode in LogitSampling.entries) {
            val classes=ByteArray(2)
            val confidence=FloatArray(2)
            ParserLogits.upsampleArgmax(logits,2,2,1,2,1,classes,confidence,mode)
            assertArrayEquals(byteArrayOf(0,1),classes)
            confidence.forEach { assertEquals(1f/(1f+exp(-2f)),it,1e-6f) }
        }
    }

    @Test fun actualParserHelperMatchesIndependentOpenCvReference() {
        val path=System.getenv("TSHIRTLAB_PARITY_FIXTURES")
        assumeTrue("Generate OpenCV fixtures for this cross-language check",path!=null)
        val dir=File(requireNotNull(path))
        val source=floats(File("src/test/resources/masks/parity_logits.bin"))
        for ((w,h) in listOf(160 to 120,43 to 77,1 to 1,1 to 59,173 to 1)) {
            val expected=File(dir,"classes-${w}x${h}.bin").readBytes()
            val confExpected=floats(File(dir,"confidence-${w}x${h}.bin"))
            assertEquals(w*h,expected.size)
            assertEquals(w*h,confExpected.size)
            val actual=ByteArray(w*h)
            val conf=FloatArray(w*h)
            ParserLogits.upsampleArgmax(source,20,119,119,w,h,actual,conf,LogitSampling.OPENCV_HALF_PIXEL)
            val agreement=actual.indices.count { actual[it]==expected[it] }.toDouble()/actual.size
            val maxError=conf.indices.maxOf { abs(conf[it]-confExpected[it]) }
            val legacy=ByteArray(w*h)
            ParserLogits.upsampleArgmax(source,20,119,119,w,h,legacy,FloatArray(w*h))
            val legacyAgreement=legacy.indices.count { legacy[it]==expected[it] }.toDouble()/legacy.size
            println("LOGIT_PARITY ${w}x${h} halfPixel=$agreement legacy=$legacyAgreement maxConfidenceError=$maxError")
            assertTrue("OpenCV class agreement $agreement",agreement>=0.9999)
            assertTrue("Confidence max error $maxError",maxError<=0.0001f)
        }
    }
}
