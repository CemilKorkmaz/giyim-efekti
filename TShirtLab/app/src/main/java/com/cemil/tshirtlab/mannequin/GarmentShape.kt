package com.cemil.tshirtlab.mannequin

/**
 * The 13 control points the mesh warp needs, in ONE coordinate system.
 *
 * Nine of them are the user-visible landmarks ([TeeShape]); the other four are *derived*:
 *  - `leftCuff` / `rightCuff`: the lower corner of each sleeve, which turns the sleeve into a quad
 *    (shoulder → sleeve end → cuff corner → armpit) instead of a stretched triangle,
 *  - `leftWaist` / `rightWaist`: side points at 72 % of the body height, which keep the torso from
 *    bowing inwards when the hem is wider than the chest.
 *
 * Splitting those out (instead of stuffing 13 handles into the UI) keeps the 9-point editor the
 * user asked for while giving the warp enough degrees of freedom to avoid rectangular, torn
 * output.
 */
data class GarmentShape(
    val collar: FloatPoint,
    val leftShoulder: FloatPoint,
    val rightShoulder: FloatPoint,
    val leftSleeveEnd: FloatPoint,
    val rightSleeveEnd: FloatPoint,
    val leftArmpit: FloatPoint,
    val rightArmpit: FloatPoint,
    val leftHem: FloatPoint,
    val rightHem: FloatPoint,
    val leftCuff: FloatPoint,
    val rightCuff: FloatPoint,
    val leftWaist: FloatPoint,
    val rightWaist: FloatPoint,
) {

    /** The 9 user-editable landmarks, in the order of [TeeShape.LABELS]. */
    fun toTeeShape(): TeeShape = TeeShape(
        collar = collar,
        leftShoulder = leftShoulder,
        rightShoulder = rightShoulder,
        leftSleeveEnd = leftSleeveEnd,
        rightSleeveEnd = rightSleeveEnd,
        leftArmpit = leftArmpit,
        rightArmpit = rightArmpit,
        leftHem = leftHem,
        rightHem = rightHem,
    )

    /** Re-derives the four hidden points after the user moved one of the nine. */
    fun withTeeShape(shape: TeeShape): GarmentShape = derive(shape)

    fun translated(dx: Float, dy: Float): GarmentShape = GarmentShape(
        collar + FloatPoint(dx, dy), leftShoulder + FloatPoint(dx, dy),
        rightShoulder + FloatPoint(dx, dy), leftSleeveEnd + FloatPoint(dx, dy),
        rightSleeveEnd + FloatPoint(dx, dy), leftArmpit + FloatPoint(dx, dy),
        rightArmpit + FloatPoint(dx, dy), leftHem + FloatPoint(dx, dy),
        rightHem + FloatPoint(dx, dy), leftCuff + FloatPoint(dx, dy),
        rightCuff + FloatPoint(dx, dy), leftWaist + FloatPoint(dx, dy),
        rightWaist + FloatPoint(dx, dy),
    )

    companion object {
        /** Total vertices of the warp mesh (== [TeeMesh.VERTEX_COUNT]). */
        const val COUNT = 13

        /** All 13 points in [TeeMesh] vertex order. */
        fun vertices(shape: GarmentShape): FloatArray {
            val ordered = arrayOf(
                shape.collar, shape.leftShoulder, shape.rightShoulder,
                shape.leftSleeveEnd, shape.rightSleeveEnd,
                shape.leftArmpit, shape.rightArmpit,
                shape.leftHem, shape.rightHem,
                shape.leftCuff, shape.rightCuff,
                shape.leftWaist, shape.rightWaist,
            )
            return FloatArray(COUNT * 2).also { out ->
                ordered.forEachIndexed { i, p -> out[i * 2] = p.x; out[i * 2 + 1] = p.y }
            }
        }

        /**
         * Builds the full shape from the nine landmarks.
         *
         * *Cuff corner*: one third of the way from the sleeve end towards the armpit, pushed a
         * little downwards — that is where a raglan/set-in sleeve seam actually curves.
         * *Waist point*: on the straight line shoulder→hem at 72 % of the body height, which for a
         * photograph of a worn tee follows the fabric where it really is.
         */
        fun derive(tee: TeeShape): GarmentShape {
            val bodyTop = minOf(tee.leftShoulder.y, tee.rightShoulder.y)
            val bodyBottom = maxOf(tee.leftHem.y, tee.rightHem.y)
            val waistY = bodyTop + (bodyBottom - bodyTop) * 0.72f

            fun lerp(a: FloatPoint, b: FloatPoint, t: Float) =
                FloatPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)

            /**
             * The waist point must lie **on the garment's own side outline**, not halfway towards
             * the shoulder centre: pulling it inwards is what pinched the torso into an hourglass
             * while the hem stayed wide, i.e. the "dress" silhouette in v0.3.0.
             */
            fun waistOn(side: FloatPoint, hem: FloatPoint): FloatPoint {
                val sideX = side.x + (hem.x - side.x) * 0.85f
                return FloatPoint(sideX, waistY)
            }

            val leftCuff = lerp(tee.leftSleeveEnd, tee.leftArmpit, 0.34f)
            val rightCuff = lerp(tee.rightSleeveEnd, tee.rightArmpit, 0.34f)
            return GarmentShape(
                collar = tee.collar,
                leftShoulder = tee.leftShoulder,
                rightShoulder = tee.rightShoulder,
                leftSleeveEnd = tee.leftSleeveEnd,
                rightSleeveEnd = tee.rightSleeveEnd,
                leftArmpit = tee.leftArmpit,
                rightArmpit = tee.rightArmpit,
                leftHem = tee.leftHem,
                rightHem = tee.rightHem,
                leftCuff = FloatPoint(leftCuff.x, leftCuff.y + (tee.leftArmpit.y - tee.leftSleeveEnd.y) * 0.45f),
                rightCuff = FloatPoint(rightCuff.x, rightCuff.y + (tee.rightArmpit.y - tee.rightSleeveEnd.y) * 0.45f),
                leftWaist = waistOn(tee.leftArmpit, tee.leftHem),
                rightWaist = waistOn(tee.rightArmpit, tee.rightHem),
            )
        }
    }
}
