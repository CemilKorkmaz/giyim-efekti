package com.cemil.tshirtlab.ai

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

enum class LogitSampling { LEGACY_ALIGN_CORNERS, OPENCV_HALF_PIXEL }

/** Pure JVM implementation invoked by the real parser. Resize logits before argmax/softmax. */
object ParserLogits {
    fun upsampleArgmax(
        logits: FloatArray,
        classes: Int,
        lowW: Int,
        lowH: Int,
        dstW: Int,
        dstH: Int,
        outClass: ByteArray,
        outConf: FloatArray,
        sampling: LogitSampling = LogitSampling.LEGACY_ALIGN_CORNERS,
    ) {
        require(classes in 1..256 && lowW > 0 && lowH > 0 && dstW > 0 && dstH > 0)
        require(logits.size.toLong() == classes.toLong() * lowW * lowH)
        require(outClass.size.toLong() == dstW.toLong() * dstH && outConf.size == outClass.size)
        val scaleX = (lowW - 1).toFloat() / max(1, dstW - 1)
        val scaleY = (lowH - 1).toFloat() / max(1, dstH - 1)
        fun position(i: Int, src: Int, dst: Int, legacyScale: Float): Float =
            if (sampling == LogitSampling.LEGACY_ALIGN_CORNERS) i * legacyScale
            else (((i + 0.5) * src / dst) - 0.5).toFloat().coerceIn(0f, (src - 1).toFloat())

        val plane = lowW * lowH
        val acc = FloatArray(classes)
        for (dy in 0 until dstH) {
            val fy = position(dy, lowH, dstH, scaleY)
            val y0 = min(lowH - 1, fy.toInt())
            val y1 = min(lowH - 1, y0 + 1)
            val wy = fy - y0
            for (dx in 0 until dstW) {
                val fx = position(dx, lowW, dstW, scaleX)
                val x0 = min(lowW - 1, fx.toInt())
                val x1 = min(lowW - 1, x0 + 1)
                val wx = fx - x0
                var best = 0
                var bestScore = -Float.MAX_VALUE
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
                var denom = 0f
                for (c in 0 until classes) denom += exp(acc[c] - bestScore)
                val idx = dy * dstW + dx
                outClass[idx] = best.toByte()
                outConf[idx] = 1f / denom
            }
        }
    }
}
