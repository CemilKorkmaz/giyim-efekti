package com.cemil.tshirtlab.image

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.cemil.tshirtlab.core.TShirtLabException
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * Saves the result into the phone gallery (Pictures/TShirtLab) through MediaStore.
 * PNG keeps the alpha channel; JPEG is flattened onto white because JPEG has no transparency.
 */
object GallerySaver {

    enum class Format(val mime: String, val extension: String) { PNG("image/png", "png"), JPEG("image/jpeg", "jpg") }

    fun save(
        context: android.content.Context,
        bitmap: Bitmap,
        format: Format,
        baseName: String = "tshirtlab_${System.currentTimeMillis()}",
    ): String {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            throw TShirtLabException(
                "Android 9 ve altında kaydetmek için depolama izni gerekli. " +
                    "PNG paylaşımı için Android 10+ önerilir.",
            )
        }
        val fileName = "$baseName.${format.extension}"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, format.mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/TShirtLab")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw TShirtLabException("Galeriye kayıt için yer ayrılamadı.")
            try {
                resolver.openOutputStream(uri)?.use { write(bitmap, it, format) }
                    ?: throw TShirtLabException("Çıktı akışı açılamadı.")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw if (t is TShirtLabException) t else TShirtLabException("Galeriye yazılamadı: ${t.message}", t)
            }
            return "Pictures/TShirtLab/$fileName"
        }

        // API 26-28: write directly into the public Pictures folder.
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "TShirtLab")
        if (!dir.exists() && !dir.mkdirs()) throw TShirtLabException("Pictures/TShirtLab klasörü oluşturulamadı.")
        val file = File(dir, fileName)
        try {
            FileOutputStream(file).use { write(bitmap, it, format) }
        } catch (t: Throwable) {
            throw TShirtLabException("Dosya yazılamadı: ${t.message}", t)
        }
        @Suppress("DEPRECATION")
        MediaStore.Images.Media.insertImage(resolver, file.absolutePath, fileName, null)
        return file.absolutePath
    }

    private fun write(bitmap: Bitmap, out: OutputStream, format: Format) {
        val ok = when (format) {
            Format.PNG -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            Format.JPEG -> flattenOnWhite(bitmap).compress(Bitmap.CompressFormat.JPEG, 95, out)
        }
        out.flush()
        if (!ok) throw TShirtLabException("Görsel kodlanamadı.")
    }

    /** JPEG has no alpha; composite over white so the tee does not turn black. */
    fun flattenOnWhite(bitmap: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.drawBitmap(bitmap, 0f, 0f, null)
        return out
    }
}
