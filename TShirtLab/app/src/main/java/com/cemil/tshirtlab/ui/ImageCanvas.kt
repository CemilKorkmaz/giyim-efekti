package com.cemil.tshirtlab.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.Image
import androidx.compose.ui.Alignment
import kotlin.math.min

/**
 * Displays a bitmap with `Fit` scaling and reports taps/drags in **bitmap pixel** coordinates.
 * This is the piece that makes "tap the t-shirt" exact regardless of screen size.
 */
@Composable
fun ImageCanvas(
    bitmap: Bitmap,
    modifier: Modifier = Modifier,
    overlay: Bitmap? = null,
    showPoints: List<Pair<Offset, Boolean>> = emptyList(),
    brushRadius: Float = 0f,
    brushCursor: Offset? = null,
    onTap: ((Float, Float) -> Unit)? = null,
    onDrag: ((Float, Float) -> Unit)? = null,
) {
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val transform = remember(bitmap, canvasSize) { fitTransform(bitmap, canvasSize) }
    var cursor by remember { mutableStateOf<Offset?>(null) }

    Box(modifier) {
        Image(
            bitmap = remember(bitmap) { bitmap.asImageBitmap() },
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
            alignment = Alignment.Center,
        )
        if (overlay != null) {
            Image(
                bitmap = remember(overlay) { overlay.asImageBitmap() },
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
                alignment = Alignment.Center,
            )
        }
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { canvasSize = it }
                .then(
                    if (onTap != null) {
                        Modifier
                            .pointerInput(onTap) {
                                detectTapGestures { offset ->
                                    val p = transform.toBitmap(offset) ?: return@detectTapGestures
                                    onTap(p.x, p.y)
                                }
                            }
                            .pointerInput(onDrag) {
                                if (onDrag == null) return@pointerInput
                                detectDragGestures(
                                    onDragStart = { cursor = it },
                                    onDragEnd = { cursor = null },
                                    onDragCancel = { cursor = null },
                                    onDrag = { change, _ ->
                                        cursor = change.position
                                        val p = transform.toBitmap(change.position) ?: return@detectDragGestures
                                        onDrag(p.x, p.y)
                                    },
                                )
                            }
                    } else Modifier,
                ),
        ) {
            for ((point, positive) in showPoints) {
                val c = transform.toCanvas(point) ?: continue
                drawCircle(
                    color = if (positive) Color(0xFF3DDC97) else Color(0xFFFF6B6B),
                    radius = 9f * density,
                    center = c,
                )
                drawCircle(
                    color = Color.White,
                    radius = 9f * density,
                    center = c,
                    style = Stroke(width = 2f * density),
                )
            }
            val cursorPoint = brushCursor ?: cursor
            if (brushCursor != null && cursorPoint != null && brushRadius > 0f) {
                val c = transform.toCanvas(cursorPoint) ?: Offset.Zero
                drawCircle(
                    color = Color.White,
                    radius = brushRadius * transform.scale,
                    center = c,
                    style = Stroke(width = 1.5f * density),
                )
            }
        }
    }
}

/** Maps between canvas (dp/pixel of the composable) and bitmap coordinates for ContentScale.Fit. */
data class FitTransform(
    val canvasWidth: Float,
    val canvasHeight: Float,
    val bitmapWidth: Float,
    val bitmapHeight: Float,
) {
    val scale: Float get() = min(canvasWidth / bitmapWidth, canvasHeight / bitmapHeight)
    private val offsetX: Float get() = (canvasWidth - bitmapWidth * scale) / 2f
    private val offsetY: Float get() = (canvasHeight - bitmapHeight * scale) / 2f

    fun toBitmap(canvas: Offset): Offset? {
        if (scale <= 0f) return null
        val x = (canvas.x - offsetX) / scale
        val y = (canvas.y - offsetY) / scale
        if (x < 0f || y < 0f || x > bitmapWidth || y > bitmapHeight) return null
        return Offset(x, y)
    }

    fun toCanvas(bitmap: Offset): Offset? {
        if (scale <= 0f) return null
        return Offset(bitmap.x * scale + offsetX, bitmap.y * scale + offsetY)
    }
}

fun fitTransform(bitmap: Bitmap, size: IntSize): FitTransform = FitTransform(
    canvasWidth = size.width.toFloat(),
    canvasHeight = size.height.toFloat(),
    bitmapWidth = bitmap.width.toFloat(),
    bitmapHeight = bitmap.height.toFloat(),
)
