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
        // v0.6.0: the torso used a lavender "clay" tone while the arms were skin coloured, so the body
        // read as two different materials and the lavender shirt under the tee was visible at the hem.
        // The body is now one clay-skin tone everywhere.
        val clay = fill(SKIN)
        val line = stroke(LINE, w * 0.0045f)

        val anchors = mannequin.anchors
        val cx = w / 2f
        val headR = w * if (mannequin.gender == Gender.FEMALE) 0.080f else 0.085f
        val headCy = anchors.collar.y - headR * 2.35f

        // neck
        canvas.drawRoundRect(
            RectF(cx - w * 0.043f, headCy + headR * 0.72f, cx + w * 0.043f, anchors.collar.y + h * 0.006f),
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

        // Torso. Two hard constraints, both learned from the emulator renders:
        //  1. the body must be narrower than the garment everywhere the tee covers it,
        //  2. the torso must END at the garment's hem — a pelvis block drawn below it shows up as a
        //     lavender band underneath a shirt that is not tucked in.
        val shoulderLeft = anchors.leftShoulder
        val shoulderRight = anchors.rightShoulder
        val armpitY = anchors.leftArmpit.y
        val hemY = anchors.leftHem.y
        val waistY = armpitY + (hemY - armpitY) * 0.55f
        val hipY = hemY
        val waistHalf = (cx - anchors.leftArmpit.x) * 0.74f
        val hipHalf = (cx - anchors.leftHem.x) * 0.62f

        // The body shoulders must sit *inside* the garment's shoulder seam, otherwise the clay
        // torso pokes out of the sleeve as a wedge (seen on the v0.6.0 emulator render: a skin
        // coloured patch left of the shirt's left sleeve). Two separate mistakes caused it:
        //   1. the shoulder anchor was the garment seam, not the body's own shoulder, and
        //   2. the first cubic's control point was placed at `shoulder.x - 0.038w`, i.e. *outside*
        //      the seam, which pulls the curve outwards.
        // The body shoulder is now at 72 % of the distance from the axis to the seam, the seam
        // itself is inset, and every control point stays inside that.
        val bodyShoulderInset = w * 0.022f
        val bodyShoulderDrop = h * 0.026f
        val bodyShoulderLeftX = cx + (shoulderLeft.x + bodyShoulderInset - cx) * 0.86f
        val bodyShoulderRightX = cx + (shoulderRight.x - bodyShoulderInset - cx) * 0.86f
        val bodyShoulderY = shoulderLeft.y + bodyShoulderDrop
        val torso = Path().apply {
            moveTo(bodyShoulderLeftX, bodyShoulderY)
            cubicTo(
                // stays inside: control x is between the shoulder point and the waist, never outside
                bodyShoulderLeftX - (bodyShoulderLeftX - (cx - waistHalf)) * 0.30f, bodyShoulderY + h * 0.055f,
                cx - waistHalf * 0.97f, waistY - h * 0.02f,
                cx - waistHalf, waistY,
            )
            cubicTo(cx - waistHalf * 0.98f, hipY - h * 0.10f, cx - hipHalf, hipY - h * 0.02f, cx - hipHalf, hipY)
            lineTo(cx + hipHalf, hipY)
            cubicTo(cx + hipHalf, hipY - h * 0.02f, cx + waistHalf * 0.98f, hipY - h * 0.10f, cx + waistHalf, waistY)
            cubicTo(
                cx + waistHalf * 0.97f, waistY - h * 0.02f,
                bodyShoulderRightX + (cx + waistHalf - bodyShoulderRightX) * 0.30f, bodyShoulderY + h * 0.055f,
                bodyShoulderRightX, bodyShoulderY,
            )
            close()
        }
        canvas.drawPath(torso, clay)
        canvas.drawPath(torso, line)

        // Gentle side shading: a narrow crescent hugging the body outline instead of a wide band.
        val shadePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor(SKIN_SHADE)
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = w * 0.022f
            strokeCap = android.graphics.Paint.Cap.ROUND
        }
        val torsoShade = Path().apply {
            moveTo(bodyShoulderLeftX, bodyShoulderY + h * 0.004f)
            cubicTo(
                bodyShoulderLeftX - (bodyShoulderLeftX - (cx - waistHalf)) * 0.12f, bodyShoulderY + h * 0.070f,
                cx - waistHalf * 1.00f, waistY - h * 0.03f,
                cx - waistHalf * 1.00f, waistY + h * 0.010f,
            )
            cubicTo(
                cx - waistHalf * 0.99f, hipY - h * 0.090f,
                cx - hipHalf * 1.00f, hipY - h * 0.030f,
                cx - hipHalf * 1.00f, hipY - h * 0.012f,
            )
        }
        canvas.drawPath(torsoShade, shadePaint)

        // arms (behind the garment): the upper arm and the forearm/hand are drawn here so a short
        // sleeve has a natural arm coming out of it *under* the fabric; the foreground layer only
        // redraws the part below the hem.
        drawUpperArm(canvas, mannequin, skin, line, left = true)
        drawUpperArm(canvas, mannequin, skin, line, left = false)
        drawForearm(canvas, mannequin, skin, line, shadePaint, left = true)
        drawForearm(canvas, mannequin, skin, line, shadePaint, left = false)

        // Legs and feet: filled shapes, not croquis lines. The brief asks for a drawn body, and a
        // one-pixel line reads as a stick figure next to a photograph of a real garment.
        drawLegs(canvas, mannequin, cx, hipY, hipHalf, skin, shadePaint, line)
        // (no horizontal hip line: on the composition it read as a grey band under the hem)
    }

    /** Two tapered legs with knees, ankles and feet; the top is covered by the garment. */
    /** Two tapered legs with knees, ankles and feet as ONE filled shape per leg. */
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
        // v0.6.0: legs were croquis-thin next to a real garment (0.34 / 0.15 of the hip half).
        // Real thigh/calf proportions are roughly 0.52 / 0.26 of the hip half width.
        val thighHalf = hipHalf * 0.52f
        val ankleHalf = hipHalf * 0.26f
        val kneeY = hipY + h * 0.20f
        val ankleY = h * 0.930f
        val footY = h * 0.982f
        for (sign in listOf(-1f, 1f)) {
            val hipX = cx + sign * hipHalf * 0.72f
            val kneeX = cx + sign * hipHalf * 0.70f
            val ankleX = cx + sign * hipHalf * 0.64f
            val footTip = ankleX + sign * ankleHalf * 1.9f
            val leg = Path().apply {
                moveTo(hipX + sign * thighHalf, hipY)
                cubicTo(
                    hipX + sign * thighHalf * 1.06f, hipY + (kneeY - hipY) * 0.55f,
                    kneeX + sign * thighHalf * 0.70f, kneeY - h * 0.02f,
                    kneeX + sign * ankleHalf * 1.25f, kneeY,
                )
                cubicTo(
                    kneeX + sign * ankleHalf * 1.30f, kneeY + (ankleY - kneeY) * 0.55f,
                    ankleX + sign * ankleHalf * 1.15f, ankleY - h * 0.02f,
                    ankleX + sign * ankleHalf, ankleY,
                )
                // the foot belongs to the leg: no detached oval at the ankle
                cubicTo(footTip, ankleY + h * 0.004f, footTip, footY, ankleX, footY)
                lineTo(ankleX - sign * ankleHalf * 0.9f, footY)
                cubicTo(
                    ankleX - sign * ankleHalf * 1.1f, footY - h * 0.006f,
                    ankleX - sign * ankleHalf * 1.05f, ankleY,
                    ankleX - sign * ankleHalf, ankleY,
                )
                cubicTo(
                    kneeX - sign * ankleHalf * 1.15f, ankleY - h * 0.02f,
                    kneeX - sign * ankleHalf * 1.30f, kneeY + (ankleY - kneeY) * 0.55f,
                    kneeX - sign * ankleHalf * 1.25f, kneeY,
                )
                cubicTo(
                    kneeX - sign * thighHalf * 0.62f, kneeY - h * 0.02f,
                    hipX - sign * thighHalf * 1.02f, hipY + (kneeY - hipY) * 0.55f,
                    hipX - sign * thighHalf, hipY,
                )
                close()
            }
            canvas.drawPath(leg, skin)
            // one soft crescent on the inside of the leg, not a full-length band
            val inner = Path().apply {
                moveTo(hipX - sign * thighHalf * 0.90f, hipY)
                cubicTo(
                    hipX - sign * thighHalf * 0.62f, hipY + (kneeY - hipY) * 0.6f,
                    kneeX - sign * ankleHalf * 1.05f, kneeY,
                    kneeX - sign * ankleHalf * 1.18f, kneeY,
                )
                lineTo(kneeX - sign * ankleHalf * 1.24f, kneeY)
                cubicTo(
                    kneeX - sign * ankleHalf * 1.05f, kneeY + (ankleY - kneeY) * 0.6f,
                    ankleX - sign * ankleHalf * 0.95f, ankleY,
                    ankleX - sign * ankleHalf * 1.02f, ankleY,
                )
                close()
            }
            canvas.drawPath(leg, line)
        }
    }


    /**
     * The arm's joint positions, shared by the upper arm and the forearm layer so the two always meet.
     *
     * The elbow sits just below the sleeve end, almost under it; the wrist continues nearly
     * vertically. Drawing the forearm from the sleeve end (as v0.3.0 did) produced a wedge that
     * overlapped the sleeve and looked like a wing.
     */
    internal data class ArmJoints(
        val shoulder: FloatPoint,
        val elbow: FloatPoint,
        val wrist: FloatPoint,
        val sign: Float,
    )

    internal fun armJoints(mannequin: Mannequin, left: Boolean): ArmJoints {
        val w = mannequin.canvasWidth.toFloat()
        val h = mannequin.canvasHeight.toFloat()
        val a = mannequin.anchors
        val sign = if (left) -1f else 1f
        val shoulder = if (left) a.leftShoulder else a.rightShoulder
        val sleeve = if (left) a.leftSleeveEnd else a.rightSleeveEnd
        val armpit = if (left) a.leftArmpit else a.rightArmpit
        // A hanging arm is *beside the torso*, not at the sleeve tip. v0.6.0 emulator render hung the
        // arm at `sleeveEnd.x`, 100 px outside the torso, so the body looked like it had no arms.
        // Rule: the arm's outer edge sits ~3 % of the canvas outside the armpit line, and never
        // further out than the sleeve tip (so the upper arm stays behind the sleeve).
        // sign points outward; subtraction previously moved the arm into the torso.
        val outward = w * 0.065f
        val elbowX = (armpit.x + sign * outward).let { x ->
            if (sign < 0) kotlin.math.max(x, sleeve.x + w * 0.020f) else kotlin.math.min(x, sleeve.x - w * 0.020f)
        }
        val elbow = FloatPoint(elbowX, sleeve.y + h * 0.105f)
        val wrist = FloatPoint(elbowX + sign * w * 0.006f, elbow.y + h * 0.150f)
        return ArmJoints(shoulder, elbow, wrist, sign)
    }

    private fun drawUpperArm(canvas: Canvas, mannequin: Mannequin, fill: Paint, line: Paint, left: Boolean) {
        val w = mannequin.canvasWidth.toFloat()
        val h = mannequin.canvasHeight.toFloat()
        val j = armJoints(mannequin, left)
        val sign = j.sign
        // The visible part of the upper arm: a simple tapered shape that starts *below* the shoulder
        // seam (inside the sleeve) and ends at the elbow. Curved "wing" outlines were the single most
        // conspicuous artefact of the earlier versions.
        // The arm must stay *inside* the garment silhouette: the sleeve's outer edge is at the
        // sleeve-end x, so the arm's half width is measured from there inwards, not from the
        // shoulder (which is further out). v0.6.0 emulator render: a skin wedge left of the sleeve.
        val topHalf = w * 0.036f
        val elbowHalf = w * 0.029f
        // start at the shoulder joint itself, just under the seam, so the arm is attached to the body.
        // `sign` points OUTWARD (left arm = -1), so the attachment has to move by -sign to go inwards;
        // v0.6.0 emulator render slanted the arm outwards at the top because of the wrong sign.
        val topY = j.shoulder.y + h * 0.040f
        val innerX = j.shoulder.x - sign * w * 0.030f
        val arm = Path().apply {
            moveTo(innerX - sign * topHalf, topY)
            lineTo(j.elbow.x - sign * elbowHalf, j.elbow.y)
            lineTo(j.elbow.x + sign * elbowHalf, j.elbow.y)
            lineTo(innerX + sign * topHalf * 0.2f, topY)
            close()
        }
        canvas.drawPath(arm, fill(SKIN))
        // outline the arm where it is actually drawn (the previous two lines used the old, wider span
        // and painted a stray line outside the sleeve)
        canvas.drawLine(innerX - sign * topHalf, topY, j.elbow.x - sign * elbowHalf, j.elbow.y, line)
        canvas.drawLine(innerX + sign * topHalf * 0.2f, topY, j.elbow.x + sign * elbowHalf, j.elbow.y, line)
    }

    // ------------------------------------------------------------- foreground layer

    fun drawForeground(canvas: Canvas, mannequin: Mannequin) {
        val w = mannequin.canvasWidth.toFloat()
        val h = mannequin.canvasHeight.toFloat()
        val skin = fill(SKIN)
        val shade = fill(SKIN_SHADE)
        val line = stroke(LINE, w * 0.0045f)

        // A hanging arm is covered by the garment down to the hem and only emerges below it. The
        // *body* layer draws the whole arm (so the tee can cover it), and this foreground layer only
        // adds the part below the hem — anything above the hem would be painted on top of the shirt,
        // which is what v0.6.0's emulator render showed as bare skin over the fabric.
        val hemY = maxOf(mannequin.anchors.leftHem.y, mannequin.anchors.rightHem.y)
        canvas.save()
        canvas.clipRect(android.graphics.RectF(0f, hemY, w, h))
        drawForearm(canvas, mannequin, skin, line, shade, left = true)
        drawForearm(canvas, mannequin, skin, line, shade, left = false)
        canvas.restore()
    }

    /**
     * Forearm + hand, drawn *on top* of the garment so a short sleeve has a natural arm coming out of
     * it. It starts at the shared elbow ([armJoints]) so upper arm and forearm always meet.
     */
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
        val j = armJoints(mannequin, left)
        val sign = j.sign
        val elbowHalf = w * 0.028f
        val wristHalf = w * 0.019f

        val forearm = Path().apply {
            moveTo(j.elbow.x - sign * elbowHalf, j.elbow.y)
            lineTo(j.wrist.x - sign * wristHalf, j.wrist.y)
            lineTo(j.wrist.x + sign * wristHalf, j.wrist.y)
            lineTo(j.elbow.x + sign * elbowHalf, j.elbow.y)
            close()
        }
        canvas.drawPath(forearm, skin)
        // Only the long edges are stroked; a full outline drew a horizontal line across the elbow that
        // looked like the arm was severed where the sleeve ends.
        canvas.drawLine(j.elbow.x - sign * elbowHalf, j.elbow.y, j.wrist.x - sign * wristHalf, j.wrist.y, line)
        canvas.drawLine(j.elbow.x + sign * elbowHalf, j.elbow.y, j.wrist.x + sign * wristHalf, j.wrist.y, line)
        // inner shading gives the forearm a rounded look without a hard centre line
        canvas.drawPath(
            Path().apply {
                moveTo(j.elbow.x - sign * elbowHalf * 0.15f, j.elbow.y)
                lineTo(j.wrist.x - sign * wristHalf * 0.75f, j.wrist.y)
                lineTo(j.wrist.x - sign * wristHalf * 0.05f, j.wrist.y)
                lineTo(j.elbow.x + sign * elbowHalf * 0.45f, j.elbow.y)
                close()
            },
            shade,
        )
        // hand: a soft closed shape, a little wider than the wrist
        val hand = Path().apply {
            moveTo(j.wrist.x - sign * wristHalf, j.wrist.y)
            cubicTo(
                j.wrist.x - sign * wristHalf * 1.5f, j.wrist.y + h * 0.016f,
                j.wrist.x - sign * wristHalf * 1.4f, j.wrist.y + h * 0.040f,
                j.wrist.x + sign * wristHalf * 0.9f, j.wrist.y + h * 0.040f,
            )
            cubicTo(
                j.wrist.x + sign * wristHalf * 1.6f, j.wrist.y + h * 0.020f,
                j.wrist.x + sign * wristHalf * 1.2f, j.wrist.y + h * 0.001f,
                j.wrist.x + sign * wristHalf, j.wrist.y,
            )
            close()
        }
        canvas.drawPath(hand, skin)
        val handPath = Path().apply {
            moveTo(j.wrist.x - sign * wristHalf, j.wrist.y)
            cubicTo(
                j.wrist.x - sign * wristHalf * 1.5f, j.wrist.y + h * 0.016f,
                j.wrist.x - sign * wristHalf * 1.4f, j.wrist.y + h * 0.040f,
                j.wrist.x + sign * wristHalf * 0.9f, j.wrist.y + h * 0.040f,
            )
            cubicTo(
                j.wrist.x + sign * wristHalf * 1.6f, j.wrist.y + h * 0.020f,
                j.wrist.x + sign * wristHalf * 1.2f, j.wrist.y + h * 0.001f,
                j.wrist.x + sign * wristHalf, j.wrist.y,
            )
        }
        canvas.drawPath(handPath, line)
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
