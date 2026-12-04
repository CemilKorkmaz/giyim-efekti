package com.cemil.tshirtlab.mannequin

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/**
 * Draws the built-in mannequins as stylised 2D vector art. Original paths, no stock images,
 * so the mannequins can ship with the app without any licensing question.
 *
 * The silhouette is intentionally simple: it exists to give the t-shirt a believable body and
 * shoulders, not to look like a photo.
 */
object MannequinRenderer {

    fun draw(canvas: Canvas, mannequin: Mannequin) {
        val w = mannequin.canvasWidth.toFloat()
        val h = mannequin.canvasHeight.toFloat()
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#D8DCE6") }
        val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#B9C0CF") }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = w * 0.006f
            color = Color.parseColor("#8C93A3")
            strokeCap = Paint.Cap.ROUND
        }

        // head + neck
        val headR = w * 0.085f
        canvas.drawCircle(w * 0.5f, h * 0.10f, headR, bodyPaint)
        canvas.drawRect(
            RectF(w * 0.465f, h * 0.15f, w * 0.535f, h * 0.215f),
            bodyPaint,
        )

        // torso
        val torso = Path().apply {
            moveTo(w * 0.34f, h * 0.215f)                     // left shoulder
            cubicTo(w * 0.20f, h * 0.24f, w * 0.24f, h * 0.40f, w * 0.30f, h * 0.52f)
            cubicTo(w * 0.33f, h * 0.62f, w * 0.32f, h * 0.70f, w * 0.36f, h * 0.80f)
            lineTo(w * 0.64f, h * 0.80f)
            cubicTo(w * 0.68f, h * 0.70f, w * 0.67f, h * 0.62f, w * 0.70f, h * 0.52f)
            cubicTo(w * 0.76f, h * 0.40f, w * 0.80f, h * 0.24f, w * 0.66f, h * 0.215f)
            close()
        }
        canvas.drawPath(torso, bodyPaint)

        // simple shading on one side so the drawing does not look flat
        val shade = Path().apply {
            moveTo(w * 0.34f, h * 0.215f)
            cubicTo(w * 0.20f, h * 0.24f, w * 0.24f, h * 0.40f, w * 0.30f, h * 0.52f)
            cubicTo(w * 0.33f, h * 0.62f, w * 0.32f, h * 0.70f, w * 0.36f, h * 0.80f)
            lineTo(w * 0.42f, h * 0.80f)
            lineTo(w * 0.42f, h * 0.215f)
            close()
        }
        canvas.drawPath(shade, shadePaint)

        // arms
        drawArm(canvas, bodyPaint, linePaint, w, h, left = true)
        drawArm(canvas, bodyPaint, linePaint, w, h, left = false)

        // legs (croquis style, loosely drawn)
        val legs = Path().apply {
            moveTo(w * 0.38f, h * 0.79f); lineTo(w * 0.34f, h * 0.985f)
            moveTo(w * 0.62f, h * 0.79f); lineTo(w * 0.66f, h * 0.985f)
        }
        canvas.drawPath(legs, linePaint)
        canvas.drawLine(w * 0.36f, h * 0.64f, w * 0.64f, h * 0.64f, linePaint)
    }

    private fun drawArm(
        canvas: Canvas,
        fill: Paint,
        line: Paint,
        w: Float,
        h: Float,
        left: Boolean,
    ) {
        fun x(v: Float) = if (left) w * v else w * (1f - v)
        val arm = Path().apply {
            moveTo(x(0.325f), h * 0.245f)
            cubicTo(x(0.20f), h * 0.28f, x(0.16f), h * 0.40f, x(0.19f), h * 0.55f)
            lineTo(x(0.24f), h * 0.545f)
            cubicTo(x(0.22f), h * 0.42f, x(0.26f), h * 0.31f, x(0.355f), h * 0.285f)
            close()
        }
        canvas.drawPath(arm, fill)
        canvas.drawPath(arm, line)
        // forearm hint
        canvas.drawPath(
            Path().apply {
                moveTo(x(0.215f), h * 0.55f); lineTo(x(0.245f), h * 0.72f)
            },
            line,
        )
    }
}
