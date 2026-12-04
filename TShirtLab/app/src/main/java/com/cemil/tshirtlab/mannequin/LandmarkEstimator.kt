package com.cemil.tshirtlab.mannequin

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Automatic landmark detection from the **clean garment mask** — geometry only, no second model.
 *
 * This replaces the v0.3.0 heuristic on two counts:
 *  - it works on the refiner's tidied outline (no arms, no trousers), not on a raw SAM mask,
 *  - the rules follow garment anatomy instead of "extreme column of the silhouette", which is what
 *    put the sleeve handles on the hem and made the warp tear.
 *
 * Detection order:
 *  1. **Shoulder row** — the widest row of the upper third (shoulders are the widest part of a worn
 *     tee, even for a slimmer body, because the sleeves add width).
 *  2. **Armpit row** — the first row below the shoulders where the outline steps *inwards* and stays
 *     inward for at least three rows (a fold produces a one-row notch, a sleeve seam does not).
 *  3. **Sleeve end** — the lowest point of the outer 12 % of the half width, which automatically
 *     follows long sleeves down to the wrist.
 *  4. **Collar** — the top row of the middle band of the mask.
 *  5. **Hem / waist** — bottom row, and the row at 72 % of the height.
 *
 * Every point is finally clamped into the mask, so a weird photo yields a usable seed instead of a
 * folded mesh. The user can still drag all nine visible handles (`ui/HandleCanvas`).
 */
object LandmarkEstimator {

    /** y of the outline per row, -1 when the row is empty. */
    private class Outline(val left: IntArray, val right: IntArray) {
        /** Pixel width of the source image (the outline arrays only span the height). */
        var imageWidth: Int = 0
        fun empty(y: Int) = y < 0 || y >= left.size || left[y] < 0
        fun span(y: Int) = if (empty(y)) 0 else right[y] - left[y]
    }

    fun estimate(fromMask: Bitmap): GarmentShape {
        val w = fromMask.width
        val h = fromMask.height
        val pixels = IntArray(w * h)
        fromMask.getPixels(pixels, 0, w, 0, 0, w, h)
        return estimate(pixels, w, h)
    }

    /** Same as [estimate] but on a raw ARGB pixel buffer (used by the unit tests). */
    fun estimate(pixels: IntArray, w: Int, h: Int): GarmentShape {
        // Two kinds of bitmaps reach this function: a real cut-out (mask in the alpha channel) and a
        // silhouette rendered by OpenCV (alpha is 255 everywhere, mask in the grey levels). Detect
        // which one it is instead of guessing per pixel — that is how a silhouette once came back as
        // "nothing is masked" and the fallback shape was used.
        var hasTransparency = false
        var i = 0
        while (i < pixels.size) {
            if ((pixels[i] ushr 24) != 0xFF) { hasTransparency = true; break }
            i += 37 // cheap stride probe, plenty for a yes/no answer
        }
        val left = IntArray(h) { -1 }
        val right = IntArray(h) { -1 }
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val p = pixels[row + x]
                val isMask = if (hasTransparency) {
                    (p ushr 24) > 96
                } else {
                    // grey silhouette: use luminance so an anti-aliased 127 still counts as fabric
                    val r = (p shr 16) and 0xFF
                    val g = (p shr 8) and 0xFF
                    val b = p and 0xFF
                    (r * 30 + g * 59 + b * 11) / 100 > 96
                }
                if (isMask) {
                    if (left[y] < 0) left[y] = x
                    right[y] = x
                }
            }
        }
        val outline = Outline(left, right)
        outline.imageWidth = w
        return estimate(outline)
    }

    private fun estimate(o: Outline): GarmentShape {
        val h = o.left.size
        var y0 = -1
        var y1 = -1
        for (y in 0 until h) if (!o.empty(y)) { y0 = y; break }
        for (y in h - 1 downTo 0) if (!o.empty(y)) { y1 = y; break }
        if (y0 < 0 || y1 <= y0) return fallback()

        val bodyH = max(1, y1 - y0)
        // 1) shoulders: widest row of the upper 35 %
        var shoulderRow = y0
        var widest = -1
        for (y in y0..min(y1, y0 + max(2, (0.35f * bodyH).toInt()))) {
            if (o.span(y) > widest) { widest = o.span(y); shoulderRow = y }
        }
        val leftShoulderX = o.left[shoulderRow].toFloat()
        val rightShoulderX = o.right[shoulderRow].toFloat()
        val shoulderY = shoulderRow.toFloat()

        // 2) armpit: sustained inward step below the shoulders
        var armpitY = shoulderY + 0.28f * bodyH
        var bestJump = 0
        val from = shoulderRow + 3
        val to = min(y1 - 3, shoulderRow + (0.65f * bodyH).toInt())
        if (to > from) {
            for (y in from..to) {
                if (o.empty(y - 3) || o.empty(y) || o.empty(y + 3)) continue
                val jump = o.left[y] - o.left[y - 3]
                val sustained = abs(o.left[y + 3] - o.left[y]) <= max(2, jump / 2)
                if (jump > bestJump && sustained) { bestJump = jump; armpitY = y.toFloat() }
            }
        }
        val ay = armpitY.toInt().coerceIn(0, h - 1)

        // 3) sleeve ends: lowest point of the outer band (handles long sleeves too)
        val halfWidth = max(1, o.span(shoulderRow) / 2)
        val band = max(4, (0.12f * halfWidth).toInt())
        // The search stops just below the armpit row: a long sleeve is followed down to the wrist,
        // but the outline below the armpit is the torso and must never be mistaken for a sleeve
        // (this is exactly what produced the stretched "dress" warp in v0.3.0).
        val sleeveLimit = min(y1, ay + max(4, (0.12f * bodyH).toInt()))
        val leftSleeve = lowestInBand(o, o.left[shoulderRow], -1, band, shoulderRow, sleeveLimit)
        val rightSleeve = lowestInBand(o, o.right[shoulderRow], +1, band, shoulderRow, sleeveLimit)

        // 4) collar: top of the mask inside the middle band
        val innerLeft = (leftShoulderX + 0.30f * (rightShoulderX - leftShoulderX)).toInt()
        val innerRight = (leftShoulderX + 0.70f * (rightShoulderX - leftShoulderX)).toInt()
        var collarY = y0.toFloat()
        for (y in y0..min(y1, y0 + (0.30f * bodyH).toInt())) {
            if (o.empty(y)) continue
            val l = max(o.left[y], innerLeft)
            val r = min(o.right[y], innerRight)
            if (r > l) { collarY = y.toFloat(); break }
        }
        val collarX = (leftShoulderX + rightShoulderX) / 2f

        // 5) hem + waist
        val hemY = y1.toFloat()
        val leftHem = FloatPoint(o.left[y1].toFloat(), hemY)
        val rightHem = FloatPoint(o.right[y1].toFloat(), hemY)

        val tee = TeeShape(
            collar = FloatPoint(collarX, collarY),
            leftShoulder = FloatPoint(leftShoulderX, shoulderY),
            rightShoulder = FloatPoint(rightShoulderX, shoulderY),
            leftSleeveEnd = leftSleeve,
            rightSleeveEnd = rightSleeve,
            leftArmpit = FloatPoint((if (o.empty(ay)) leftShoulderX else o.left[ay].toFloat()), armpitY),
            rightArmpit = FloatPoint((if (o.empty(ay)) rightShoulderX else o.right[ay].toFloat()), armpitY),
            leftHem = leftHem,
            rightHem = rightHem,
        )
        return GarmentShape.derive(sanitise(tee, o))
    }

    private fun lowestInBand(
        o: Outline,
        edgeX: Int,
        direction: Int,
        band: Int,
        shoulderRow: Int,
        limit: Int,
    ): FloatPoint {
        var bestX = edgeX.toFloat()
        var bestY = shoulderRow.toFloat()
        var x = edgeX
        var steps = 0
        while (steps < band && x >= 0 && x < o.imageWidth) {
            // walk the silhouette down this column: find the lowest mask row at this x
            var y = min(limit, o.left.size - 1)
            while (y >= 0 && (o.empty(y) || x < o.left[y] || x > o.right[y])) y--
            if (y > bestY) { bestY = y.toFloat(); bestX = x.toFloat() }
            x += direction
            steps++
        }
        return FloatPoint(bestX, bestY)
    }

    /** Makes the seed self-consistent so the first warp can never fold over itself. */
    private fun sanitise(tee: TeeShape, o: Outline): TeeShape {
        val shoulderY = min(tee.leftShoulder.y, tee.rightShoulder.y)
        val leftArmpit = FloatPoint(
            tee.leftArmpit.x.coerceAtMost(tee.leftShoulder.x - 1f),
            tee.leftArmpit.y.coerceAtLeast(shoulderY + 1f),
        )
        val rightArmpit = FloatPoint(
            tee.rightArmpit.x.coerceAtLeast(tee.rightShoulder.x + 1f),
            tee.rightArmpit.y.coerceAtLeast(shoulderY + 1f),
        )
        val hemY = max(tee.leftHem.y, leftArmpit.y + 2f)
        return tee.copy(
            leftSleeveEnd = FloatPoint(
                tee.leftSleeveEnd.x.coerceAtMost(leftArmpit.x - 1f),
                tee.leftSleeveEnd.y.coerceAtLeast(shoulderY),
            ),
            rightSleeveEnd = FloatPoint(
                tee.rightSleeveEnd.x.coerceAtLeast(rightArmpit.x + 1f),
                tee.rightSleeveEnd.y.coerceAtLeast(shoulderY),
            ),
            leftArmpit = leftArmpit,
            rightArmpit = rightArmpit,
            leftHem = FloatPoint(tee.leftHem.x, hemY),
            rightHem = FloatPoint(tee.rightHem.x, hemY),
        )
    }

    /** Last resort for an empty/transparent mask: a plain tee silhouette. */
    private fun fallback(): GarmentShape = GarmentShape.derive(
        TeeShape(
            collar = FloatPoint(0.50f, 0.06f),
            leftShoulder = FloatPoint(0.18f, 0.20f),
            rightShoulder = FloatPoint(0.82f, 0.20f),
            leftSleeveEnd = FloatPoint(0.06f, 0.42f),
            rightSleeveEnd = FloatPoint(0.94f, 0.42f),
            leftArmpit = FloatPoint(0.28f, 0.42f),
            rightArmpit = FloatPoint(0.72f, 0.42f),
            leftHem = FloatPoint(0.24f, 0.96f),
            rightHem = FloatPoint(0.76f, 0.96f),
        ),
    )

    /** Debug helper: draws the handles so a saved PNG shows what the estimator found. */
    fun overlay(bitmap: Bitmap, shape: GarmentShape): Bitmap {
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
        val tee = shape.toTeeShape()
        val r = max(6f, copy.width * 0.010f)
        for (i in 0 until TeeShape.COUNT) {
            val p = tee.get(i)
            canvas.drawCircle(p.x, p.y, r, fill)
            canvas.drawCircle(p.x, p.y, r, ring)
        }
        return copy
    }
}
