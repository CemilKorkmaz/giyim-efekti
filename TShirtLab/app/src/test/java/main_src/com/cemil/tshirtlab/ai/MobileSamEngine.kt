package com.cemil.tshirtlab.ai

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.util.Log
import com.cemil.tshirtlab.core.TShirtLabException
import com.cemil.tshirtlab.core.WorkProgress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.FloatBuffer

/**
 * MobileSAM (TinyViT-5M encoder + SAM prompt encoder / mask decoder) on ONNX Runtime, fully
 * on-device. The two graphs are produced by `exporter/export_mobilesam.py` and verified there
 * against the PyTorch reference (embedding max-abs-diff ~1.5e-6):
 *
 *  encoder : `image` float32 [1,3,1024,1024] (RGB, 0..255, normalisation inside the graph)
 *            -> `image_embeddings` float32 [1,256,64,64]
 *  decoder : `image_embeddings`, `point_coords` [1,N,2] (1024 frame), `point_labels` [1,N],
 *            `mask_input` [1,1,256,256] (previous logits, zeros = none), `has_mask_input` [1]
 *            -> `iou_predictions` [1,3], `low_res_masks` [1,3,256,256]
 *
 * Pre/post-processing mirrors `SamPredictor`: longest side to 1024 (bilinear), zero padding at
 * right/bottom, mask thresholded at logit 0 (= sigmoid 0.5).
 */
class MobileSamEngine(
    private val encoderFile: File,
    private val decoderFile: File,
    private val options: EngineOptions = EngineOptions(),
) : SegmentationEngine {

    data class EngineOptions(
        val numThreads: Int = 4,
        val provider: Provider = Provider.AUTO,
        val useXnnpack: Boolean = true,
    )

    enum class Provider { AUTO, CPU, NNAPI }

    override val displayName: String = "MobileSAM · TinyViT-5M (ONNX Runtime, ${options.provider})"
    override val inputFrame: InputFrame = InputFrame(SAM_SIZE)

    private var env: OrtEnvironment? = null
    private var encoder: OrtSession? = null
    private var decoder: OrtSession? = null
    private var embedding: OnnxTensor? = null
    private var preparedWidth = 0
    private var preparedHeight = 0

    var activeProviderLabel: String = "CPU"
        private set

    override suspend fun load(onProgress: (WorkProgress) -> Unit) {
        if (encoder != null && decoder != null) return
        onProgress(WorkProgress.Preparing("ONNX Runtime başlatılıyor…"))
        withContext(Dispatchers.IO) {
            try {
                val environment = OrtEnvironment.getEnvironment()
                env = environment
                val sessionOptions = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(options.numThreads)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    if (options.useXnnpack) {
                        runCatching {
                            addXnnpack(mapOf("intra_op_num_threads" to options.numThreads.toString()))
                        }.onFailure { Log.w(TAG, "XNNPACK eklenemedi: ${it.message}") }
                    }
                    if (options.provider == Provider.NNAPI) {
                        runCatching { addNnapi() }.onFailure { Log.w(TAG, "NNAPI yok: ${it.message}") }
                    }
                }
                onProgress(WorkProgress.Preparing("Görüntü kodlayıcı yükleniyor (28 MB)…"))
                val enc = environment.createSession(encoderFile.absolutePath, sessionOptions)
                onProgress(WorkProgress.Preparing("Maske kod çözücü yükleniyor (16 MB)…"))
                val dec = environment.createSession(decoderFile.absolutePath, sessionOptions)
                encoder = enc
                decoder = dec
                activeProviderLabel = if (options.provider == Provider.NNAPI) "CPU + NNAPI" else "CPU + XNNPACK"
                Log.i(
                    TAG,
                    "encoder in=${enc.inputNames} out=${enc.outputNames} " +
                        "decoder in=${dec.inputNames} out=${dec.outputNames}",
                )
            } catch (t: Throwable) {
                close()
                throw TShirtLabException(
                    "Model yüklenemedi: ${t.message ?: t::class.java.simpleName}. " +
                        "ONNX dosyalarının eksiksiz kopyalandığını kontrol edin.",
                    t,
                )
            }
        }
    }

    override suspend fun prepare(bitmap: Bitmap): Long {
        val enc = encoder ?: throw TShirtLabException("Model henüz yüklenmedi.")
        val environment = env ?: throw TShirtLabException("ONNX Runtime hazır değil.")
        return withContext(Dispatchers.Default) {
            embedding?.close()
            embedding = null
            preparedWidth = bitmap.width
            preparedHeight = bitmap.height

            val canvas = FloatArray(3 * SAM_SIZE * SAM_SIZE)
            letterbox(bitmap, canvas)

            val input = try {
                OnnxTensor.createTensor(
                    environment,
                    FloatBuffer.wrap(canvas),
                    longArrayOf(1, 3, SAM_SIZE.toLong(), SAM_SIZE.toLong()),
                )
            } catch (oom: OutOfMemoryError) {
                throw TShirtLabException("1024×1024 tensörü için bellek yetersiz.", oom)
            }

            val started = System.currentTimeMillis()
            input.use {
                enc.run(mapOf("image" to input)).use { result ->
                    val out = result[0] as OnnxTensor
                    val size = out.info.shape.fold(1L) { acc, v -> acc * v }.toInt()
                    val buffer = FloatArray(size)
                    out.floatBuffer.get(buffer) // copy: the tensor dies with `result`
                    embedding = OnnxTensor.createTensor(
                        environment,
                        FloatBuffer.wrap(buffer),
                        longArrayOf(1, 256, 64, 64),
                    )
                }
            }
            System.currentTimeMillis() - started
        }
    }

    override suspend fun segment(
        points: List<PromptPoint>,
        previousMask: MaskLogits?,
        multimask: Boolean,
    ): SegmentationResult {
        val emb = embedding ?: throw TShirtLabException("Önce görüntü hazırlanmalı (prepare).")
        val dec = decoder ?: throw TShirtLabException("Model henüz yüklenmedi.")
        val environment = env ?: throw TShirtLabException("ONNX Runtime hazır değil.")
        if (points.isEmpty()) throw TShirtLabException("En az bir seçim noktası gerekli.")
        if (preparedWidth == 0) throw TShirtLabException("Görüntü boyutu bilinmiyor.")

        return withContext(Dispatchers.Default) {
            val geometry = SegmentationResult.fit(preparedWidth, preparedHeight, inputFrame)
            val scale = geometry.width.toFloat() / preparedWidth
            val coords = FloatArray(points.size * 2)
            val labels = FloatArray(points.size)
            points.forEachIndexed { index, p ->
                coords[index * 2] = (p.x * scale).coerceIn(0f, SAM_SIZE - 1f)
                coords[index * 2 + 1] = (p.y * scale).coerceIn(0f, SAM_SIZE - 1f)
                labels[index] = if (p.positive) 1f else 0f
            }

            val coordTensor = OnnxTensor.createTensor(
                environment,
                FloatBuffer.wrap(coords),
                longArrayOf(1, points.size.toLong(), 2),
            )
            val labelTensor = OnnxTensor.createTensor(
                environment,
                FloatBuffer.wrap(labels),
                longArrayOf(1, points.size.toLong()),
            )
            // Iterative refinement: SAM expects the previous low-res logits (not the binarised
            // mask) and a flag telling it whether the mask is meaningful.
            val maskValues = previousMask?.values ?: FloatArray(LOW_RES * LOW_RES)
            val maskTensor = OnnxTensor.createTensor(
                environment,
                FloatBuffer.wrap(maskValues),
                longArrayOf(1, 1, LOW_RES.toLong(), LOW_RES.toLong()),
            )
            val hasMaskTensor = OnnxTensor.createTensor(
                environment,
                FloatBuffer.wrap(floatArrayOf(if (previousMask != null) 1f else 0f)),
                longArrayOf(1),
            )

            val started = System.currentTimeMillis()
            try {
                dec.run(
                    mapOf(
                        "image_embeddings" to emb,
                        "point_coords" to coordTensor,
                        "point_labels" to labelTensor,
                        "mask_input" to maskTensor,
                        "has_mask_input" to hasMaskTensor,
                    ),
                ).use { result ->
                    // Fixed export order: 0 = iou_predictions [1,C], 1 = low_res_masks [1,C,256,256]
                    val iou = result[0] as OnnxTensor
                    val logitsTensor = result[1] as OnnxTensor

                    val candidateCount = iou.info.shape.last().toInt().coerceAtLeast(1)
                    val scores = FloatArray(candidateCount)
                    iou.floatBuffer.get(scores)

                    val all = FloatArray(candidateCount * LOW_RES * LOW_RES)
                    logitsTensor.floatBuffer.get(all)

                    val candidates = (0 until candidateCount).map { c ->
                        MaskLogits(LOW_RES, all.copyOfRange(c * LOW_RES * LOW_RES, (c + 1) * LOW_RES * LOW_RES))
                    }
                    // SamPredictor picks the highest IoU candidate for a plain point prompt.
                    val best = if (multimask) scores.indices.maxBy { scores[it] } else 0

                    SegmentationResult(
                        mask = SegmentationResult.render(candidates[best], SAM_SIZE),
                        frame = inputFrame,
                        scores = scores,
                        selected = best,
                        candidates = candidates,
                        encoderMillis = 0,
                        decoderMillis = System.currentTimeMillis() - started,
                    )
                }
            } finally {
                coordTensor.close()
                labelTensor.close()
                maskTensor.close()
                hasMaskTensor.close()
            }
        }
    }

    override fun close() {
        embedding?.close()
        embedding = null
        decoder?.close()
        decoder = null
        encoder?.close()
        encoder = null
    }

    /** RGB 0..255, aspect preserved, top-left aligned, zero padded (SAM convention). */
    private fun letterbox(bitmap: Bitmap, out: FloatArray) {
        val frame = SegmentationResult.fit(bitmap.width, bitmap.height, inputFrame)
        val scaled = Bitmap.createScaledBitmap(bitmap, frame.width, frame.height, true)
        val pixels = IntArray(frame.width * frame.height)
        scaled.getPixels(pixels, 0, frame.width, 0, 0, frame.width, frame.height)
        if (scaled !== bitmap) scaled.recycle()

        val plane = SAM_SIZE * SAM_SIZE
        for (y in 0 until frame.height) {
            val row = y * frame.width
            val destRow = y * SAM_SIZE
            for (x in 0 until frame.width) {
                val c = pixels[row + x]
                val index = destRow + x
                out[index] = (c shr 16 and 0xFF).toFloat()
                out[plane + index] = (c shr 8 and 0xFF).toFloat()
                out[2 * plane + index] = (c and 0xFF).toFloat()
            }
        }
    }

    companion object {
        private const val TAG = "MobileSamEngine"
        const val SAM_SIZE = 1024
        const val LOW_RES = 256

        /** The SAM canvas used by every MobileSAM export. */
        val FRAME = InputFrame(SAM_SIZE)
    }
}
