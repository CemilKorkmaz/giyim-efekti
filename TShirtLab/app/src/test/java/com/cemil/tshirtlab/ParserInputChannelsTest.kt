package com.cemil.tshirtlab

import com.cemil.tshirtlab.ai.HumanParsingEngine
import com.cemil.tshirtlab.ai.ParserChannelOrder
import com.cemil.tshirtlab.ai.ParserInputChannels
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ParserInputChannelsTest {
    // Red, blue, mixed RGB(64,128,192), black, white. Distinct values expose channel swaps.
    private val pixels = intArrayOf(0xFFFF0000.toInt(), 0xFF0000FF.toInt(),
        0xFF4080C0.toInt(), 0xFF000000.toInt(), 0xFFFFFFFF.toInt())
    private val r = floatArrayOf(1f, -1f, -0.4980392f, -1f, 1f)
    private val g = floatArrayOf(-1f, -1f, 0.00392157f, -1f, 1f)
    private val b = floatArrayOf(-1f, 1f, 0.5058824f, -1f, 1f)

    @Test fun legacyRgbMatchesPlanarReference() {
        val out = FloatArray(15)
        ParserInputChannels.pack(pixels, out, ParserChannelOrder.RGB)
        assertArrayEquals(r + g + b, out, 1e-6f)
        assertEquals(ParserChannelOrder.RGB, HumanParsingEngine.EngineOptions().channelOrder)
    }

    @Test fun bgrMatchesPlanarReference() {
        val out = FloatArray(15)
        ParserInputChannels.pack(pixels, out, ParserChannelOrder.BGR)
        assertArrayEquals(b + g + r, out, 1e-6f)
        assertEquals(ParserChannelOrder.BGR,
            HumanParsingEngine.EngineOptions(channelOrder = ParserChannelOrder.BGR).channelOrder)
    }

    @Test fun experimentalPresetMatchesMeasuredConfiguration() {
        val preset = HumanParsingEngine.EngineOptions.experimentalBgr()
        assertEquals(ParserChannelOrder.BGR, preset.channelOrder)
        assertEquals(com.cemil.tshirtlab.ai.LogitSampling.OPENCV_HALF_PIXEL, preset.logitSampling)
        assertEquals(HumanParsingEngine.Dataset.LIP, preset.dataset)
        assertEquals(ParserChannelOrder.RGB, HumanParsingEngine.EngineOptions().channelOrder)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsIncorrectTensorSize() {
        ParserInputChannels.pack(pixels, FloatArray(14), ParserChannelOrder.BGR)
    }
}
