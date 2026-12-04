package com.cemil.tshirtlab

import com.cemil.tshirtlab.image.AffineSolver
import com.cemil.tshirtlab.mannequin.FloatPoint
import com.cemil.tshirtlab.mannequin.GarmentShape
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
    fun `mesh has thirteen vertices and eleven non-degenerate triangles`() {
        assertEquals(13, TeeMesh.VERTEX_COUNT)
        assertEquals(11, TeeMesh.TRIANGLES.size)
        val v = TeeMesh.vertices(GarmentShape.derive(mannequin.anchors))
        assertEquals(26, v.size)
        for (tri in TeeMesh.TRIANGLES) {
            val area = triArea(v, tri.a, tri.b, tri.c)
            assertTrue("triangle ${tri.a}-${tri.b}-${tri.c} collapsed (area=$area)", abs(area) > 1f)
        }
    }

    @Test
    fun `every vertex is used by at least one triangle`() {
        val used = TeeMesh.usedVertices()
        for (i in 0 until TeeMesh.VERTEX_COUNT) {
            assertTrue("vertex $i unused", used.contains(i))
        }
    }

    /**
     * Regression test for the v0.3.0 "torn sleeve": the mesh must be topologically closed, so every
     * internal edge belongs to exactly two triangles and the rasterised pieces leave no gaps.
     */
    @Test
    fun `mesh is a closed surface - every internal edge shared by two triangles`() {
        val edges = HashMap<Pair<Int, Int>, Int>()
        for (tri in TeeMesh.TRIANGLES) {
            for (e in listOf(tri.a to tri.b, tri.b to tri.c, tri.c to tri.a)) {
                val key = if (e.first < e.second) e else e.second to e.first
                edges[key] = (edges[key] ?: 0) + 1
            }
        }
        val overShared = edges.filterValues { it > 2 }
        assertTrue("edges used by more than two triangles: $overShared", overShared.isEmpty())
        val boundary = edges.filterValues { it == 1 }.keys
        // the only boundary edges are the silhouette itself (collar sides, sleeve tops, sides, hem)
        assertTrue("unexpected open edges: $boundary", boundary.size in 8..14)
    }

    @Test
    fun `triangle winding is consistent in source space`() {
        val v = TeeMesh.vertices(GarmentShape.derive(mannequin.anchors))
        val signs = TeeMesh.TRIANGLES.map { Math.signum(triArea(v, it.a, it.b, it.c)) }.toSet()
        assertEquals("all triangles must wind the same way, got $signs", 1, signs.size)
    }

    @Test
    fun `derived cuff corners sit outside the armpits and below the sleeve ends`() {
        val v = TeeMesh.vertices(GarmentShape.derive(mannequin.anchors))
        val leftCuffX = v[TeeMesh.LEB * 2]
        val leftArmpitX = v[TeeMesh.LA * 2]
        assertTrue("left cuff must be left of the armpit", leftCuffX < leftArmpitX)
        val rightCuffX = v[TeeMesh.REB * 2]
        val rightArmpitX = v[TeeMesh.RA * 2]
        assertTrue("right cuff must be right of the armpit", rightCuffX > rightArmpitX)
        // cuff corner is between the sleeve end and the armpit vertically
        val cuffY = v[TeeMesh.LEB * 2 + 1]
        val sleeveY = v[TeeMesh.LE * 2 + 1]
        val armpitY = v[TeeMesh.LA * 2 + 1]
        assertTrue("cuff y must be between sleeve end and armpit", cuffY >= minOf(sleeveY, armpitY) - 1f && cuffY <= maxOf(sleeveY, armpitY) + 1f)
    }

    @Test
    fun `waist points sit between shoulders and hem`() {
        val shape = GarmentShape.derive(mannequin.anchors)
        val top = minOf(shape.leftShoulder.y, shape.rightShoulder.y)
        val bottom = maxOf(shape.leftHem.y, shape.rightHem.y)
        for (w in listOf(shape.leftWaist, shape.rightWaist)) {
            assertTrue("waist y ${w.y} not between $top and $bottom", w.y in top..bottom)
        }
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
    fun `garment shape round-trips through the nine visible landmarks`() {
        val tee = mannequin.anchors
        val full = GarmentShape.derive(tee)
        val back = full.toTeeShape()
        assertEquals(tee, back)
        assertEquals(GarmentShape.COUNT, TeeMesh.VERTEX_COUNT)
    }

    @Test
    fun `affine solve maps the three corners exactly`() {
        val m = AffineSolver.solve(
            floatArrayOf(0f, 10f, 0f), floatArrayOf(0f, 0f, 10f),
            floatArrayOf(5f, 25f, 5f), floatArrayOf(3f, 3f, 23f),
        )
        assertNotNull(m)
        val a = m!!
        assertEquals(5f, a[0] * 0f + a[1] * 0f + a[2], 0.01f)
        assertEquals(25f, a[0] * 10f + a[1] * 0f + a[2], 0.01f)
        assertEquals(23f, a[3] * 0f + a[4] * 10f + a[5], 0.01f)
    }

    @Test
    fun `degenerate source triangle returns null instead of NaN`() {
        val m = AffineSolver.solve(
            floatArrayOf(0f, 1f, 2f), floatArrayOf(0f, 0f, 0f),
            floatArrayOf(0f, 1f, 2f), floatArrayOf(0f, 1f, 2f),
        )
        assertNull(m)
    }

    @Test
    fun `identity transform is solved as exactly identity`() {
        val shape = GarmentShape.derive(mannequin.anchors)
        val v = GarmentShape.vertices(shape)
        for (tri in TeeMesh.TRIANGLES) {
            val m = AffineSolver.solve(
                floatArrayOf(v[tri.a * 2], v[tri.b * 2], v[tri.c * 2]),
                floatArrayOf(v[tri.a * 2 + 1], v[tri.b * 2 + 1], v[tri.c * 2 + 1]),
                floatArrayOf(v[tri.a * 2], v[tri.b * 2], v[tri.c * 2]),
                floatArrayOf(v[tri.a * 2 + 1], v[tri.b * 2 + 1], v[tri.c * 2 + 1]),
            )
            assertNotNull(m)
            assertEquals(1f, m!![0], 1e-3f)
            assertEquals(0f, m[1], 1e-3f)
            assertEquals(0f, m[3], 1e-3f)
            assertEquals(1f, m[4], 1e-3f)
        }
    }

    @Test
    fun `translation is reproduced exactly by every triangle`() {
        val shape = GarmentShape.derive(mannequin.anchors)
        val v = GarmentShape.vertices(shape)
        val moved = GarmentShape.vertices(shape.translated(37f, -12f))
        for (tri in TeeMesh.TRIANGLES) {
            val m = AffineSolver.solve(
                floatArrayOf(v[tri.a * 2], v[tri.b * 2], v[tri.c * 2]),
                floatArrayOf(v[tri.a * 2 + 1], v[tri.b * 2 + 1], v[tri.c * 2 + 1]),
                floatArrayOf(moved[tri.a * 2], moved[tri.b * 2], moved[tri.c * 2]),
                floatArrayOf(moved[tri.a * 2 + 1], moved[tri.b * 2 + 1], moved[tri.c * 2 + 1]),
            )!!
            assertEquals(37f, m[2], 0.01f)
            assertEquals(-12f, m[5], 0.01f)
        }
    }

    @Test
    fun `mesh survives every mannequin in the gallery`() {
        for (m in Mannequins.ALL) {
            val shape = GarmentShape.derive(m.anchors)
            val v = GarmentShape.vertices(shape)
            for (tri in TeeMesh.TRIANGLES) {
                assertTrue(
                    "mannequin ${m.id}: triangle ${tri.a}-${tri.b}-${tri.c} collapsed",
                    abs(triArea(v, tri.a, tri.b, tri.c)) > 1f,
                )
            }
        }
    }

    private fun triArea(v: FloatArray, a: Int, b: Int, c: Int): Float {
        val ax = v[a * 2]; val ay = v[a * 2 + 1]
        val bx = v[b * 2]; val by = v[b * 2 + 1]
        val cx = v[c * 2]; val cy = v[c * 2 + 1]
        return (bx - ax) * (cy - ay) - (cx - ax) * (by - ay)
    }

    private fun minOf(a: Float, b: Float) = kotlin.math.min(a, b)
    private fun maxOf(a: Float, b: Float) = kotlin.math.max(a, b)
}
