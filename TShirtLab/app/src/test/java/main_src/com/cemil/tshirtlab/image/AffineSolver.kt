package com.cemil.tshirtlab.image

import kotlin.math.abs

/**
 * Pure-Kotlin affine solve for a triangle pair — no Android imports on purpose, so the stage-5
 * maths is covered by plain JVM unit tests (`MeshTest`).
 *
 * Given three source and three destination points, returns the 2×3 matrix
 * `[a, c, tx, b, d, ty]` with `x' = a·x + c·y + tx`, `y' = b·x + d·y + ty`.
 *
 * Returns `null` for a degenerate source triangle (two handles dragged onto each other). The
 * warper then skips that piece instead of producing NaNs that would blank the whole bitmap.
 */
object AffineSolver {

    fun solve(sx: FloatArray, sy: FloatArray, dx: FloatArray, dy: FloatArray): FloatArray? {
        val s1x = sx[1] - sx[0]
        val s1y = sy[1] - sy[0]
        val s2x = sx[2] - sx[0]
        val s2y = sy[2] - sy[0]
        val det = s1x * s2y - s1y * s2x
        if (abs(det) < 0.5f) return null

        val d1x = dx[1] - dx[0]
        val d1y = dy[1] - dy[0]
        val d2x = dx[2] - dx[0]
        val d2y = dy[2] - dy[0]

        val a = (d1x * s2y - d2x * s1y) / det
        val c = (d2x * s1x - d1x * s2x) / det
        val b = (d1y * s2y - d2y * s1y) / det
        val d = (d2y * s1x - d1y * s2x) / det
        val tx = dx[0] - (a * sx[0] + c * sy[0])
        val ty = dy[0] - (b * sx[0] + d * sy[0])
        return floatArrayOf(a, c, tx, b, d, ty)
    }
}
