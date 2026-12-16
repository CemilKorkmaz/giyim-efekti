package com.cemil.tshirtlab.image

import android.graphics.Bitmap
import com.cemil.tshirtlab.mannequin.GarmentShape
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Garment warp for v0.6.0 — **no fabric may ever be dropped**.
 *
 * ## The v0.5.0 bug this replaces
 *
 * v0.5.0 warped the cut-out through `TeeMesh` (13 control points / 11 triangles). Only those 11
 * triangles were painted, so every valid fabric pixel outside them vanished without a warning.
 * Measured with `research/warp_compare.py` on the 8 reference photos (forward-mapping every opaque
 * source pixel): the mesh delivered **13 % – 95 % of the fabric, mean 63.5 %**. The loss concentrated
 * at the bottom band of the garment — exactly the device report ("large fabric missing bottom-left",
 * "hems of different length"). The mesh silently assumes the 13 estimated control points are the
 * garment's true silhouette; when they are not, the failure mode is a hole, not an error.
 *
 * ## What this does instead
 *
 * The **mask bounds** drive the transform, not the estimated points. The 13 landmarks are kept (the
 * user still drags them, and they still tell us where the armpit is) but they no longer decide which
 * pixels survive:
 *
 *  1. uniform scale (no rotation, no shear — prints stay rectangle-true) from the mask's own
 *     bounding box to a target box derived from the mannequin;
 *  2. a horizontal-only, *smoothly ramped* narrowing below the armpit line, to bring a baggy torso
 *     onto the mannequin's chest/hem width — capped at [MAX_BODY_SQUEEZE] so a print is never
 *     visibly distorted; shoulders and sleeves are untouched;
 *  3. nothing else. Every source pixel inside the mask has a destination, because the mapping is
 *     affine in y and monotone in x (see [Plan]).
 *
 * Colour and alpha are resampled together (bilinear on **premultiplied** values → no dark fringe),
 * internally at [SUPERSAMPLE]× and resolved down once, the same anti-aliasing strategy as v0.5.0.
 *
 * Retention measures forward-mapped opaque source centres supported by the actual raster.
 * The expected area is separately integrated from the local horizontal and vertical scale.
 */
object GarmentWarper {

    const val SUPERSAMPLE = 2

    /** Maximum horizontal narrowing of the torso band (0.12 = 12 %). */
    const val MAX_BODY_SQUEEZE = 0.12f

    /** Fraction of the torso height over which the squeeze ramps in (no kink at the armpit). */
    const val SQUEEZE_RAMP = 0.35f

    /** A garment box: the mask's own bounds plus the armpit height (where the torso band starts). */
    data class Box(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val armpitY: Float,
    ) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        val centerX: Float get() = (left + right) / 2f
    }

    data class Result(
        val bitmap: Bitmap,
        val millis: Long,
        val sourceFabricPx: Int,
        val paintedFabricPx: Int,
        /** Fraction of opaque source centres that reach output alpha >40 within one pixel. */
        val fabricRetention: Float,
        val expectedFabricPx: Int,
        val scale: Float,
        val bodySqueeze: Float,
    )

    /**
     * The mapping itself, free of Android types so it can be unit-tested on the JVM.
     *
     * `x' = (x - srcCx) * k(y) + dstCx`, `y' = y * scale + ty`, where `k(y)` is the uniform scale
     * above the armpit line and the slightly narrower one below it, blended over [SQUEEZE_RAMP].
     * `k` depends on y only, which makes the map invertible per row and keeps the fabric one-to-one:
     * no folds, no holes, no pixel left behind.
     */
    class Plan(
        val sourceBox: Box,
        val targetBox: Box,
        scaleIn: Float,
        squeezeIn: Float,
    ) {
        /** Never NaN/inf, never zero: a degenerate estimate must degrade, not crash the raster. */
        val scale: Float = if (scaleIn.isFinite() && scaleIn > 0f) scaleIn else 1f
        val squeeze: Float = if (squeezeIn.isFinite()) squeezeIn.coerceIn(0.5f, 2f) else 1f

        private val armpitY: Float = run {
            val a = sourceBox.armpitY
            if (!a.isFinite()) (sourceBox.top + sourceBox.bottom) / 2f
            else a.coerceIn(min(sourceBox.top, sourceBox.bottom), max(sourceBox.top, sourceBox.bottom))
        }
        private val rampLen: Float = max(1f, (max(sourceBox.top, sourceBox.bottom) - armpitY) * SQUEEZE_RAMP)
        private val ty: Float = targetBox.top - sourceBox.top * scale

        fun toDestY(y: Float): Float = y * scale + ty
        fun toSrcY(yDest: Float): Float = (yDest - ty) / scale

        /** Horizontal magnification at source row [y]: scale, plus the ramped torso squeeze. */
        fun horizontalGain(y: Float): Float {
            val t = if (y <= armpitY) 0f else
                ((y - armpitY) / rampLen).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
            return scale * (1f + (squeeze - 1f) * t)
        }

        fun toDest(x: Float, y: Float): FloatArray =
            floatArrayOf((x - sourceBox.centerX) * horizontalGain(y) + targetBox.centerX, toDestY(y))

        fun toSource(xDest: Float, yDest: Float): FloatArray {
            val y = toSrcY(yDest)
            val k = horizontalGain(y)
            return floatArrayOf((xDest - targetBox.centerX) / k + sourceBox.centerX, y)
        }

        /** Destination extent of the whole garment, for the raster clip window. */
        fun destBounds(): FloatArray {
            val top = min(sourceBox.top, sourceBox.bottom)
            val bottom = max(sourceBox.top, sourceBox.bottom)
            val k = max(horizontalGain(top), horizontalGain(bottom))
            val halfW = abs(sourceBox.right - sourceBox.left) * k / 2f
            return floatArrayOf(
                targetBox.centerX - halfW,
                toDestY(top),
                targetBox.centerX + halfW,
                toDestY(bottom),
            )
        }
    }

    fun planOf(sourceBox: Box, targetBox: Box, bodyOnlyCorrection: Boolean = true): Plan {
        val srcBoxW = max(1f, sourceBox.width).takeIf { it.isFinite() } ?: 1f
        val srcBoxH = max(1f, sourceBox.height).takeIf { it.isFinite() } ?: 1f
        val dstBoxW = max(1f, targetBox.width).takeIf { it.isFinite() } ?: 1f
        val dstBoxH = max(1f, targetBox.height).takeIf { it.isFinite() } ?: 1f
        // body length drives the scale; a garment much wider than the target is additionally capped.
        // A degenerate (zero-height) box would give an infinite scale, so the box is sanitised first.
        var scale = if (srcBoxH > 1f && srcBoxH.isFinite()) dstBoxH / srcBoxH else 1f
        if (!scale.isFinite() || scale <= 0f) scale = 1f
        if (srcBoxW * scale > dstBoxW * 1.15f) scale = dstBoxW / srcBoxW
        if (!scale.isFinite() || scale <= 0f) scale = 1f
        val squeeze = if (bodyOnlyCorrection) {
            (dstBoxW / (srcBoxW * scale)).coerceIn(1f - MAX_BODY_SQUEEZE, 1f + MAX_BODY_SQUEEZE)
        } else 1f
        return Plan(sourceBox, targetBox, scale, squeeze)
    }

    fun warp(
        source: Bitmap,
        sourceBox: Box,
        targetBox: Box,
        destWidth: Int,
        destHeight: Int,
        bodyOnlyCorrection: Boolean = true,
    ): Result {
        val started = System.currentTimeMillis()
        require(destWidth > 0 && destHeight > 0) { "empty destination" }

        val srcW = max(1, source.width)
        val srcH = max(1, source.height)
        val srcPixels = IntArray(srcW * srcH)
        source.getPixels(srcPixels, 0, srcW, 0, 0, srcW, srcH)

        val plan = planOf(sourceBox, targetBox, bodyOnlyCorrection)
        val ss = SUPERSAMPLE
        val hiW = destWidth * ss
        val hiH = destHeight * ss
        val hi = IntArray(hiW * hiH)

        val bounds = plan.destBounds()
        val xMin = max(0, floor(bounds[0] * ss).toInt() - 2)
        val xMax = min(hiW - 1, ceil(bounds[2] * ss).toInt() + 2)
        val yMin = max(0, floor(bounds[1] * ss).toInt() - 2)
        val yMax = min(hiH - 1, ceil(bounds[3] * ss).toInt() + 2)

        if (xMax >= xMin && yMax >= yMin) {
            for (py in yMin..yMax) {
                val yDest = (py + 0.5f) / ss
                val syEdge = plan.toSrcY(yDest)
                // Plan coordinates are pixel edges; array indices are pixel centres.
                if (syEdge < 0f || syEdge >= srcH) continue
                val sy = (syEdge - .5f).coerceIn(0f, srcH - 1f)
                val fyRaw = floor(sy)
                val y0 = fyRaw.toInt()
                val y1 = min(srcH - 1, y0 + 1)
                val fy = (sy - fyRaw).coerceIn(0f, 1f)
                val k = plan.horizontalGain(syEdge)
                if (k <= 0f) continue
                val cxs = plan.sourceBox.centerX
                val cxDest = plan.targetBox.centerX
                for (px in xMin..xMax) {
                    val xDest = (px + 0.5f) / ss
                    val sxEdge = (xDest - cxDest) / k + cxs
                    if (sxEdge < 0f || sxEdge >= srcW) continue
                    val sx = (sxEdge - .5f).coerceIn(0f, srcW - 1f)

                    val fxRaw = floor(sx)
                    val x0 = fxRaw.toInt().coerceIn(0, srcW - 1)
                    val x1 = min(srcW - 1, x0 + 1)
                    val fx = (sx - fxRaw).coerceIn(0f, 1f)

                    val p00 = srcPixels[y0 * srcW + x0]
                    val p10 = srcPixels[y0 * srcW + x1]
                    val p01 = srcPixels[y1 * srcW + x0]
                    val p11 = srcPixels[y1 * srcW + x1]
                    val a00 = p00 ushr 24
                    val a10 = p10 ushr 24
                    val a01 = p01 ushr 24
                    val a11 = p11 ushr 24
                    if (a00 + a10 + a01 + a11 == 0) continue

                    val w00 = (1f - fx) * (1f - fy)
                    val w10 = fx * (1f - fy)
                    val w01 = (1f - fx) * fy
                    val w11 = fx * fy

                    // premultiplied interpolation: colours weighted by their own alpha
                    val denom = a00 * w00 + a10 * w10 + a01 * w01 + a11 * w11
                    if (denom <= 0f) continue
                    val a = denom.roundToInt().coerceIn(0, 255)
                    if (a == 0) continue
                    fun ch(shift: Int): Int {
                        val v = ((p00 shr shift and 0xFF) * a00) * w00 +
                            ((p10 shr shift and 0xFF) * a10) * w10 +
                            ((p01 shr shift and 0xFF) * a01) * w01 +
                            ((p11 shr shift and 0xFF) * a11) * w11
                        return (v / denom).roundToInt().coerceIn(0, 255)
                    }
                    hi[py * hiW + px] = (a shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
                }
            }
        }

        // ---- resolve the supersampled buffer once (premultiplied average → smooth outline)
        val out = Bitmap.createBitmap(destWidth, destHeight, Bitmap.Config.ARGB_8888)
        val outPixels = IntArray(destWidth * destHeight)
        val samples = ss * ss
        for (y in 0 until destHeight) {
            for (x in 0 until destWidth) {
                var r = 0f; var g = 0f; var b = 0f; var aSum = 0
                for (dy in 0 until ss) {
                    val row = (y * ss + dy) * hiW
                    for (dx in 0 until ss) {
                        val p = hi[row + x * ss + dx]
                        val pa = p ushr 24
                        if (pa == 0) continue
                        r += ((p shr 16) and 0xFF) * pa
                        g += ((p shr 8) and 0xFF) * pa
                        b += (p and 0xFF) * pa
                        aSum += pa
                    }
                }
                outPixels[y * destWidth + x] = if (aSum == 0) 0 else {
                    val a = min(255, aSum / samples)
                    val rn = (r / aSum).roundToInt().coerceIn(0, 255)
                    val gn = (g / aSum).roundToInt().coerceIn(0, 255)
                    val bn = (b / aSum).roundToInt().coerceIn(0, 255)
                    (a shl 24) or (rn shl 16) or (gn shl 8) or bn
                }
            }
        }
        out.setPixels(outPixels, 0, destWidth, 0, 0, destWidth, destHeight)
        out.setHasAlpha(true)

        val coverage = measureCoverage(srcPixels,srcW,srcH,outPixels,destWidth,destHeight,plan)
        val sourceFabric = coverage.sourcePixels
        val paintedFabric = outPixels.count { (it ushr 24) > 127 }
        val expected = coverage.expectedArea
        val retention = coverage.fraction

        return Result(
            bitmap = out,
            millis = System.currentTimeMillis() - started,
            sourceFabricPx = sourceFabric,
            paintedFabricPx = paintedFabric,
            fabricRetention = retention,
            expectedFabricPx = expected.toInt(),
            scale = plan.scale,
            bodySqueeze = plan.squeeze,
        )
    }

    data class Coverage(val sourcePixels:Int, val mappedPixels:Int, val expectedArea:Double) {
        val fraction:Float get() = if(sourcePixels==0) 0f else mappedPixels.toFloat()/sourcePixels
    }

    /** Check actual raster support, using the same edge coordinates and row gain as the warp.
     * Expected geometric area accounts for the local Jacobian, not just uniform scale squared.
     * One-pixel tolerance covers resampling; centres outside the canvas count as lost.
     * This is coverage, not a claim that every texture detail survives resampling.
     */
    fun measureCoverage(src:IntArray,sw:Int,sh:Int,dst:IntArray,dw:Int,dh:Int,plan:Plan):Coverage {
        require(sw>0 && sh>0 && dw>0 && dh>0 && src.size.toLong()==sw.toLong()*sh && dst.size.toLong()==dw.toLong()*dh)
        var total=0; var mapped=0; var area=0.0
        for(y in 0 until sh){
            val sy=y+.5f
            val dy=plan.toDestY(sy)
            val k=plan.horizontalGain(sy)
            for(x in 0 until sw){
                if(src[y*sw+x] ushr 24 <=127) continue
                total++; area+=k.toDouble()*plan.scale
                val dx=(x+.5f-plan.sourceBox.centerX)*k+plan.targetBox.centerX
                if(!dx.isFinite()||!dy.isFinite()||dx<0f||dy<0f||dx>=dw||dy>=dh) continue
                val ix=floor(dx).toInt();val iy=floor(dy).toInt()
                var hit=false
                for(yy in max(0,iy-1)..min(dh-1,iy+1)) for(xx in max(0,ix-1)..min(dw-1,ix+1)){
                    if(dst[yy*dw+xx] ushr 24 >40) hit=true
                }
                if(hit) mapped++
            }
        }
        return Coverage(total,mapped,area)
    }

    /** Convenience: mask bounds from the cut-out, target box from the mannequin's anchor shape. */
    fun warp(
        source: Bitmap,
        sourceShape: GarmentShape,
        targetShape: GarmentShape,
        destWidth: Int,
        destHeight: Int,
    ): Result = warp(source, sourceBoxOf(source, sourceShape), targetBoxOf(targetShape), destWidth, destHeight)

    /**
     * The mask's own bounding box — never the landmark polygon. The landmarks only give the armpit
     * row, which controls where the (capped) torso narrowing starts.
     */
    fun sourceBoxOf(bitmap: Bitmap, shape: GarmentShape? = null): Box {
        val w = max(1, bitmap.width)
        val h = max(1, bitmap.height)
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if ((pixels[row + x] ushr 24) > 32) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < 0) return Box(0f, 0f, 1f, 1f, 0f)
        val top = minY.toFloat()
        val bottom = (maxY + 1).toFloat()
        // no landmarks (or a degenerate estimate): put the band start a third of the way down, which
        // is where an armpit sits on a t-shirt
        val armpit = shape?.let { (it.leftArmpit.y + it.rightArmpit.y) / 2f } ?: (top + (bottom - top) * 0.33f)
        return Box(minX.toFloat(), top, (maxX + 1).toFloat(), bottom, armpit.coerceIn(top, bottom))
    }

    /**
     * Target box on the mannequin canvas: the anchor shape's own extent, so collar meets collar and
     * hem meets hem. The horizontal extent is symmetrised around the collar because a garment's
     * sleeve tips are not guaranteed to be symmetric.
     */
    fun targetBoxOf(targetShape: GarmentShape): Box {
        val cx = targetShape.collar.x
        val half = listOf(
            cx - targetShape.leftSleeveEnd.x,
            cx - targetShape.leftShoulder.x,
            cx - targetShape.leftArmpit.x,
            cx - targetShape.leftHem.x,
            targetShape.rightSleeveEnd.x - cx,
            targetShape.rightShoulder.x - cx,
            targetShape.rightArmpit.x - cx,
            targetShape.rightHem.x - cx,
        ).maxOrNull() ?: 1f
        val top = minOf(targetShape.collar.y, targetShape.leftShoulder.y, targetShape.rightShoulder.y, targetShape.leftSleeveEnd.y, targetShape.rightSleeveEnd.y)
        val bottom = max(targetShape.leftHem.y, targetShape.rightHem.y)
        val armpit = (targetShape.leftArmpit.y + targetShape.rightArmpit.y) / 2f
        return Box(cx - half, top, cx + half, bottom, armpit)
    }
}
