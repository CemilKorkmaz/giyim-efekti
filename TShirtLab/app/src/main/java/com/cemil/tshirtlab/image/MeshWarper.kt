package com.cemil.tshirtlab.image

import android.graphics.Bitmap
import com.cemil.tshirtlab.mannequin.TeeMesh
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Piecewise-affine (mesh) warp with the classic OpenCV `Subdiv2D`-free/"triangle warp" idea:
 *
 * 1. The garment is split into nine triangles ([TeeMesh.TRIANGLES]) — body and each sleeve are
 *    separate regions, so a sleeve can move/rotate without dragging the printed chest along.
 * 2. For every triangle pair a 2×3 affine matrix is solved from the three vertex correspondences.
 * 3. Each destination triangle is rasterised once into a *soft* mask, the source is warped with
 *    `warpAffine`, and everything is accumulated with premultiplied alpha.
 *
 * Two details keep the seams invisible:
 *  - the triangle masks overlap by [SEAM_MARGIN] px and are feathered by [SEAM_FEATHER] px, so
 *    neighbouring pieces blend instead of leaving a hard 1-px seam,
 *  - `warpAffine` is called with a transparent border value and the accumulation uses
 *    `SRC_OVER`, so out-of-garment areas stay fully transparent.
 *
 * The source bitmap is never modified: the caller passes the cut-out and gets a new bitmap back.
 */
object MeshWarper {

    private const val SEAM_MARGIN = 3 // px, triangle mask dilation
    private const val SEAM_FEATHER = 2 // px, box blur applied to each triangle mask

    data class Result(
        val bitmap: Bitmap,
        val millis: Long,
    )

    /**
     * @param source cut-out t-shirt (transparent background, ARGB_8888)
     * @param sourceShape the nine landmarks in [source] pixel coordinates
     * @param destShape the nine landmarks in [destWidth]×[destHeight] coordinates
     */
    fun warp(
        source: Bitmap,
        sourceShape: com.cemil.tshirtlab.mannequin.TeeShape,
        destShape: com.cemil.tshirtlab.mannequin.TeeShape,
        destWidth: Int,
        destHeight: Int,
    ): Result {
        val started = System.nanoTime()
        val src = TeeMesh.vertices(sourceShape)
        val dst = TeeMesh.vertices(destShape)
        val out = Bitmap.createBitmap(destWidth, destHeight, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or
            android.graphics.Paint.FILTER_BITMAP_FLAG)

        val srcW = source.width
        val srcH = source.height

        for (tri in TeeMesh.TRIANGLES) {
            val sx = floatArrayOf(src[tri.a * 2], src[tri.b * 2], src[tri.c * 2])
            val sy = floatArrayOf(src[tri.a * 2 + 1], src[tri.b * 2 + 1], src[tri.c * 2 + 1])
            val dx = floatArrayOf(dst[tri.a * 2], dst[tri.b * 2], dst[tri.c * 2])
            val dy = floatArrayOf(dst[tri.a * 2 + 1], dst[tri.b * 2 + 1], dst[tri.c * 2 + 1])

            val matrix = affineFromTriangles(sx, sy, dx, dy) ?: continue // degenerate: skip, not crash
            val dstTriangle = android.graphics.Path().apply {
                moveTo(dx[0], dy[0]); lineTo(dx[1], dy[1]); lineTo(dx[2], dy[2]); close()
            }

            // Source crop bounded to the triangle (keeps warpAffine cost proportional to the piece).
            val left = max(0, (min(sx[0], min(sx[1], sx[2])) - SEAM_MARGIN).toInt())
            val top = max(0, (min(sy[0], min(sy[1], sy[2])) - SEAM_MARGIN).toInt())
            val right = min(srcW, (max(sx[0], max(sx[1], sx[2])) + SEAM_MARGIN).toInt() + 1)
            val bottom = min(srcH, (max(sy[0], max(sy[1], sy[2])) + SEAM_MARGIN).toInt() + 1)
            if (right <= left || bottom <= top) continue

            val piece = Bitmap.createBitmap(source, left, top, right - left, bottom - top)
            // piece pixel -> source pixel (+crop origin) -> destination pixel (affine) -> piece bbox
            // Composition order in Android: pre* applies first, post* last.
            // matrix = [a, c, tx, b, d, ty] -> android Matrix values are row-major 3x3
            val local = android.graphics.Matrix().apply {
                setValues(
                    floatArrayOf(
                        matrix[0], matrix[1], matrix[2],
                        matrix[3], matrix[4], matrix[5],
                        0f, 0f, 1f,
                    )
                )
            }
            local.preTranslate(left.toFloat(), top.toFloat())

            // Destination bounding box only — a full-screen intermediate for 9 pieces would cost
            // 9 × W×H×4 bytes and blow up memory on 4K canvases.
            val dl = max(0, (min(dx[0], min(dx[1], dx[2])) - SEAM_MARGIN).toInt())
            val dt = max(0, (min(dy[0], min(dy[1], dy[2])) - SEAM_MARGIN).toInt())
            val dr = min(destWidth, (max(dx[0], max(dx[1], dx[2])) + SEAM_MARGIN).toInt() + 1)
            val db = min(destHeight, (max(dy[0], max(dy[1], dy[2])) + SEAM_MARGIN).toInt() + 1)
            if (dr <= dl || db <= dt) { piece.recycle(); continue }
            val pieceW = dr - dl
            val pieceH = db - dt
            local.postTranslate(-dl.toFloat(), -dt.toFloat())
            val localMatrix = android.graphics.Matrix().apply { setTranslate(-dl.toFloat(), -dt.toFloat()) }

            val warped = Bitmap.createBitmap(pieceW, pieceH, Bitmap.Config.ARGB_8888)
            val pieceCanvas = android.graphics.Canvas(warped)
            pieceCanvas.drawBitmap(piece, local, paint)

            // Only pixels that landed on the WHOLE destination triangle are kept. Without this the
            // margin kept for anti-aliasing would make neighbouring pieces overlap and the
            // semi-transparent overlaps would show up as visible horizontal bands on the torso.
            val solid = android.graphics.Bitmap.createBitmap(pieceW, pieceH, Bitmap.Config.ALPHA_8)
            val solidCanvas = android.graphics.Canvas(solid)
            val solidPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                style = android.graphics.Paint.Style.FILL
            }
            val fullTriangle = android.graphics.Path()
            dstTriangle.transform(localMatrix, fullTriangle)
            solidCanvas.drawPath(fullTriangle, solidPaint)

            // Alpha = warpedAlpha * solidTriangleAlpha
            pieceCanvas.drawBitmap(
                solid, 0f, 0f,
                android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
                },
            )

            // Feathered copy of the same triangle, drawn *inside* the solid region, hides the seams
            // between neighbouring pieces without adding transparency on top of them.
            val mask = android.graphics.Bitmap.createBitmap(pieceW, pieceH, Bitmap.Config.ALPHA_8)
            val maskCanvas = android.graphics.Canvas(mask)
            val insetPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE
                style = android.graphics.Paint.Style.FILL_AND_STROKE
                strokeWidth = SEAM_MARGIN.toFloat()
                strokeJoin = android.graphics.Paint.Join.ROUND
            }
            maskCanvas.drawPath(fullTriangle, insetPaint)
            val smaller = android.graphics.Bitmap.createScaledBitmap(
                mask,
                max(1, pieceW / 2),
                max(1, pieceH / 2),
                true,
            )
            val soft = android.graphics.Bitmap.createBitmap(pieceW, pieceH, Bitmap.Config.ALPHA_8)
            android.graphics.Canvas(soft).apply {
                drawBitmap(
                    smaller,
                    android.graphics.Rect(0, 0, smaller.width, smaller.height),
                    android.graphics.Rect(0, 0, pieceW, pieceH),
                    paint,
                )
            }
            smaller.recycle()
            mask.recycle()
            pieceCanvas.drawBitmap(
                soft, 0f, 0f,
                android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.MULTIPLY)
                },
            )
            soft.recycle()
            solid.recycle()

            canvas.drawBitmap(warped, dl.toFloat(), dt.toFloat(), paint)

            warped.recycle()
            piece.recycle()
        }

        // Premultiplied alpha is what Android expects for stacked transparent layers.
        return Result(out, (System.nanoTime() - started) / 1_000_000)
    }

    /** See [AffineSolver.solve]; kept here so the warper stays self-contained. */
    fun affineFromTriangles(sx: FloatArray, sy: FloatArray, dx: FloatArray, dy: FloatArray): FloatArray? =
        AffineSolver.solve(sx, sy, dx, dy)
}
