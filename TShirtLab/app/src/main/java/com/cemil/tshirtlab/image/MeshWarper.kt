package com.cemil.tshirtlab.image

import android.graphics.Bitmap
import com.cemil.tshirtlab.mannequin.GarmentShape
import com.cemil.tshirtlab.mannequin.TeeMesh
import com.cemil.tshirtlab.mannequin.TeeShape
import kotlin.math.max
import kotlin.math.min

/**
 * **Deprecated in v0.6.0 — use [GarmentWarper].**
 *
 * Kept only so the v0.5.0 behaviour can still be reproduced for side-by-side comparison in the
 * preview tool. It loses fabric: on the 8 reference photos the 11 triangles delivered 13 %–95 % of
 * the cut-out (mean 63.5 %), because anything outside the triangles is never rasterised. See
 * `research/warp_compare.py` and the v0.6.0 handover, section E.
 *
 * Piecewise-affine garment warp — rewritten for v0.4.0.
 *
 * What was wrong in v0.3.0 (all three defects were reproduced on real photos):
 *  1. **Rectangular pieces / torn sleeves** — the sleeve was a single stretched triangle between
 *     shoulder, sleeve-end and armpit.
 *  2. **Horizontal bands across the fabric** — each piece was painted onto the canvas with a
 *     feathered alpha and `SRC_OVER`, so every pixel on a shared triangle edge received two
 *     partial coverages and the torso ended up with visible seams.
 *  3. **Hard 1-px steps at the outline** — the mask was rasterised at destination resolution only.
 *
 * What this version does instead:
 *  - every piece is rasterised into the destination canvas **internally** at [SUPERSAMPLE]× and the
 *    whole canvas is down-sampled once at the end (anti-aliased outline, no pixel steps),
 *  - each destination pixel is written by **exactly one** triangle ("coverage" compositing), so
 *    overlapping coverages can never add up,
 *  - the garment travels with its own alpha channel: colour and alpha go through the *same* affine
 *    matrix, so transparent pixels stay transparent and prints keep their edges,
 *  - the transform is always solved from source → target on the **original cut-out**, never chained
 *    (repeated warping of an already warped bitmap is what smears prints).
 *
 * The class is deliberately UI-free and Bitmap-only so the same engine can be reused by the React
 * Native module later.
 */
@Deprecated("v0.6.0 uses GarmentWarper, which cannot drop fabric outside the landmark mesh")
object MeshWarper {

    /** Supersampling factor of the destination raster (2 = 4× the pixels before down-sampling). */
    const val SUPERSAMPLE = 2

    data class Result(
        val bitmap: Bitmap,
        val millis: Long,
        /** How many of the mesh's triangles could be solved and rasterised. */
        val validTriangles: Int,
        /** Indices of triangles that were degenerate or folded over and therefore skipped. */
        val foldedTriangles: List<Int>,
        /** Destination pixels actually painted (debug/diagnostic). */
        val paintedPixels: Int = 0,
    )

    fun warp(
        source: Bitmap,
        sourceShape: GarmentShape,
        destShape: GarmentShape,
        destWidth: Int,
        destHeight: Int,
    ): Result {
        val started = System.nanoTime()
        val src = GarmentShape.vertices(sourceShape)
        val dst = GarmentShape.vertices(destShape)

        val ss = SUPERSAMPLE
        val hiW = max(1, destWidth * ss)
        val hiH = max(1, destHeight * ss)
        val hi = IntArray(hiW * hiH)
        val covered = BooleanArray(hiW * hiH)

        val srcPixels = IntArray(source.width * source.height)
        source.getPixels(srcPixels, 0, source.width, 0, 0, source.width, source.height)
        val srcW = source.width
        val srcH = source.height

        val folded = ArrayList<Int>()
        var painted = 0
        var valid = 0

        TeeMesh.TRIANGLES.forEachIndexed { index, tri ->
            // --- affine map for this triangle (source px -> supersampled destination px)
            val m = AffineSolver.solve(
                floatArrayOf(src[tri.a * 2], src[tri.b * 2], src[tri.c * 2]),
                floatArrayOf(src[tri.a * 2 + 1], src[tri.b * 2 + 1], src[tri.c * 2 + 1]),
                floatArrayOf(dst[tri.a * 2] * ss, dst[tri.b * 2] * ss, dst[tri.c * 2] * ss),
                floatArrayOf(dst[tri.a * 2 + 1] * ss, dst[tri.b * 2 + 1] * ss, dst[tri.c * 2 + 1] * ss),
            )
            if (m == null) { folded += index; return@forEachIndexed }

            val dx = floatArrayOf(dst[tri.a * 2] * ss, dst[tri.b * 2] * ss, dst[tri.c * 2] * ss)
            val dy = floatArrayOf(dst[tri.a * 2 + 1] * ss, dst[tri.b * 2 + 1] * ss, dst[tri.c * 2 + 1] * ss)
            val yMin = max(0, floor(min(dy[0], min(dy[1], dy[2]))))
            val yMax = min(hiH - 1, ceil(max(dy[0], max(dy[1], dy[2]))))
            val xMin = max(0, floor(min(dx[0], min(dx[1], dx[2]))))
            val xMax = min(hiW - 1, ceil(max(dx[0], max(dx[1], dx[2]))))
            if (yMax < yMin || xMax < xMin) { folded += index; return@forEachIndexed }

            // Inverse map (destination -> source) is monotone, so solve it once per triangle.
            val inv = AffineSolver.solve(
                floatArrayOf(dx[0], dx[1], dx[2]), floatArrayOf(dy[0], dy[1], dy[2]),
                floatArrayOf(src[tri.a * 2], src[tri.b * 2], src[tri.c * 2]),
                floatArrayOf(src[tri.a * 2 + 1], src[tri.b * 2 + 1], src[tri.c * 2 + 1]),
            )
            if (inv == null) { folded += index; return@forEachIndexed }
            valid++

            val edges = arrayOf(
                Edge(dx[0], dy[0], dx[1], dy[1]),
                Edge(dx[1], dy[1], dx[2], dy[2]),
                Edge(dx[2], dy[2], dx[0], dy[0]),
            )
            val area = twicedArea(dx, dy)
            if (kotlin.math.abs(area) < 0.5f) { folded += index; return@forEachIndexed }
            val positive = area > 0f

            for (py in yMin..yMax) {
                val cy = py + 0.5f
                val row = py * hiW
                for (px in xMin..xMax) {
                    val idx = row + px
                    if (covered[idx]) continue
                    val cx = px + 0.5f
                    // barycentric test with a tiny tolerance keeps neighbouring pieces closed
                    if (!inside(edges, cx, cy, positive)) continue

                    val u = inv[0] * cx + inv[1] * cy + inv[2]
                    val v = inv[3] * cx + inv[4] * cy + inv[5]
                    val rgba = sample(srcPixels, srcW, srcH, u, v)
                    val a = rgba ushr 24
                    if (a == 0) { covered[idx] = true; continue } // transparent source stays empty
                    hi[idx] = rgba
                    covered[idx] = true
                    painted++
                }
            }
        }

        // Down-sample once: this is what turns the supersampled pieces into a smooth outline.
        val out = Bitmap.createBitmap(destWidth, destHeight, Bitmap.Config.ARGB_8888)
        val outPixels = IntArray(destWidth * destHeight)
        if (ss == 1) {
            hi.copyInto(outPixels)
        } else {
            val inv = 1f / (ss * ss)
            for (y in 0 until destHeight) {
                for (x in 0 until destWidth) {
                    var r = 0; var g = 0; var b = 0; var a = 0
                    for (sy in 0 until ss) {
                        val srcRow = (y * ss + sy) * hiW
                        for (sx in 0 until ss) {
                            val p = hi[srcRow + x * ss + sx]
                            val pa = p ushr 24
                            if (pa == 0) continue
                            // premultiply so anti-aliased edges do not get dark fringes
                            r += ((p shr 16) and 0xFF) * pa / 255
                            g += ((p shr 8) and 0xFF) * pa / 255
                            b += (p and 0xFF) * pa / 255
                            a += pa
                        }
                    }
                    outPixels[y * destWidth + x] = if (a == 0) 0 else {
                        val n = a / 255f
                        val rf = (r / n).toInt().coerceIn(0, 255)
                        val gf = (g / n).toInt().coerceIn(0, 255)
                        val bf = (b / n).toInt().coerceIn(0, 255)
                        val af = (a * inv).toInt().coerceIn(0, 255)
                        (af shl 24) or (rf shl 16) or (gf shl 8) or bf
                    }
                }
            }
        }
        out.setPixels(outPixels, 0, destWidth, 0, 0, destWidth, destHeight)
        return Result(out, (System.nanoTime() - started) / 1_000_000, valid, folded, painted)
    }

    /** Convenience overload for callers that still hold the nine landmarks. */
    fun warp(
        source: Bitmap,
        sourceShape: TeeShape,
        destShape: TeeShape,
        destWidth: Int,
        destHeight: Int,
    ): Result = warp(source, GarmentShape.derive(sourceShape), GarmentShape.derive(destShape), destWidth, destHeight)

    /** Bilinear sample in source pixels; returns 0 for fully outside/transparent samples. */
    private fun sample(pixels: IntArray, w: Int, h: Int, u: Float, v: Float): Int {
        if (u < -0.5f || v < -0.5f || u > w - 0.5f || v > h - 0.5f) return 0
        val x0 = u.toInt()
        val y0 = v.toInt()
        val fx = u - x0
        val fy = v - y0
        val x1 = min(x0 + 1, w - 1)
        val y1 = min(y0 + 1, h - 1)
        val p00 = pixels[y0.coerceIn(0, h - 1) * w + x0.coerceIn(0, w - 1)]
        val p10 = pixels[y0.coerceIn(0, h - 1) * w + x1]
        val p01 = pixels[y1 * w + x0.coerceIn(0, w - 1)]
        val p11 = pixels[y1 * w + x1]
        fun mix(channelShift: Int): Int {
            val a = (p00 shr channelShift) and 0xFF
            val b = (p10 shr channelShift) and 0xFF
            val c = (p01 shr channelShift) and 0xFF
            val d = (p11 shr channelShift) and 0xFF
            val top = a + (b - a) * fx
            val bottom = c + (d - c) * fx
            return (top + (bottom - top) * fy).toInt().coerceIn(0, 255)
        }
        val alpha = mix(24)
        if (alpha == 0) return 0
        return (alpha shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    private class Edge(val x0: Float, val y0: Float, val x1: Float, val y1: Float)

    /**
     * Half-plane test for all three edges with a half-pixel tolerance. Using the tolerance for
     * *every* edge (instead of exact coverage) is what makes neighbouring pieces share their border
     * pixels instead of leaving a one-pixel gap.
     */
    private fun inside(edges: Array<Edge>, px: Float, py: Float, positive: Boolean): Boolean {
        val tol = 0.35f
        for (e in edges) {
            val cross = (e.x1 - e.x0) * (py - e.y0) - (e.y1 - e.y0) * (px - e.x0)
            val signed = if (positive) cross else -cross
            if (signed < -tol) return false
        }
        return true
    }

    private fun twicedArea(dx: FloatArray, dy: FloatArray): Float =
        (dx[1] - dx[0]) * (dy[2] - dy[0]) - (dx[2] - dx[0]) * (dy[1] - dy[0])

    private fun floor(v: Float) = kotlin.math.floor(v).toInt()
    private fun ceil(v: Float) = kotlin.math.ceil(v).toInt()
}
