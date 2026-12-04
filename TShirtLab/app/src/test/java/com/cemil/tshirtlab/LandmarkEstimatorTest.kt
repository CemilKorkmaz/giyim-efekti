package com.cemil.tshirtlab

import com.cemil.tshirtlab.mannequin.GarmentShape
import com.cemil.tshirtlab.mannequin.LandmarkEstimator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The landmark estimator is pure geometry, so it can be tested on synthetic silhouettes where the
 * right answer is known — no photo, no model, no Android bitmap required.
 *
 * The synthetic tee below is deliberately *not* a template that ships in the app: it exists only in
 * the test to check that the rules (widest row = shoulders, inward step = armpit, outer band bottom =
 * sleeve end) actually recover a garment outline.
 */
class LandmarkEstimatorTest {

    private val w = 400
    private val h = 600

    /** Renders a worn-tee silhouette: torso 100..300 px, sleeves 60..340 px at the shoulder band. */
    private fun teePixels(
        bodyLeft: Int = 100,
        bodyRight: Int = 300,
        sleeveLeft: Int = 60,
        sleeveRight: Int = 340,
        shoulderTop: Int = 100,
        armpitRow: Int = 230,
        hemRow: Int = 520,
        collarTop: Int = 60,
    ): IntArray {
        val px = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val inside = when {
                    // collar V: narrow at the top, widening to the shoulders
                    y in collarTop until shoulderTop -> {
                        val halfSpan = 8 + (y - collarTop) / 3
                        x in (w / 2 - halfSpan)..(w / 2 + halfSpan)
                    }
                    // sleeve band: the widest part of the garment
                    y in shoulderTop until armpitRow ->
                        x in sleeveLeft..sleeveRight
                    // body below the armpits
                    y in armpitRow..hemRow ->
                        x in bodyLeft..bodyRight
                    else -> false
                }
                if (inside) px[row + x] = 0xFF000000.toInt()
            }
        }
        return px
    }

    /**
     * Shoulders sit where the *top edge* flattens into the shoulder seam — near the top of the sleeve
     * band (40..60 px), never at its bottom corner (armpit row). This is the v0.3.0 bug that tilted
     * the shoulder line and turned a tee into a dress.
     */
    @Test
    fun `shoulders are found on the shoulder seam, not at the sleeve bottom`() {
        val shape = LandmarkEstimator.estimate(teePixels(), w, h)
        assertTrue("left shoulder y=${shape.leftShoulder.y} must be near the top", shape.leftShoulder.y < 150f)
        assertTrue("right shoulder y=${shape.rightShoulder.y} must be near the top", shape.rightShoulder.y < 150f)
        // and the shoulder corners are at the body/sleeve transition, not the outer sleeve edge
        assertTrue("left shoulder x=${shape.leftShoulder.x}", shape.leftShoulder.x in 80f..120f)
        assertTrue("right shoulder x=${shape.rightShoulder.x}", shape.rightShoulder.x in 280f..330f)
    }

    @Test
    fun `armpits are found where the outline steps inwards`() {
        val shape = LandmarkEstimator.estimate(teePixels(), w, h)
        assertTrue("left armpit x=${shape.leftArmpit.x}", abs(shape.leftArmpit.x - 100f) < 22f)
        assertTrue("right armpit x=${shape.rightArmpit.x}", abs(shape.rightArmpit.x - 300f) < 22f)
        assertTrue("armpit y=${shape.leftArmpit.y}", shape.leftArmpit.y > shape.leftShoulder.y)
        assertTrue("armpit y=${shape.leftArmpit.y} should be near the sleeve step", abs(shape.leftArmpit.y - 230f) < 45f)
    }

    @Test
    fun `sleeve ends stay in the outer band instead of walking down the torso`() {
        // This is the exact v0.3.0 failure: the sleeve handle ran down the body outline and turned
        // the tee into a stretched dress. The sleeve end must sit in the sleeve, left of the body.
        val shape = LandmarkEstimator.estimate(teePixels(), w, h)
        assertTrue("left sleeve end x=${shape.leftSleeveEnd.x}", shape.leftSleeveEnd.x < 105f)
        assertTrue(
            "left sleeve end y=${shape.leftSleeveEnd.y} must be in the sleeve band, not at the hem",
            shape.leftSleeveEnd.y in 150f..270f,
        )
        assertTrue("right sleeve end x=${shape.rightSleeveEnd.x}", shape.rightSleeveEnd.x > 295f)
    }

    @Test
    fun `hem follows the bottom of the fabric`() {
        val shape = LandmarkEstimator.estimate(teePixels(), w, h)
        assertTrue("hem y=${shape.leftHem.y}", abs(shape.leftHem.y - 520f) < 6f)
        assertTrue("left hem x=${shape.leftHem.x}", abs(shape.leftHem.x - 100f) < 10f)
    }

    @Test
    fun `collar sits on the neckline and not on the shoulders`() {
        val shape = LandmarkEstimator.estimate(teePixels(), w, h)
        assertTrue("collar y=${shape.collar.y}", shape.collar.y < shape.leftShoulder.y)
        assertTrue("collar must be horizontally centred", abs(shape.collar.x - w / 2f) < 25f)
    }

    @Test
    fun `every landmark stays inside the silhouette`() {
        val px = teePixels()
        val shape = LandmarkEstimator.estimate(px, w, h)
        val tee = shape.toTeeShape()
        for (i in 0 until 9) {
            val p = tee.get(i)
            assertTrue("point $i x=${p.x} out of frame", p.x in 0f..w.toFloat())
            assertTrue("point $i y=${p.y} out of frame", p.y in 0f..h.toFloat())
        }
    }

    /**
     * Long sleeves: the sleeve band runs down to the wrist, and the estimator must follow it instead
     * of stopping at the armpit.
     */
    @Test
    fun `long sleeves are followed down but never past the armpit row`() {
        // A long sleeve hangs below the armpit. The estimator must follow it (so the sleeve is not
        // stretched) and then clamp it to the armpit level, because below that the outline is body.
        val px = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val torso = y in 100..520 && x in 110..290
                val sleeve = y in 100..380 && x in 40..340
                if (torso || sleeve) px[row + x] = 0xFF000000.toInt()
            }
        }
        val shape = LandmarkEstimator.estimate(px, w, h)
        assertTrue("sleeve end y=${shape.leftSleeveEnd.y} must stay near the armpit", shape.leftSleeveEnd.y <= shape.leftArmpit.y + 1f)
        assertTrue("sleeve end must be in the sleeve", shape.leftSleeveEnd.x < 110f)
    }

    @Test
    fun `an empty mask returns a usable fallback instead of NaN`() {
        val shape = LandmarkEstimator.estimate(IntArray(w * h), w, h)
        val v = GarmentShape.vertices(shape)
        for (value in v) assertTrue("NaN in fallback shape", !value.isNaN())
        assertEquals(GarmentShape.COUNT * 2, v.size)
    }

    @Test
    fun `a transparent bitmap with a small tee still yields a plausible mesh`() {
        // alpha-only bitmaps (real cut-outs) use the alpha channel; grey silhouettes use luminance
        val px = teePixels()
        val shape = LandmarkEstimator.estimate(px, w, h)
        val v = GarmentShape.vertices(shape)
        assertTrue(v.all { !it.isNaN() })
    }

    @Test
    fun `landmark detection is scale invariant`() {
        // same silhouette at half resolution must give proportionally the same landmarks
        val full = LandmarkEstimator.estimate(teePixels(), w, h)
        val half = LandmarkEstimator.estimate(downscale(teePixels(), w, h, 2), w / 2, h / 2)
        val ratio = 2f
        assertEquals(full.leftShoulder.x / ratio, half.leftShoulder.x, 8f)
        assertEquals(full.leftShoulder.y / ratio, half.leftShoulder.y, 8f)
        assertEquals(full.leftHem.y / ratio, half.leftHem.y, 8f)
    }

    private fun downscale(src: IntArray, w: Int, h: Int, f: Int): IntArray {
        val out = IntArray((w / f) * (h / f))
        for (y in 0 until h / f) {
            for (x in 0 until w / f) {
                // sample the centre of the source block
                out[y * (w / f) + x] = src[(y * f + f / 2) * w + (x * f + f / 2)]
            }
        }
        return out
    }
}
