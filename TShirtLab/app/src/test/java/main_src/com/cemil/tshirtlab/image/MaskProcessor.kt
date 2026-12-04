package com.cemil.tshirtlab.image

import com.cemil.tshirtlab.ai.MaskLogits
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max
import kotlin.math.min

/**
 * Stage 3 of the pipeline: turns the raw 1024x1024 SAM mask into a usable, soft, full-resolution
 * alpha channel with OpenCV.
 *
 * Order matters:
 *  1. map the 1024 frame onto the real photo (remove the letterbox padding, keep aspect ratio)
 *  2. morphological clean-up: close thin gaps, drop specks and stray islands
 *  3. optional brush edits (keep the AI mask intact while the user paints)
 *  4. graded edge: a narrow guided-filter matte band keeps fabric edges and print detail instead
 *     of blurring the whole silhouette.
 */
object MaskProcessor {

    data class CleanupParams(
        /** Morphological kernel for closing/opening, in pixels of the source image. */
        val kernelPx: Int = 3,
        /** Remove connected components smaller than this fraction of the mask area. */
        val minComponentRatio: Double = 0.02,
        /** Fill holes up to this fraction of the mask area (e.g. JS-print through a white tee). */
        val maxHoleRatio: Double = 0.004,
    )

    private const val TAG = "MaskProcessor"

    /**
     * Converts a [com.cemil.tshirtlab.ai.SegmentationResult.mask] (SAM frame) into a 0..255 alpha
     * Mat at [outWidth] x [outHeight].
     */
    fun toAlpha(
        samMask: ByteArray,
        samWidth: Int,
        samHeight: Int,
        sourceWidth: Int,
        sourceHeight: Int,
        outWidth: Int,
        outHeight: Int,
    ): Mat {
        // 1. crop away the zero padding: like SamPredictor the engine puts the resized photo in
        //    the top-left corner and pads right/bottom (see MobileSamEngine.letterbox)
        val scale = min(samWidth.toFloat() / sourceWidth, samHeight.toFloat() / sourceHeight)
        val contentW = (sourceWidth * scale).toInt().coerceIn(1, samWidth)
        val contentH = (sourceHeight * scale).toInt().coerceIn(1, samHeight)
        val offsetX = 0
        val offsetY = 0

        val full = Mat(samHeight, samWidth, CvType.CV_8UC1)
        full.put(0, 0, samMask)
        val crop = Mat(full, Rect(offsetX, offsetY, contentW, contentH)).clone()
        full.release()

        val resized = Mat()
        Imgproc.resize(crop, resized, Size(outWidth.toDouble(), outHeight.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
        crop.release()
        return resized
    }

    /** Idempotent clean-up of a binary mask. Returns a new Mat. */
    fun clean(binary: Mat, params: CleanupParams = CleanupParams()): Mat {
        val result = Mat()
        val kernelSize = max(3, params.kernelPx or 1)
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(kernelSize.toDouble(), kernelSize.toDouble()))

        // close: reconnect thin gaps between sleeve and body without growing the silhouette much
        Imgproc.morphologyEx(binary, result, Imgproc.MORPH_CLOSE, kernel, Point(-1.0, -1.0), 2)
        // open: remove single-pixel noise
        Imgproc.morphologyEx(result, result, Imgproc.MORPH_OPEN, kernel)

        removeSmallComponents(result, params.minComponentRatio)
        fillSmallHoles(result, params.maxHoleRatio)
        kernel.release()
        return result
    }

    /** Keeps only the connected components that matter (the tee + its sleeves). */
    fun removeSmallComponents(mask: Mat, minRatio: Double) {
        if (mask.empty()) return
        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(mask, contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
        if (contours.isEmpty()) return
        val total = contours.sumOf { Imgproc.contourArea(it) }
        val keep = contours.filter { Imgproc.contourArea(it) >= total * minRatio }
        if (keep.isEmpty() || keep.size == contours.size) {
            contours.forEach { it.release() }
            hierarchy.release()
            return
        }
        mask.setTo(Scalar(0.0))
        keep.forEach { Imgproc.drawContours(mask, listOf(it), -1, Scalar(255.0), -1) }
        contours.forEach { it.release() }
        hierarchy.release()
    }

    /** Fills small enclosed background holes (button plackets, printed logos cut out by the model). */
    fun fillSmallHoles(mask: Mat, maxHoleRatio: Double) {
        if (mask.empty()) return
        val inverse = Mat()
        Core.bitwise_not(mask, inverse)
        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(inverse, contours, hierarchy, Imgproc.RETR_CCOMP, Imgproc.CHAIN_APPROX_SIMPLE)
        val maskArea = Imgproc.countNonZero(mask).toDouble().coerceAtLeast(1.0)
        val toFill = contours.filter { Imgproc.contourArea(it) <= maskArea * maxHoleRatio }
        if (toFill.isNotEmpty()) Imgproc.drawContours(mask, toFill, -1, Scalar(255.0), -1)
        contours.forEach { it.release() }
        hierarchy.release()
        inverse.release()
    }

    /**
     * Produces the final 0..255 alpha:
     *  - the binary mask is used as a hard core,
     *  - a 1-2 px band around the silhouette gets a soft ramp (smooth edges, no halo),
     *  - brush strokes are painted on top with a feathered brush so corrections look natural.
     */
    fun featherEdges(binary: Mat, blurPx: Int = 1): Mat {
        val alpha = Mat()
        if (blurPx <= 0) {
            binary.copyTo(alpha)
            return alpha
        }
        val k = blurPx * 2 + 1
        Imgproc.GaussianBlur(binary, alpha, Size(k.toDouble(), k.toDouble()), 0.0)
        // keep the inside fully opaque: only the outline is allowed to be soft
        val eroded = Mat()
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(3.0, 3.0))
        Imgproc.erode(binary, eroded, kernel)
        alpha.setTo(Scalar(255.0), eroded)
        eroded.release()
        kernel.release()
        return alpha
    }

    /** Applies one brush stroke to the binary mask. */
    fun stampBrush(
        mask: Mat,
        x: Float,
        y: Float,
        radiusPx: Float,
        erase: Boolean,
    ) {
        val color = if (erase) Scalar(0.0) else Scalar(255.0)
        Imgproc.circle(
            mask,
            Point(x.toDouble(), y.toDouble()),
            radiusPx.toDouble().coerceAtLeast(1.0),
            color,
            -1,
            Imgproc.LINE_AA,
            0,
        )
    }

    /** Convenience: binary Mat -> android Bitmap for display. */
    fun toBitmap(mask: Mat): android.graphics.Bitmap {
        val bitmap = android.graphics.Bitmap.createBitmap(mask.cols(), mask.rows(), android.graphics.Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(mask, bitmap)
        return bitmap
    }

    /**
     * Low-res logits (256x256) from the decoder, used by the brush mode to refine interactively:
     * feeding the previous mask back improves "sleeve is cut off" corrections a lot.
     */
    fun toMemory(mat: Mat): MaskLogits? {
        if (mat.empty()) return null
        val resized = Mat()
        Imgproc.resize(mat, resized, Size(256.0, 256.0), 0.0, 0.0, Imgproc.INTER_LINEAR)
        val values = FloatArray(256 * 256)
        for (y in 0 until 256) for (x in 0 until 256) {
            values[y * 256 + x] = (resized.get(y, x)[0] / 255.0 * 32.0 - 16.0).toFloat()
        }
        resized.release()
        return MaskLogits(256, values)
    }

    /** IoU helper used by the unit tests and by the benchmark screen. */
    fun iou(a: ByteArray, b: ByteArray): Float {
        var inter = 0L
        var union = 0L
        for (i in a.indices) {
            val pa = a[i].toInt() != 0
            val pb = b[i].toInt() != 0
            if (pa && pb) inter++
            if (pa || pb) union++
        }
        return if (union == 0L) 1f else inter.toFloat() / union
    }
}
