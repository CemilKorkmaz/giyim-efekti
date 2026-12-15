package com.cemil.tshirtlab.ai

/** Explicit tensor channel order. This does not change the model weights or image resize. */
enum class ParserChannelOrder { RGB, BGR }

/** Pure JVM packing used by the real Android parser, independent of Bitmap and ONNX Runtime. */
object ParserInputChannels {
    fun pack(pixels: IntArray, out: FloatArray, order: ParserChannelOrder) {
        val plane = pixels.size
        require(out.size.toLong() == 3L * plane) { "Invalid tensor output length" }
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            val first = if (order == ParserChannelOrder.RGB) r else b
            val third = if (order == ParserChannelOrder.RGB) b else r
            out[i] = first / 127.5f - 1f
            out[plane + i] = g / 127.5f - 1f
            out[2 * plane + i] = third / 127.5f - 1f
        }
    }
}
