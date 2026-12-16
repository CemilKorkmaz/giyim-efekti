package com.cemil.tshirtlab.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.cemil.tshirtlab.ai.MobileSamEngine
import com.cemil.tshirtlab.ai.ModelRepository
import com.cemil.tshirtlab.ai.PromptPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.opencv.android.OpenCVLoader
import java.io.File

/** Android host adapter for a future Expo module; no JS runtime or network dependency. */
class LocalGarmentBridge(context: Context) {
    data class Point(val x: Double, val y: Double, val positive: Boolean)
    data class Extracted(
        val id: String, val cutoutUri: String, val width: Int, val height: Int,
        val bounds: GarmentExtractionEngine.Bounds, val warnings: List<String>,
    )

    private val app = context.applicationContext
    private val mutex = Mutex()
    private val session = GarmentPreviewSession(app)
    private val models by lazy { ModelRepository(app) }
    private var closed = false
    private var openCvReady = false

    /** Prompts are normalized to the upright photo, not the letterboxed preview. */
    suspend fun extractFlat(uri: String, points: List<Point>): Extracted = mutex.withLock {
        check(!closed) { "Garment bridge is closed" }
        require(points.size in 1..32 && points.any { it.positive })
        require(points.all { it.x in 0.0..1.0 && it.y in 0.0..1.0 })
        val parsed = Uri.parse(uri)
        require(parsed.scheme == "content" || parsed.scheme == "file") { "Use a local photo URI" }
        withContext(NonCancellable) {
            val photo = withContext(Dispatchers.IO) { decodeLocalPhoto(parsed) }
            try {
                val extractor = withContext(Dispatchers.IO) {
                    if (!openCvReady) {
                        check(OpenCVLoader.initLocal()) { "OpenCV could not be initialized" }
                        openCvReady = true
                    }
                    GarmentExtractionEngine(promptable = MobileSamEngine(models.encoderFile, models.decoderFile))
                }
                val cutout = extractor.use {
                    it.extractStandalone(photo, points.map { point ->
                        PromptPoint(
                            (point.x * (photo.width - 1)).toFloat(),
                            (point.y * (photo.height - 1)).toFloat(),
                            point.positive,
                        )
                    })
                }
                val handle = try {
                    session.keep(cutout)
                } catch (error: Throwable) {
                    cutout.bitmap.recycle()
                    throw error
                }
                Extracted(handle.id, handle.cutoutUri, handle.width, handle.height,
                    cutout.bounds, cutout.quality.warnings)
            } finally {
                photo.recycle()
            }
        }
    }

    suspend fun preview(id: String, mannequinId: String, shaped: Boolean) =
        session.preview(id, mannequinId, shaped)

    suspend fun release(id: String): Boolean = session.release(id)

    suspend fun close(): Unit = mutex.withLock {
        closed = true
        session.close()
        Unit
    }

    private fun decodeLocalPhoto(uri: Uri): Bitmap {
        val appCache = app.cacheDir.canonicalFile
        val suppliedFile = if (uri.scheme == "file") {
            require(uri.authority.isNullOrEmpty()) { "Use an app-cache file" }
            File(requireNotNull(uri.path)).canonicalFile.also { file ->
                require(file.toPath().startsWith(appCache.toPath()) && file.isFile) { "Use an app-cache file" }
            }
        } else {
            null
        }
        val staged = File.createTempFile("garment-source-", ".img", appCache)
        try {
            val input = suppliedFile?.inputStream() ?: app.contentResolver.openInputStream(uri)
            requireNotNull(input) { "Photo could not be opened" }.use { stream ->
                staged.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = stream.read(buffer)
                        if (read < 0) break
                        total += read
                        require(total <= 24L * 1024 * 1024) { "Photo exceeds 24 MiB" }
                        output.write(buffer, 0, read)
                    }
                }
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(staged.path, bounds)
            require(bounds.outMimeType in setOf("image/jpeg", "image/png", "image/webp")) { "Use JPEG, PNG or WebP" }
            require(bounds.outWidth > 0 && bounds.outHeight > 0 &&
                bounds.outWidth.toLong() * bounds.outHeight <= 100_000_000L) { "Unsupported photo dimensions" }
            val edge = maxOf(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (edge.toLong() > 1400L * sample) sample *= 2
            val decoded = checkNotNull(BitmapFactory.decodeFile(staged.path, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })) { "Photo could not be decoded" }
            try {
                val exif = ExifInterface(staged.path)
                val transform = Matrix().apply {
                    if (exif.isFlipped) postScale(-1f, 1f)
                    if (exif.rotationDegrees != 0) postRotate(exif.rotationDegrees.toFloat())
                }
                val upright = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, transform, true)
                if (upright !== decoded) decoded.recycle()
                val longest = maxOf(upright.width, upright.height)
                if (longest <= 1400) return upright
                try {
                    return Bitmap.createScaledBitmap(upright,
                        maxOf(1, upright.width * 1400 / longest),
                        maxOf(1, upright.height * 1400 / longest), true)
                } finally {
                    upright.recycle()
                }
            } catch (error: Throwable) {
                if (!decoded.isRecycled) decoded.recycle()
                throw error
            }
        } finally {
            staged.delete()
        }
    }
}
