package com.cemil.tshirtlab.engine

import android.graphics.Bitmap
import com.cemil.tshirtlab.ai.HumanParsingEngine
import com.cemil.tshirtlab.image.CutoutComposer
import com.cemil.tshirtlab.image.MaskProcessor
import com.cemil.tshirtlab.mannequin.LandmarkEstimator
import com.cemil.tshirtlab.mannequin.GarmentShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.Mat

/**
 * **Garment Extraction Engine** — the public face of stage 1.
 *
 * Contract (deliberately small, UI-free, and expressible in Swift/Kotlin/JS later):
 *
 * ```
 * extract(photo) -> Cutout(
 *     bitmap      RGBA at the photo's original resolution, alpha = garment only
 *     mask        ByteArray 0/255, same size as the photo
 *     bounds      x, y, w, h of the garment in photo pixels
 *     shape       13-point garment shape for the fitting engine
 *     garmentType "tshirt" | "not-tshirt"
 *     quality     warnings + honest measurements
 * )
 * ```
 *
 * Two strategies behind one interface:
 *  - [Strategy.WORN] → [HumanParsingEngine] (semantic human parsing). No prompt, no tap.
 *  - [Strategy.STANDALONE] → promptable segmentation (MobileSAM) for a flat/hanger product photo.
 *
 * Nothing in this class knows about Compose, ViewModels or the mannequin; the fitting engine only
 * ever receives the [Cutout], never the original photo.
 */
class GarmentExtractionEngine(
    private val parser: HumanParsingEngine? = null,
    private val promptable: com.cemil.tshirtlab.ai.SegmentationEngine? = null,
) : AutoCloseable {

    enum class Strategy { WORN, STANDALONE }

    data class Quality(
        val warnings: List<String>,
        val areaFraction: Float,
        val confidence: Float,
        val garmentType: String,
        val passes: Int,
        val classesPresent: List<String>,
    ) {
        /** A cutout may only reach the fitting engine when this is true. */
        val acceptable: Boolean
            get() = warnings.isEmpty() && garmentType == "tshirt" && areaFraction in 0.015..0.60
    }

    data class Bounds(val x: Int, val y: Int, val width: Int, val height: Int)

    data class FlatDiagnostics(val encoderMillis: Long, val decoderMillis: Long, val candidate: Int, val scores: List<Float>)

    data class Cutout(
        val bitmap: Bitmap,
        val mask: ByteArray,
        val width: Int,
        val height: Int,
        val bounds: Bounds,
        val shape: GarmentShape,
        val quality: Quality,
        val strategy: Strategy,
        val millis: Long,
        val flatDiagnostics: FlatDiagnostics? = null,
    ) {
        val garmentType: String get() = quality.garmentType
    }

    suspend fun load(onProgress: (com.cemil.tshirtlab.core.WorkProgress) -> Unit = {}) {
        val engine = requireNotNull(parser) { "Worn parser unavailable" }
        if (engine.isLoaded()) return
        engine.load(onProgress)
    }

    /** Worn-garment extraction; the only path a photo of a person should take. */
    suspend fun extractWorn(photo: Bitmap): Cutout = withContext(Dispatchers.Default) {
        val started = System.currentTimeMillis()
        val engine = requireNotNull(parser) { "Worn parser unavailable" }
        engine.load()
        val result = engine.extract(photo)
        finish(photo, result.mask, result.width, result.height, Strategy.WORN,
            Quality(
                warnings = result.quality.warnings,
                areaFraction = result.quality.areaFraction,
                confidence = result.quality.meanConfidence,
                garmentType = result.quality.garmentType,
                passes = result.quality.passCount,
                classesPresent = result.quality.classesPresent,
            ),
            System.currentTimeMillis() - started,
        )
    }

    /**
     * Standalone garment. A prompt is still useful here (it is a real, distinct object on a plain
     * background), but the *result* goes through the same mask → bounds → landmarks → cutout path so
     * both strategies hand the fitting engine identical data.
     */
    suspend fun extractStandalone(photo: Bitmap, promptX: Float, promptY: Float): Cutout =
        extractStandalone(photo, listOf(com.cemil.tshirtlab.ai.PromptPoint(promptX,promptY,true)))

    /** Prompts are in decoded, upright bitmap pixel coordinates. */
    suspend fun extractStandalone(photo: Bitmap, points: List<com.cemil.tshirtlab.ai.PromptPoint>): Cutout =
        withContext(Dispatchers.Default) {
            require(points.isNotEmpty() && points.size<=32 && points.any { it.positive })
            require(points.all { it.x.isFinite() && it.y.isFinite() && it.x>=0f && it.y>=0f && it.x<photo.width && it.y<photo.height })
            val engine = promptable
                ?: throw IllegalStateException("Tek başına giysi için promptable motor yüklenmedi")
            val started = System.currentTimeMillis()
            engine.load()
            val encoderMillis=engine.prepare(photo)
            val seg = engine.segment(
                points,
                null,
                true,
            )
            val refined = com.cemil.tshirtlab.image.FlatGarmentMask.fromCandidate(seg,seg.selected,photo.width,photo.height)
            val bytes = ByteArray(photo.width * photo.height)
            try { refined.mask.get(0,0,bytes) } finally { refined.mask.release() }
            var on = 0
            for (b in bytes) if (b.toInt() != 0) on++
            finish(photo, bytes, photo.width, photo.height, Strategy.STANDALONE,
                Quality(
                    warnings = if (on == 0) listOf("maske boş — giysi bulunamadı") else emptyList(),
                    areaFraction = on.toFloat() / bytes.size,
                    confidence = seg.scores.getOrElse(seg.selected) { 0f },
                    garmentType = "tshirt",
                    passes = 1,
                    classesPresent = emptyList(),
                ),
                System.currentTimeMillis() - started,
            ).copy(flatDiagnostics=FlatDiagnostics(encoderMillis,seg.decoderMillis,seg.selected,seg.scores.toList()))
        }

    private fun finish(
        photo: Bitmap,
        mask: ByteArray,
        width: Int,
        height: Int,
        strategy: Strategy,
        quality: Quality,
        millis: Long,
    ): Cutout {
        val mat = Mat(height, width, org.opencv.core.CvType.CV_8UC1)
        mat.put(0, 0, mask)
        val feathered = MaskProcessor.featherEdges(mat, blurPx = 2)
        mat.release()
        val cutoutBitmap = CutoutComposer.applyAlpha(photo, feathered)
        feathered.release()

        val maskMat = Mat(height, width, org.opencv.core.CvType.CV_8UC1)
        maskMat.put(0, 0, mask)
        val maskBitmap = MaskProcessor.toBitmap(maskMat)
        maskMat.release()
        val shape = LandmarkEstimator.estimate(maskBitmap)
        maskBitmap.recycle()

        return Cutout(cutoutBitmap, mask, width, height, boundsOf(mask, width, height), shape, quality, strategy, millis)
    }

    private fun boundsOf(mask: ByteArray, width: Int, height: Int): Bounds {
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if (mask[row + x].toInt() != 0) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < 0) return Bounds(0, 0, 0, 0)
        return Bounds(minX, minY, maxX - minX + 1, maxY - minY + 1)
    }

    override fun close() {
        parser?.close()
        promptable?.close()
    }
}
