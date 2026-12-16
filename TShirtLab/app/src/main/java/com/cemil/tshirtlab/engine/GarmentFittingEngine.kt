package com.cemil.tshirtlab.engine

import android.graphics.Bitmap
import com.cemil.tshirtlab.image.ImageComposer
import com.cemil.tshirtlab.image.GarmentWarper
import com.cemil.tshirtlab.mannequin.GarmentPlacer
import com.cemil.tshirtlab.mannequin.GarmentShape
import com.cemil.tshirtlab.mannequin.Mannequin
import com.cemil.tshirtlab.mannequin.MannequinRenderer
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * **Garment Fitting Engine** — stage 2, completely independent of the extraction stage.
 *
 * Its input type is [GarmentExtractionEngine.Cutout], i.e. an approved cut-out plus its mask and
 * landmarks. It is *impossible* to hand it the original human photo through this API, which is the
 * part of the architecture the brief insisted on: no "cut the person out and paste them on a chest".
 *
 * Steps:
 *  1. [GarmentPlacer] computes a similarity placement (uniform scale + translation, a capped width
 *     correction) from the cut-out's own landmarks onto the mannequin's anchors, so prints do not
 *     stretch and the mesh cannot fold.
 *  2. [GarmentWarper] warps the RGBA cut-out with that placement (mask-bounds driven, so no
 *     fabric can fall outside the landmark mesh — the v0.5.0 device bug).
 *  3. [ImageComposer] composites body → warped garment → foreground (the mannequin's arm, so the
 *     sleeve reads as being *behind* the forearm).
 *
 * No Compose, no ViewModel: the same object can drive a React Native bridge later.
 */
class GarmentFittingEngine {

    data class Fit(
        val composed: Bitmap,
        val warped: Bitmap,
        val placement: GarmentPlacer.Placement,
        val warpMillis: Long,
        /** Fraction of source opaque centres supported by the raster, not texture accuracy. */
        val fabricRetention: Float,
        @Deprecated("v0.6.0 no longer rasterises triangles; always 0")
        val foldedTriangles: Int,
        val warnings: List<String>,
        val raster: GarmentWarper.Result,
    )

    /**
     * @param cutout an *approved* extraction result; the original photo is never accepted here.
     * @param overrideShape optional user-dragged landmarks on the source cut-out.
     */
    suspend fun fit(
        cutout: GarmentExtractionEngine.Cutout,
        mannequin: Mannequin,
        overrideShape: GarmentShape? = null,
        shadow: Boolean = true,
        showForeground: Boolean = true,
        bodyOnlyCorrection: Boolean = true,
    ): Fit = withContext(Dispatchers.Default) {
        val source = overrideShape ?: cutout.shape
        val placement = GarmentPlacer.place(source, mannequin)
        val body = MannequinRenderer.renderBody(mannequin)
        val foreground = if (showForeground) MannequinRenderer.renderForeground(mannequin) else null
        val warp = try {
            GarmentWarper.warp(
                source = cutout.bitmap,
                sourceBox = GarmentWarper.sourceBoxOf(cutout.bitmap,source),
                targetBox = GarmentWarper.targetBoxOf(GarmentShape.derive(placement.target)),
                destWidth = mannequin.canvasWidth,
                destHeight = mannequin.canvasHeight,
                bodyOnlyCorrection = bodyOnlyCorrection,
            )
        } catch(t:Throwable) {
            body.recycle(); foreground?.recycle(); throw t
        }
        val composed = try { ImageComposer.compose(
            width = mannequin.canvasWidth,
            height = mannequin.canvasHeight,
            body = body,
            tee = warp.bitmap,
            foreground = foreground,
            shadow = shadow,
        ) } catch(t:Throwable) {
            warp.bitmap.recycle(); throw t
        } finally { body.recycle(); foreground?.recycle() }

        val warnings = ArrayList<String>()
        if (!cutout.quality.acceptable) {
            // The fitting engine refuses to pretend a bad cut-out is a good fit.
            warnings += "Cutout kalitesi onaylanmadı: ${cutout.quality.warnings.firstOrNull() ?: "bilinmeyen"}"
        }
        // v0.6.0: a garment that loses fabric is a hard warning, not a cosmetic note.
        if (warp.fabricRetention < 0.97f) {
            warnings += "Giysinin %d%%'i benzetime taşınamadı".format((100 * (1 - warp.fabricRetention)).roundToInt())
        }
        if (!placement.acceptable) {
            warnings += "Yerleşim deformasyonu yüksek (%${(placement.distortion * 100).toInt()})"
        }
        if (cutout.garmentType != "tshirt") {
            warnings += "Giysi tişört olarak sınıflandırılmadı (${cutout.garmentType})"
        }

        Fit(
            composed = composed,
            warped = warp.bitmap,
            placement = placement,
            warpMillis = warp.millis,
            fabricRetention = warp.fabricRetention,
            foldedTriangles = 0,
            warnings = warnings,
            raster = warp,
        )
    }
}
