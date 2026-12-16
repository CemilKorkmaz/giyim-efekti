package com.cemil.tshirtlab.mannequin

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Places a cut-out garment on a mannequin **without deforming the fabric**.
 *
 * v0.3.0 (and the first v0.4.0 attempt) mapped the nine landmarks onto the mannequin's nine anchors.
 * That is a piecewise-affine warp with nine hand-set targets, and on real photos it always distorted:
 * a wide-sleeve tee got a trapezoid torso and pointed sleeves, a slim tee got an hourglass and a
 * flared hem. The reason is structural — the target landmarks encode *mannequin proportions*, while
 * the source landmarks encode *this garment's* proportions, so the difference is squeezed into the
 * mesh.
 *
 * What actually looks right — and what a tailor's dummy does — is a **uniform similarity transform**
 * (uniform scale + translation, no rotation, no shear) that aligns the garment's centre, its vertical
 * extent and its width with the mannequin. The garment keeps its own silhouette and print, which is
 * the requirement that matters ("prints must not stretch/split", "no invented hidden fabric").
 *
 * The mannequin only contributes three things, all scale-uniform:
 *  - where the collar should sit (vertical placement),
 *  - how tall the garment should be on this body (uniform scale),
 *  - how wide the body is (a **capped** horizontal correction, so a very wide garment can still be
 *    narrowed a little, but never more than [MAX_WIDTH_CORRECTION] without breaking the print).
 *
 * The result is a per-triangle affine map that is almost identical in every triangle, so fabric
 * texture and print geometry survive, and the mesh can no longer fold.
 */
object GarmentPlacer {

    /** Maximum horizontal-only squeeze/stretch applied on top of the uniform scale. */
    const val MAX_WIDTH_CORRECTION = 0.12f

    data class Placement(
        /** Target landmarks for the mannequin canvas. */
        val target: TeeShape,
        /** Overall scale applied (source px → canvas px), for diagnostics and the UI. */
        val scale: Float,
        /** Horizontal correction actually applied (1.0 = none). */
        val widthCorrection: Float,
        /** How far the fit had to deviate from a pure similarity transform (0 = perfect). */
        val distortion: Float,
    ) {
        val acceptable: Boolean get() = distortion <= 0.35f
    }

    fun place(source: GarmentShape, mannequin: Mannequin): Placement {
        val srcTee = source.toTeeShape()
        val dstTee = mannequin.anchors

        val src = srcTee.toArray()
        val dst = dstTee.toArray()
        val n = src.size / 2

        // --- uniform scale from the vertical extent (the most reliable landmark pair on a photo:
        //     shoulder line to hem), blended with the width ratio so neither dominates.
        val srcBodyHeight = max(1f, max(srcTee.leftHem.y, srcTee.rightHem.y) - min(srcTee.leftShoulder.y, srcTee.rightShoulder.y))
        val dstBodyHeight = max(1f, max(dstTee.leftHem.y, dstTee.rightHem.y) - min(dstTee.leftShoulder.y, dstTee.rightShoulder.y))
        val srcWidth = max(1f, max(srcTee.rightShoulder.x, srcTee.rightSleeveEnd.x) - min(srcTee.leftShoulder.x, srcTee.leftSleeveEnd.x))
        val dstWidth = max(1f, max(dstTee.rightShoulder.x, dstTee.rightSleeveEnd.x) - min(dstTee.leftShoulder.x, dstTee.leftSleeveEnd.x))

        val vertical = dstBodyHeight / srcBodyHeight
        val horizontal = dstWidth / srcWidth
        // Cap collar-to-hem length and sleeve width, preserving uniform scale.
        val srcLength = max(1f, max(srcTee.leftHem.y, srcTee.rightHem.y) - srcTee.collar.y)
        val dstLength = max(1f, max(dstTee.leftHem.y, dstTee.rightHem.y) - dstTee.collar.y)
        val scale = min(vertical * 0.65f + horizontal * 0.35f, min(dstLength / srcLength, horizontal * 1.08f))

        // --- width correction: how much this garment still has to be narrowed/widened to sit on the
        //     body, capped so the print geometry is preserved.
        val rawCorrection = (dstWidth / (srcWidth * scale)).coerceIn(0.7f, 1.4f)
        val widthCorrection = rawCorrection.coerceIn(1f - MAX_WIDTH_CORRECTION, 1f + MAX_WIDTH_CORRECTION)

        // --- anchor: the garment's collar goes to the mannequin's collar, horizontally centred
        val srcCx = (min(srcTee.leftShoulder.x, srcTee.leftSleeveEnd.x) + max(srcTee.rightShoulder.x, srcTee.rightSleeveEnd.x)) / 2f
        val dstCx = (min(dstTee.leftShoulder.x, dstTee.leftSleeveEnd.x) + max(dstTee.rightShoulder.x, dstTee.rightSleeveEnd.x)) / 2f
        val tx = dstCx - srcCx * scale
        val ty = dstTee.collar.y - srcTee.collar.y * scale

        fun map(x: Float, y: Float): FloatPoint =
            FloatPoint((x - srcCx) * scale * widthCorrection + dstCx, y * scale + ty)

        val target = TeeShape(
            collar = map(src[0], src[1]),
            leftShoulder = map(src[2], src[3]),
            rightShoulder = map(src[4], src[5]),
            leftSleeveEnd = map(src[6], src[7]),
            rightSleeveEnd = map(src[8], src[9]),
            leftArmpit = map(src[10], src[11]),
            rightArmpit = map(src[12], src[13]),
            leftHem = map(src[14], src[15]),
            rightHem = map(src[16], src[17]),
        )

        // --- residual: mean distance between the placed landmarks and the mannequin anchors, in units
        //     of the shoulder width. Small is good; large means the garment has unusual proportions.
        val placed = target.toArray()
        var sum = 0f
        for (i in 0 until n) {
            val dx = placed[i * 2] - dst[i * 2]
            val dy = placed[i * 2 + 1] - dst[i * 2 + 1]
            sum += kotlin.math.sqrt(dx * dx + dy * dy)
        }
        val shoulderSpan = max(1f, abs(dstTee.rightShoulder.x - dstTee.leftShoulder.x))
        val distortion = (sum / n) / shoulderSpan

        // keep the placement inside the canvas: a garment taller than the mannequin is scaled down
        val fitted = clampToCanvas(target, mannequin)
        return Placement(fitted.first, scale * fitted.second, widthCorrection, distortion * fitted.second)
    }

    /** Scales the placed garment down (around its collar) if it would leave the canvas. */
    private fun clampToCanvas(tee: TeeShape, mannequin: Mannequin): Pair<TeeShape, Float> {
        val w = mannequin.canvasWidth.toFloat()
        val h = mannequin.canvasHeight.toFloat()
        val margin = 4f
        val a = tee.toArray()
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in 0 until a.size / 2) {
            minX = min(minX, a[i * 2]); maxX = max(maxX, a[i * 2])
            minY = min(minY, a[i * 2 + 1]); maxY = max(maxY, a[i * 2 + 1])
        }
        var factor = 1f
        if (minX < margin) factor = min(factor, (tee.collar.x - margin) / max(1f, tee.collar.x - minX))
        if (maxX > w - margin) factor = min(factor, (w - margin - tee.collar.x) / max(1f, maxX - tee.collar.x))
        val cy = tee.collar.y
        if (minY < margin) factor = min(factor, (cy - margin) / max(1f, cy - minY))
        if (maxY > h - margin) factor = min(factor, (h - margin - cy) / max(1f, maxY - cy))
        if (factor >= 0.999f) return tee to 1f
        val cx = tee.collar.x
        fun shrink(p: FloatPoint) = FloatPoint(cx + (p.x - cx) * factor, cy + (p.y - cy) * factor)
        return tee.copy(
            leftShoulder = shrink(tee.leftShoulder),
            rightShoulder = shrink(tee.rightShoulder),
            leftSleeveEnd = shrink(tee.leftSleeveEnd),
            rightSleeveEnd = shrink(tee.rightSleeveEnd),
            leftArmpit = shrink(tee.leftArmpit),
            rightArmpit = shrink(tee.rightArmpit),
            leftHem = shrink(tee.leftHem),
            rightHem = shrink(tee.rightHem),
        ) to factor
    }
}
