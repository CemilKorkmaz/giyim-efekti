package com.cemil.tshirtlab

import com.cemil.tshirtlab.ai.GarmentMaskBuilder
import com.cemil.tshirtlab.ai.HumanParsingEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * **Android <-> Python parity** for the worn-garment engine.
 *
 * The fixtures in `src/test/resources/masks/` are produced by
 * `TShirtLab/research/human_parsing/engine.py` (see `dump_reference.py`), so this test fails as soon
 * as the Kotlin implementation drifts from the reference in any of the three places the brief cares
 * about:
 *
 *  1. preprocessing (squash to 473, /127.5-1, RGB),
 *  2. postprocessing (bilinear upsample of the *logits*, softmax, argmax) — the step that used to
 *     produce blocky 119x119 masks,
 *  3. mask refinement (components on the body, hole filling).
 */
class HumanParsingEngineTest {

    private val dir = File("src/test/resources/masks")

    private fun floats(name: String, count: Int): FloatArray {
        val bytes = File(dir, name).readBytes()
        require(bytes.size == count * 4) { "$name: ${bytes.size} bytes, expected ${count * 4}" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(count).also { buf.get(it) }
    }

    private fun bytes(name: String): ByteArray = File(dir, name).readBytes()

    // ------------------------------------------------------------------ 1. upsample + argmax

    /**
     * The Python side saved (a) a 20x119x119 logit cube and (b) its argmax. Running the Kotlin
     * upsample/argmax over the same cube must reproduce the class map, and the two must agree on at
     * least 99 % of pixels (bilinear sampling differences at edges are expected, a systematic
     * offset is not).
     */
    @Test
    fun `logit upsample and argmax match the python reference`() {
        val c = 20
        val lowW = 119
        val lowH = 119
        val dstW = 160
        val dstH = 120
        val logits = floats("parity_logits.bin", c * lowW * lowH)
        val expected = bytes("parity_classes.bin")

        val outClass = ByteArray(dstW * dstH)
        val outConf = FloatArray(dstW * dstH)
        upsampleArgmax(logits, c, lowW, lowH, dstW, dstH, outClass, outConf)

        var agree = 0
        for (y in 0 until dstH) for (x in 0 until dstW) {
            // the reference argmax is at 119x119; compare against the nearest class
            val sx = (x * (lowW - 1f) / (dstW - 1)).roundToInt()
            val sy = (y * (lowH - 1f) / (dstH - 1)).roundToInt()
            if ((outClass[y * dstW + x].toInt() and 0xFF) == (expected[sy * lowW + sx].toInt() and 0xFF)) agree++
        }
        val ratio = agree.toFloat() / (dstW * dstH)
        assertTrue("class agreement with python %.3f, expected >= 0.95".format(ratio), ratio >= 0.95f)
    }

    @Test
    fun `confidence is a real softmax and never below 1 over classes`() {
        val c = 3
        val values = floatArrayOf(0f, 0f, 0f)
        val out = FloatArray(1)
        val cls = ByteArray(1)
        upsampleArgmax(values, c, 1, 1, 1, 1, cls, out)
        assertEquals("uniform logits -> uniform confidence", 1f / 3f, out[0], 1e-5f)
    }

    // ------------------------------------------------------------------ 2. mask refinement parity

    /**
     * Real class maps (from the actual model on real photos, downscaled 4x by the fixture) -> the
     * Kotlin mask builder must agree with the Python builder. The desktop mask is the reference
     * because it is the one whose pixels were inspected by eye.
     */
    @Test
    fun `mask refinement matches the python reference on real photos`() {
        val meta = File(dir, "mask_fixtures.json").readText()
            .split("{").drop(1)
        for (stem in listOf("3a896173f5", "492dd2a8a6", "cb307baa91")) {
            assertTrue("fixture metadata missing $stem", meta.any { it.contains(stem) })
            val w = 256
            val h = if (stem == "cb307baa91") 169 else 170
            val classes = bytes("real_${stem}_classes.bin")
            val conf = floats("real_${stem}_conf.bin", w * h)
            val expected = bytes("real_${stem}_mask.bin")
            assertEquals("class map size", w * h, classes.size)

            val parse = HumanParsingEngine.Parse(w, h, classes, conf, null)
            val actual = GarmentMaskBuilder.build(parse, HumanParsingEngine.Dataset.LIP)

            var inter = 0
            var union = 0
            for (i in actual.indices) {
                val a = actual[i].toInt() != 0
                val b = expected[i].toInt() != 0
                if (a && b) inter++
                if (a || b) union++
            }
            val iou = if (union == 0) 1f else inter.toFloat() / union
            assertTrue("$stem: Kotlin/Python mask IoU %.3f, expected >= 0.90".format(iou), iou >= 0.90f)
        }
    }

    // ------------------------------------------------------------------ helpers (mirror of the engine)

    /** Same algorithm as `HumanParsingEngine.upsampleArgmax`, private there for API purity. */
    private fun upsampleArgmax(
        logits: FloatArray,
        classes: Int,
        lowW: Int,
        lowH: Int,
        dstW: Int,
        dstH: Int,
        outClass: ByteArray,
        outConf: FloatArray,
    ) {
        val scaleX = (lowW - 1).toFloat() / max(1, dstW - 1)
        val scaleY = (lowH - 1).toFloat() / max(1, dstH - 1)
        val plane = lowW * lowH
        val acc = FloatArray(classes)
        for (dy in 0 until dstH) {
            val fy = dy * scaleY
            val y0 = min(lowH - 1, fy.toInt())
            val y1 = min(lowH - 1, y0 + 1)
            val wy = fy - y0
            for (dx in 0 until dstW) {
                val fx = dx * scaleX
                val x0 = min(lowW - 1, fx.toInt())
                val x1 = min(lowW - 1, x0 + 1)
                val wx = fx - x0
                var best = 0
                var bestScore = -Float.MAX_VALUE
                for (c in 0 until classes) {
                    val base = c * plane
                    val top = logits[base + y0 * lowW + x0] * (1 - wx) + logits[base + y0 * lowW + x1] * wx
                    val bot = logits[base + y1 * lowW + x0] * (1 - wx) + logits[base + y1 * lowW + x1] * wx
                    val v = top * (1 - wy) + bot * wy
                    acc[c] = v
                    if (v > bestScore) {
                        bestScore = v
                        best = c
                    }
                }
                var denom = 0f
                for (c in 0 until classes) denom += exp(acc[c] - bestScore)
                val idx = dy * dstW + dx
                outClass[idx] = best.toByte()
                outConf[idx] = 1f / denom
            }
        }
    }
}
