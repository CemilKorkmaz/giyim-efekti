package com.cemil.tshirtlab

import com.cemil.tshirtlab.ai.InputFrame
import com.cemil.tshirtlab.ai.MaskLogits
import com.cemil.tshirtlab.ai.SegmentationResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for the geometry shared with the SAM pre/post-processing.
 * Runs without Android framework or native libraries.
 */
class GeometryTest {

    @Test
    fun `fit keeps aspect ratio and hugs the top left corner`() {
        val fit = SegmentationResult.fit(4000, 3000, InputFrame(1024))
        assertEquals(1024, fit.width)
        assertEquals(768, fit.height)
        assertEquals(0, fit.offsetX)
        assertEquals(0, fit.offsetY)
    }

    @Test
    fun `fit for portrait photos`() {
        val fit = SegmentationResult.fit(1080, 1920, InputFrame(1024))
        assertEquals(576, fit.width)
        assertEquals(1024, fit.height)
    }

    @Test
    fun `bilinear upsampling is identity for equal sizes`() {
        val src = FloatArray(4) { it.toFloat() }
        val out = SegmentationResult.bilinear(src, 2, 2, 2, 2)
        assertTrue(src.contentEquals(out))
    }

    @Test
    fun `bilinear upsampling expands a single hot pixel smoothly`() {
        val src = FloatArray(256 * 256)
        src[128 * 256 + 128] = 1f
        val up = SegmentationResult.bilinear(src, 256, 256, 512, 512)
        assertEquals(512 * 512, up.size)
        assertTrue("peak must survive", up.max() > 0.9f)
        assertTrue("no negative ringing", up.min() >= 0f)
    }

    @Test
    fun `renderCandidate thresholds logits at zero`() {
        val logits = MaskLogits(2, floatArrayOf(-1f, 0f, 1f, 2f))
        val rendered = SegmentationResult.render(logits, 2)
        assertEquals(0.toByte(), rendered[0])
        assertEquals(0.toByte(), rendered[1])
        assertEquals(255.toByte(), rendered[2])
        assertEquals(255.toByte(), rendered[3])
    }

    @Test
    fun `image ratio formatting`() {
        // kept here because ImageLoader.formatRatio is pure Kotlin
        assertEquals("4:3", com.cemil.tshirtlab.image.ImageLoader.formatRatio(4000, 3000))
        assertEquals("9:16", com.cemil.tshirtlab.image.ImageLoader.formatRatio(1080, 1920))
    }
}
