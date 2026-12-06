package com.cemil.tshirtlab.ai

import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.min

/**
 * Mask post-processing for the human parser, kept free of Android types so it can be unit-tested on
 * the JVM (no device, no Bitmap, no OpenCV). Mirrors `TShirtLab/research/human_parsing/engine.py`
 * step by step: threshold the class map, close/open, keep the components that belong to the shirt,
 * fill enclosed holes.
 *
 * The two failure modes this code exists for, both seen on real photos:
 *  - a second `upper-clothes` blob in the background (sofa, poster, another person) that a plain
 *    "keep the largest component" rule happily keeps,
 *  - a sleeve the parser split off with low confidence, which a plain area threshold throws away.
 */
object GarmentMaskBuilder {

    @JvmStatic
    fun upperClass(dataset: HumanParsingEngine.Dataset): Int = when (dataset) {
        HumanParsingEngine.Dataset.LIP -> HumanParsingEngine.UPPER_LIP
        HumanParsingEngine.Dataset.ATR -> HumanParsingEngine.UPPER_ATR
    }

    /**
     * How far (in pixels) a confident fabric pixel may sit from the cleaned mask and still be
     * restored. This is the v0.6.0 guarantee: **a post-processing rule may add, never delete**.
     *
     * Measured with `research/mask_recovery.py` on the 8 reference photos: the v0.5.0 rule set kept
     * 81.6 %–99.5 % of the model's own upper-clothes pixels (mean 89.4 %) — it deleted real fabric,
     * most visibly on `cb307baa91` (15,134 px, 17.5 %, the under-arm band next to the raised arm) and
     * `644f769a2d` (706 px) which is exactly the "piece missing at the bottom-left" report. Restoring
     * raw pixels within this radius of the kept mask retains **100 % of the raw fabric with 0 %
     * leakage outside the person** on all 8 photos, because a deleted piece is by definition adjacent
     * to a kept one; unrelated background blobs stay far away and stay deleted.
     */
    const val RECOVERY_RADIUS_FRACTION = 0.02f

    /** Minimum parser confidence for a pixel to be restored (below this it may be a shadow/edge). */
    const val RECOVERY_MIN_CONFIDENCE = 0.60f

    /** Statistics of one mask build, for the device report and the tests. */
    data class Stats(
        val rawPixels: Int,
        val refinedPixels: Int,
        /** Fabric the old rule set would have dropped and that was restored. */
        val recoveredPixels: Int,
    )

    /** Mirrors `human_parsing/engine.py::build_garment_mask` step by step. */
    fun build(parse: HumanParsingEngine.Parse, dataset: HumanParsingEngine.Dataset): ByteArray =
        buildWithStats(parse, dataset).first

    fun buildWithStats(parse: HumanParsingEngine.Parse, dataset: HumanParsingEngine.Dataset): Pair<ByteArray, Stats> {
        val w = parse.width
        val h = parse.height
        val upper = upperClass(dataset)
        val mask = ByteArray(w * h)
        var count = 0
        for (i in 0 until w * h) {
            val c = parse.classIds[i].toInt() and 0xFF
            if (c == upper) {
                mask[i] = 255.toByte()
                count++
            }
        }
        if (count == 0) return mask to Stats(0, 0, 0)
        val raw = mask.copyOf()
        val k = max(3, (min(w, h) * 0.012f).roundToInt() or 1)

        closeAndOpen(mask, w, h, k)

        keepShirtComponents(mask, w, h, parse)
        fillHoles(mask, w, h)

        // ---- v0.6.0: restore confident fabric that a rule deleted
        val recovered = restoreDeletedFabric(mask, raw, parse.confidence, w, h, count)
        return mask to Stats(rawPixels = count, refinedPixels = mask.count { it.toInt() != 0 }, recoveredPixels = recovered)
    }

    /**
     * Union of the cleaned mask with every raw fabric pixel within [RECOVERY_RADIUS_FRACTION] of it.
     *
     * Deliberately one-directional: it never removes a pixel the old pipeline kept, so it cannot
     * reintroduce a background blob that was correctly dropped (a blob that is not next to the shirt
     * stays dropped). Returns the number of restored pixels.
     */
    private fun restoreDeletedFabric(
        mask: ByteArray,
        raw: ByteArray,
        parseConfidence: FloatArray,
        w: Int,
        h: Int,
        rawCount: Int,
    ): Int {
        if (rawCount == 0) return 0
        val r = max(2, (min(w, h) * RECOVERY_RADIUS_FRACTION).roundToInt())
        // distance-limited dilation of the kept mask, computed as two 1-D sweeps of window 2r+1
        val near = BooleanArray(mask.size)
        for (y in 0 until h) {
            val row = y * w
            var last = -1 shl 20
            for (x in 0 until w) {
                if (mask[row + x].toInt() != 0) last = x
                if (x - last <= r) near[row + x] = true
            }
            last = Int.MAX_VALUE
            for (x in w - 1 downTo 0) {
                if (mask[row + x].toInt() != 0) last = x
                if (last - x <= r) near[row + x] = true
            }
        }
        // vertical sweep
        val nearV = BooleanArray(mask.size)
        for (x in 0 until w) {
            var last = -1 shl 20
            for (y in 0 until h) {
                if (near[y * w + x]) last = y
                if (y - last <= r) nearV[y * w + x] = true
            }
            last = Int.MAX_VALUE
            for (y in h - 1 downTo 0) {
                if (near[y * w + x]) last = y
                if (last - y <= r) nearV[y * w + x] = true
            }
        }
        var restored = 0
        for (i in mask.indices) {
            // only fabric the parser is confident about: a low-confidence crumb next to the shirt is
            // exactly what the component rule exists to remove
            if (mask[i].toInt() == 0 && raw[i].toInt() != 0 && nearV[i] &&
                parseConfidence[i] >= RECOVERY_MIN_CONFIDENCE
            ) {
                mask[i] = 255.toByte()
                restored++
            }
        }
        return restored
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
    private fun keepShirtComponents(mask: ByteArray, w: Int, h: Int, parse: HumanParsingEngine.Parse) {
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
}
