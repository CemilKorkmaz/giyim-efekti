@file:Suppress("DEPRECATION")

package com.cemil.tshirtlab.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import com.cemil.tshirtlab.mannequin.TeeShape
import kotlin.math.hypot
import kotlin.math.min

/**
 * Canvas for stage 5: shows the mannequin (or just the warped garment), draws the nine handles
 * and turns a drag into *landmark pixel* coordinates.
 *
 * Dragging rules:
 *  - pointer-down selects the handle within [touchRadiusPx] (in bitmap pixels), then the handle
 *    follows the finger 1:1 — including beyond the canvas edge, which is why no clamping happens,
 *  - if nothing is close, the nearest handle within 3× the radius is grabbed on drag start,
 *  - the grabbed index is reported through [onDrag] every frame.
 */
@Composable
fun HandleCanvas(
    bitmap: Bitmap,
    handles: TeeShape,
    modifier: Modifier = Modifier,
    handlesVisible: Boolean = true,
    accent: Color = Color(0xFF7C5CFF),
    onDrag: (index: Int, x: Float, y: Float) -> Unit,
    onHandlePicked: (Int?) -> Unit = {},
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    // capture the touch radius outside the pointer modifier (density is not available there)
    val transform = remember(bitmap, size) { fitTransform(bitmap, size) }
    var active by remember { mutableStateOf<Int?>(null) }

    Box(modifier) {
        Image(
            bitmap = remember(bitmap) { bitmap.asImageBitmap() },
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
            alignment = Alignment.Center,
        )
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { size = it }
                .pointerInput(handles, transform, size) {
                    val density = this.density
                    val radius = TOUCH_RADIUS_DP * density
                    detectDragGestures(
                        onDragStart = { start ->
                            val p = transform.toBitmapUnclamped(start) ?: return@detectDragGestures
                            var best: Int? = null
                            var bestDist = touchRadiusInBitmapPx(transform, radius)
                            for (i in 0 until TeeShape.COUNT) {
                                val h = handles.get(i)
                                val d = hypot(h.x - p.x, h.y - p.y)
                                if (d < bestDist) { bestDist = d; best = i }
                            }
                            active = best
                            onHandlePicked(best)
                        },
                        onDragEnd = { active = null; onHandlePicked(null) },
                        onDragCancel = { active = null; onHandlePicked(null) },
                        onDrag = { change, _ ->
                            val index = active ?: return@detectDragGestures
                            val p = transform.toBitmapUnclamped(change.position) ?: return@detectDragGestures
                            onDrag(index, p.x, p.y)
                            change.consume()
                        },
                    )
                },
        ) {
            if (!handlesVisible) return@Canvas
            val radius = min(size.width, size.height) * 0.018f
            for (i in 0 until TeeShape.COUNT) {
                val p = transform.toCanvasOrNull(handles.get(i).x, handles.get(i).y) ?: continue
                val isActive = active == i
                drawCircle(if (isActive) accent else Color.White, radius = radius, center = p)
                drawCircle(accent, radius = radius, center = p, style = Stroke(width = radius * 0.45f))
                if (isActive) {
                    drawCircle(accent.copy(alpha = 0.25f), radius = radius * 2.4f, center = p)
                }
            }
        }
    }
}

/** Finger-sized grab radius (dp), converted to canvas px inside the pointer scope. */
private const val TOUCH_RADIUS_DP = 34f

private fun touchRadiusInBitmapPx(transform: FitTransform, radiusPx: Float): Float =
    radiusPx / transform.scale.coerceAtLeast(0.0001f)

/** Fit transform that also works for coordinates outside the bitmap (drag past the edge). */
private fun FitTransform.toBitmapUnclamped(canvas: Offset): Offset? {
    if (scale <= 0f) return null
    val offsetX = (canvasWidth - bitmapWidth * scale) / 2f
    val offsetY = (canvasHeight - bitmapHeight * scale) / 2f
    return Offset((canvas.x - offsetX) / scale, (canvas.y - offsetY) / scale)
}

private fun FitTransform.toCanvasOrNull(x: Float, y: Float): Offset? {
    if (scale <= 0f) return null
    val offsetX = (canvasWidth - bitmapWidth * scale) / 2f
    val offsetY = (canvasHeight - bitmapHeight * scale) / 2f
    return Offset(x * scale + offsetX, y * scale + offsetY)
}
