package com.cemil.tshirtlab

import com.cemil.tshirtlab.ai.GarmentMaskBuilder
import com.cemil.tshirtlab.ai.HumanParsingEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

/**
 * Regression tests for the worn-garment mask, driven by the two real failure modes seen on photos:
 *
 *  1. the parser labelled a *second* region in the background as upper-clothes (a sofa, a poster,
 *     another person) and the old code kept everything above an area threshold;
 *  2. a sleeve was split off from the torso and dropped for being small.
 *
 * These tests run on the JVM (no device, no OpenCV), so they protect the mask logic in CI.
 */
class GarmentMaskBuilderTest {

    private val w = 120
    private val h = 160

    private fun parseOf(vararg classes: Pair<IntArray, Int>): HumanParsingEngine.Parse {
        val ids = ByteArray(w * h)
        val conf = FloatArray(w * h) { 0.9f }
        for ((rect, cls) in classes) {
            val (x0, y0, x1, y1) = rect
            for (y in y0 until y1) for (x in x0 until x1) ids[y * w + x] = cls.toByte()
        }
        return HumanParsingEngine.Parse(w, h, ids, conf, null)
    }

    private fun count(mask: ByteArray, x0: Int, y0: Int, x1: Int, y1: Int): Int {
        var n = 0
        for (y in y0 until y1) for (x in x0 until x1) if (mask[y * w + x].toInt() != 0) n++
        return n
    }

    @Test
    fun `background blob of the same class is removed`() {
        // person: head + torso; a "shirt coloured" sofa on the far left, disconnected
        val parse = parseOf(
            intArrayOf(50, 0, 70, 20) to 13,      // face
            intArrayOf(40, 20, 80, 90) to 5,      // the real shirt
            intArrayOf(0, 100, 30, 140) to 5,     // background look-alike
            intArrayOf(45, 90, 75, 150) to 9,     // trousers
        )
        val mask = GarmentMaskBuilder.build(parse, HumanParsingEngine.Dataset.LIP)
        assertTrue("real shirt must survive", count(mask, 40, 20, 80, 90) > 1500)
        assertEquals("background blob must be dropped", 0, count(mask, 0, 100, 30, 140))
    }

    @Test
    fun `detached sleeve that belongs to the body is kept`() {
        val parse = parseOf(
            intArrayOf(50, 0, 70, 20) to 13,
            intArrayOf(45, 20, 75, 90) to 5,
            intArrayOf(30, 30, 45, 60) to 5,      // sleeve, separate component on the body
        )
        val mask = GarmentMaskBuilder.build(parse, HumanParsingEngine.Dataset.LIP)
        assertTrue("sleeve must survive", count(mask, 28, 28, 47, 62) > 200)
    }

    @Test
    fun `enclosed hole inside the shirt is filled`() {
        val ids = ByteArray(w * h)
        val conf = FloatArray(w * h) { 0.95f }
        for (y in 20 until 90) for (x in 40 until 80) ids[y * w + x] = 5
        for (y in 50 until 60) for (x in 55 until 65) ids[y * w + x] = 0    // a print read as background
        val parse = HumanParsingEngine.Parse(w, h, ids, conf, null)
        val mask = GarmentMaskBuilder.build(parse, HumanParsingEngine.Dataset.LIP)
        assertEquals("hole must be filled", 0, count(mask, 55, 50, 65, 60).let {
            var holes = 0
            for (y in 55 until 65) for (x in 55 until 65) if (mask[y * w + x].toInt() == 0) holes++
            holes
        })
    }

    @Test
    fun `empty class map yields empty mask without crashing`() {
        val parse = parseOf()
        val mask = GarmentMaskBuilder.build(parse, HumanParsingEngine.Dataset.LIP)
        assertEquals(w * h, mask.count { it.toInt() == 0 })
    }

    /**
     * v0.6.0 regression: a *rule* must never delete confident fabric.
     *
     * On the reference photo `cb307baa91` the v0.5.0 rule set removed 15,134 px (17.5 %) of the
     * parser's own upper-clothes pixels under the raised arm, and on `644f769a2d` 706 px — the
     * "piece missing at the bottom-left" report. Reproduced here as: fabric split into two
     * components by a thin gap (a guitar strap, an arm shadow) must both survive.
     */
    @Test
    fun `fabric separated by a thin gap is not deleted`() {
        val parse = parseOf(
            intArrayOf(50, 0, 70, 20) to 13,
            intArrayOf(40, 20, 80, 90) to 5,
            // a 2-px gap across the shirt at y=60..62, i.e. below the 3-px closing kernel
            intArrayOf(0, 60, 100, 62) to 15,     // right-arm covers the gap
        )
        val (mask, stats) = GarmentMaskBuilder.buildWithStats(parse, HumanParsingEngine.Dataset.LIP)
        val top = count(mask, 40, 20, 80, 60)
        val bottom = count(mask, 40, 63, 80, 90)
        assertTrue("top half kept", top > 1200)
        assertTrue("bottom half kept (was the v0.5.0 bug)", bottom > 800)
        assertEquals("nothing should need restoring", 0, stats.recoveredPixels)
    }

    @Test
    fun `restore never resurrects a background blob`() {
        val parse = parseOf(
            intArrayOf(50, 0, 70, 20) to 13,
            intArrayOf(40, 20, 80, 90) to 5,
            intArrayOf(0, 100, 30, 140) to 5,     // look-alike, far from the shirt
        )
        val (mask, _) = GarmentMaskBuilder.buildWithStats(parse, HumanParsingEngine.Dataset.LIP)
        assertEquals(0, count(mask, 0, 100, 30, 140))
    }
}
