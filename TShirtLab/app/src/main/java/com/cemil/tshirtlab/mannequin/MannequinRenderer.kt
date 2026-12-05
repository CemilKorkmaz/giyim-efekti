package com.cemil.tshirtlab.mannequin

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/**
 * Draws the built-in mannequins as stylised 2D vector art (original paths, no stock imagery, so
 * the drawings can ship inside the app without a licensing question).
 *
 * Two bitmaps per mannequin:
 *  - **body**: head, torso, upper arms, legs — everything *behind* the t-shirt,
 *  - **foreground**: forearms and hands — these must stay *in front* of the sleeve, which is why
 *    the composite draws them after the warped garment.
 *
 * Both share one coordinate system ([Mannequin.canvasWidth] × [Mannequin.canvasHeight]); the
 * landmarks of the mannequin are expressed in that system, so warp destination == canvas.
 */
object MannequinRenderer {

    private const val SKIN = "#E8D3C0"
    private const val SKIN_SHADE = "#D6BCA6"
    private const val CLAY = "#CFCEDA"
    private const val CLAY_SHADE = "#B3B2C4"
    private const val LINE = "#7C7B8F"

    fun renderBody(mannequin: Mannequin): Bitmap {
        val bitmap = Bitmap.createBitmap(mannequin.canvasWidth, mannequin.canvasHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawBody(canvas, mannequin)
        return bitmap
    }

    fun renderForeground(mannequin: Mannequin): Bitmap {
        val bitmap = Bitmap.createBitmap(mannequin.canvasWidth, mannequin.canvasHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawForeground(canvas, mannequin)
        return bitmap
    }

    /** Convenience for the mannequin picker thumbnails (body + foreground in one image). */
    fun renderPreview(mannequin: Mannequin): Bitmap {
        val bitmap = renderBody(mannequin)
        drawForeground(Canvas(bitmap), mannequin)
        return bitmap
    }

    // ------------------------------------------------------------------ body layer

    fun drawBody(canvas: Canvas, mannequin: Mannequin) {
        val w = mannequin.canvasWidth.toFloat()
        val h = mannequin.canvasHeight.toFloat()
        val skin = fill(SKIN)
        val shade = fill(SKIN_SHADE)
        val clay = fill(CLAY)
        val line = stroke(LINE, w * 0.0045f)

        val anchors = mannequin.anchors
        val cx = w / 2f
        val headR = w * if (mannequin.gender == Gender.FEMALE) 0.080f else 0.085f
        val headCy = anchors.collar.y - headR * 2.35f

        // neck
        canvas.drawRoundRect(
            RectF(cx - w * 0.032f, headCy + headR * 0.55f, cx + w * 0.032f, anchors.collar.y + h * 0.012f),
            w * 0.012f, w * 0.012f, skin,
        )

        // Behind-the-head hair first, then the face on top, then only the cap of hair on the crown.
        if (mannequin.gender == Gender.FEMALE) {
            // Two side strands falling over the shoulders — long hair without hiding the face.
            val hair = fill("#3E3B4C")
            for (sign in listOf(-1f, 1f)) {
                canvas.drawRoundRect(
                    RectF(
                        cx + sign * headR * 0.72f, headCy - headR * 0.55f,
                        cx + sign * headR * 1.18f, headCy + headR * 1.9f,
                    ),
                    headR * 0.3f, headR * 0.3f, hair,
                )
            }
        }

        canvas.drawCircle(cx, headCy, headR, skin)
        canvas.drawCircle(cx, headCy, headR, line)

        // crown cap: upper half of the head only, so the face always stays visible
        val hair = Path().apply {
            addArc(
                RectF(cx - headR, headCy - headR, cx + headR, headCy + headR),
                180f, 180f,
            )
            close()
        }
        canvas.drawPath(hair, fill("#3E3B4C"))

        // torso: shoulders -> waist -> hips
        val shoulderLeft = anchors.leftShoulder
        val shoulderRight = anchors.rightShoulder
        val armpitY = anchors.leftArmpit.y
        val hemY = anchors.leftHem.y
        val waistY = armpitY + (hemY - armpitY) * 0.62f
        val hipY = hemY - h * 0.004f
        // The body must be **narrower than the garment** everywhere the tee covers it, otherwise the
        // torso pokes out at the waist and the hem as a lavender flare (seen in the emulator output).
        // Deriving the widths from the mannequin's own garment anchors keeps that true for every build
        // instead of hard-coding numbers that only fit one profile.
        val waistHalf = (cx - anchors.leftArmpit.x) * 0.78f
        // The pelvis must be clearly narrower than the garment's hem: the tee is drawn on top, and a
        // wider pelvis showed up as a lavender band under the hem in the emulator render.
        val hipHalf = (cx - anchors.leftHem.x) * 0.60f

        val torso = Path().apply {
            moveTo(shoulderLeft.x, shoulderLeft.y)
            cubicTo(
                shoulderLeft.x - w * 0.045f, shoulderLeft.y + h * 0.055f,
                cx - waistHalf * 0.98f, waistY - h * 0.02f,
                cx - waistHalf, waistY,
            )
            cubicTo(cx - waistHalf, hipY - h * 0.03f, cx - hipHalf, hipY, cx - hipHalf, hipY)
            lineTo(cx + hipHalf, hipY)
            cubicTo(cx + hipHalf, hipY, cx + waistHalf, hipY - h * 0.03f, cx + waistHalf, waistY)
            cubicTo(
                cx + waistHalf * 0.98f, waistY - h * 0.02f,
                shoulderRight.x + w * 0.045f, shoulderRight.y + h * 0.055f,
                shoulderRight.x, shoulderRight.y,
            )
            close()
        }
        canvas.drawPath(torso, clay)
        canvas.drawPath(torso, line)

        // Gentle side shading: a narrow crescent hugging the body outline instead of a wide band.
        val shadePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor(CLAY_SHADE)
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = w * 0.022f
            strokeCap = android.graphics.Paint.Cap.ROUND
        }
        val torsoShade = Path().apply {
            moveTo(shoulderLeft.x + w * 0.005f, shoulderLeft.y + h * 0.030f)
            cubicTo(
                shoulderLeft.x - w * 0.035f, shoulderLeft.y + h * 0.085f,
                cx - waistHalf * 1.01f, waistY - h * 0.03f,
                cx - waistHalf * 1.01f, waistY + h * 0.010f,
            )
            cubicTo(
                cx - waistHalf * 1.01f, hipY - h * 0.045f,
                cx - hipHalf * 1.01f, hipY - h * 0.020f,
                cx - hipHalf * 1.01f, hipY - h * 0.006f,
            )
        }
        canvas.drawPath(torsoShade, shadePaint)

        // upper arms (behind the sleeve), from the shoulder seam to the elbow
        drawUpperArm(canvas, mannequin, skin, line, left = true)
        drawUpperArm(canvas, mannequin, skin, line, left = false)

        // Legs and feet: filled shapes, not croquis lines. The brief asks for a drawn body, and a
        // one-pixel line reads as a stick figure next to a photograph of a real garment.
        drawLegs(canvas, mannequin, cx, hipY, hipHalf, skin, shadePaint, line)
        // (no horizontal hip line: on the composition it read as a grey band under the hem)
    }

    /** Two tapered legs with knees, ankles and feet; the top is covered by the garment. */
    private fun drawLegs(
        canvas: Canvas,
        mannequin: Mannequin,
        cx: Float,
        hipY: Float,
        hipHalf: Float,
        skin: Paint,
        shade: Paint,
        line: Paint,
    ) {
        val h = mannequin.canvasHeight.toFloat()
        val thighHalf = hipHalf * 0.44f
        val ankleHalf = hipHalf * 0.20f
        val kneeY = hipY + h * 0.20f
        val ankleY = h * 0.955f
        val footY = h * 0.985f
        for (sign in listOf(-1f, 1f)) {
            val hipX = cx + sign * hipHalf * 0.46f
            val kneeX = cx + sign * hipHalf * 0.40f
            val ankleX = cx + sign * hipHalf * 0.30f
            val leg = Path().apply {
                moveTo(hipX - thighHalf, hipY)
                cubicTo(
                    hipX - thighHalf * 1.05f, hipY + (kneeY - hipY) * 0.55f,
                    kneeX - thighHalf * 0.78f, kneeY - h * 0.02f,
                    kneeX - ankleHalf * 1.12f, kneeY,
                )
                cubicTo(
                    kneeX - ankleHalf * 1.15f, kneeY + (ankleY - kneeY) * 0.55f,
                    ankleX - ankleHalf * 1.02f, ankleY - h * 0.02f,
                    ankleX - ankleHalf, ankleY,
                )
                lineTo(ankleX + ankleHalf, ankleY)
                cubicTo(
                    ankleX + ankleHalf * 1.02f, ankleY - h * 0.02f,
                    kneeX + ankleHalf * 1.15f, kneeY + (ankleY - kneeY) * 0.55f,
                    kneeX + ankleHalf * 1.12f, kneeY,
                )
                cubicTo(
                    kneeX + thighHalf * 0.78f, kneeY - h * 0.02f,
                    hipX + thighHalf * 1.05f, hipY + (kneeY - hipY) * 0.55f,
                    hipX + thighHalf, hipY,
                )
                close()
            }
            canvas.drawPath(leg, skin)
            // inner shading gives the thigh volume without a hard outline everywhere
            val inner = Path().apply {
                moveTo(hipX - sign * thighHalf * 0.98f, hipY)
                cubicTo(
                    hipX - sign * thighHalf * 0.55f, hipY + (kneeY - hipY) * 0.6f,
                    kneeX - sign * ankleHalf * 0.9f, kneeY,
                    kneeX - sign * ankleHalf * 1.0f, kneeY,
                )
                lineTo(kneeX - sign * ankleHalf * 1.05f, kneeY)
                cubicTo(
                    kneeX - sign * ankleHalf * 0.6f, kneeY + (ankleY - kneeY) * 0.6f,
                    ankleX - sign * ankleHalf * 0.4f, ankleY,
                    ankleX - sign * ankleHalf * 0.9f, ankleY,
                )
                close()
            }
            canvas.drawPath(inner, shade)
            canvas.drawPath(leg, line)
            // foot: a small filled shape pointing outwards
            canvas.drawOval(
                android.graphics.RectF(
                    ankleX - ankleHalf * 1.05f,
                    ankleY - h * 0.006f,
                    ankleX + sign * ankleHalf * 0.2f + ankleHalf * 1.05f,
                    footY,
                ),
                skin,
            )
            canvas.drawOval(
                android.graphics.RectF(
                    ankleX - ankleHalf * 1.05f,
                    ankleY - h * 0.006f,
                    ankleX + sign * ankleHalf * 0.2f + ankleHalf * 1.05f,
                    footY,
                ),
                line,
            )
        }
    }

    private fun drawUpperArm(canvas: Canvas, mannequin: Mannequin, fill: Paint, line: Paint, left: Boolean) {
        val w = mannequin.canvasWidth.toFloat()
        val a = mannequin.anchors
        val shoulder = if (left) a.leftShoulder else a.rightShoulder
        val sleeve = if (left) a.leftSleeveEnd else a.rightSleeveEnd
        val sign = if (left) -1f else 1f
        // Pushed further out and down so the arm leaves the shoulder *outside* the sleeve instead of
        // fanning out from inside it (the "wing" artefact in the emulator render).
        val elbow = FloatPoint(
            sleeve.x + sign * w * 0.045f,
            sleeve.y + mannequin.canvasHeight * 0.090f,
        )
        val arm = Path().apply {
            moveTo(shoulder.x + sign * w * 0.012f, shoulder.y + mannequin.canvasHeight * 0.004f)
            cubicTo(
                sleeve.x - sign * w * 0.02f, shoulder.y + mannequin.canvasHeight * 0.035f,
                sleeve.x - sign * w * 0.005f, sleeve.y - mannequin.canvasHeight * 0.01f,
                sleeve.x - sign * w * 0.005f, sleeve.y,
            )
            lineTo(elbow.x, elbow.y)
            lineTo(elbow.x + sign * w * 0.055f, elbow.y - mannequin.canvasHeight * 0.01f)
            cubicTo(
                sleeve.x + sign * w * 0.06f, sleeve.y - mannequin.canvasHeight * 0.01f,
                shoulder.x + sign * w * 0.075f, shoulder.y + mannequin.canvasHeight * 0.03f,
                shoulder.x + sign * w * 0.065f, shoulder.y,
            )
            close()
        }
        canvas.drawPath(arm, fill(SKIN))
        canvas.drawPath(arm, line)
    }

    // ------------------------------------------------------------- foreground layer

    fun drawForeground(canvas: Canvas, mannequin: Mannequin) {
        val w = mannequin.canvasWidth.toFloat()
        val h = mannequin.canvasHeight.toFloat()
        val skin = fill(SKIN)
        val shade = fill(SKIN_SHADE)
        val line = stroke(LINE, w * 0.0045f)

        drawForearm(canvas, mannequin, skin, line, shade, left = true)
        drawForearm(canvas, mannequin, skin, line, shade, left = false)
    }

    private fun drawForearm(
        canvas: Canvas,
        mannequin: Mannequin,
        skin: Paint,
        line: Paint,
        shade: Paint,
        left: Boolean,
    ) {
        val w = mannequin.canvasWidth.toFloat()
        val h = mannequin.canvasHeight.toFloat()
        val a = mannequin.anchors
        val sleeve = if (left) a.leftSleeveEnd else a.rightSleeveEnd
        val sign = if (left) -1f else 1f
        val elbow = FloatPoint(sleeve.x + sign * w * 0.045f, sleeve.y + h * 0.090f)
        val wrist = FloatPoint(elbow.x + sign * w * 0.050f, elbow.y + h * 0.150f)

        val forearm = Path().apply {
            moveTo(elbow.x - sign * w * 0.018f, elbow.y)
            lineTo(wrist.x - sign * w * 0.028f, wrist.y)
            lineTo(wrist.x + sign * w * 0.030f, wrist.y)
            lineTo(elbow.x + sign * w * 0.055f, elbow.y - h * 0.010f)
            close()
        }
        canvas.drawPath(forearm, skin)
        canvas.drawPath(forearm, line)
        // inner shading
        canvas.drawPath(
            Path().apply {
                moveTo(elbow.x - sign * w * 0.004f, elbow.y)
                lineTo(wrist.x - sign * w * 0.026f, wrist.y)
                lineTo(wrist.x - sign * w * 0.004f, wrist.y)
                lineTo(elbow.x + sign * w * 0.020f, elbow.y)
                close()
            },
            shade,
        )
        // hand
        val hand = Path().apply {
            moveTo(wrist.x - sign * w * 0.030f, wrist.y)
            cubicTo(
                wrist.x - sign * w * 0.045f, wrist.y + h * 0.030f,
                wrist.x + sign * w * 0.030f, wrist.y + h * 0.045f,
                wrist.x + sign * w * 0.032f, wrist.y,
            )
            close()
        }
        canvas.drawPath(hand, skin)
        canvas.drawPath(hand, line)
    }

    private fun fill(color: String) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.parseColor(color) }

    private fun stroke(color: String, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = Color.parseColor(color)
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
}
