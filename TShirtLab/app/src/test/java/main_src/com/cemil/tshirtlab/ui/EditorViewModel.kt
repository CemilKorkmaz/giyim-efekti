package com.cemil.tshirtlab.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cemil.tshirtlab.TShirtLabApp
import com.cemil.tshirtlab.ai.MaskLogits
import com.cemil.tshirtlab.ai.MobileSamEngine
import com.cemil.tshirtlab.ai.PromptPoint
import com.cemil.tshirtlab.ai.SegmentationEngine
import com.cemil.tshirtlab.ai.SegmentationResult
import com.cemil.tshirtlab.core.TShirtLabException
import com.cemil.tshirtlab.core.WorkProgress
import com.cemil.tshirtlab.image.CutoutComposer
import com.cemil.tshirtlab.image.DecodeRequest
import com.cemil.tshirtlab.image.GallerySaver
import com.cemil.tshirtlab.image.ImageLoader
import com.cemil.tshirtlab.image.LoadedImage
import com.cemil.tshirtlab.image.MaskProcessor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

enum class ToolMode { SELECT, ADD, ERASE }

data class BenchmarkInfo(
    val provider: String = "—",
    val modelLoadMillis: Long = 0,
    val encoderMillis: Long = 0,
    val decoderMillis: Long = 0,
    val maskMillis: Long = 0,
    val modelBytes: Long = 0,
    val bitmapWidth: Int = 0,
    val bitmapHeight: Int = 0,
) {
    fun lines(): List<Pair<String, String>> = listOf(
        "Sağlayıcı" to provider,
        "Model yükleme" to "$modelLoadMillis ms",
        "Kodlayıcı (görüntü)" to "$encoderMillis ms",
        "Kod çözücü (dokunuş)" to "$decoderMillis ms",
        "Maske + OpenCV" to "$maskMillis ms",
        "Görsel" to "$bitmapWidth×$bitmapHeight",
        "Model boyutu" to String.format("%.1f MB", modelBytes / 1_000_000.0),
    )
}

data class EditorUiState(
    val loading: Boolean = false,
    val progress: WorkProgress? = null,
    val image: LoadedImage? = null,
    val bitmap: Bitmap? = null,
    val error: String? = null,
    val points: List<PromptPoint> = emptyList(),
    val mode: ToolMode = ToolMode.SELECT,
    val brushRadius: Float = 30f,
    val maskVersion: Int = 0,
    val hasMask: Boolean = false,
    val cutout: Bitmap? = null,
    val iouScores: List<Float> = emptyList(),
    val selectedMask: Int = 0,
    /** When true the next SELECT-mode tap is a *background* prompt instead of an object prompt. */
    val markBackground: Boolean = false,
    val modelAvailable: Boolean = false,
    val benchmark: BenchmarkInfo = BenchmarkInfo(),
    val statusMessage: String = "",
    /** Set when the user taps "Mankene yerleştir"; the screen host then opens the fit editor. */
    val goToFit: Boolean = false,
)

/**
 * Owns the whole on-device pipeline for stages 1-3. Heavy work runs in cancellable coroutines on
 * [Dispatchers.Default]; the UI only observes immutable snapshots.
 */
class EditorViewModel(app: Application) : AndroidViewModel(app) {

    private val modelRepository = (app as TShirtLabApp).models
    private var engine: SegmentationEngine? = null
    private var modelLoadMillis = 0L

    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state.asStateFlow()

    /** Editable binary mask at source resolution (valued 0 / 255). Guarded by [maskMutex]. */
    private var maskMat: Mat? = null
    private var allCandidates: List<MaskLogits> = emptyList()

    /** Best low-res logits of the previous prediction, fed back for iterative refinement. */
    private var refinementMemory: MaskLogits? = null

    /** Identity of the photo whose embedding the engine currently holds. */
    private var embeddingPreparedFor: Int = 0
    private val maskMutex = Mutex()
    private var job: Job? = null

    init {
        viewModelScope.launch {
            val ready = withContext(Dispatchers.IO) { modelRepository.isReady }
            _state.update { it.copy(modelAvailable = ready) }
        }
    }

    // ------------------------------------------------------------------ stage 1: import

    fun pickImage(uri: Uri) {
        cancelJob()
        val app = getApplication<Application>()
        job = viewModelScope.launch {
            _state.update {
                it.copy(loading = true, error = null, progress = WorkProgress.Preparing("Fotoğraf okunuyor…"))
            }
            try {
                val loaded = withContext(Dispatchers.IO) {
                    runCatching {
                        app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    ImageLoader.importFrom(app.contentResolver, uri, app.cacheDir)
                }
                val bitmap = withContext(Dispatchers.Default) {
                    ImageLoader.decode(loaded, DecodeRequest(ImageLoader.MAX_FULL_EDGE))
                }
                releaseMask()
                allCandidates = emptyList()
                refinementMemory = null
                embeddingPreparedFor = 0
                _state.update {
                    it.copy(
                        loading = false,
                        progress = null,
                        image = loaded,
                        bitmap = bitmap,
                        cutout = null,
                        hasMask = false,
                        points = emptyList(),
                        maskVersion = 0,
                        iouScores = emptyList(),
                        statusMessage = "Tişörtün üzerine dokunun.",
                        benchmark = BenchmarkInfo(
                            provider = it.benchmark.provider,
                            modelLoadMillis = modelLoadMillis,
                            modelBytes = modelRepository.installedBytes(),
                            bitmapWidth = bitmap.width,
                            bitmapHeight = bitmap.height,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _state.update { it.copy(loading = false, progress = null, error = readable(t)) }
            }
        }
    }

    // -------------------------------------------------------------- stage 2: segmentation

    fun onTap(x: Float, y: Float) {
        val current = _state.value
        when (current.mode) {
            ToolMode.SELECT -> segmentWithPoint(x, y, positive = !current.markBackground)
            ToolMode.ADD -> brush(x, y, erase = false)
            ToolMode.ERASE -> brush(x, y, erase = true)
        }
    }

    fun addBackgroundPoint(x: Float, y: Float) = segmentWithPoint(x, y, positive = false)

    /** Negative prompts matter for hangers, shadows and skin: the model gets "not this". */
    fun setMarkBackground(mark: Boolean) = _state.update { it.copy(markBackground = mark) }

    fun segmentWithPoint(x: Float, y: Float, positive: Boolean) {
        if (_state.value.bitmap == null) return
        if (job?.isActive == true) {
            _state.update { it.copy(statusMessage = "İşlem bitmeden yeni dokunuş alınamıyor.") }
            return
        }
        val points = _state.value.points + PromptPoint(x, y, positive)
        job = viewModelScope.launch {
            val totalStarted = System.currentTimeMillis()
            _state.update {
                it.copy(loading = true, points = points, error = null, progress = WorkProgress.Preparing("Model hazırlanıyor…"))
            }
            try {
                val segmentationEngine = ensureEngine()
                // The embedding only depends on the photo: compute it once per image, not per tap.
                val needsEmbedding = embeddingPreparedFor != bitmapIdentity()
                var encoderMillis = _state.value.benchmark.encoderMillis
                if (needsEmbedding) {
                    segmentationEngine.load { p -> _state.update { s -> s.copy(progress = p) } }
                    _state.update {
                        it.copy(progress = WorkProgress.Running("Görüntü kodlanıyor", 0.3f, "1024×1024 · TinyViT"))
                    }
                    val started = System.currentTimeMillis()
                    encoderMillis = segmentationEngine.prepare(requireNotNull(_state.value.bitmap))
                    embeddingPreparedFor = bitmapIdentity()
                    _state.update {
                        it.copy(benchmark = it.benchmark.copy(
                            provider = (segmentationEngine as? MobileSamEngine)?.activeProviderLabel ?: "CPU",
                            encoderMillis = encoderMillis,
                            modelLoadMillis = modelLoadMillis,
                            modelBytes = modelRepository.installedBytes(),
                        ))
                    }
                }

                _state.update { it.copy(progress = WorkProgress.Running("Tişört ayrıştırılıyor", 0.65f, "maske kod çözücü")) }
                val result = segmentationEngine.segment(
                    points = points,
                    previousMask = refinementMemory,
                    multimask = true,
                )
                allCandidates = result.candidates
                refinementMemory = result.candidates[result.selected]

                _state.update { it.copy(progress = WorkProgress.Running("Maske temizleniyor", 0.85f, "OpenCV morfoloji + kenar")) }
                val cutout = applyCandidate(result, result.selected)

                _state.update {
                    it.copy(
                        loading = false,
                        cutout = cutout,
                        hasMask = true,
                        maskVersion = it.maskVersion + 1,
                        progress = WorkProgress.Done(System.currentTimeMillis() - totalStarted),
                        iouScores = result.scores.toList(),
                        selectedMask = result.selected,
                        benchmark = it.benchmark.copy(
                            decoderMillis = result.decoderMillis,
                            encoderMillis = encoderMillis,
                        ),
                        statusMessage = if (points.count { p -> !p.positive } > 0) {
                            "Arka plan noktaları eklendi. Gerekirse tişörtün eksik kalan yerine dokunun."
                        } else if (points.count { p -> p.positive } > 1) {
                            "Eksik kalan yere dokunmaya devam edebilirsiniz."
                        } else if (result.scores[result.selected] < 0.6f) {
                            "Sonuç düşük güvenli (%${(result.scores[result.selected] * 100).toInt()}). Eksik bölgeye dokunun veya alt adayı deneyin."
                        } else {
                            "Maske hazır. Gerekirse fırça ile düzeltin."
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _state.update {
                    it.copy(loading = false, progress = null, error = readable(t), points = points.dropLast(1))
                }
            }
        }
    }

    /** Switch between the model's multi-mask candidates without re-running the encoder. */
    fun selectCandidate(index: Int) {
        val bitmap = _state.value.bitmap ?: return
        val candidates = allCandidates
        if (index !in candidates.indices) return
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            try {
                _state.update { it.copy(loading = true, progress = WorkProgress.Preparing("Aday maske uygulanıyor…")) }
                val started = System.currentTimeMillis()
                val scores = _state.value.iouScores.toFloatArray()
                val fake = SegmentationResult(
                    mask = ByteArray(0),
                    frame = MobileSamEngine.FRAME,
                    scores = scores,
                    selected = index,
                    candidates = candidates,
                    encoderMillis = 0,
                    decoderMillis = 0,
                )
                val cutout = applyCandidate(fake, index)
                _state.update {
                    it.copy(
                        loading = false,
                        cutout = cutout,
                        selectedMask = index,
                        maskVersion = it.maskVersion + 1,
                        progress = WorkProgress.Done(System.currentTimeMillis() - started),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _state.update { it.copy(loading = false, progress = null, error = readable(t)) }
            }
        }
    }

    // ---------------------------------------------------------- stage 3: brush corrections

    fun setMode(mode: ToolMode) = _state.update { it.copy(mode = mode) }

    fun setBrushRadius(radius: Float) = _state.update { it.copy(brushRadius = radius) }

    fun brush(x: Float, y: Float, erase: Boolean) {
        val bitmap = _state.value.bitmap ?: return
        val current = maskMat ?: return
        viewModelScope.launch {
            val cutout = withContext(Dispatchers.Default) {
                maskMutex.withLock {
                    MaskProcessor.stampBrush(current, x, y, _state.value.brushRadius, erase)
                    rebuildCutout(bitmap, current)
                }
            }
            _state.update { it.copy(cutout = cutout, hasMask = true, maskVersion = it.maskVersion + 1) }
        }
    }

    fun clearMask() {
        releaseMask()
        allCandidates = emptyList()
        refinementMemory = null
        _state.update {
            it.copy(
                cutout = null,
                hasMask = false,
                points = emptyList(),
                maskVersion = 0,
                iouScores = emptyList(),
                error = null,
                statusMessage = "Tişörtün üzerine dokunun.",
            )
        }
    }

    // --------------------------------------------------------------------- export

    fun export(format: GallerySaver.Format) {
        val cutout = _state.value.cutout
        if (cutout == null) {
            _state.update { it.copy(statusMessage = "Önce tişörtü ayırın.") }
            return
        }
        val context = getApplication<Application>()
        viewModelScope.launch {
            try {
                val path = withContext(Dispatchers.IO) { GallerySaver.save(context, cutout, format) }
                _state.update { it.copy(statusMessage = "Galeriye kaydedildi: $path") }
            } catch (t: Throwable) {
                _state.update { it.copy(error = readable(t)) }
            }
        }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    /** Stage 5 hand-over: the caller only proceeds once the cut-out bitmap exists. */
    fun requestFit() {
        if (_state.value.cutout == null) {
            _state.update { it.copy(statusMessage = "Önce tişörtü ayırın.") }
            return
        }
        _state.update { it.copy(goToFit = true) }
    }

    fun consumeFitRequest() = _state.update { it.copy(goToFit = false) }

    /** Re-checks `filesDir/models` (handy after an `adb push` while the app is running). */
    fun refreshModelAvailability() {
        viewModelScope.launch {
            val ready = withContext(Dispatchers.IO) { modelRepository.isReady }
            _state.update { it.copy(modelAvailable = ready) }
        }
    }

    // ----------------------------------------------------------------- internals

    private suspend fun ensureEngine(): SegmentationEngine {
        engine?.let { return it }
        modelRepository.requireModels()
        val created = MobileSamEngine(modelRepository.encoderFile, modelRepository.decoderFile)
        val started = System.currentTimeMillis()
        created.load()
        modelLoadMillis = System.currentTimeMillis() - started
        engine = created
        return created
    }

    /** Applies candidate [index] of [result] to the photo and stores the editable binary mask. */
    private suspend fun applyCandidate(result: SegmentationResult, index: Int): Bitmap {
        val bitmap = requireNotNull(_state.value.bitmap) { "Görsel yok" }
        val started = System.currentTimeMillis()
        val (alpha, cutout) = withContext(Dispatchers.Default) {
            maskMutex.withLock {
                val samMask = result.renderCandidate(index)
                val alpha = MaskProcessor.toAlpha(
                    samMask,
                    result.frame.size,
                    result.frame.size,
                    bitmap.width,
                    bitmap.height,
                    bitmap.width,
                    bitmap.height,
                )
                val binary = Mat()
                Imgproc.threshold(alpha, binary, 127.0, 255.0, Imgproc.THRESH_BINARY)
                alpha.release()
                val cleaned = MaskProcessor.clean(binary)
                binary.release()
                maskMat?.release()
                maskMat = cleaned
                val feathered = MaskProcessor.featherEdges(cleaned, blurPx = 2)
                val composed = CutoutComposer.applyAlpha(bitmap, feathered)
                feathered.release()
                alpha to composed
            }
        }
        alpha.release()
        _state.update {
            it.copy(benchmark = it.benchmark.copy(maskMillis = System.currentTimeMillis() - started))
        }
        return cutout
    }

    private fun rebuildCutout(bitmap: Bitmap, binary: Mat): Bitmap {
        val feathered = MaskProcessor.featherEdges(binary, blurPx = 2)
        val cutout = CutoutComposer.applyAlpha(bitmap, feathered)
        feathered.release()
        return cutout
    }

    /** Cheap identity for the currently loaded bitmap (a fresh import always gets a new one). */
    private fun bitmapIdentity(): Int = _state.value.bitmap?.let { System.identityHashCode(it) } ?: 0

    private fun releaseMask() {
        maskMat?.release()
        maskMat = null
    }

    private fun cancelJob() {
        job?.cancel()
        job = null
    }

    private fun readable(t: Throwable): String = when (t) {
        is TShirtLabException -> t.message ?: "Bilinmeyen hata"
        is OutOfMemoryError -> "Bellek yetersiz. Daha küçük bir fotoğraf seçin."
        else -> t.message ?: t::class.java.simpleName
    }

    override fun onCleared() {
        super.onCleared()
        runCatching { engine?.close() }
        engine = null
        releaseMask()
    }
}
