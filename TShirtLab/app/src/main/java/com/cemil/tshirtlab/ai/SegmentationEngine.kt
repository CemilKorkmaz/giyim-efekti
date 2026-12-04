package com.cemil.tshirtlab.ai

import android.graphics.Bitmap
import com.cemil.tshirtlab.core.WorkProgress
import kotlin.math.max
import kotlin.math.min

/** A prompt point in image pixel coordinates of the image handed to [SegmentationEngine.prepare]. */
data class PromptPoint(val x: Float, val y: Float, val positive: Boolean)

/**
 * Size of the engine's input canvas. If the source aspect ratio differs, the image is scaled to
 * fit and padded with zeros at the right/bottom (SAM `SamPredictor` convention).
 */
data class InputFrame(val size: Int)

/** Low resolution mask logits (256x256) — can be fed back as an iterative refinement prompt. */
class MaskLogits(val size: Int, val values: FloatArray) {
    fun copy(): MaskLogits = MaskLogits(size, values.copyOf())
}

data class SegmentationResult(
    /** The chosen candidate rendered as a binary mask (0 / 255) in the input frame. */
    val mask: ByteArray,
    val frame: InputFrame,
    /** IoU estimate for every candidate, index aligned with [candidates]. */
    val scores: FloatArray,
    val selected: Int,
    /** All candidates' low-res logits so the UI can switch between them without re-running. */
    val candidates: List<MaskLogits>,
    val encoderMillis: Long,
    val decoderMillis: Long,
) {
    /** Renders candidate [index] at the full input-frame resolution as 0/255 bytes. */
    fun renderCandidate(index: Int, threshold: Float = 0f): ByteArray =
        render(candidates[index.coerceIn(candidates.indices)], frame.size, threshold)

    companion object {
        fun render(logits: MaskLogits, size: Int, threshold: Float = 0f): ByteArray {
            val up = bilinear(logits.values, logits.size, logits.size, size, size)
            return ByteArray(up.size) { i -> if (up[i] > threshold) 255.toByte() else 0.toByte() }
        }

        /** Bilinear resize for a single-channel float plane (torch's align_corners=false). */
        fun bilinear(src: FloatArray, srcW: Int, srcH: Int, dstW: Int, dstH: Int): FloatArray {
            if (srcW == dstW && srcH == dstH) return src.copyOf()
            val out = FloatArray(dstW * dstH)
            val scaleX = srcW.toFloat() / dstW
            val scaleY = srcH.toFloat() / dstH
            for (y in 0 until dstH) {
                val fy = ((y + 0.5f) * scaleY - 0.5f).coerceIn(0f, (srcH - 1).toFloat())
                val y0 = fy.toInt()
                val y1 = min(y0 + 1, srcH - 1)
                val wy = fy - y0
                val r0 = y0 * srcW
                val r1 = y1 * srcW
                val dstRow = y * dstW
                for (x in 0 until dstW) {
                    val fx = ((x + 0.5f) * scaleX - 0.5f).coerceIn(0f, (srcW - 1).toFloat())
                    val x0 = fx.toInt()
                    val x1 = min(x0 + 1, srcW - 1)
                    val wx = fx - x0
                    val top = src[r0 + x0] * (1 - wx) + src[r0 + x1] * wx
                    val bottom = src[r1 + x0] * (1 - wx) + src[r1 + x1] * wx
                    out[dstRow + x] = top * (1 - wy) + bottom * wy
                }
            }
            return out
        }

        /** Aspect-preserving "fit inside the square frame" geometry, shared by all engines. */
        fun fit(sourceWidth: Int, sourceHeight: Int, frame: InputFrame): Fit {
            val scale = frame.size.toFloat() / max(sourceWidth, sourceHeight)
            val w = (sourceWidth * scale).toInt().coerceIn(1, frame.size)
            val h = (sourceHeight * scale).toInt().coerceIn(1, frame.size)
            return Fit(w, h, 0, 0)
        }
    }

    data class Fit(val width: Int, val height: Int, val offsetX: Int, val offsetY: Int)
}

/**
 * Contract every segmentation backend satisfies. The UI and the rest of the pipeline only know
 * this interface, so MobileSAM can later be swapped for EfficientSAM or a human-parsing model
 * without touching the editor.
 *
 * Implementations are thread-confined: all calls happen on a single background dispatcher and
 * never on the main thread.
 */
interface SegmentationEngine : AutoCloseable {

    val displayName: String
    val inputFrame: InputFrame

    /** Loads weights and creates the inference session(s). Safe to call repeatedly. */
    suspend fun load(onProgress: (WorkProgress) -> Unit = {})

    /**
     * Expensive part: image embedding. Call once per photo, then [segment] cheaply per tap.
     * @return milliseconds spent inside the encoder.
     */
    suspend fun prepare(bitmap: Bitmap): Long

    /**
     * @param points positive = the object, negative = background
     * @param previousMask optional low-res logits from a previous call (iterative refinement)
     * @param multimask when true the engine returns its 3 candidates and picks the best score
     */
    suspend fun segment(
        points: List<PromptPoint>,
        previousMask: MaskLogits? = null,
        multimask: Boolean = true,
    ): SegmentationResult
}
