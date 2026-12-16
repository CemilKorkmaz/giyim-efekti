package com.cemil.tshirtlab.ui

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cemil.tshirtlab.TShirtLabApp
import com.cemil.tshirtlab.ai.HumanParsingEngine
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
import com.cemil.tshirtlab.image.GarmentRefiner
import com.cemil.tshirtlab.image.ImageLoader
import com.cemil.tshirtlab.image.LoadedImage
import com.cemil.tshirtlab.image.MaskProcessor
import com.cemil.tshirtlab.mannequin.LandmarkEstimator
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
    /** Automatic landmark seed derived from the refined mask (never null after a successful run). */
    val garmentShape: com.cemil.tshirtlab.mannequin.GarmentShape? = null,
    /** Diagnostics of the t-shirt refiner (skin removed, hip cut, plausibility). */
    val refineNotes: List<String> = emptyList(),
    val coverage: Double = 0.0,
    /** True when the refined mask looks like a wearable top (else the UI must warn). */
    val maskPlausible: Boolean = false,
    /** Set when the user asks for the mannequin while the mask is implausible. */
    val showMaskWarning: Boolean = false,
    val fitBlockReasons: List<String> = emptyList(),
    /** Which engine produced the current mask: "parsing" (worn) or "sam" (standalone/flat). */
    val sourceMode: ExtractionMode = ExtractionMode.WORN,
    /** Honest, user-readable quality report of the parser (empty warnings = clean). */
    val qualityWarnings: List<String> = emptyList(),
    val garmentType: String = "tshirt",
    val parsePasses: Int = 0,
    /** Debug research toggle, applies to the next extraction only. */
    val experimentalParserAvailable: Boolean = false,
    val experimentalParser: Boolean = false,
    /**
     * True when the preview shows the *original photo* instead of the cut-out. v0.6.0 bug: after a
     * successful separation the editor kept showing the untouched photo, so the user could not tell
     * whether anything had happened. The cut-out is the default view; this flag is the explicit
     * opt-out ("Orijinali göster").
     */
    val showOriginal: Boolean = false,
)

/** Worn garment -> semantic parser; standalone garment -> promptable segmentation. */
enum class ExtractionMode { WORN, STANDALONE }

/**
 * Owns the whole on-device pipeline for stages 1-3. Heavy work runs in cancellable coroutines on
 * [Dispatchers.Default]; the UI only observes immutable snapshots.
 */
class EditorViewModel(app: Application) : AndroidViewModel(app) {

    private val modelRepository = (app as TShirtLabApp).models
    /** Promptable engine (MobileSAM): only used for *standalone* garments on a plain background. */
    private var engine: SegmentationEngine? = null
    /** The worn-garment engine: real human parsing. This is the default and the default is right. */
    private var parser: HumanParsingEngine? = null
    private var parserExperimental = false
    private var modelLoadMillis = 0L

    private val researchBuild = (app.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
    private val _state = MutableStateFlow(EditorUiState(experimentalParserAvailable = researchBuild))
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
    private var pendingBrushes = 0

    init {
        viewModelScope.launch {
            val ready = withContext(Dispatchers.IO) { modelRepository.isParsingReady }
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
                        fitBlockReasons = emptyList(),
                        showMaskWarning = false,
                        garmentType = "tshirt",
                        qualityWarnings = emptyList(),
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

    /**
     * Switches the extraction strategy. Worn -> semantic parser (no prompt needed).
     * Standalone -> promptable segmentation on a plain background, where a tap is a fine hint.
     */
    fun setSourceMode(mode: ExtractionMode) {
        _state.update { it.copy(sourceMode = mode, points = emptyList()) }
    }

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
                // Prompt points only make sense for the promptable engine; the worn-garment path
                // replaces this whole block with the parser below.
                val needsEmbedding = false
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
                        showOriginal = false,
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
                        showOriginal = false,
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
        if (_state.value.loading || job?.isActive == true) return
        pendingBrushes++
        viewModelScope.launch {
            try {
            val outcome = withContext(Dispatchers.Default) {
                maskMutex.withLock {
                    MaskProcessor.stampBrush(current, x, y, _state.value.brushRadius, erase)
                    val cutout = rebuildCutout(bitmap, current)
                    val maskBitmap = MaskProcessor.toBitmap(current)
                    val shape = LandmarkEstimator.estimate(maskBitmap)
                    maskBitmap.recycle()
                    fillCount(current).let { count ->
                        val coverage = count.toDouble() / (current.cols() * current.rows()).coerceAtLeast(1)
                        Triple(cutout, shape, coverage)
                    }
                }
            }
            _state.update {
                it.copy(
                    cutout = outcome.first,
                    hasMask = true,
                    maskVersion = it.maskVersion + 1,
                    garmentShape = outcome.second,
                    coverage = outcome.third,
                    maskPlausible = outcome.third in 0.01..0.75,
                    fitBlockReasons = emptyList(),
                    showMaskWarning = false,
                )
            }
            } finally { pendingBrushes-- }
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
                fitBlockReasons = emptyList(),
                showMaskWarning = false,
                garmentType = "tshirt",
                qualityWarnings = emptyList(),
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

    /** Surfaces a plain message in the editor's status line (used for hardware fallbacks). */
    fun showMessage(message: String) = _state.update { it.copy(statusMessage = message) }

    /**
     * Stage 5 hand-over.
     *
     * The brief is explicit: a mask that is empty, implausible or too small must never be presented
     * as a success and must not reach the warp. The user gets the reason and stays on the
     * verification screen, where the brush tools are one tap away.
     */
    fun requestFit() {
        val state = _state.value
        val cutout = state.cutout
        if (cutout == null) {
            _state.update { it.copy(statusMessage = "Önce tişörtü ayırın.") }
            return
        }
        if (state.loading || job?.isActive == true || pendingBrushes != 0) {
            _state.update { it.copy(statusMessage = "Maske düzenlemesinin bitmesini bekleyin.") }
            return
        }
        job = viewModelScope.launch {
            _state.update { it.copy(loading = true, goToFit = false, showMaskWarning = false, fitBlockReasons = emptyList()) }
            try {
                // Evaluate the actual displayed cutout; no model rerun, no mask mutation.
                val verdict = withContext(Dispatchers.Default) {
                    val w=cutout.width; val h=cutout.height
                    val alpha=ByteArray(w*h); val row=IntArray(w)
                    for (y in 0 until h) {
                        cutout.getPixels(row,0,w,0,y,w,1)
                        for (x in 0 until w) alpha[y*w+x]=(row[x] ushr 24).toByte()
                    }
                    com.cemil.tshirtlab.engine.FrontalFitGate.assess(alpha,w,h,state.garmentType)
                }
                // Do not navigate on a stale image or edited mask.
                if (_state.value.cutout !== cutout || _state.value.maskVersion != state.maskVersion) {
                    _state.update { it.copy(loading = false) }
                    return@launch
                }
                val reasons = verdict.reasons.map(com.cemil.tshirtlab.engine.FrontalFitGate::message) +
                    if (!state.maskPlausible) listOf("Ayrıştırma güvenilir değil; maskeyi kontrol edin.") else emptyList()
                _state.update { it.copy(loading = false,
                    goToFit = reasons.isEmpty(), showMaskWarning = reasons.isNotEmpty(),
                    fitBlockReasons = reasons,
                    statusMessage = if (reasons.isEmpty()) "Önizleme için şekil kontrolü geçti." else "Tişört kesimi kaybolmadı; manken önizlemesi için düzeltme gerekli.") }
            } catch (e: CancellationException) { throw e }
            catch (t: Throwable) { _state.update { it.copy(loading=false, goToFit=false, error=readable(t)) } }
        }
    }

    /** Compatibility entry point; no bypass of the current mask quality gate. */
    fun forceFit() = requestFit()

    fun dismissMaskWarning() = _state.update { it.copy(showMaskWarning = false) }

    fun consumeFitRequest() = _state.update { it.copy(goToFit = false) }

    /** Re-checks `filesDir/models` (handy after an `adb push` while the app is running). */
    fun refreshModelAvailability() {
        viewModelScope.launch {
            val ready = withContext(Dispatchers.IO) { modelRepository.isParsingReady }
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

    /**
     * The worn-garment path. No prompt needed, no "tap the shirt": a real parser decides what is
     * fabric, what is skin, hair, face or trousers, and only the fabric becomes the cutout.
     */
    fun setExperimentalParser(enabled: Boolean) {
        if (!researchBuild || _state.value.loading || job?.isActive == true) return
        _state.update { it.copy(experimentalParser = enabled,
            statusMessage = "Yeni ayrıştırmada " + (if (enabled) "deneysel BGR + half-pixel" else "eski RGB") + " kullanılacak. Mevcut maske değişmedi.") }
    }

    private suspend fun ensureParser(onProgress: (WorkProgress) -> Unit): HumanParsingEngine {
        val experimental = researchBuild && _state.value.experimentalParser
        if (parserExperimental == experimental) parser?.let { return it }
        // Do not cache a session across a change of input or logit sampling.
        parser?.close()
        parser = null
        val model = withContext(Dispatchers.IO) {
            if (experimental) modelRepository.verifiedResearchParser() else modelRepository.parsingFile
        }
        val created = HumanParsingEngine(
            modelFile = model,
            options = if (experimental) HumanParsingEngine.EngineOptions.experimentalBgr()
                else HumanParsingEngine.EngineOptions(),
        )
        val started = System.currentTimeMillis()
        created.load(onProgress)
        modelLoadMillis = System.currentTimeMillis() - started
        parser = created
        parserExperimental = experimental
        return created
    }

    /** Runs the parser on the current photo and produces mask + cutout + diagnostics. */
    fun extractWornGarment() {
        val current = _state.value
        val bitmap = current.bitmap ?: return
        if (job?.isActive == true) return
        job = viewModelScope.launch {
            val started = System.currentTimeMillis()
            _state.update {
                it.copy(loading = true, error = null, points = emptyList(),
                    progress = WorkProgress.Preparing("İnsan ayrıştırma modeli yükleniyor…"))
            }
            try {
                val engine = ensureParser { p -> _state.update { s -> s.copy(progress = p) } }
                _state.update {
                    it.copy(progress = WorkProgress.Running("Tişört bulunuyor", 0.5f, "20 sınıflı insan ayrıştırma"))
                }
                val result = engine.extract(bitmap)
                _state.update {
                    it.copy(progress = WorkProgress.Running("Maske temizleniyor", 0.85f, "bileşen + delik düzeltme"))
                }
                val mask = Mat(result.height, result.width, org.opencv.core.CvType.CV_8UC1)
                mask.put(0, 0, result.mask)
                // The parser does its own refinement, so nothing is reported as "skin removed" or
                // "hip cut": those were the v0.4.0 heuristic steps. The plausibility decision is
                // taken from the parser's own warnings instead of the coverage range the old
                // refiner used (coverage % was never proof of a good mask).
                val clean = result.quality.warnings.isEmpty() &&
                    result.quality.garmentType == "tshirt" &&
                    result.quality.areaFraction in 0.015..0.60
                val refined = GarmentRefiner.Result(
                    mask = mask,
                    coverage = result.quality.areaFraction.toDouble(),
                    skinRemoved = false,
                    hipCut = false,
                    hipCutPixels = 0,
                    notes = result.quality.warnings.ifEmpty {
                        listOf("Ayrıştırma temiz: yalnızca tişört kumaşı seçildi.")
                    },
                )
                maskMat?.release()
                maskMat = mask
                val outcome = finishMask(bitmap, refined, System.currentTimeMillis() - started)
                _state.update {
                    it.copy(
                        loading = false,
                        cutout = outcome.cutout,
                        showOriginal = false,
                        hasMask = true,
                        maskVersion = it.maskVersion + 1,
                        garmentShape = outcome.shape,
                        refineNotes = refined.notes,
                        coverage = refined.coverage,
                        maskPlausible = clean,
                        sourceMode = ExtractionMode.WORN,
                        qualityWarnings = result.quality.warnings,
                        fitBlockReasons = emptyList(),
                        showMaskWarning = false,
                        garmentType = result.quality.garmentType,
                        parsePasses = result.quality.passCount,
                        iouScores = emptyList(),
                        selectedMask = 0,
                        progress = WorkProgress.Done(System.currentTimeMillis() - started),
                        benchmark = it.benchmark.copy(
                            provider = if (parserExperimental) "CPU · deneysel BGR + half-pixel" else "CPU · eski RGB",
                            maskMillis = System.currentTimeMillis() - started,
                            modelLoadMillis = modelLoadMillis,
                            modelBytes = modelRepository.parsingBytes(),
                        ),
                        statusMessage = when {
                            result.quality.garmentType != "tshirt" ->
                                "Giysi tişört gibi görünmüyor (${result.quality.garmentType}). Kontrol edip fırça ile düzeltebilirsiniz."
                            result.quality.warnings.isNotEmpty() ->
                                "Tişört ayrıldı ama kontrol gerekli: ${result.quality.warnings.first()}"
                            else -> "Tişört ayrıldı. Gerekirse fırça ile küçük düzeltmeler yapın."
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _state.update { it.copy(loading = false, progress = null, error = readable(t)) }
            }
        }
    }

    /**
     * Applies candidate [index] of [result] to the photo and stores the editable binary mask.
     *
     * v0.4.0 change: the candidate mask (which describes the *person* on a worn-garment photo) is
     * first turned into a **t-shirt** mask by [GarmentRefiner], then feathered, then handed to the
     * composer. Landmarks are estimated from that refined silhouette, so the fit screen opens with
     * handles on the fabric instead of on the body.
     */
    private suspend fun applyCandidate(result: SegmentationResult, index: Int): Bitmap {
        val bitmap = requireNotNull(_state.value.bitmap) { "Görsel yok" }
        val started = System.currentTimeMillis()
        val outcome: MaskOutcome = withContext(Dispatchers.Default) {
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

                val photo = Mat()
                org.opencv.android.Utils.bitmapToMat(bitmap, photo)
                val refined = GarmentRefiner.refine(photo, binary)
                photo.release()
                binary.release()
                maskMat?.release()
                maskMat = refined.mask
                finishMask(bitmap, refined, System.currentTimeMillis() - started)
            }
        }
        publishMask(outcome)
        return outcome.cutout
    }

    /**
     * Feather + compose + landmark detection for a mask the user edited by hand.
     * Manual edits are authoritative: the refiner is *not* re-run here, so a brush stroke stays put.
     */
    private fun finishMask(bitmap: Bitmap, refined: GarmentRefiner.Result, millis: Long): MaskOutcome {
        val feathered = MaskProcessor.featherEdges(refined.mask, blurPx = 2)
        val composed = CutoutComposer.applyAlpha(bitmap, feathered)
        feathered.release()

        val maskBitmap = MaskProcessor.toBitmap(refined.mask)
        val shape = LandmarkEstimator.estimate(maskBitmap)
        maskBitmap.recycle()
        return MaskOutcome(composed, refined, shape, millis)
    }

    private fun publishMask(outcome: MaskOutcome) {
        _state.update {
            it.copy(
                benchmark = it.benchmark.copy(maskMillis = outcome.millis),
                garmentShape = outcome.shape,
                refineNotes = outcome.result.notes,
                coverage = outcome.result.coverage,
                maskPlausible = outcome.result.plausible,
                garmentType = "tshirt",
                qualityWarnings = emptyList(),
                fitBlockReasons = emptyList(),
                showMaskWarning = false,
            )
        }
    }

    private data class MaskOutcome(
        val cutout: Bitmap,
        val result: GarmentRefiner.Result,
        val shape: com.cemil.tshirtlab.mannequin.GarmentShape,
        val millis: Long,
    )


    /** Switches the preview between the transparent cut-out (default) and the original photo. */
    fun toggleShowOriginal() {
        _state.update { it.copy(showOriginal = !it.showOriginal) }
    }

    /** Re-composites an existing (hand-edited) mask without touching the refiner's decisions. */
    private fun rebuildCutout(bitmap: Bitmap, binary: Mat): Bitmap {
        val feathered = MaskProcessor.featherEdges(binary, blurPx = 2)
        val cutout = CutoutComposer.applyAlpha(bitmap, feathered)
        feathered.release()
        return cutout
    }

    private fun fillCount(mask: Mat): Int = org.opencv.core.Core.countNonZero(mask)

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
