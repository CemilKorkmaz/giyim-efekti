package com.cemil.tshirtlab

import com.cemil.tshirtlab.image.AffineSolver
import com.cemil.tshirtlab.mannequin.FloatPoint
import com.cemil.tshirtlab.mannequin.Mannequins
import com.cemil.tshirtlab.mannequin.TeeMesh
import com.cemil.tshirtlab.mannequin.TeeShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * JVM tests for the stage-5 geometry: mesh topology, landmark handling, affine solving and the
 * derived cuff corners. The bitmap-side warp is exercised on the device (see SelfTestActivity).
 */
class MeshTest {

    private val mannequin = Mannequins.ALL[1]

    @Test
    fun `mesh has eleven vertices and nine non-degenerate triangles`() {
        assertEquals(11, TeeMesh.VERTEX_COUNT)
        assertEquals(9, TeeMesh.TRIANGLES.size)
        val v = TeeMesh.vertices(mannequin.anchors)
        assertEquals(22, v.size)
        for (tri in TeeMesh.TRIANGLES) {
            val area = triArea(v, tri.a, tri.b, tri.c)
            assertTrue("triangle ${tri.a}-${tri.b}-${tri.c} collapsed (area=$area)", abs(area) > 100f)
        }
    }

    @Test
    fun `every landmark is used by at least one triangle`() {
        val used = TeeMesh.TRIANGLES.flatMap { listOf(it.a, it.b, it.c) }.toSet()
        for (i in 0 until TeeMesh.VERTEX_COUNT) {
            assertTrue("vertex $i unused", used.contains(i))
        }
    }

    @Test
    fun `derived cuff corners sit outside the armpits`() {
        val v = TeeMesh.vertices(mannequin.anchors)
        val leftCuffX = v[TeeMesh.LEB * 2]
        val leftArmpitX = v[TeeMesh.LA * 2]
        assertTrue("left cuff must be left of the armpit", leftCuffX < leftArmpitX)
        val rightCuffX = v[TeeMesh.REB * 2]
        val rightArmpitX = v[TeeMesh.RA * 2]
        assertTrue("right cuff must be right of the armpit", rightCuffX > rightArmpitX)
    }

    @Test
    fun `landmark indexing round-trips through with()`() {
        var shape = mannequin.anchors
        for (i in 0 until TeeShape.COUNT) {
            val moved = FloatPoint(i * 10f, i * 5f)
            shape = shape.with(i, moved)
            assertEquals(moved, shape.get(i))
        }
    }

    @Test
    fun `toArray is ordered like LABELS`() {
        val array = mannequin.anchors.toArray()
        assertEquals(TeeShape.COUNT * 2, array.size)
        assertEquals(mannequin.anchors.collar.x, array[0], 0.001f)
        assertEquals(mannequin.anchors.rightHem.y, array[TeeShape.COUNT * 2 - 1], 0.001f)
    }

    @Test
    fun `affine matrix maps the three source vertices exactly onto the destination`() {
        val sx = floatArrayOf(10f, 200f, 40f)
        val sy = floatArrayOf(20f, 30f, 300f)
        val dx = floatArrayOf(-15f, 480f, 90f)
        val dy = floatArrayOf(5f, 60f, 700f)
        val m = AffineSolver.solve(sx, sy, dx, dy)
        assertNotNull(m)
        for (i in 0..2) {
            // layout: [a, c, tx, b, d, ty]
            val x = m!![0] * sx[i] + m[1] * sy[i] + m[2]
            val y = m[3] * sx[i] + m[4] * sy[i] + m[5]
            assertEquals(dx[i], x, 0.01f)
            assertEquals(dy[i], y, 0.01f)
        }
    }

    @Test
    fun `affine identity keeps points in place`() {
        val sx = floatArrayOf(0f, 100f, 0f)
        val sy = floatArrayOf(0f, 0f, 100f)
        val m = AffineSolver.solve(sx, sy, sx, sy)!!
        assertEquals(1f, m[0], 1e-5f)
        assertEquals(0f, m[1], 1e-5f)
        assertEquals(0f, m[2], 1e-5f)
        assertEquals(0f, m[3], 1e-5f)
        assertEquals(1f, m[4], 1e-5f)
        assertEquals(0f, m[5], 1e-5f)
    }

    @Test
    fun `degenerate triangle is rejected instead of producing NaNs`() {
        val sx = floatArrayOf(10f, 10f, 10f) // zero area
        val sy = floatArrayOf(10f, 20f, 30f)
        assertNull(AffineSolver.solve(sx, sy, sx, sy))
    }

    @Test
    fun `shape scaling for a different canvas keeps proportions`() {
        val scaled = mannequin.anchors.scaled(0.5f)
        assertEquals(mannequin.anchors.collar.x * 0.5f, scaled.collar.x, 0.01f)
        assertEquals(mannequin.anchors.leftHem.y * 0.5f, scaled.leftHem.y, 0.01f)
    }

    @Test
    fun `warnings fire for an inverted landmark order`() {
        val broken = mannequin.anchors.copy(leftArmpit = FloatPoint(100f, 0f))
        assertTrue(broken.warnings().isNotEmpty())
        assertTrue(mannequin.anchors.warnings().isEmpty())
    }

    private fun triArea(v: FloatArray, a: Int, b: Int, c: Int): Float {
        val ax = v[a * 2]; val ay = v[a * 2 + 1]
        val bx = v[b * 2]; val by = v[b * 2 + 1]
        val cx = v[c * 2]; val cy = v[c * 2 + 1]
        return ((bx - ax) * (cy - ay) - (by - ay) * (cx - ax)) / 2f
    }
}

