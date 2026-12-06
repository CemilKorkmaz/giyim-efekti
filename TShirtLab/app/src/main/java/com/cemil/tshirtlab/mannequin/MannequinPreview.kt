package com.cemil.tshirtlab.mannequin

import android.graphics.Bitmap
import com.cemil.tshirtlab.ai.MobileSamEngine
import com.cemil.tshirtlab.image.GarmentWarper
import com.cemil.tshirtlab.image.MaskProcessor

/**
 * Renders a *demonstration* composition for the mannequin catalogue: the bundled sample
 * photograph is segmented once with MobileSAM (single centre tap) and warped onto the mannequin
 * with the same code the editor uses.
 *
 * Used for (a) the in-app "manken örnekleri" strip and (b) the desktop screenshot tool, so the
 * README can show the real output of the warp instead of a mock-up. Runs off the main thread.
 */
object MannequinPreview {

    data class Rendered(val mannequin: Mannequin, val bitmap: Bitmap, val warpMillis: Long)

    /**
     * @param cutout transparent t-shirt already produced by the editor (source of truth for the
     *               garment).
     * @param sourceShape landmarks **in cut-out pixels**. Optional: estimated when null.
     * @param targetShape landmarks **in mannequin canvas pixels**. Optional: the automatic
     *               non-distorting placement ([GarmentPlacer]) is used when null, which is what the
     *               editor itself does.
     *
     * The two shape parameters live in two different coordinate systems — confusing them is what
     * produced a collapsed, half-invisible garment in an earlier v0.4.0 build, so both are now
     * explicit and named.
     */
    fun compose(
        mannequin: Mannequin,
        cutout: Bitmap,
        sourceShape: GarmentShape? = null,
        targetShape: GarmentShape? = null,
    ): Rendered {
        val shape = sourceShape ?: LandmarkEstimator.estimate(cutout)
        val target = targetShape ?: GarmentShape.derive(GarmentPlacer.place(shape, mannequin).target)
        val warp = GarmentWarper.warp(
            cutout, shape, target, mannequin.canvasWidth, mannequin.canvasHeight,
        )
        val body = MannequinRenderer.renderBody(mannequin)
        val fg = MannequinRenderer.renderForeground(mannequin)
        val teeScaled = Bitmap.createScaledBitmap(warp.bitmap, mannequin.canvasWidth, mannequin.canvasHeight, true)
        warp.bitmap.recycle()
        val out = com.cemil.tshirtlab.image.ImageComposer.compose(
            width = mannequin.canvasWidth,
            height = mannequin.canvasHeight,
            body = body,
            tee = teeScaled,
            foreground = fg,
        )
        body.recycle()
        fg.recycle()
        teeScaled.recycle()
        return Rendered(mannequin, out, warp.millis)
    }

    /**
     * Segments a photo into a transparent cut-out with the same preprocessing the app uses.
     * Blocking: call from a background dispatcher.
     */
    fun cutout(
        encoder: java.io.File,
        decoder: java.io.File,
        photo: Bitmap,
        tapX: Float,
        tapY: Float,
    ): Bitmap {
        val engine = MobileSamEngine(encoder, decoder)
        val result = kotlinx.coroutines.runBlocking {
            engine.load()
            engine.prepare(photo)
            engine.segment(
                listOf(com.cemil.tshirtlab.ai.PromptPoint(tapX, tapY, true)),
                previousMask = null,
                multimask = true,
            )
        }
        val mask = result.renderCandidate(result.selected)
        val alpha = MaskProcessor.toAlpha(
            mask, MobileSamEngine.SAM_SIZE, MobileSamEngine.SAM_SIZE,
            photo.width, photo.height, photo.width, photo.height,
        )
        val binary = org.opencv.core.Mat()
        org.opencv.imgproc.Imgproc.threshold(alpha, binary, 127.0, 255.0, org.opencv.imgproc.Imgproc.THRESH_BINARY)
        alpha.release()
        val cleaned = MaskProcessor.clean(binary)
        binary.release()
        val feathered = MaskProcessor.featherEdges(cleaned, 2)
        val composed = com.cemil.tshirtlab.image.CutoutComposer.applyAlpha(photo, feathered)
        feathered.release(); cleaned.release()
        engine.close()
        return composed
    }

    /** Template landmark positions for the debug screenshot tool. */
    fun templateShape(mannequin: Mannequin) = mannequin.anchors
}
