package com.cemil.tshirtlab

import com.cemil.tshirtlab.image.GarmentWarper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Regression tests for the v0.6.0 garment warp.
 *
 * v0.5.0 shipped a piecewise-affine warp that only rasterised 11 triangles. Any fabric outside them
 * was silently dropped — on the reference photos 13 %–95 % of the cut-out (mean 63.5 %), concentrated
 * at the bottom band. The device report ("large piece of fabric missing at the bottom-left", "hems of
 * different length") was exactly that. `research/warp_compare.py` measures the same thing on the
 * desktop; these tests pin the maths that makes the loss impossible.
 *
 * They are pure JVM tests (no Bitmap) and run in CI with `:app:testDebugUnitTest`.
 */
class GarmentWarperPlanTest {

    private fun box(l: Float, t: Float, r: Float, b: Float, armpit: Float) =
        GarmentWarper.Box(l, t, r, b, armpit)

    /** Mannequin anchor extent of `Mannequins.shape()`, 900×1500 canvas, m_regular profile. */
    private fun mannequinBox() = box(
        450f - 450f * (0.165f + 0.085f), 1500f * (0.235f - 0.021f),
        450f + 450f * (0.165f + 0.085f), 1500f * 0.625f,
        1500f * 0.32f,
    )

    @Test
    fun `scale is driven by body length`() {
        val src = box(0f, 0f, 300f, 400f, 120f)
        val dst = box(0f, 0f, 400f, 800f, 240f)
        val plan = GarmentWarper.planOf(src, dst)
        // the height ratio alone would be 2.0, but 300 px * 2.0 = 600 px is wider than the 400 px
        // target * 1.15, so the width cap takes over: 400 / 300
        assertEquals(400f / 300f, plan.scale, 1e-4f)
        assertEquals(400f, src.width * plan.scale, 0.01f)
    }

    @Test
    fun `a square source stays square - no anisotropic stretch`() {
        val src = box(0f, 0f, 200f, 200f, 60f)
        val dst = box(0f, 0f, 900f, 900f, 300f)
        val plan = GarmentWarper.planOf(src, dst)
        val p = plan.toDest(200f, 200f)
        assertEquals(plan.toDest(0f, 0f)[0] + 200f * plan.scale, p[0], 0.01f)
        assertEquals(plan.toDest(0f, 0f)[1] + 200f * plan.scale, p[1], 0.01f)
    }

    @Test
    fun `torso squeeze never exceeds the cap`() {
        // a very baggy shirt: source is twice as wide as the target
        val src = box(0f, 0f, 900f, 400f, 120f)
        val dst = box(0f, 0f, 300f, 500f, 150f)
        val plan = GarmentWarper.planOf(src, dst)
        assertTrue("squeeze ${plan.squeeze}", plan.squeeze >= 1f - GarmentWarper.MAX_BODY_SQUEEZE - 1e-4f)
        assertTrue("squeeze ${plan.squeeze}", plan.squeeze <= 1f + GarmentWarper.MAX_BODY_SQUEEZE + 1e-4f)
    }

    @Test
    fun `squeeze is off above the armpit and fully on at the hem`() {
        val src = box(0f, 0f, 900f, 400f, 120f)
        val dst = box(0f, 0f, 300f, 500f, 150f)
        val plan = GarmentWarper.planOf(src, dst)
        assertEquals(plan.scale, plan.horizontalGain(0f), 1e-4f)      // shoulders: untouched
        assertEquals(plan.scale, plan.horizontalGain(120f), 1e-4f)    // armpit line: untouched
        assertEquals(plan.scale * plan.squeeze, plan.horizontalGain(400f), 1e-4f) // hem: full squeeze
    }

    @Test
    fun `the mapping is strictly monotone - no folds, no duplicated rows`() {
        val plan = GarmentWarper.planOf(box(10f, 5f, 310f, 405f, 130f), mannequinBox())
        var prevY = -1e9f
        var prevK = -1e9f
        var y = 5f
        while (y < 405f) {
            val dy = plan.toDestY(y)
            val k = plan.horizontalGain(y)
            assertTrue("y mapping must increase at $y", dy > prevY)
            assertTrue("gain must be positive at $y", k > 0f)
            assertTrue("gain must stay finite at $y", k < 1000f)
            prevY = dy
            prevK = k
            y += 1f
        }
        assertTrue(prevK > 0f)
    }

    @Test
    fun `inverse of the mapping returns the original point`() {
        val plan = GarmentWarper.planOf(box(7f, 3f, 507f, 703f, 190f), mannequinBox())
        var y = 3f
        while (y < 703f) {
            for (x in intArrayOf(7, 100, 257, 506)) {
                // forward then back: this is what the rasteriser does per destination pixel
                val d = plan.toDest(x.toFloat(), y)
                val s = plan.toSource(d[0], d[1])
                assertEquals(x.toFloat(), s[0], 0.01f)
                assertEquals(y, s[1], 0.01f)
                // and backward then forward, which is what the coverage check does
                val s2 = plan.toSource(x.toFloat(), y)
                val d2 = plan.toDest(s2[0], s2[1])
                assertEquals(x.toFloat(), d2[0], 0.5f)
                assertEquals(y, d2[1], 0.01f)
            }
            y += 37f
        }
    }

    /**
     * The actual v0.5.0 defect, as a unit test: the destination of the four mask corners must be
     * inside the destination bounds. With the triangle mesh the bottom corners of a curved hem fell
     * outside the painted region and were dropped.
     */
    @Test
    fun `all four mask corners land inside the destination bounds`() {
        val src = box(0f, 0f, 340f, 520f, 170f)
        val plan = GarmentWarper.planOf(src, mannequinBox())
        val b = plan.destBounds()
        val corners = listOf(0f to 0f, 340f to 0f, 0f to 520f, 340f to 520f)
        for ((x, y) in corners) {
            val d = plan.toDest(x, y)
            assertTrue("corner $x,$y -> ${d[0]},${d[1]} (${b.toList()})", d[0] >= b[0] - 0.5f && d[0] <= b[2] + 0.5f)
            assertTrue("corner $x,$y -> ${d[1]} (${b.toList()})", d[1] >= b[1] - 0.5f && d[1] <= b[3] + 0.5f)
        }
    }

    @Test
    fun `identity placement is the identity`() {
        val b = box(11f, 13f, 411f, 613f, 213f)
        val plan = GarmentWarper.planOf(b, b, bodyOnlyCorrection = false)
        assertEquals(1f, plan.scale, 1e-5f)
        assertEquals(1f, plan.squeeze, 1e-5f)
        for (y in intArrayOf(13, 100, 213, 400, 612)) {
            val d = plan.toDest(37f, y.toFloat())
            assertEquals(37f, d[0], 1e-3f)
            assertEquals(y.toFloat(), d[1], 1e-3f)
        }
    }

    @Test
    fun `degenerate boxes do not produce NaN or infinity`() {
        val cases = listOf(
            box(0f, 0f, 0f, 0f, 0f),
            box(5f, 5f, 5f, 5f, 5f),
            box(0f, 0f, 1f, 1f, 0f),
            box(-10f, -10f, 10f, 10f, 0f),
        )
        val nanCase = box(Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN)
        for (src in cases + nanCase) {
            val plan = GarmentWarper.planOf(src, mannequinBox())
            assertTrue("scale ${plan.scale} for $src", plan.scale.isFinite() && plan.scale > 0f)
            val d = plan.toDest(0f, 0f)
            assertTrue(d[0].isFinite() && d[1].isFinite())
            val s = plan.toSource(d[0], d[1])
            assertTrue(s[0].isFinite() && s[1].isFinite())
        }
    }

    @Test
    fun `armpit outside the box is clamped instead of extrapolated`() {
        val plan = GarmentWarper.planOf(box(0f, 100f, 300f, 400f, -5000f), mannequinBox())
        assertEquals(plan.scale, plan.horizontalGain(100f), 1e-4f) // clamped to top: squeeze off at the top
        val plan2 = GarmentWarper.planOf(box(0f, 100f, 300f, 400f, 5000f), mannequinBox())
        assertEquals(plan2.scale, plan2.horizontalGain(100f), 1e-4f) // clamped to bottom: never ramps in
        assertTrue(abs(plan2.horizontalGain(400f) - plan2.scale) < 1e-3f)
    }
}
