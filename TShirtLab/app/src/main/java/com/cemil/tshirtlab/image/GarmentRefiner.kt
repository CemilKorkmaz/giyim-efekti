package com.cemil.tshirtlab.image

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min

/**
 * Turns a general segmentation mask into a **t-shirt mask**.
 *
 * This is the layer v0.3.0 was missing. MobileSAM answers "which object did I tap", and for a photo
 * of a person the most self-consistent object is *the person*: torso, arms, hands and jeans all come
 * along. That is not a model bug — it is the wrong question. Reproduced on real photos, the old
 * pipeline produced a cut-out of the whole human.
 *
 * The refiner therefore post-processes the model output with explicit garment knowledge:
 *
 *  1. **Largest component only** — drops stray islands (background clutter, hanging straps).
 *  2. **Skin removal** — skin-coloured regions that touch the silhouette outline are arms, hands,
 *     neck or face; skin pixels *inside* the garment (a printed face, a logo) are kept. This is
 *     what removes the "deformed real arms" from the result.
 *  3. **Hip cut** — a worn tee ends where the body does not get *wider* again: the hem is the last
 *     row (from the bottom) whose width is at least 40 % of the widest row. Everything below (jeans,
 *     shorts, skirts) is cut away.
 *  4. **Collar protection** — the top of the garment is never eroded away: after the open/close
 *     clean-up the highest row of the original mask is restored, so the neckline survives.
 *
 * All of this is deterministic, runs in a few milliseconds with OpenCV and is unit-testable, because
 * it only depends on the mask + the photo.
 */
object GarmentRefiner {

    data class Result(
        /** Cleaned binary mask (0 / 255), same size as the photo. */
        val mask: Mat,
        /** Fraction of the photo covered by the garment. */
        val coverage: Double,
        /** True when a skin region was cut out (arms/hands/neck were part of the model output). */
        val skinRemoved: Boolean,
        /** True when the hip cut removed something (trousers were part of the model output). */
        val hipCut: Boolean,
        /** Rows removed from the bottom by the hip cut, in pixels (0 when nothing was cut). */
        val hipCutPixels: Int,
        /** Diagnostics for the UI / logs. */
        val notes: List<String> = emptyList(),
    ) {
        val plausible: Boolean get() = coverage in 0.01..0.75
    }

    fun refine(photo: org.opencv.core.Mat, binary: Mat): Result {
        val notes = ArrayList<String>()
        var mask = Mat()
        binary.convertTo(mask, CvType.CV_8UC1)
        Imgproc.threshold(mask, mask, 127.0, 255.0, Imgproc.THRESH_BINARY)

        val originalTop = topRow(mask)

        // 1) the garment is one object: keep the biggest component
        mask = largestComponent(mask)
        // close the small gaps a worn shirt has (folds, print edges) without growing the outline
        val k = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(5.0, 5.0))
        Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_CLOSE, k, Point(-1.0, -1.0), 2)
        Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_OPEN, k)
        k.release()

        // 2) skin that touches the silhouette = the person's limbs, not the garment
        val skin = skinMask(photo)
        val skinRemoved = removeOutlineSkin(mask, skin)
        skin.release()
        if (skinRemoved) notes += "Kol/el/ense derisi maskeden çıkarıldı"

        // 3) hip cut: trousers below the hem
        val (cut, removedPx) = hipCut(mask)
        mask = cut
        if (removedPx > 0) notes += "Pantolon/etek bölgesi kesildi (${removedPx}px)"

        // 4) restore the neckline if the morphology ate it
        restoreTop(mask, originalTop)

        // 5) final clean-up: single component, holes from prints filled, outline smoothed
        mask = largestComponent(mask)
        MaskProcessor.fillSmallHoles(mask, 0.02)
        smooth(mask)

        val coverage = Core.countNonZero(mask).toDouble() / (mask.cols() * mask.rows()).coerceAtLeast(1)
        val result = Result(
            mask = mask,
            coverage = coverage,
            skinRemoved = skinRemoved,
            hipCut = removedPx > 0,
            hipCutPixels = removedPx,
            notes = notes,
        )
        if (!result.plausible) {
            notes += "Maske güvenilir değil (kapsama %${(coverage * 100).toInt()})"
        }
        return result
    }

    // ------------------------------------------------------------------ skin

    /** YCrCb skin detector: robust to lighting, no model, ~2 ms at 1080p. */
    fun skinMask(photo: Mat): Mat {
        val ycrcb = Mat()
        Imgproc.cvtColor(photo, ycrcb, Imgproc.COLOR_BGR2YCrCb)
        val out = Mat(ycrcb.rows(), ycrcb.cols(), CvType.CV_8UC1, Scalar(0.0))
        // Cr in [133,180] and Cb in [77,130] is the classic, well-behaved skin range
        Core.inRange(
            ycrcb,
            Scalar(0.0, 133.0, 77.0),
            Scalar(255.0, 180.0, 130.0),
            out,
        )
        ycrcb.release()
        Imgproc.medianBlur(out, out, 5)
        val k = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(5.0, 5.0))
        Imgproc.morphologyEx(out, out, Imgproc.MORPH_OPEN, k)
        k.release()
        return out
    }

    /**
     * Deletes skin components that live on the garment's outline (arms, hands, neck).
     * A printed skin-coloured logo is interior, does not touch the outline band, and survives.
     */
    private fun removeOutlineSkin(mask: Mat, skin: Mat): Boolean {
        val er = Mat()
        val k = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(15.0, 15.0))
        Imgproc.erode(mask, er, k)
        k.release()
        val outline = Mat()
        Core.subtract(mask, er, outline) // the silhouette band itself
        er.release()

        val inside = Mat()
        Core.bitwise_and(skin, mask, inside)
        val touching = Mat()
        Core.bitwise_and(inside, outline, touching)
        inside.release()

        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(touching, contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
        @Suppress("UNUSED_VARIABLE") var removed = false
        if (contours.isNotEmpty()) {
            val area = Core.countNonZero(mask).coerceAtLeast(1)
            val keep = contours.filter { Imgproc.contourArea(it) > area * 0.0015 }
            if (keep.isNotEmpty()) {
                // paint those components once into a clone of `skin`, then mask them out
                val toRemove = Mat.zeros(mask.size(), CvType.CV_8UC1)
                Imgproc.drawContours(toRemove, keep, -1, Scalar(255.0), -1)
                // grow a little so the anti-aliased skin border disappears too
                val grow = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(7.0, 7.0))
                Imgproc.dilate(toRemove, toRemove, grow)
                grow.release()
                Core.subtract(mask, toRemove, mask)
                toRemove.release()
                removed = true
            }
            contours.forEach { it.release() }
        }
        hierarchy.release()
        touching.release()
        outline.release()
        return removed
    }

    // ------------------------------------------------------------------ hip cut

    /** @return the cut mask and how many rows were removed from the bottom. */
    private fun hipCut(mask: Mat): Pair<Mat, Int> {
        val h = mask.rows()
        val widths = IntArray(h)
        for (y in 0 until h) {
            val row = mask.row(y)
            widths[y] = Core.countNonZero(row)
            row.release()
        }
        val maxWidth = widths.maxOrNull() ?: 0
        if (maxWidth == 0) return mask to 0
        val threshold = max(2, (maxWidth * 0.40).toInt())
        var bottom = -1
        for (y in h - 1 downTo 0) if (widths[y] > 0) { bottom = y; break }
        if (bottom < 0) return mask to 0
        var hemRow = bottom
        for (y in bottom downTo 0) {
            if (widths[y] >= threshold) { hemRow = y; break }
        }
        val removed = bottom - hemRow
        if (removed <= 2) return mask to 0
        // only cut when the region below is a *significant* tail (otherwise it is just a fold)
        if (removed < (h * 0.01).toInt().coerceAtLeast(2)) return mask to 0
        val out = Mat.zeros(mask.size(), CvType.CV_8UC1)
        mask.rowRange(0, hemRow + 1).copyTo(out.rowRange(0, hemRow + 1))
        mask.release()
        return out to removed
    }

    // ------------------------------------------------------------------ helpers

    private fun largestComponent(mask: Mat): Mat {
        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(mask, contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
        hierarchy.release()
        if (contours.size <= 1) {
            contours.forEach { it.release() }
            return mask
        }
        val biggest = contours.maxByOrNull { Imgproc.contourArea(it) }
        val out = Mat.zeros(mask.size(), CvType.CV_8UC1)
        if (biggest != null) Imgproc.drawContours(out, listOf(biggest), -1, Scalar(255.0), -1)
        contours.forEach { it.release() }
        mask.release()
        return out
    }

    private fun topRow(mask: Mat): Int {
        for (y in 0 until mask.rows()) {
            val row = mask.row(y)
            val n = Core.countNonZero(row)
            row.release()
            if (n > 0) return y
        }
        return 0
    }

    /** Puts the original topmost row back, so a closed/open pass cannot erase the neckline. */
    private fun restoreTop(mask: Mat, originalTop: Int) {
        if (originalTop <= 0) return
        val row = mask.row(originalTop)
        if (Core.countNonZero(row) > 0) { row.release(); return }
        row.release()
        // take the widest span of the two rows just below and copy it upwards
        var y = originalTop + 1
        while (y < min(mask.rows(), originalTop + 4)) {
            val r = mask.row(y)
            val n = Core.countNonZero(r)
            r.release()
            if (n > 0) {
                val src = mask.row(y).clone()
                src.copyTo(mask.row(originalTop))
                src.release()
                return
            }
            y++
        }
    }

    /** One-pixel median + light closing keeps the outline smooth without fattening it. */
    private fun smooth(mask: Mat) {
        Imgproc.medianBlur(mask, mask, 5)
        val k = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(3.0, 3.0))
        Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_CLOSE, k)
        k.release()
    }
}
