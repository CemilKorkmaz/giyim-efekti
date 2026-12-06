package com.cemil.tshirtlab.mannequin

/**
 * The control mesh of the piecewise-affine warp: 13 vertices, 11 triangles.
 *
 * ```
 *                 C (yaka)
 *          LS --------------- RS          torso: 7 triangles
 *         /  \               /  \        each sleeve: 2 triangles (sleeve quad)
 *       LE    \             /    RE
 *         \  LEB ---- LA -- RA --/
 *          \    \     |    /   /
 *           LA --- LW - RW -- RA
 *            \      |      /
 *             LH -- M -- RH
 * ```
 *
 * Why 13 points instead of the old 9: with only 9 the corner between the sleeve end and the
 * armpit was a single stretched triangle, which is exactly what produced the rectangular, torn
 * sleeves in v0.3.0. Introducing the cuff corner (C-shaped sleeve seam) and the waist points makes
 * the source and the target grids follow the garment's real seams, so the affine maps stay close to
 * similarity transforms and the fabric (and any print) is not visibly stretched.
 *
 * The triangle list is topologically closed: every internal edge is shared by exactly two
 * triangles, which is what makes the rasterised pieces cover the garment without gaps.
 */
object TeeMesh {

    const val C = 0
    const val LS = 1
    const val RS = 2
    const val LE = 3
    const val RE = 4
    const val LA = 5
    const val RA = 6
    const val LH = 7
    const val RH = 8
    const val LEB = 9
    const val REB = 10
    const val LW = 11
    const val RW = 12

    const val VERTEX_COUNT = 13

    data class Tri(val a: Int, val b: Int, val c: Int) {
        /** Twice the signed area; the sign tells the winding. */
        fun signedArea(vertices: FloatArray): Float {
            val ax = vertices[a * 2]; val ay = vertices[a * 2 + 1]
            val bx = vertices[b * 2]; val by = vertices[b * 2 + 1]
            val cx = vertices[c * 2]; val cy = vertices[c * 2 + 1]
            return (bx - ax) * (cy - ay) - (cx - ax) * (by - ay)
        }
    }

    /**
     * Topology. All triangles are given counter-clockwise in the source (y down), so a valid warp
     * keeps the same sign; the v0.5.0 piecewise warp also normalised per triangle, so a mirrored target still
     * works.
     */
    val TRIANGLES: List<Tri> = listOf(
        // --- torso: collar fan + two quads (waist band, hem band)
        Tri(C, LS, LA),
        Tri(C, LA, RA),
        Tri(C, RA, RS),
        Tri(LA, LW, RW),
        Tri(LA, RW, RA),
        Tri(LW, LH, RH),
        Tri(LW, RH, RW),
        // --- left sleeve quad: shoulder → sleeve end → cuff corner → armpit
        Tri(LS, LE, LEB),
        Tri(LS, LEB, LA),
        // --- right sleeve quad
        Tri(RS, REB, RE),
        Tri(RS, REB, RA),
    )

    /** Expands the 13 control points into the flat float array the warper expects. */
    fun vertices(shape: GarmentShape): FloatArray = GarmentShape.vertices(shape)

    /** Convenience for callers that only have the nine landmarks. */
    fun vertices(shape: TeeShape): FloatArray = GarmentShape.vertices(GarmentShape.derive(shape))

    /** Vertices touched by at least one triangle — used by the mesh sanity test. */
    fun usedVertices(): Set<Int> = TRIANGLES.flatMap { listOf(it.a, it.b, it.c) }.toSet()
}
