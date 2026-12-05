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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Worn-garment extraction with a **real human-parsing model** (SCHP-style encoder/decoder exported
 * to ONNX, LIP 20-class head).
 *
 * This is the only thing allowed to decide *what is a t-shirt* on a worn photo. The old
 * percentage/skin-colour heuristics are gone: they cannot tell a white tee from a white wall, and
 * that is exactly what the device reports complained about.
 *
 * Graph (see `TShirtLab/docs/model-verification.md`):
 *   input  : `input.1` float32 [1,3,473,473], RGB, (x/255 - 0.5)/0.5, squashed (aspect not kept —
 *            this is how the LIP model was trained)
 *   outputs: `1658` [1,20,119,119], `1739` [1,20,119,119], `1734` [1,2,119,119]
 *            The parser emits its class logits at 1/4 resolution; we take the last 20-class tensor
 *            (`1739`, the fused head), bilinearly upsample **the logits**, softmax and only then
 *            argmax. Argmax-first is what produced the blocky 119x119 stair-steps in the first
 *            reference run.
 *
 * Two passes, like the desktop reference and like production SCHP deployments:
 *   1. parse the whole photo to find *where the person is* (used as a cheap person detector),
 *   2. re-parse a padded crop so the shirt covers most of the 473x473 input.
 * Without step 2 a person occupying 20 % of the frame is parsed at ~90 px tall and the collar,
 * sleeve edges and hem come out as mush.
 *
 * Everything here is UI-independent: the caller gets a mask, a class map and honest diagnostics.
 */
class HumanParsingEngine(
    private val modelFile: File,
    private val options: EngineOptions = EngineOptions(),
) : AutoCloseable {

    data class EngineOptions(
        val numThreads: Int = 4,
        val useXnnpack: Boolean = true,
        /** Class ids of the garment we extract, per label set. */
        val dataset: Dataset = Dataset.LIP,
    )

    enum class Dataset(val labelCount: Int) {
        /** 20 classes + background; upper-clothes = 5. */
        LIP(20),

        /** 18 classes; upper-clothes = 4. */
        ATR(18),
    }

    /** Output of one parse: class ids per pixel plus the winning-class confidence. */
    class Parse(
        val width: Int,
        val height: Int,
        val classIds: ByteArray,
        val confidence: FloatArray,
        val crop: IntArray?,   // x0, y0, x1, y1 of the second pass, null when a single pass was enough
    ) {
        fun classAt(x: Int, y: Int): Int = classIds[y * width + x].toInt() and 0xFF
    }

    data class Quality(
        val warnings: List<String>,
        val garmentType: String,
        val areaFraction: Float,
        val meanConfidence: Float,
        val classesPresent: List<String>,
        val passCount: Int,
    )

    data class MaskResult(
        val mask: ByteArray,      // 0 / 255, width * height
        val width: Int,
        val height: Int,
        val parse: Parse,
        val quality: Quality,
    )

    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var inputName: String = "input.1"
    private var logitsOutputIndex: Int = -1
    private val inputSize = INPUT_SIZE

    val displayName: String = "SCHP human parsing · ${options.dataset} (ONNX Runtime, CPU)"

    // ------------------------------------------------------------------ model lifecycle

    suspend fun load(onProgress: (WorkProgress) -> Unit = {}) = withContext(Dispatchers.IO) {
        if (session != null) return@withContext
        onProgress(WorkProgress.Preparing("İnsan ayrıştırma modeli yükleniyor…"))
        try {
            val environment = OrtEnvironment.getEnvironment()
            env = environment
            val so = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(options.numThreads)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                if (options.useXnnpack) {
                    runCatching {
                        addXnnpack(mapOf("intra_op_num_threads" to options.numThreads.toString()))
                    }.onFailure { Log.w(TAG, "XNNPACK eklenemedi: ${it.message}") }
                }
            }
            val s = environment.createSession(modelFile.absolutePath, so)
            session = s
            inputName = s.inputNames.first()
            // Choose the 20-class (or 18-class) logits tensor; the model also exposes an edge head.
            val shape = s.inputInfo[inputName]!!.info as ai.onnxruntime.TensorInfo
            val inShape = shape.shape
            require(inShape[2].toInt() == inputSize && inShape[3].toInt() == inputSize) {
                "model input ${inShape.toList()} is not [$DIM_BATCH,3,$inputSize,$inputSize]"
            }
            logitsOutputIndex = pickLogitsOutput(s)
            Log.i(
                TAG,
                "parsing model ready inputs=${s.inputNames} outputs=${s.outputNames} " +
                    "logitsIndex=$logitsOutputIndex labels=${options.dataset}",
            )
        } catch (t: Throwable) {
            close()
            throw TShirtLabException(
                "Ayrıştırma modeli yüklenemedi: ${t.message ?: t::class.java.simpleName}",
                t,
            )
        }
    }

    private fun pickLogitsOutput(s: OrtSession): Int {
        val wanted = options.dataset.labelCount
        s.outputInfo.entries.forEachIndexed { i, (name, info) ->
            val t = info.info as? ai.onnxruntime.TensorInfo ?: return@forEachIndexed
            val shape = t.shape
            Log.i(TAG, "output[$i] $name ${shape.toList()} ${t.type}")
            if (shape.size == 4 && shape[1] == wanted.toLong()) {
                // the fused/refined head is last in the SCHP export
                if (logitsOutputIndex < 0 || i > logitsOutputIndex) logitsOutputIndex = i
            }
        }
        if (logitsOutputIndex < 0) {
            throw TShirtLabException("Modelde ${wanted} sınıflı çıktı bulunamadı: ${s.outputInfo.keys}")
        }
        return logitsOutputIndex
    }

    override fun close() {
        runCatching { session?.close() }
        session = null
    }

    // ------------------------------------------------------------------ public API

    /**
     * Full worn-garment extraction: two-pass parse, mask refinement, quality report.
     * Pure computation; safe to call off the main thread (it switches internally).
     */
    suspend fun extract(bitmap: Bitmap): MaskResult = withContext(Dispatchers.Default) {
        val first = runParse(bitmap)
        val cropped = cropToPerson(bitmap, first)
        val parse = if (cropped != null) runParse(cropped.second).remap(cropped.first, bitmap.width, bitmap.height) else first
        val passes = if (cropped != null) 2 else 1
        val mask = buildMask(parse)
        val quality = quality(parse, mask, passes)
        MaskResult(mask, bitmap.width, bitmap.height, parse, quality)
    }

    // ------------------------------------------------------------------ inference

    private fun runParse(bitmap: Bitmap): Parse {
        val s = session ?: throw TShirtLabException("Model henüz yüklenmedi.")
        val environment = env ?: throw TShirtLabException("ONNX Runtime hazır değil.")
        val w = bitmap.width
        val h = bitmap.height

        val input = FloatArray(3 * inputSize * inputSize)
        fillInput(bitmap, input)

        var logits = FloatArray(0)
        var classCount = 0
        var lowW = 0
        var lowH = 0
        OnnxTensor.createTensor(
            environment,
            FloatBuffer.wrap(input),
            longArrayOf(DIM_BATCH, DIM_CHANNELS, inputSize.toLong(), inputSize.toLong()),
        ).use { tensor ->
            s.run(mapOf(inputName to tensor)).use { result ->
                val out = result[logitsOutputIndex] as OnnxTensor
                val shape = out.info.shape
                classCount = shape[1].toInt()
                lowH = shape[2].toInt()
                lowW = shape[3].toInt()
                logits = FloatArray(classCount * lowH * lowW)
                out.floatBuffer.get(logits)
            }
        }

        val classIds = ByteArray(w * h)
        val conf = FloatArray(w * h)
        upsampleArgmax(logits, classCount, lowW, lowH, w, h, classIds, conf)
        return Parse(w, h, classIds, conf, null)
    }

    /** Squash-resize to 473x473 RGB and normalise to [-1, 1]; matches the Python reference exactly. */
    private fun fillInput(src: Bitmap, out: FloatArray) {
        val scaled = if (src.width == inputSize && src.height == inputSize) {
            src
        } else {
            Bitmap.createScaledBitmap(src, inputSize, inputSize, true)
        }
        val pixels = IntArray(inputSize * inputSize)
        scaled.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)
        val plane = inputSize * inputSize
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            out[i] = r / 127.5f - 1f
            out[plane + i] = g / 127.5f - 1f
            out[2 * plane + i] = b / 127.5f - 1f
        }
        if (scaled !== src) scaled.recycle()
    }

    /**
     * Bilinear upsample of every class channel to the photo size, softmax over channels, argmax.
     * Kept separate from [runParse] so the Python twin and a unit test can both call it.
     */
    private fun upsampleArgmax(
        logits: FloatArray,
        classes: Int,
        lowW: Int,
        lowH: Int,
        dstW: Int,
        dstH: Int,
        outClass: ByteArray,
        outConf: FloatArray,
    ) {
        val scaleX = (lowW - 1).toFloat() / max(1, dstW - 1)
        val scaleY = (lowH - 1).toFloat() / max(1, dstH - 1)
        val plane = lowW * lowH
        val acc = FloatArray(classes)
        for (dy in 0 until dstH) {
            val fy = dy * scaleY
            val y0 = min(lowH - 1, fy.toInt())
            val y1 = min(lowH - 1, y0 + 1)
            val wy = fy - y0
            for (dx in 0 until dstW) {
                val fx = dx * scaleX
                val x0 = min(lowW - 1, fx.toInt())
                val x1 = min(lowW - 1, x0 + 1)
                val wx = fx - x0
                var best = 0
                var bestScore = -Float.MAX_VALUE
                var sum = 0f
                for (c in 0 until classes) {
                    val base = c * plane
                    val top = logits[base + y0 * lowW + x0] * (1 - wx) + logits[base + y0 * lowW + x1] * wx
                    val bot = logits[base + y1 * lowW + x0] * (1 - wx) + logits[base + y1 * lowW + x1] * wx
                    val v = top * (1 - wy) + bot * wy
                    acc[c] = v
                    if (v > bestScore) {
                        bestScore = v
                        best = c
                    }
                }
                // softmax for the confidence value only (argmax is unchanged by the normalisation)
                var denom = 0f
                for (c in 0 until classes) denom += kotlin.math.exp(acc[c] - bestScore)
                val idx = dy * dstW + dx
                outClass[idx] = best.toByte()
                outConf[idx] = 1f / denom
            }
        }
    }

    /**
     * First pass -> bounding box of the person, padded by 8 %.
     * @return Pair(cropRect, croppedBitmap) or null when the person already fills the frame.
     */
    private fun cropToPerson(bitmap: Bitmap, first: Parse): Pair<IntArray, Bitmap>? {
        var minX = Int.MAX_VALUE
        var minY = Int.MAX_VALUE
        var maxX = -1
        var maxY = -1
        var body = 0
        for (y in 0 until first.height) {
            val row = y * first.width
            for (x in 0 until first.width) {
                if (first.classIds[row + x].toInt() != 0) {
                    body++
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (body < (first.width * first.height) / 200) return null      // <0.5 %: nobody found
        val padX = (abs(maxX - minX) * 0.08f).roundToInt() + 4
        val padY = (abs(maxY - minY) * 0.08f).roundToInt() + 4
        val x0 = max(0, minX - padX)
        val y0 = max(0, minY - padY)
        val x1 = min(bitmap.width, maxX + padX + 1)
        val y1 = min(bitmap.height, maxY + padY + 1)
        val cw = x1 - x0
        val ch = y1 - y0
        if (cw < 32 || ch < 32) return null
        if (cw.toLong() * ch > 0.92 * bitmap.width * bitmap.height) return null
        val crop = Bitmap.createBitmap(bitmap, x0, y0, cw, ch)
        return Pair(intArrayOf(x0, y0, x1, y1), crop)
    }

    private fun Parse.remap(rect: IntArray, fullW: Int, fullH: Int): Parse {
        val ids = ByteArray(fullW * fullH)
        val conf = FloatArray(fullW * fullH)
        val x0 = rect[0]
        val y0 = rect[1]
        for (y in 0 until height) {
            val ty = y + y0
            if (ty >= fullH) break
            System.arraycopy(classIds, y * width, ids, ty * fullW + x0, min(width, fullW - x0))
            System.arraycopy(this.confidence, y * width, conf, ty * fullW + x0, min(width, fullW - x0))
        }
        return Parse(fullW, fullH, ids, conf, rect)
    }

    // ------------------------------------------------------------------ mask building

    /** Mirrors `human_parsing/engine.py::build_garment_mask` step by step. */
    internal fun buildMask(parse: Parse): ByteArray {
        val w = parse.width
        val h = parse.height
        val upper = if (options.dataset == Dataset.LIP) UPPER_LIP else UPPER_ATR
        val mask = ByteArray(w * h)
        var count = 0
        for (i in 0 until w * h) {
            val c = parse.classIds[i].toInt() and 0xFF
            if (c == upper) {
                mask[i] = 255.toByte()
                count++
            }
        }
        if (count == 0) return mask
        val k = max(3, (min(w, h) * 0.012f).roundToInt() or 1)

        closeAndOpen(mask, w, h, k)

        keepShirtComponents(mask, w, h, parse)
        fillHoles(mask, w, h)
        return mask
    }

    private fun closeAndOpen(mask: ByteArray, w: Int, h: Int, k: Int) {
        // separable square dilation then erosion (close), then a smaller open; a square kernel is
        // close enough to the disc used on the desktop and runs in O(n) per pass.
        dilate(mask, w, h, k / 2)
        erode(mask, w, h, k / 2)
        val o = max(1, k / 4)
        erode(mask, w, h, o)
        dilate(mask, w, h, o)
    }

    private fun dilate(mask: ByteArray, w: Int, h: Int, r: Int) {
        if (r <= 0) return
        val tmp = ByteArray(mask.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var on = false
                var xx = max(0, x - r)
                val xe = min(w - 1, x + r)
                while (xx <= xe) {
                    if (mask[row + xx].toInt() != 0) {
                        on = true
                        break
                    }
                    xx++
                }
                tmp[row + x] = if (on) 255.toByte() else 0
            }
        }
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var on = false
                var yy = max(0, y - r)
                val ye = min(h - 1, y + r)
                while (yy <= ye) {
                    if (tmp[yy * w + x].toInt() != 0) {
                        on = true
                        break
                    }
                    yy++
                }
                mask[row + x] = if (on) 255.toByte() else 0
            }
        }
    }

    private fun erode(mask: ByteArray, w: Int, h: Int, r: Int) {
        if (r <= 0) return
        val tmp = ByteArray(mask.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var on = true
                var xx = max(0, x - r)
                val xe = min(w - 1, x + r)
                while (xx <= xe) {
                    if (mask[row + xx].toInt() == 0) {
                        on = false
                        break
                    }
                    xx++
                }
                tmp[row + x] = if (on) 255.toByte() else 0
            }
        }
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var on = true
                var yy = max(0, y - r)
                val ye = min(h - 1, y + r)
                while (yy <= ye) {
                    if (tmp[yy * w + x].toInt() == 0) {
                        on = false
                        break
                    }
                    yy++
                }
                mask[row + x] = if (on) 255.toByte() else 0
            }
        }
    }

    /**
     * Drops background blobs that the parser also labelled `upper-clothes` (sofa, poster, a second
     * person) and low-confidence crumbs: a component survives when it sits on the body silhouette
     * and is either confident (>=0.75) or big. Falls back to the largest component so the user never
     * gets an empty mask out of a threshold.
     */
    private fun keepShirtComponents(mask: ByteArray, w: Int, h: Int, parse: Parse) {
        val labels = IntArray(mask.size) { -1 }
        val areas = ArrayList<Int>()
        val stack = IntArray(mask.size)
        var next = 0
        for (start in mask.indices) {
            if (mask[start].toInt() == 0 || labels[start] >= 0) continue
            val id = next++
            var sp = 0
            stack[sp++] = start
            labels[start] = id
            var area = 0
            while (sp > 0) {
                val p = stack[--sp]
                area++
                val x = p % w
                val y = p / w
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= h) continue
                    for (dx in -1..1) {
                        val nx = x + dx
                        if (nx < 0 || nx >= w) continue
                        val q = ny * w + nx
                        if (mask[q].toInt() != 0 && labels[q] < 0) {
                            labels[q] = id
                            stack[sp++] = q
                        }
                    }
                }
            }
            areas.add(area)
        }
        if (next <= 1) return
        val minArea = (mask.size * 0.0015f).roundToInt()
        val body = BooleanArray(mask.size) { i ->
            val x = i % w
            val y = i / w
            // closed 3*k disc, approximated by sampling a small neighbourhood
            var on = false
            val r = max(2, (min(w, h) * 0.018f).roundToInt())
            loop@ for (dy in -r..r) {
                val ny = y + dy
                if (ny < 0 || ny >= h) continue
                for (dx in -r..r) {
                    val nx = x + dx
                    if (nx < 0 || nx >= w) continue
                    if ((parse.classIds[ny * w + nx].toInt() and 0xFF) != 0) {
                        on = true
                        break@loop
                    }
                }
            }
            on
        }
        val biggest = areas.maxOrNull() ?: 0
        val keep = BooleanArray(next)
        for (id in 0 until next) {
            if (areas[id] < minArea) continue
            var sumConf = 0f
            var onBody = 0
            var n = 0
            for (i in mask.indices) {
                if (labels[i] != id) continue
                sumConf += parse.confidence[i]
                if (body[i]) onBody++
                n++
            }
            if (n == 0) continue
            val conf = sumConf / n
            val onBodyFrac = onBody.toFloat() / n
            if (onBodyFrac < 0.60f) continue
            if (conf < 0.75f && areas[id] < biggest * 0.5f) continue
            keep[id] = true
        }
        var kept = false
        for (i in mask.indices) {
            val id = labels[i]
            if (id >= 0 && keep[id]) kept = true else if (id >= 0) mask[i] = 0
        }
        if (!kept) {
            val best = areas.indices.maxByOrNull { areas[it] } ?: return
            for (i in mask.indices) if (labels[i] >= 0 && labels[i] != best) mask[i] = 0
        }
    }

    /** Fills enclosed background holes (fold shadows, dark prints) — up to 2 % of the frame each. */
    private fun fillHoles(mask: ByteArray, w: Int, h: Int) {
        val seen = BooleanArray(mask.size)
        val stack = IntArray(mask.size)
        val holes = ArrayList<Int>()
        val limit = (mask.size * 0.02f).roundToInt()
        for (start in mask.indices) {
            if (mask[start].toInt() != 0 || seen[start]) continue
            var sp = 0
            stack[sp++] = start
            seen[start] = true
            holes.clear()
            var touchesBorder = false
            var closed = true
            while (sp > 0) {
                val p = stack[--sp]
                holes.add(p)
                val x = p % w
                val y = p / w
                if (x == 0 || y == 0 || x == w - 1 || y == h - 1) touchesBorder = true
                if (holes.size > limit) {
                    closed = false
                    break
                }
                if (x > 0 && !seen[p - 1] && mask[p - 1].toInt() == 0) {
                    seen[p - 1] = true; stack[sp++] = p - 1
                }
                if (x < w - 1 && !seen[p + 1] && mask[p + 1].toInt() == 0) {
                    seen[p + 1] = true; stack[sp++] = p + 1
                }
                if (y > 0 && !seen[p - w] && mask[p - w].toInt() == 0) {
                    seen[p - w] = true; stack[sp++] = p - w
                }
                if (y < h - 1 && !seen[p + w] && mask[p + w].toInt() == 0) {
                    seen[p + w] = true; stack[sp++] = p + w
                }
            }
            if (closed && !touchesBorder) for (p in holes) mask[p] = 255.toByte()
        }
    }

    private fun quality(parse: Parse, mask: ByteArray, passes: Int): Quality {
        var on = 0
        var conf = 0f
        for (i in mask.indices) {
            if (mask[i].toInt() != 0) {
                on++
                conf += parse.confidence[i]
            }
        }
        val area = on.toFloat() / mask.size
        val meanConf = if (on > 0) conf / on else 0f
        val present = HashMap<Int, Int>()
        parse.classIds.forEach { present[it.toInt() and 0xFF] = (present[it.toInt() and 0xFF] ?: 0) + 1 }
        val names = present.keys.sorted().map { labelName(it) }
        val warnings = ArrayList<String>()
        if (area < 0.015f) warnings += "Tişört alanı fotoğrafın yalnızca %${(area * 100).roundToInt()} kadarı — tişört bulunamadı"
        if (area > 0.60f) warnings += "Maske fotoğrafın %${(area * 100).roundToInt()} kısmını kaplıyor — arka plan karışmış olabilir"
        if (on > 0 && meanConf < 0.55f) warnings += "Maske içinde model güveni düşük (${"%.2f".format(meanConf)})"
        val face = if (options.dataset == Dataset.LIP) FACE_LIP else FACE_ATR
        var faceInMask = 0
        for (i in mask.indices) {
            if (mask[i].toInt() != 0 && (parse.classIds[i].toInt() and 0xFF) == face) faceInMask++
        }
        if (on > 0 && faceInMask > on * 0.25f) warnings += "Maskede yüz pikseli baskın — tişört yerine yüz seçilmiş"
        val notTee = if (options.dataset == Dataset.LIP) NOT_TEE_LIP else NOT_TEE_ATR
        var other = 0
        parse.classIds.forEach { if ((it.toInt() and 0xFF) in notTee) other++ }
        val type = if (other > max(on * 1.2f, mask.size * 0.03f)) "not-tshirt" else "tshirt"
        if (type == "not-tshirt") warnings += "Giysi tişört değil (elbise/palto) görünüyor"
        return Quality(warnings, type, area, meanConf, names, passes)
    }

    companion object {
        private const val TAG = "HumanParsing"
        const val INPUT_SIZE = 473
        private const val DIM_BATCH = 1L
        private const val DIM_CHANNELS = 3L

        const val UPPER_LIP = 5
        const val UPPER_ATR = 4
        private const val FACE_LIP = 13
        private const val FACE_ATR = 11
        private val NOT_TEE_LIP = intArrayOf(6, 7, 10)
        private val NOT_TEE_ATR = intArrayOf(7)

        private val LIP = arrayOf(
            "background", "hat", "hair", "glove", "sunglasses", "upper-clothes", "dress", "coat",
            "socks", "pants", "jumpsuits", "scarf", "skirt", "face", "left-arm", "right-arm",
            "left-leg", "right-leg", "left-shoe", "right-shoe",
        )
        private val ATR = arrayOf(
            "background", "hat", "hair", "sunglasses", "upper-clothes", "skirt", "pants", "dress",
            "belt", "left-shoe", "right-shoe", "face", "left-leg", "right-leg", "left-arm",
            "right-arm", "bag", "scarf",
        )

        fun labels(dataset: Dataset): Array<String> = if (dataset == Dataset.LIP) LIP else ATR
    }

    private fun labelName(id: Int): String {
        val table = labels(options.dataset)
        return table.getOrElse(id) { "class-$id" }
    }
}
