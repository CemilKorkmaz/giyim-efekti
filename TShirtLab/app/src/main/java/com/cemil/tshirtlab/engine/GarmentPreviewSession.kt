package com.cemil.tshirtlab.engine

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.cemil.tshirtlab.mannequin.Mannequins
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.util.UUID

/**
 * App-private Android session for a JS bridge. A successful [keep] transfers bitmap
 * ownership to this session. Calls are serialized; release only after JS is done
 * with the returned files. Process death invalidates every handle.
 */
class GarmentPreviewSession(context: Context) {
    data class Handle(val id: String, val cutoutUri: String, val width: Int, val height: Int)
    sealed interface Preview {
        data class Blocked(val reasons: List<String>) : Preview
        data class Ready(val imageUri: String, val coverage: Float, val warnings: List<String>) : Preview
    }

    private data class Entry(
        val cutout: GarmentExtractionEngine.Cutout,
        val directory: File,
        val results: MutableMap<Pair<String, Boolean>, Preview.Ready> = mutableMapOf(),
    )

    private val cache = context.applicationContext.cacheDir
    private val mutex = Mutex()
    private val entries = mutableMapOf<String, Entry>()
    private val engine = GarmentPreviewEngine()
    private var root: File? = null
    private var closed = false

    suspend fun keep(cutout: GarmentExtractionEngine.Cutout): Handle = mutex.withLock {
        check(!closed) { "Preview session is closed" }
        check(entries.size < 2) { "Release an existing cutout before keeping another" }
        require(!cutout.bitmap.isRecycled && cutout.width in 1..1400 && cutout.height in 1..1400)
        require(cutout.bitmap.width == cutout.width && cutout.bitmap.height == cutout.height)
        require(cutout.mask.size == cutout.width * cutout.height)
        require(entries.values.none { it.cutout.bitmap === cutout.bitmap }) { "Bitmap is already owned" }

        val id = UUID.randomUUID().toString()
        val directory = withContext(NonCancellable) {
            withContext(Dispatchers.IO) {
                val parent = root ?: Files.createTempDirectory(cache.toPath(), "garment-preview-").toFile()
                    .also { root = it }
                File(parent, id).also { child ->
                    check(child.mkdir()) { "Cannot create private preview directory" }
                    try {
                        writePng(cutout.bitmap, File(child, "cutout.png"))
                    } catch (error: Throwable) {
                        child.deleteRecursively()
                        throw error
                    }
                }
            }
        }
        entries[id] = Entry(cutout, directory)
        Handle(id, Uri.fromFile(File(directory, "cutout.png")).toString(), cutout.width, cutout.height)
    }

    suspend fun preview(id: String, mannequinId: String, shaped: Boolean): Preview = mutex.withLock {
        check(!closed) { "Preview session is closed" }
        val entry = requireNotNull(entries[id]) { "Unknown or released cutout" }
        require(Mannequins.ALL.any { it.id == mannequinId }) { "Unknown mannequin ID" }
        val key = mannequinId to shaped
        entry.results[key]?.let { cached ->
            if (File(entry.directory, "$mannequinId-$shaped.png").isFile) return@withLock cached
            entry.results.remove(key)
        }
        withContext(NonCancellable) {
            when (val result = engine.preview(entry.cutout, mannequinId, shaped)) {
                is GarmentPreviewEngine.Outcome.Blocked -> Preview.Blocked(result.reasons)
                is GarmentPreviewEngine.Outcome.Ready -> {
                    val fit = result.fit
                    try {
                        // At most one file for each of the six IDs and two fitting modes.
                        val file = File(entry.directory, "$mannequinId-$shaped.png")
                        withContext(Dispatchers.IO) { writePng(fit.composed, file) }
                        Preview.Ready(Uri.fromFile(file).toString(), fit.fabricRetention, fit.warnings)
                            .also { entry.results[key] = it }
                    } finally {
                        fit.warped.recycle()
                        fit.composed.recycle()
                    }
                }
            }
        }
    }

    suspend fun release(id: String): Boolean = mutex.withLock {
        val entry = entries.remove(id) ?: return@withLock false
        entry.cutout.bitmap.recycle()
        withContext(Dispatchers.IO + NonCancellable) { entry.directory.deleteRecursively() }
        true
    }

    suspend fun close() = mutex.withLock {
        if (!closed) {
            closed = true
            entries.values.forEach { it.cutout.bitmap.recycle() }
            entries.clear()
            withContext(Dispatchers.IO + NonCancellable) { root?.deleteRecursively() }
        }
    }

    private fun writePng(bitmap: Bitmap, file: File) {
        // The input/fit is immutable for a handle and option pair; never rewrite a live URI.
        if (file.isFile) return
        val temporary = File(file.parentFile, file.name + ".tmp")
        try {
            temporary.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            check(temporary.renameTo(file)) { "Cannot publish private preview image" }
        } finally {
            temporary.delete()
        }
    }
}
