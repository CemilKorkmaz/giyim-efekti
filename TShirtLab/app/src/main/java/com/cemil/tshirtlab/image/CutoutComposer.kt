package com.cemil.tshirtlab.image

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar

/**
 * Applies the alpha channel produced by [MaskProcessor] to the photo and returns a real
 * transparent bitmap (ARGB_8888). Nothing is uploaded, nothing is re-encoded lossily.
 */
object CutoutComposer {

    fun applyAlpha(source: Bitmap, alpha: Mat): Bitmap {
        require(alpha.cols() == source.width && alpha.rows() == source.height) {
            "alpha ${alpha.cols()}x${alpha.rows()} != bitmap ${source.width}x${source.height}"
        }
        val rgba = Mat(source.height, source.width, CvType.CV_8UC4)
        Utils.bitmapToMat(source, rgba)
        // Utils.bitmapToMat gives RGBA; write the alpha plane and keep colour untouched.
        val planes = ArrayList<Mat>(4)
        Core.split(rgba, planes)
        alpha.copyTo(planes[3])
        Core.merge(planes, rgba)
        planes.forEach { it.release() }

        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(rgba, out)
        rgba.release()
        return out
    }

    /** Alpha channel of a cut-out as an 8-bit mask Mat (for landmark detection). */
    fun alphaOf(source: Bitmap): Mat {
        val rgba = Mat(source.height, source.width, CvType.CV_8UC4)
        Utils.bitmapToMat(source, rgba)
        val planes = ArrayList<Mat>(4)
        Core.split(rgba, planes)
        val alpha = planes[3].clone()
        planes.forEach { it.release() }
        rgba.release()
        return alpha
    }

    /** Black silhouette of the cut-out on a transparent background (handles/landmark previews). */
    fun silhouetteMask(source: Bitmap): Bitmap {
        val alpha = alphaOf(source)
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(alpha, out)
        alpha.release()
        return out
    }

    /** Multiplies an existing alpha with the mask (used after erasing). */
    fun multiplyAlpha(source: Bitmap, alpha: Mat): Bitmap {
        val rgba = Mat(source.height, source.width, CvType.CV_8UC4)
        Utils.bitmapToMat(source, rgba)
        val planes = ArrayList<Mat>(4)
        Core.split(rgba, planes)
        Core.multiply(planes[3], alpha, planes[3], 1.0 / 255.0)
        Core.merge(planes, rgba)
        planes.forEach { it.release() }
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(rgba, out)
        rgba.release()
        return out
    }

    /** Black silhouette preview (useful while debugging a mask on device). */
    fun silhouette(alpha: Mat): Bitmap {
        val colored = Mat(alpha.rows(), alpha.cols(), CvType.CV_8UC4, Scalar(0.0, 0.0, 0.0, 0.0))
        val channels = ArrayList<Mat>(4)
        Core.split(colored, channels)
        channels[0].setTo(Scalar(124.0))
        channels[1].setTo(Scalar(92.0))
        channels[2].setTo(Scalar(255.0))
        alpha.copyTo(channels[3])
        Core.merge(channels, colored)
        channels.forEach { it.release() }
        val bitmap = Bitmap.createBitmap(alpha.cols(), alpha.rows(), Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(colored, bitmap)
        colored.release()
        return bitmap
    }
}
