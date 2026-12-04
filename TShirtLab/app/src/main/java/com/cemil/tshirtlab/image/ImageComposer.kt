package com.cemil.tshirtlab.image

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.PorterDuff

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
     * blurring it with a hardware `BlurMaskFilter` is what makes the t-shirt read as "worn"
     * instead of "pasted on top of the drawing".
     */
    fun shadowFor(tee: Bitmap, blurRadius: Float = 26f, alpha: Int = 64): Bitmap {
        val black = Bitmap.createBitmap(tee.width, tee.height, Bitmap.Config.ARGB_8888)
        val blackCanvas = Canvas(black)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            // SRC_IN keeps the garment's alpha, the colour filter makes it pure black
            colorFilter = PorterDuffColorFilter(Color.BLACK, PorterDuff.Mode.SRC_IN)
        }
        blackCanvas.drawBitmap(tee, 0f, 0f, paint)

        val out = Bitmap.createBitmap(tee.width, tee.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val blur = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            maskFilter = BlurMaskFilter(blurRadius, BlurMaskFilter.Blur.NORMAL)
            color = Color.argb(alpha, 0, 0, 0)
        }
        canvas.drawBitmap(black, 0f, 0f, blur)
        black.recycle()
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
