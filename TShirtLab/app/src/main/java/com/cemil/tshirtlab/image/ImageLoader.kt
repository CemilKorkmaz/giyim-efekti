package com.cemil.tshirtlab.image

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.cemil.tshirtlab.core.TShirtLabException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Immutable description of the photo the user picked.
 *
 * @param uri       original content:// uri (kept for re-decoding, never uploaded)
 * @param localCopy an app-private copy so later stages do not depend on the picker grant
 * @param width     width in pixels *after* EXIF rotation is applied
 * @param height    height in pixels *after* EXIF rotation is applied
 * @param byteSize  size of the original file in bytes
 * @param rotationDegrees EXIF orientation resolved to 0/90/180/270
 * @param mimeType  as reported by the content resolver
 */
data class LoadedImage(
    val uri: Uri,
    val localCopy: File,
    val width: Int,
    val height: Int,
    val byteSize: Long,
    val rotationDegrees: Int,
    val mimeType: String?,
) {
    val aspectRatio: Float get() = width.toFloat() / height.toFloat()
    val megapixels: Float get() = (width.toLong() * height) / 1_000_000f
}

data class DecodeRequest(
    /** Longest edge of the decoded bitmap, in pixels. Original aspect ratio is preserved. */
    val maxEdge: Int,
    /** Never upscale beyond the file's own resolution. */
    val allowUpscale: Boolean = false,
)

/**
 * Decodes gallery photos safely:
 *  - never loads a full 50 MP bitmap unless asked (inSampleSize + RGB_565 for previews),
 *  - applies the EXIF orientation so portrait photos are not sideways,
 *  - is OOM tolerant (falls back to a smaller sample size and throws a readable error).
 */
object ImageLoader {

    const val MAX_FULL_EDGE = 4096 // ~16 MP kept for the final cut-out
    const val MAX_PREVIEW_EDGE = 1600

    /** Copies the picked document into the app cache and reads its metadata. */
    fun importFrom(resolver: ContentResolver, uri: Uri, cacheDir: File): LoadedImage {
        val mime = resolver.getType(uri)
        val dir = File(cacheDir, "picked").apply { mkdirs() }
        val copy = File(dir, "source_${System.currentTimeMillis()}.img")
        val size = try {
            resolver.openInputStream(uri).use { input ->
                input ?: throw IOException("Görsel akışı açılamadı")
                FileOutputStream(copy).use { output -> input.copyTo(output) }
            }
            copy.length()
        } catch (e: IOException) {
            throw TShirtLabException("Seçilen fotoğraf okunamadı.", e)
        }
        if (size <= 0L) throw TShirtLabException("Seçilen dosya boş görünüyor.")

        val bounds = readBounds(copy)
        if (bounds.first <= 0 || bounds.second <= 0) {
            throw TShirtLabException("Bu dosya desteklenen bir fotoğraf değil (JPEG/PNG/WEBP olmalı).")
        }
        val rotation = readExifRotation(copy)
        val rotated = rotation == 90 || rotation == 270
        return LoadedImage(
            uri = uri,
            localCopy = copy,
            width = if (rotated) bounds.second else bounds.first,
            height = if (rotated) bounds.first else bounds.second,
            byteSize = size,
            rotationDegrees = rotation,
            mimeType = mime,
        )
    }

    fun readBounds(file: File): Pair<Int, Int> {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        return opts.outWidth to opts.outHeight
    }

    fun readExifRotation(file: File): Int = try {
        when (
            ExifInterface(file.absolutePath)
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        ) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (_: IOException) {
        0
    }

    /**
     * Decodes [image] so that its longest edge is at most [DecodeRequest.maxEdge] and the result is
     * upright. Returns an ARGB_8888 bitmap (alpha matters for the cut-out pipeline).
     */
    fun decode(image: LoadedImage, request: DecodeRequest): Bitmap {
        val target = targetSize(image, request)
        var sample = 1
        while (image.width / (sample * 2) >= target.first && image.height / (sample * 2) >= target.second) {
            sample *= 2
        }
        while (true) {
            try {
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                var bmp = BitmapFactory.decodeFile(image.localCopy.absolutePath, opts)
                    ?: throw TShirtLabException("Fotoğraf çözümlenemedi.")
                bmp = applyOrientation(bmp, image.rotationDegrees)
                if (bmp.width > target.first || bmp.height > target.second) {
                    bmp = scaleToFit(bmp, target.first, target.second)
                }
                return bmp
            } catch (oom: OutOfMemoryError) {
                if (sample >= 16) {
                    throw TShirtLabException(
                        "Bu fotoğraf için yeterli bellek yok. Daha küçük bir fotoğraf deneyin.",
                        oom,
                    )
                }
                sample *= 2
            }
        }
    }

    private fun targetSize(image: LoadedImage, request: DecodeRequest): Pair<Int, Int> {
        val longest = maxOf(image.width, image.height)
        val edge = if (request.allowUpscale) request.maxEdge else minOf(request.maxEdge, longest)
        val ratio = edge.toFloat() / longest
        return maxOf(1, (image.width * ratio).toInt()) to maxOf(1, (image.height * ratio).toInt())
    }

    fun applyOrientation(bitmap: Bitmap, degrees: Int): Bitmap {
        if (degrees == 0) return bitmap
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    fun scaleToFit(bitmap: Bitmap, maxWidth: Int, maxHeight: Int): Bitmap {
        if (bitmap.width <= maxWidth && bitmap.height <= maxHeight) return bitmap
        val ratio = minOf(maxWidth.toFloat() / bitmap.width, maxHeight.toFloat() / bitmap.height)
        val w = maxOf(1, (bitmap.width * ratio).toInt())
        val h = maxOf(1, (bitmap.height * ratio).toInt())
        val scaled = Bitmap.createScaledBitmap(bitmap, w, h, true)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    fun formatBytes(bytes: Long): String = when {
        bytes >= 1_000_000 -> String.format("%.1f MB", bytes / 1_000_000.0)
        bytes >= 1_000 -> String.format("%.0f KB", bytes / 1_000.0)
        else -> "$bytes B"
    }

    fun formatRatio(width: Int, height: Int): String {
        val g = gcd(width, height)
        return "${width / g}:${height / g}"
    }

    private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
}
