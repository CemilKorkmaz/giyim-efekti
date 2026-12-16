package com.cemil.tshirtlab.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cemil.tshirtlab.image.GallerySaver
import com.cemil.tshirtlab.image.ImageComposer
import com.cemil.tshirtlab.image.GarmentWarper
import com.cemil.tshirtlab.mannequin.FloatPoint
import com.cemil.tshirtlab.mannequin.GarmentPlacer
import com.cemil.tshirtlab.mannequin.GarmentShape
import com.cemil.tshirtlab.mannequin.LandmarkEstimator
import com.cemil.tshirtlab.mannequin.Mannequin
import com.cemil.tshirtlab.mannequin.MannequinRenderer
import com.cemil.tshirtlab.mannequin.Mannequins
import com.cemil.tshirtlab.mannequin.TeeShape
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The fit screen has **two separate editing modes**, not one screen with two sets of handles.
 *
 * Why it is an enum and not a boolean: v0.6.0 had a single canvas that swapped which shape it drew,
 * so the gesture handler, the zoom state and the drawn bitmap all changed identity depending on a
 * flag. Every one of those is now a distinct branch with its own bitmap and its own transform, and
 * [FitUiState.activeBitmap] / [FitUiState.activeShape] are the only way the UI gets hold of either.
 * That makes "a source drag moved a mannequin point" unrepresentable instead of merely unlikely.
 */
val FitEditMode.hint: String get() = when (this) {
    FitEditMode.GARMENT -> "Ürün modu: noktalar tişört fotoğrafının üzerinde. İki parmakla yakınlaştır."
    FitEditMode.MANNEQUIN -> "Manken modu: noktalar manken tuvalinin üzerinde. Gövdeye göre hizala."
}

enum class FitEditMode {
    /** Mode 1 — the photographed garment: crop, tilt and the nine t-shirt handles. */
    GARMENT,

    /** Mode 2 — the target mannequin: its nine anchors, per body type. */
    MANNEQUIN,
}

data class FitUiState(
    val cutout: Bitmap? = null,
    val sourceShape: GarmentShape? = null,
    val mannequin: Mannequin = Mannequins.ALL[0],
    val targetShape: TeeShape = Mannequins.ALL[0].anchors,
    val body: Bitmap? = null,
    val foreground: Bitmap? = null,
    val warped: Bitmap? = null,
    val composed: Bitmap? = null,
    val mode: FitEditMode = FitEditMode.GARMENT,
    val selectedHandle: Int? = null,
    val showHandles: Boolean = true,
    val shadow: Boolean = true,
    val showForeground: Boolean = true,
    val busy: Boolean = false,
    val status: String = "Noktaları sürükleyerek tişörtü mankene oturtun.",
    val warpMillis: Long = 0,
    val fabricCoverage: Float? = null,
    /** Result of the automatic (non-distorting) placement on the current mannequin. */
    val placement: GarmentPlacer.Placement? = null,
    val error: String? = null,
) {
    val warnings: List<String> get() = sourceShape?.toTeeShape()?.warnings().orEmpty()
}

/**
 * Stage 4-6 driver: landmark editing + piecewise-affine warp + layered composition.
 *
 * All four outputs are kept separately so the editor can overlay the *war ped garment only*
 * (no mannequin underneath) while the user drags, which makes the handles easy to see, and the
 * fully composited picture for the final preview/export.
 */
class FitViewModel(app: Application) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(FitUiState())
    val state: StateFlow<FitUiState> = _state.asStateFlow()

    private var job: Job? = null

    /**
     * @param seed landmarks already computed by the segmentation screen, so the fit screen opens
     *   with correct handles instead of re-running the estimator on a different bitmap.
     */
    fun initialise(cutout: Bitmap, seed: GarmentShape? = null) {
        if (_state.value.cutout != null) return
        val mannequin = _state.value.mannequin
        _state.update { it.copy(busy = true, status = "Başlangıç noktaları hesaplanıyor…") }
        viewModelScope.launch {
            try {
                val shape = withContext(Dispatchers.Default) {
                    seed ?: LandmarkEstimator.estimate(cutout)
                }
                // The mannequin target is derived from the garment itself (uniform similarity fit), so
                // the first preview already preserves the fabric instead of squeezing it into a
                // nine-point template.
                val placed = withContext(Dispatchers.Default) {
                    com.cemil.tshirtlab.mannequin.GarmentPlacer.place(shape, mannequin)
                }
                val body = withContext(Dispatchers.Default) { MannequinRenderer.renderBody(mannequin) }
                val fg = withContext(Dispatchers.Default) { MannequinRenderer.renderForeground(mannequin) }
                _state.update {
                    it.copy(
                        cutout = cutout,
                        sourceShape = shape,
                        targetShape = placed.target,
                        placement = placed,
                        body = body,
                        foreground = fg,
                        busy = false,
                        status = if (placed.acceptable) {
                            "Tişört mankene oturtuldu. Gerekirse noktaları sürükleyin."
                        } else {
                            "Kıyafetin oranları mankene tam uymuyor (sapma %${(placed.distortion * 100).toInt()}). Noktaları sürükleyerek düzeltebilirsiniz."
                        },
                    )
                }
                rebuild()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _state.update { it.copy(busy = false, error = t.message ?: "Hazırlık başarısız") }
            }
        }
    }

    fun selectMannequin(mannequin: Mannequin) {
        val source = _state.value.sourceShape
        val placed = source?.let { GarmentPlacer.place(it, mannequin) }
        _state.update { state ->
            state.copy(
                busy = true,
                mannequin = mannequin,
                targetShape = placed?.target ?: state.targetShape,
                placement = placed,
            )
        }
        viewModelScope.launch {
            val body = withContext(Dispatchers.Default) { MannequinRenderer.renderBody(mannequin) }
            val fg = withContext(Dispatchers.Default) { MannequinRenderer.renderForeground(mannequin) }
            _state.update { it.copy(body = body, foreground = fg) }
            rebuild()
        }
    }

    fun setMode(mode: FitEditMode) = _state.update { it.copy(mode = mode) }

    fun setShowHandles(show: Boolean) = _state.update { it.copy(showHandles = show) }

    fun setSelectedHandle(index: Int?) = _state.update { it.copy(selectedHandle = index) }

    fun setShadow(enabled: Boolean) {
        _state.update { it.copy(shadow = enabled) }
        rebuild()
    }

    fun setUseForeground(enabled: Boolean) {
        _state.update { it.copy(showForeground = enabled) }
        rebuild()
    }

    /** Called continuously while dragging; only the cheap warp is recomputed. */
    fun moveHandle(index: Int, x: Float, y: Float) {
        if (index !in 0 until TeeShape.COUNT) return
        val point = FloatPoint(x, y)
        _state.update { state ->
            when (state.mode) {
                FitEditMode.GARMENT -> state.copy(
                    // keep the four derived points in sync with the nine visible handles
                    sourceShape = state.sourceShape?.let { GarmentShape.derive(it.toTeeShape().with(index, point)) },
                    selectedHandle = index,
                )
                FitEditMode.MANNEQUIN -> state.copy(
                    targetShape = state.targetShape.with(index, point),
                    selectedHandle = index,
                )
            }
        }
        rebuild()
    }

    fun resetSourceShape() {
        val cutout = _state.value.cutout ?: return
        viewModelScope.launch {
            val shape = withContext(Dispatchers.Default) { LandmarkEstimator.estimate(cutout) }
            _state.update { it.copy(sourceShape = shape, status = "Noktalar yeniden hesaplandı.") }
            rebuild()
        }
    }

    fun resetTargetShape() {
        val source = _state.value.sourceShape ?: return
        val placed = GarmentPlacer.place(source, _state.value.mannequin)
        _state.update { it.copy(targetShape = placed.target, placement = placed) }
        rebuild()
    }

    /** Full warp + composition, cancellable and debounced by the drag loop itself. */
    fun rebuild() {
        val state = _state.value
        val cutout = state.cutout ?: return
        val sourceShape = state.sourceShape ?: return
        job?.cancel()
        job = viewModelScope.launch {
            try {
                val (warp, composed) = withContext(Dispatchers.Default) {
                    val warp = GarmentWarper.warp(
                        source = cutout,
                        sourceBox = GarmentWarper.sourceBoxOf(cutout, sourceShape),
                        targetBox = GarmentWarper.targetBoxOf(GarmentShape.derive(state.targetShape)),
                        destWidth = state.mannequin.canvasWidth,
                        destHeight = state.mannequin.canvasHeight,
                    )
                    val body = state.body ?: MannequinRenderer.renderBody(state.mannequin)
                    val fg = if (state.showForeground) state.foreground else null
                    val composite = ImageComposer.compose(
                        width = state.mannequin.canvasWidth,
                        height = state.mannequin.canvasHeight,
                        body = body,
                        tee = warp.bitmap,
                        foreground = fg,
                        shadow = state.shadow,
                    )
                    warp to composite
                }
                _state.update {
                    it.copy(warped = warp.bitmap, composed = composed, warpMillis = warp.millis,
                        fabricCoverage = warp.fabricRetention, busy = false,
                        status = if (warp.fabricRetention < .99f)
                            "Kumaşın bir bölümü önizlemeye taşınamadı. Konumu veya boyutu düzeltin."
                        else "Kumaş önizlemesi hazır. Görsel uyumu kontrol edin.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _state.update { it.copy(busy = false, error = t.message ?: "Warp başarısız") }
            }
        }
    }

    fun export(format: GallerySaver.Format) {
        val composed = _state.value.composed ?: return
        val context = getApplication<Application>()
        viewModelScope.launch {
            try {
                val path = withContext(Dispatchers.IO) { GallerySaver.save(context, composed, format, "tshirtlab_manken") }
                _state.update { it.copy(status = "Galeriye kaydedildi: $path") }
            } catch (t: Throwable) {
                _state.update { it.copy(error = t.message ?: "Kaydedilemedi") }
            }
        }
    }

    /**
     * The bitmap the active mode edits, i.e. the *only* bitmap that mode's gestures may move.
     * `GARMENT` → the cut-out of the photographed tee; `MANNEQUIN` → the rendered body canvas.
     */
    fun activeBitmap(state: FitUiState): Bitmap? = when (state.mode) {
        FitEditMode.GARMENT -> state.cutout
        FitEditMode.MANNEQUIN -> state.body
    }

    /** The nine handles of the active mode. */
    fun activeShape(state: FitUiState): TeeShape? = when (state.mode) {
        FitEditMode.GARMENT -> state.sourceShape?.toTeeShape()
        FitEditMode.MANNEQUIN -> state.targetShape
    }

    /**
     * Switching modes is explicit and keeps both shapes: the brief asked for the two edits to be
     * separately reversible, so entering the mannequin mode must not lose the garment points.
     */
    fun switchMode(mode: FitEditMode) {
        _state.update { it.copy(mode = mode, selectedHandle = null, status = mode.hint) }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    override fun onCleared() {
        super.onCleared()
        job?.cancel()
    }
}
