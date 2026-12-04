package com.cemil.tshirtlab.mannequin

/**
 * The control mesh used by the piecewise-affine warp.
 *
 * Topology (11 vertices, 9 triangles) — the nine user landmarks plus two *derived* lower cuff
 * corners, which is what lets the sleeve be warped as a quad (shoulder → cuff → cuff → armpit)
 * instead of a stretched triangle:
 *
 * ```
 *            C
 *      LS ------- RS            C  collar        LS/RS shoulders
 *     / \    |    / \           LE/RE sleeve ends LA/RA armpits
 *   LE   \   |   /   RE         LH/RH hem        LEb/REb lower cuff corners
 *   |     \  |  /     |
 *   LEb----LA RA----REb
 *          |    |
 *         LH -- RH
 * ```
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

    /** Total vertex count including the two derived cuff corners. */
    const val VERTEX_COUNT = 11

    data class Tri(val a: Int, val b: Int, val c: Int)

    /**
     * Triangles are given in a consistent winding; [MeshWarper] normalises the sign anyway.
     * Torso: 5 triangles, each sleeve: 2 triangles.
     */
    val TRIANGLES: List<Tri> = listOf(
        Tri(C, LS, LA),
        Tri(C, LA, RA),
        Tri(C, RA, RS),
        Tri(LA, LH, RA),
        Tri(RA, LH, RH),
        Tri(LS, LE, LEB),
        Tri(LS, LEB, LA),
        Tri(RS, RE, REB),
        Tri(RS, REB, RA),
    )

    /**
     * Expands the nine landmarks into the 11 mesh vertices.
     *
     * The lower cuff corner is extrapolated along the sleeve direction: the vector
     * (armpit − shoulder) is roughly parallel to the sleeve's lower seam, so pushing the sleeve
     * end along it lands close to the real cuff corner. It is *derived*, not user input, so the
     * brief's nine draggable points stay nine.
     */
    fun vertices(shape: TeeShape): FloatArray {
        val leftCuff = shape.leftSleeveEnd + (shape.leftArmpit + shape.leftShoulder * -1f) * 0.55f
        val rightCuff = shape.rightSleeveEnd + (shape.rightArmpit + shape.rightShoulder * -1f) * 0.55f
        val points = arrayOfNulls<FloatPoint>(VERTEX_COUNT)
        points[C] = shape.collar
        points[LS] = shape.leftShoulder
        points[RS] = shape.rightShoulder
        points[LE] = shape.leftSleeveEnd
        points[RE] = shape.rightSleeveEnd
        points[LA] = shape.leftArmpit
        points[RA] = shape.rightArmpit
        points[LH] = shape.leftHem
        points[RH] = shape.rightHem
        points[LEB] = leftCuff
        points[REB] = rightCuff
        return FloatArray(VERTEX_COUNT * 2).also { out ->
            points.forEachIndexed { i, p -> out[i * 2] = p!!.x; out[i * 2 + 1] = p!!.y }
        }
    }
}
