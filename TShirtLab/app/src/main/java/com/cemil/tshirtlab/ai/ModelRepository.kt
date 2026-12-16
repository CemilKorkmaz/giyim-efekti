package com.cemil.tshirtlab.ai

import android.content.Context
import com.cemil.tshirtlab.core.TShirtLabException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Provides the ONNX weight files to ONNX Runtime.
 *
 * The weights are **not** committed to Git (see README). They are either
 *  - bundled in `app/src/main/assets/models/` (recommended for a Play release, big repo), or
 *  - side-loaded into the device with `adb push` into the app's `filesDir/models` (fine for a
 *    prototype on a Galaxy S25).
 *
 * Asset copies are extracted once into `filesDir/models` (mem-mappable, no 2 GB APK limit problems
 * for large files) and reused afterwards.
 */
class ModelRepository(private val context: Context) {

    data class ModelSpec(
        val fileName: String,
        val label: String,
        val approxBytes: Long,
    )

    /**
     * The human-parsing model (SCHP encoder/decoder, LIP head) used for **worn** garments.
     * Same resolution rules as the MobileSAM files: asset copy -> filesDir once, then reused.
     */
    val parsingFile: File get() = _parsingFile
    private val _parsingFile: File by lazy { resolveModel(PARSING) }

    fun parsingBytes(): Long = runCatching { parsingFile.length() }.getOrDefault(0L)
    fun parsingModelFile(): File = parsingFile

    /** This preset was tested on precisely one QDQ artifact, not any similarly named file. */
    fun verifiedResearchParser(): File {
        val file = parsingFile
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1024 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        if (file.length() != 67247236L || actual != PARSING_SHA256) {
            throw TShirtLabException("Deneysel BGR için doğrulanmış QDQ model dosyası gerekli. Eski RGB moduna dönebilirsiniz.")
        }
        return file
    }

    /** Paths of the two MobileSAM halves (encoder once per image, decoder once per tap). */
    private val _encoderFile: File by lazy { resolveModel(ENCODER) }
    private val _decoderFile: File by lazy { resolveModel(DECODER) }

    val encoderFile: File get() = _encoderFile
    val decoderFile: File get() = _decoderFile

    /** True when both files can be resolved; call [requireModels] for a user readable reason. */
    val isReady: Boolean get() = runCatching { encoderFile; decoderFile }.isSuccess

    fun requireModels() {
        encoderFile; decoderFile
    }

    private fun resolveModel(spec: ModelSpec): File {
        val modelsDir = File(context.filesDir, "models").apply { mkdirs() }
        val installed = File(modelsDir, spec.fileName)
        if (installed.isFile && installed.length() > 1_000_000L) return installed

        val memoryCopy = File(modelsDir, spec.fileName) // adb push target, same path
        if (memoryCopy.isFile && memoryCopy.length() > 1_000_000L) return memoryCopy

        return try {
            context.assets.open("models/${spec.fileName}").use { input ->
                val tmp = File(modelsDir, "${spec.fileName}.part")
                FileOutputStream(tmp).use { out -> input.copyTo(out, 1 shl 16) }
                if (tmp.length() < 1_000_000L) {
                    tmp.delete()
                    throw TShirtLabException("${spec.label} dosyası eksik veya bozuk görünüyor.")
                }
                tmp.renameTo(installed)
                installed
            }
        } catch (e: IOException) {
            throw TShirtLabException(
                "Yapay zekâ modeli bulunamadı (${spec.fileName}).\n\n" +
                    "Modeli şu klasöre kopyalayın:\n" +
                    "${modelsDir.absolutePath}\n\n" +
                    "veya derlemeden önce app/src/main/assets/models/ içine ekleyin. " +
                    "İndirme komutları README.md → “Model dosyaları” bölümünde.",
                e,
            )
        }
    }

    /** Bytes currently taken by the installed weights — shown on the benchmark panel. */
    fun installedBytes(): Long = runCatching { encoderFile.length() + decoderFile.length() }.getOrDefault(0L)

    /** Everything the app needs for the worn path; missing -> the caller shows a clear message. */
    val isParsingReady: Boolean get() = runCatching { parsingFile }.isSuccess

    companion object {
        val ENCODER = ModelSpec("mobilesam_encoder.onnx", "MobileSAM encoder", 28_016_965L)
        val DECODER = ModelSpec("mobilesam_decoder.onnx", "MobileSAM decoder", 16_541_200L)

        /**
         * INT8 **QDQ** SCHP/LIP parser (~67 MB). QDQ and not dynamic quantisation: the dynamic form
         * emits `ConvInteger`, which the Android ONNX Runtime rejects on the device
         * (`ORT_NOT_IMPLEMENTED`, measured on the emulator). See research/quantize_qdq.py.
         */
        val PARSING = ModelSpec("parsing_lip_qdq.onnx", "İnsan ayrıştırma modeli", 67_000_000L)
        const val PARSING_SHA256 = "3edc6f37e70692cb3c5cf69fdc099e6dba7f19cc7de5e4602ddbe690560763e0"
        const val ENCODER_SHA256 = "4732abd14952cacd47063de4244b5ef8a81c03f71cda0fec2376f9258918292b"
        const val DECODER_SHA256 = "178734d6d31f6f8298860b43f39b60c3c82127d34062d5793b555305445d4f10"
    }
}
