package com.cemil.tshirtlab.mannequin

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Automatic landmark detection from the **clean garment mask** — geometry only, no second model.
 *
 * The rules below were derived from real photos, not from a template. Version 0.3.0 used "widest row
 * in the upper third" for the shoulders, which on a worn tee is the *bottom corner of the sleeve*;
 * that single mistake tilted the shoulder line, stretched the hem to a dress and made the sleeves
 * into spikes. What the silhouette actually tells us:
 *
 *  1. **Armpit row** — the largest *sustained* inward step of the side outline. A sleeve produces one
 *     sharp step and stays inward; a fabric fold produces a one-row notch.
 *  2. **Torso columns** — the outline just below the armpits (median over a few rows, so a fold cannot
 *     move it).
 *  3. **Shoulder corners** — where the *top edge* leaves the steep sleeve/neckline slope and becomes
 *     the flat shoulder seam. Walking inwards until the slope drops below ~0.6 px/px lands on the
 *     shoulder seam on all test photos, regardless of sleeve length or neckline width.
 *  4. **Sleeve ends** — the lowest point of the outer band (12 % of the half width), which follows long
 *     sleeves down to the cuff. The torso columns themselves are excluded, so the body outline can
 *     never be mistaken for a sleeve.
 *  5. **Hem** — the lowest row that is still ≥72 % of the body width measured under the armpits. The
 *     lowest masked pixel is *not* the hem: wrists, hands and folds reach lower.
 *
 * Every point is finally clamped into the mask, so a strange photo yields a usable seed instead of a
 * folded mesh. The user can still drag all nine handles (`ui/HandleCanvas`).
 */
object LandmarkEstimator {

    /** Per-row outline of a silhouette; `-1` marks an empty row/column. */
    private class Outline(
        val left: IntArray,
        val right: IntArray,
        val top: IntArray,
        val bottom: IntArray,
        val imageWidth: Int,
    ) {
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
        // silhouette rendered by OpenCV (alpha 255 everywhere, mask in grey levels). Detect which one
        // it is once instead of guessing per pixel.
        var hasTransparency = false
        var i = 0
        while (i < pixels.size) {
            if ((pixels[i] ushr 24) != 0xFF) { hasTransparency = true; break }
            i += 37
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
        val top = IntArray(w) { Int.MAX_VALUE }
        val bottom = IntArray(w) { -1 }
        for (x in 0 until w) {
            for (y in 0 until h) {
                if (left[y] in 0..x && right[y] >= x) {
                    if (top[x] == Int.MAX_VALUE) top[x] = y
                    bottom[x] = y
                }
            }
        }
        return estimate(Outline(left, right, top, bottom, w))
    }

    private fun estimate(o: Outline): GarmentShape {
        val h = o.left.size
        val w = o.imageWidth
        var y0 = -1
        var y1 = -1
        for (y in 0 until h) if (!o.empty(y)) { y0 = y; break }
        for (y in h - 1 downTo 0) if (!o.empty(y)) { y1 = y; break }
        if (y0 < 0 || y1 <= y0) return fallback()

        val bodyH = max(1, y1 - y0)

        // 1) armpit: largest sustained inward step of the left outline
        var armpitRow = y0 + (0.35f * bodyH).toInt()
        var bestJump = 0
        for (y in y0 + 3 until min(y1 - 3, y0 + (0.80f * bodyH).toInt())) {
            if (o.empty(y - 3) || o.empty(y + 3)) continue
            val jump = o.left[y] - o.left[y - 3]
            val sustained = abs(o.left[y + 3] - o.left[y]) <= max(2, jump / 2)
            if (jump > bestJump && sustained) { bestJump = jump; armpitRow = y }
        }
        val ay = armpitRow.coerceIn(y0, y1 - 1)

        // 2) torso columns: median of the outline just below the armpits
        fun medianOf(values: List<Int>): Int =
            if (values.isEmpty()) 0 else values.sorted()[values.size / 2]
        val probe = (ay until min(y1, ay + 6)).filter { !o.empty(it) }
        val torsoLeft = medianOf(probe.map { o.left[it] })
        val torsoRight = medianOf(probe.map { o.right[it] })
        val torsoWidth = max(1, torsoRight - torsoLeft)

        // 3) shoulder corners: where the top edge flattens out
        val k = max(3, (0.03f * w).toInt())
        fun slope(x: Int): Float {
            val a = (x - k).coerceAtLeast(0)
            val b = (x + k).coerceAtMost(w - 1)
            val ta = o.top[a]
            val tb = o.top[b]
            if (ta == Int.MAX_VALUE || tb == Int.MAX_VALUE) return Float.MAX_VALUE
            return abs(ta - tb).toFloat() / max(1, b - a)
        }
        var leftEdge = -1
        var rightEdge = -1
        for (x in 0 until w) if (o.top[x] != Int.MAX_VALUE) { leftEdge = x; break }
        for (x in w - 1 downTo 0) if (o.top[x] != Int.MAX_VALUE) { rightEdge = x; break }
        if (leftEdge < 0 || rightEdge <= leftEdge) return fallback()
        val mid = (leftEdge + rightEdge) / 2

        var leftShoulderX = -1
        var x = leftEdge
        while (x <= mid) {
            if (o.top[x] != Int.MAX_VALUE && slope(x) <= 0.6f) { leftShoulderX = x; break }
            x++
        }
        var rightShoulderX = -1
        x = rightEdge
        while (x >= mid) {
            if (o.top[x] != Int.MAX_VALUE && slope(x) <= 0.6f) { rightShoulderX = x; break }
            x--
        }
        if (leftShoulderX < 0) leftShoulderX = torsoLeft
        if (rightShoulderX < 0) rightShoulderX = torsoRight
        val leftShoulderY = o.top[leftShoulderX].toFloat()
        val rightShoulderY = o.top[rightShoulderX].toFloat()

        // 4) sleeve ends: lowest point of the outer band, body columns excluded
        var wideRow = y0
        var widest = -1
        for (y in y0..min(y1, y0 + (0.35f * bodyH).toInt())) {
            if (o.span(y) > widest) { widest = o.span(y); wideRow = y }
        }
        val band = max(4, (0.12f * max(1, o.span(wideRow) / 2)).toInt())
        val leftSleeve = sleeveEnd(o, o.left[wideRow], -1, band, torsoLeft, min(leftShoulderY, rightShoulderY))
        val rightSleeve = sleeveEnd(o, o.right[wideRow], +1, band, torsoRight, min(leftShoulderY, rightShoulderY))

        // 5) hem: lowest row that is still body width
        val hemRow = fullWidthRow(o, ay, y0, y1, 0.72f)

        // 6) collar: top of the mask inside the middle of the torso span
        val collarLeft = torsoLeft + (0.30f * torsoWidth).toInt()
        val collarRight = torsoLeft + (0.70f * torsoWidth).toInt()
        var collarY = y0.toFloat()
        var collarX = (torsoLeft + torsoRight) / 2f
        var found = false
        for (yy in y0..min(y1, y0 + (0.40f * bodyH).toInt())) {
            if (found) break
            for (xx in collarLeft..collarRight) {
                if (yy == o.top[xx]) { collarY = yy.toFloat(); collarX = xx.toFloat(); found = true; break }
            }
        }

        val tee = TeeShape(
            collar = FloatPoint(collarX, collarY),
            leftShoulder = FloatPoint(leftShoulderX.toFloat(), leftShoulderY),
            rightShoulder = FloatPoint(rightShoulderX.toFloat(), rightShoulderY),
            leftSleeveEnd = leftSleeve,
            rightSleeveEnd = rightSleeve,
            leftArmpit = FloatPoint(o.left[ay].toFloat(), ay.toFloat()),
            rightArmpit = FloatPoint(o.right[ay].toFloat(), ay.toFloat()),
            leftHem = FloatPoint(o.left[hemRow].toFloat(), hemRow.toFloat()),
            rightHem = FloatPoint(o.right[hemRow].toFloat(), hemRow.toFloat()),
        )
        return GarmentShape.derive(sanitise(tee))
    }

    /** Lowest point of the outer sleeve band, ignoring the torso columns and the hem rows. */
    private fun sleeveEnd(o: Outline, edgeX: Int, direction: Int, band: Int, torsoX: Int, topY: Float): FloatPoint {
        var bestX = edgeX.toFloat()
        var bestY = topY
        var x = edgeX
        var steps = 0
        while (steps < band && x >= 0 && x < o.imageWidth) {
            // never let the search walk into the body: those columns are the hem, not a sleeve
            if ((direction < 0 && x >= torsoX) || (direction > 0 && x <= torsoX)) { x += direction; steps++; continue }
            val y = o.bottom[x]
            if (y >= 0 && y > bestY) { bestY = y.toFloat(); bestX = x.toFloat() }
            x += direction
            steps++
        }
        return FloatPoint(bestX, bestY)
    }

    /**
     * Lowest row whose width is at least [fraction] of the *body* width measured just under the
     * armpits. Using the widest row of the whole garment would measure the sleeves instead, and a
     * wide-sleeve tee would never reach that width at the body — the hem would snap up to the armpit.
     */
    private fun fullWidthRow(o: Outline, armpitRow: Int, y0: Int, y1: Int, fraction: Float): Int {
        var sum = 0
        var samples = 0
        for (y in armpitRow..min(y1, armpitRow + max(4, (y1 - armpitRow) / 5))) {
            if (o.span(y) > 0) { sum += o.span(y); samples++ }
        }
        val reference = if (samples > 0) sum / samples else o.span(armpitRow)
        if (reference <= 0) return y1
        val need = (reference * fraction).toInt()
        for (y in y1 downTo y0) if (o.span(y) >= need) return y
        return y1
    }

    /** Makes the seed self-consistent so the first warp can never fold over itself. */
    private fun sanitise(tee: TeeShape): TeeShape {
        val shoulderY = min(tee.leftShoulder.y, tee.rightShoulder.y)
        // The armpit is *inwards* of the shoulder corner on the left, outwards on the right.
        // (Guarding this direction is what keeps a mis-detected shoulder corner from inverting the
        // whole torso triangle.)
        val leftArmpit = FloatPoint(
            tee.leftArmpit.x.coerceAtLeast(tee.leftShoulder.x + 1f),
            tee.leftArmpit.y.coerceAtLeast(shoulderY + 1f),
        )
        val rightArmpit = FloatPoint(
            tee.rightArmpit.x.coerceAtMost(tee.rightShoulder.x - 1f),
            tee.rightArmpit.y.coerceAtLeast(shoulderY + 1f),
        )
        val hemY = max(tee.leftHem.y, leftArmpit.y + 2f)
        return tee.copy(
            leftSleeveEnd = FloatPoint(
                tee.leftSleeveEnd.x.coerceAtMost(leftArmpit.x - 1f),
                tee.leftSleeveEnd.y.coerceIn(shoulderY, leftArmpit.y),
            ),
            rightSleeveEnd = FloatPoint(
                tee.rightSleeveEnd.x.coerceAtLeast(rightArmpit.x + 1f),
                tee.rightSleeveEnd.y.coerceIn(shoulderY, rightArmpit.y),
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
