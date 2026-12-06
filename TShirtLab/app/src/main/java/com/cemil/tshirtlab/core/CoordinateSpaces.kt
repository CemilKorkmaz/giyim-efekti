package com.cemil.tshirtlab.core

/**
 * The seven coordinate systems of the pipeline, named so they can never be confused again.
 *
 * v0.3.0 mixed them in three places, which is why handles ended up somewhere else than the pixels
 * they belonged to:
 *  - the SAM frame (1024² with right/bottom padding) was treated like the photo,
 *  - the *cut-out* bitmap handed to the fit screen still had the photo's size, but the editor draws
 *    it scaled to fit the canvas,
 *  - the mannequin canvas and the export bitmap have their own sizes again.
 *
 * Every conversion is expressed here as pure, JVM-testable arithmetic (plain floats, no Android
 * types), and the UI/VM code goes through these helpers instead of doing maths inline.
 */
object CoordinateSpaces {

    /**
     * Where a [sourceWidth]×[sourceHeight] image lands inside a square [frame]×[frame] model input:
     * scaled to fit the longest side, top-left aligned, zero padded right/bottom — exactly the
     * `SamPredictor` convention.
     */
    data class Letterbox(
        val sourceWidth: Int,
        val sourceHeight: Int,
        val frame: Int,
        val contentWidth: Int,
        val contentHeight: Int,
    ) {
        val scaleX: Float get() = contentWidth.toFloat() / sourceWidth.coerceAtLeast(1)
        val scaleY: Float get() = contentHeight.toFloat() / sourceHeight.coerceAtLeast(1)
        val padded: Boolean get() = contentWidth != frame || contentHeight != frame

        /** image pixel → model-input pixel (the coordinates the decoder expects). */
        fun imageToModel(x: Float, y: Float): Pair<Float, Float> =
            (x * scaleX).coerceIn(0f, frame - 1f) to (y * scaleY).coerceIn(0f, frame - 1f)

        /** model-input pixel → image pixel (drop the padding first, then undo the scale). */
        fun modelToImage(x: Float, y: Float): Pair<Float, Float> =
            (x / scaleX).coerceIn(0f, sourceWidth.toFloat()) to (y / scaleY).coerceIn(0f, sourceHeight.toFloat())

        companion object {
            fun of(sourceWidth: Int, sourceHeight: Int, frame: Int): Letterbox {
                val longest = maxOf(sourceWidth, sourceHeight).coerceAtLeast(1)
                val scale = frame.toFloat() / longest
                val w = (sourceWidth * scale).toInt().coerceIn(1, frame)
                val h = (sourceHeight * scale).toInt().coerceIn(1, frame)
                return Letterbox(sourceWidth, sourceHeight, frame, w, h)
            }
        }
    }

    /**
     * A uniform (aspect-preserving, centred) placement of a [sourceWidth]×[sourceHeight] bitmap
     * inside a [canvasWidth]×[canvasHeight] view — what `ContentScale.Fit` does.
     */
    data class FitPlacement(
        val sourceWidth: Float,
        val sourceHeight: Float,
        val canvasWidth: Float,
        val canvasHeight: Float,
    ) {
        val scale: Float
            get() = if (sourceWidth <= 0f || sourceHeight <= 0f || canvasWidth <= 0f || canvasHeight <= 0f) 0f
            else minOf(canvasWidth / sourceWidth, canvasHeight / sourceHeight)

        val offsetX: Float get() = (canvasWidth - sourceWidth * scale) / 2f
        val offsetY: Float get() = (canvasHeight - sourceHeight * scale) / 2f

        fun canvasToSource(x: Float, y: Float): Pair<Float, Float>? {
            if (scale <= 0f) return null
            val sx = (x - offsetX) / scale
            val sy = (y - offsetY) / scale
            if (sx < 0f || sy < 0f || sx > sourceWidth || sy > sourceHeight) return null
            return sx to sy
        }

        fun sourceToCanvas(x: Float, y: Float): Pair<Float, Float>? {
            if (scale <= 0f) return null
            return x * scale + offsetX to y * scale + offsetY
        }
    }

    /**
     * A fit-placement plus **zoom and pan**, i.e. what the two landmark editors actually show.
     *
     * v0.6.0 split the fit screen into two modes (source garment / target mannequin). Both need a
     * pinch-zoomable view, and both must convert a touch back to *their own* bitmap space exactly —
     * a 2 % error here moves a handle several pixels and is indistinguishable from a bad estimator.
     * The maths is expressed once, on plain floats, so it can be unit-tested without Compose:
     *
     * ```
     * canvas = (source - centreOfView) * scale * zoom + centreOfCanvas + pan
     * source = (canvas - centreOfCanvas - pan) / (scale * zoom) + centreOfView
     * ```
     *
     * `zoom == 1 && pan == zero` reproduces [FitPlacement] exactly (verified by a test), so the
     * un-zoomed case cannot drift away from the plain fit maths.
     */
    data class ZoomedPlacement(
        val fit: FitPlacement,
        val zoom: Float = 1f,
        val panX: Float = 0f,
        val panY: Float = 0f,
    ) {
        val effectiveScale: Float get() = fit.scale * zoom

        /** The source point that stays under the finger when zooming around the canvas centre. */
        private val viewCentreX: Float get() = fit.sourceWidth / 2f
        private val viewCentreY: Float get() = fit.sourceHeight / 2f

        fun sourceToCanvas(x: Float, y: Float): Pair<Float, Float>? {
            if (effectiveScale <= 0f) return null
            val cx = fit.canvasWidth / 2f
            val cy = fit.canvasHeight / 2f
            return (x - viewCentreX) * effectiveScale + cx + panX to
                (y - viewCentreY) * effectiveScale + cy + panY
        }

        fun canvasToSource(x: Float, y: Float): Pair<Float, Float>? {
            if (effectiveScale <= 0f) return null
            val cx = fit.canvasWidth / 2f
            val cy = fit.canvasHeight / 2f
            return (x - cx - panX) / effectiveScale + viewCentreX to
                (y - cy - panY) / effectiveScale + viewCentreY
        }

        /**
         * Keeps the content from being panned off screen: the visible window may not leave the
         * source rectangle. Returns the clamped pan so the caller can store it.
         */
        fun clampPan(panX: Float, panY: Float): Pair<Float, Float> {
            if (effectiveScale <= 0f) return 0f to 0f
            val halfVisibleX = (fit.canvasWidth / 2f) / effectiveScale
            val halfVisibleY = (fit.canvasHeight / 2f) / effectiveScale
            val maxPanX = maxOf(0f, (fit.sourceWidth / 2f - halfVisibleX) * effectiveScale)
            val maxPanY = maxOf(0f, (fit.sourceHeight / 2f - halfVisibleY) * effectiveScale)
            return panX.coerceIn(-maxPanX, maxPanX) to panY.coerceIn(-maxPanY, maxPanY)
        }
    }

    /**
     * The editor shows the cut-out **trimmed to its alpha bounding box** to save screen space, so
     * landmark coordinates must say which of the two they are. This pair does exactly that.
     */
    data class AlphaCrop(
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int,
    ) {
        fun photoToCrop(x: Float, y: Float): Pair<Float, Float> = x - left to y - top
        fun cropToPhoto(x: Float, y: Float): Pair<Float, Float> = x + left to y + top
    }

    /**
     * Landmarks are stored in cut-out pixels; the warp expects the *same* space it samples from, so
     * this is the only conversion the fit screen needs on top of [FitPlacement].
     */
    fun cutoutToMannequin(
        x: Float,
        y: Float,
        cutoutWidth: Int,
        cutoutHeight: Int,
        mannequinWidth: Int,
        mannequinHeight: Int,
    ): Pair<Float, Float> = x / cutoutWidth * mannequinWidth to y / cutoutHeight * mannequinHeight

    fun mannequinToCutout(
        x: Float,
        y: Float,
        cutoutWidth: Int,
        cutoutHeight: Int,
        mannequinWidth: Int,
        mannequinHeight: Int,
    ): Pair<Float, Float> = x / mannequinWidth * cutoutWidth to y / mannequinHeight * cutoutHeight
}
