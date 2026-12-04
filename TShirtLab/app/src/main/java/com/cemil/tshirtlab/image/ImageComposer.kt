package com.cemil.tshirtlab.image

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.PorterDuff
import kotlin.math.max

/**
 * Layer stack for the mannequin preview (stage 5-6), drawn back to front:
 *
 * ```
 * 0  background (paper / checkerboard)
 * 1  mannequin body        (behind the t-shirt)
 * 2  t-shirt shadow        (soft drop shadow under the garment)
 * 3  warped t-shirt        (transparent cut-out)
 * 4  mannequin foreground  (forearms / hands that must stay in front of the sleeve)
 * ```
 *
 * Each layer is painted into a caller-provided canvas, so the result stays a normal ARGB bitmap
 * with intact transparency for the PNG export.
 */
object ImageComposer {

    /** Draws [body] then a soft shadow + [tee] then [foreground] on top. */
    fun compose(
        width: Int,
        height: Int,
        body: Bitmap,
        tee: Bitmap?,
        foreground: Bitmap? = null,
        shadow: Boolean = true,
        background: Bitmap? = null,
    ): Bitmap {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        background?.let { canvas.drawBitmap(it, null, Rect(0, 0, width, height), null) }
        canvas.drawBitmap(body, null, Rect(0, 0, width, height), null)

        if (tee != null) {
            if (shadow) {
                val s = shadowFor(tee)
                val dx = (tee.width * 0.006f)
                val dy = (tee.height * 0.010f)
                canvas.drawBitmap(s, null, Rect(dx.toInt(), dy.toInt(), width + dx.toInt(), height + dy.toInt()), null)
                s.recycle()
            }
            canvas.drawBitmap(tee, null, Rect(0, 0, width, height), null)
        }
        foreground?.let { canvas.drawBitmap(it, null, Rect(0, 0, width, height), null) }
        return out
    }

    /**
     * Soft shadow made from the garment's own alpha channel. Colouring the cut-out black and
     * blurring it makes the t-shirt read as "worn"
     * instead of "pasted on top of the drawing".
     */
    fun shadowFor(tee: Bitmap, blurRadius: Float = 26f, alpha: Int = 64): Bitmap {
        // Box-blur by repeated downscale/upscale instead of BlurMaskFilter: on large bitmaps the
        // hardware mask filter clips its blur into visible rectangles.
        val scale = (1f / max(2f, blurRadius / 6f)).coerceIn(1f / 16f, 0.5f)
        val smallW = max(1, (tee.width * scale).toInt())
        val smallH = max(1, (tee.height * scale).toInt())

        // garment alpha, black
        val black = Bitmap.createBitmap(tee.width, tee.height, Bitmap.Config.ARGB_8888)
        Canvas(black).drawBitmap(
            tee, 0f, 0f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                colorFilter = PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN)
            },
        )
        var current = Bitmap.createScaledBitmap(black, smallW, smallH, true)
        black.recycle()
        repeat(2) {
            val up = Bitmap.createScaledBitmap(current, tee.width, tee.height, true)
            current.recycle()
            current = Bitmap.createScaledBitmap(up, smallW, smallH, true)
            up.recycle()
        }
        val out = Bitmap.createBitmap(tee.width, tee.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(
            current, null, Rect(0, 0, tee.width, tee.height),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                this.alpha = alpha
                colorFilter = PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN)
            },
        )
        current.recycle()
        return out
    }

    /** Flattens a transparent composition onto a colour (JPEG export). */
    fun flatten(bitmap: Bitmap, color: Int = android.graphics.Color.WHITE): Bitmap {
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(color)
        canvas.drawBitmap(bitmap, 0f, 0f, null)
        return out
    }
}
