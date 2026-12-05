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

    /** Mirrors `human_parsing/engine.py::build_garment_mask` step by step. */
    fun build(parse: HumanParsingEngine.Parse, dataset: HumanParsingEngine.Dataset): ByteArray {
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
