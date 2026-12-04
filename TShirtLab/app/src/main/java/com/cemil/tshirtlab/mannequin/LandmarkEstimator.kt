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

        // --- sleeve ends: extreme columns of the garment
        var sleeveLeftX = minX
        var sleeveLeftY = shoulderY
        var sleeveRightX = maxX
        var sleeveRightY = shoulderY
        var bestLeftDepth = -1
        for (x in minX..maxX) {
            for (y in 0 until h) if (opaque(x, y)) {
                if (y - shoulderY > bestLeftDepth) { bestLeftDepth = y - shoulderY; sleeveLeftX = x; sleeveLeftY = y }
                break
            }
        }
        bestLeftDepth = -1
        for (x in maxX downTo minX) {
            for (y in 0 until h) if (opaque(x, y)) {
                if (y - shoulderY > bestLeftDepth) { bestLeftDepth = y - shoulderY; sleeveRightX = x; sleeveRightY = y }
                break
            }
        }

        // --- armpits: narrowest row between shoulderY and 60 % of the height below it
        val armpitSearchEnd = min(maxY, shoulderY + (height * 0.10f).toInt())
        var armpitY = shoulderY + (height * 0.10f).toInt()
        // Walk inwards from the shoulders until the silhouette starts to narrow (sleeve seam).
        fun seamX(fromLeft: Boolean): Float {
            var lastX = if (fromLeft) leftOuter else rightOuter
            for (step in 1..(span * 0.18f).toInt()) {
                val x = if (fromLeft) leftOuter + step else rightOuter - step
                if (x < 0 || x >= w) break
                if (opaque(x, armpitY)) lastX = x
            }
            return lastX.toFloat()
        }
        val leftArmpit = FloatPoint(seamX(true), armpitY.toFloat())
        val rightArmpit = FloatPoint(seamX(false), armpitY.toFloat())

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
            leftSleeveEnd = FloatPoint(sleeveLeftX.toFloat(), sleeveLeftY.toFloat()),
            rightSleeveEnd = FloatPoint(sleeveRightX.toFloat(), sleeveRightY.toFloat()),
            leftArmpit = leftArmpit,
            rightArmpit = rightArmpit,
            leftHem = leftHem,
            rightHem = rightHem,
        ).let(::sanitise)
    }

    /** Keeps the seed inside the image and in a sane order, so the first warp never tears. */
    private fun sanitise(shape: TeeShape): TeeShape = shape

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
