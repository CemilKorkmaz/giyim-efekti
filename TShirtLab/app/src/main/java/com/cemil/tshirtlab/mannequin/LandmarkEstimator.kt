package com.cemil.tshirtlab.mannequin

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.max
import kotlin.math.min

/**
 * Cheap, deterministic *initial guess* for the nine t-shirt landmarks — not an AI model.
 *
 * It reads the alpha channel of the cut-out:
 *  - the neckline is the deepest dip on the top silhouette,
 *  - shoulders are the widest points of the top band,
 *  - sleeve ends are the extreme left/right columns,
 *  - armpits are the narrowest points between the sleeve and the body,
 *  - hem corners are the bottom-left/bottom-right of the garment.
 *
 * The user then drags the handles, so this only has to be roughly right. If the alpha channel is
 * missing (opaque photo) the bounding box is used, which still gives a usable starting mesh.
 */
object LandmarkEstimator {

    fun estimate(source: Bitmap): TeeShape {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        fun alphaAt(x: Int, y: Int): Int = (pixels[y * w + x] ushr 24) and 0xFF
        fun opaque(x: Int, y: Int): Boolean = alphaAt(x, y) >= OPAQUE

        // Column-wise top/bottom of the silhouette (scan every 2 px: plenty for a seed).
        val top = IntArray(w) { -1 }
        val bottom = IntArray(w) { -1 }
        var minX = w
        var maxX = 0
        var minY = h
        var maxY = 0
        for (x in 0 until w) {
            for (y in 0 until h) {
                if (opaque(x, y)) {
                    if (top[x] < 0) top[x] = y
                    bottom[x] = y
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX <= minX || maxY <= minY) {
            // Fully transparent or fully opaque: fall back to the bounding box.
            minX = 0; maxX = w - 1; minY = 0; maxY = h - 1
            for (i in top.indices) { top[i] = 0; bottom[i] = h - 1 }
        }

        val span = (maxX - minX).toFloat()
        val height = (maxY - minY).toFloat()
        val centreX = (minX + maxX) / 2f

        // --- shoulders: widest opaque band in the upper third
        val bandStart = minY + (height * 0.05f).toInt()
        val bandEnd = minY + (height * 0.30f).toInt()
        var shoulderY = bandStart
        var bestWidth = -1
        for (y in bandStart..max(bandStart, bandEnd)) {
            var left = -1
            var right = -1
            for (x in 0 until w) if (opaque(x, y)) { if (left < 0) left = x; right = x }
            if (left >= 0 && right - left > bestWidth) {
                bestWidth = right - left
                shoulderY = y
            }
        }
        fun firstOpaque(y: Int): Int {
            for (x in 0 until w) if (opaque(x, y)) return x
            return minX
        }
        fun lastOpaque(y: Int): Int {
            for (x in w - 1 downTo 0) if (opaque(x, y)) return x
            return maxX
        }
        val leftOuter = firstOpaque(shoulderY)
        val rightOuter = lastOpaque(shoulderY)

        // Inset from the sleeve edge to the shoulder seam (typical tee: 8-12 % of the width).
        val shoulderInset = (span * 0.10f).toInt()
        val leftShoulder = FloatPoint(leftOuter + shoulderInset.toFloat(), shoulderY.toFloat())
        val rightShoulder = FloatPoint(rightOuter - shoulderInset.toFloat(), shoulderY.toFloat())

        // --- collar: deepest dip of the top silhouette inside the shoulder span
        var collarX = centreX
        var collarY = minY.toFloat()
        val searchLeft = centreX - span * 0.22f
        val searchRight = centreX + span * 0.22f
        for (x in max(0, searchLeft.toInt())..min(w - 1, searchRight.toInt())) {
            val t = top[x]
            if (t >= 0 && t > collarY) { collarY = t.toFloat(); collarX = x.toFloat() }
        }
        // A straight shoulder line means no visible dip: use a typical 7 % neckline depth.
        val saneCollarY = if (collarY < shoulderY) shoulderY - height * 0.015f else collarY
        val collar = FloatPoint(collarX, min(saneCollarY, shoulderY.toFloat() - 2f))

        // --- sleeve ends: lower-outer corner of each sleeve.
        // Restrict the scan to the outer band of columns, otherwise the widest bottom row of the
        // garment would win and the sleeve handles would land on the hem (that produced visible
        // torn seams in the first warp).
        val bandWidth = max(2, (span * 0.10f).toInt())
        fun sleeveCorner(fromLeft: Boolean): FloatPoint {
            val range = if (fromLeft) (minX..minX + bandWidth) else (maxX - bandWidth..maxX)
            var bestY = shoulderY
            var bestX = if (fromLeft) minX else maxX
            for (x in range) {
                if (x < 0 || x >= w) continue
                var y = bottom[x]
                if (y < 0) continue
                if (y < shoulderY) y = shoulderY
                if (y > bestY) { bestY = y; bestX = x }
            }
            return FloatPoint(bestX.toFloat(), bestY.toFloat())
        }
        val leftSleeveEnd = sleeveCorner(true)
        val rightSleeveEnd = sleeveCorner(false)

        // --- armpits: the row where the silhouette steps sharply inwards (sleeve -> torso seam).
        val armpitFrom = shoulderY + (height * 0.04f).toInt()
        val armpitTo = min(maxY, shoulderY + (height * 0.45f).toInt())
        var armpitY = armpitFrom
        var bestStep = -1
        for (y in armpitFrom until max(armpitFrom + 1, armpitTo)) {
            val prev = firstOpaque(max(0, y - 2))
            val step = firstOpaque(y) - prev
            if (step > bestStep) { bestStep = step; armpitY = y }
        }
        val leftArmpit = FloatPoint(firstOpaque(armpitY).toFloat(), armpitY.toFloat())
        val rightArmpit = FloatPoint(lastOpaque(armpitY).toFloat(), armpitY.toFloat())

        // --- hem corners: bottom-most row, inset a little (hem is narrower than the shoulders)
        val hemY = maxY.toFloat()
        val hemInset = span * 0.04f
        val leftHemEdge = firstOpaque(maxY)
        val rightHemEdge = lastOpaque(maxY)
        val leftHem = FloatPoint(leftHemEdge + hemInset, hemY)
        val rightHem = FloatPoint(rightHemEdge - hemInset, hemY)

        return TeeShape(
            collar = collar,
            leftShoulder = leftShoulder,
            rightShoulder = rightShoulder,
            leftSleeveEnd = leftSleeveEnd,
            rightSleeveEnd = rightSleeveEnd,
            leftArmpit = leftArmpit,
            rightArmpit = rightArmpit,
            leftHem = leftHem,
            rightHem = rightHem,
        ).let(::sanitise)
    }

    /**
     * Keeps the seed in a sane order, so the first warp never folds over itself: the sleeve end must
     * stay outside its armpit and above the shoulder line's mirror, the hem below the armpits and the
     * collar above the shoulders.
     */
    private fun sanitise(shape: TeeShape): TeeShape {
        val sh = shape.leftShoulder.y.coerceAtMost(shape.rightShoulder.y)
        fun FloatPoint.fix() = FloatPoint(x, y.coerceAtLeast(0f))

        val leftArmpit = FloatPoint(
            shape.leftArmpit.x.coerceAtLeast(shape.leftShoulder.x + 1f),
            shape.leftArmpit.y.coerceAtLeast(sh + 1f),
        )
        val rightArmpit = FloatPoint(
            shape.rightArmpit.x.coerceAtMost(shape.rightShoulder.x - 1f),
            shape.rightArmpit.y.coerceAtLeast(sh + 1f),
        )
        val hemY = max(shape.leftHem.y, leftArmpit.y + 1f)
        return shape.copy(
            leftShoulder = shape.leftShoulder.fix(),
            rightShoulder = shape.rightShoulder.fix(),
            leftSleeveEnd = FloatPoint(
                shape.leftSleeveEnd.x.coerceAtMost(shape.leftShoulder.x - 1f),
                shape.leftSleeveEnd.y.coerceAtLeast(sh),
            ),
            rightSleeveEnd = FloatPoint(
                shape.rightSleeveEnd.x.coerceAtLeast(shape.rightShoulder.x + 1f),
                shape.rightSleeveEnd.y.coerceAtLeast(sh),
            ),
            leftArmpit = leftArmpit,
            rightArmpit = rightArmpit,
            leftHem = FloatPoint(shape.leftHem.x, hemY),
            rightHem = FloatPoint(shape.rightHem.x, hemY),
        )
    }

    /** Debug helper: draws the handles so a saved JPEG can show what the estimator found. */
    fun overlay(bitmap: Bitmap, shape: TeeShape): Bitmap {
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = android.graphics.Canvas(copy)
        val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#7C5CFF")
        }
        val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 2f
        }
        val r = max(6f, copy.width * 0.012f)
        for (i in 0 until TeeShape.COUNT) {
            val p = shape.get(i)
            canvas.drawCircle(p.x, p.y, r, fill)
            canvas.drawCircle(p.x, p.y, r, ring)
        }
        return copy
    }

    private const val OPAQUE = 127
}
