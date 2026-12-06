package com.cemil.tshirtlab.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.cemil.tshirtlab.core.CoordinateSpaces
import com.cemil.tshirtlab.mannequin.TeeShape
import kotlin.math.hypot

/**
 * One landmark editor, used by **both** editing modes of the fit screen.
 *
 * The v0.6.0 brief's complaint was that source (garment) and target (mannequin) points lived on the
 * same screen with the same gesture handler, so a drag could be interpreted in the wrong space. The
 * fix is structural, not cosmetic:
 *
 *  * the caller passes exactly ONE bitmap and ONE [TeeShape] — either the cut-out with the source
 *    shape, or the mannequin canvas with the target shape. There is no code path here that can read
 *    the other one, because it is not in scope.
 *  * every pointer event goes through [CoordinateSpaces.ZoomedPlacement], which converts canvas →
 *    that bitmap's own pixel space. The result is reported as bitmap pixels, which is what
 *    [com.cemil.tshirtlab.core.CoordinateSpaces.AlphaCrop] / the warp expect.
 *  * pinch-zoom and pan are supported and the pan is clamped, so a handle can never be dragged
 *    permanently out of the visible area by zooming (the brief's "landmarks must not end up over the
 *    control buttons or off screen").
 *
 * Nothing here decides *what* a landmark means; it only maps touches.
 */
@Composable
fun LandmarkEditor(
    bitmap: Bitmap,
    shape: TeeShape,
    modifier: Modifier = Modifier,
    accent: Color = Color(0xFF7C5CFF),
    showHandles: Boolean = true,
    /** Called with (index, x, y) in **bitmap** pixels of [bitmap]. */
    onDrag: (index: Int, x: Float, y: Float) -> Unit,
    onPicked: (Int?) -> Unit = {},
    /** Extra content drawn in canvas space, e.g. the warped result in the target editor. */
    overlay: (@Composable () -> Unit)? = null,
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    var zoom by remember(bitmap) { mutableStateOf(1f) }
    var pan by remember(bitmap) { mutableStateOf(Offset.Zero) }
    var active by remember { mutableStateOf<Int?>(null) }

    val placement = remember(bitmap, size, zoom, pan) {
        CoordinateSpaces.ZoomedPlacement(
            fit = CoordinateSpaces.FitPlacement(
                sourceWidth = bitmap.width.toFloat(),
                sourceHeight = bitmap.height.toFloat(),
                canvasWidth = size.width.toFloat(),
                canvasHeight = size.height.toFloat(),
            ),
            zoom = zoom,
            panX = pan.x,
            panY = pan.y,
        )
    }

    // grab radius in bitmap pixels: 11 dp is the comfortable minimum, converted through the scale
    val grabRadiusBmp = remember(placement) {
        if (placement.effectiveScale > 0f) 44f / placement.effectiveScale else 60f
    }

    fun nearest(p: Offset): Int? {
        var best: Int? = null
        var bestD = Float.MAX_VALUE
        for (i in 0 until TeeShape.COUNT) {
            val handle = shape.get(i)
            val c = placement.sourceToCanvas(handle.x, handle.y) ?: continue
            val d = hypot(c.first - p.x, c.second - p.y)
            if (d < bestD) {
                bestD = d
                best = i
            }
        }
        return if (bestD <= 44f) best else null
    }

    Box(
        modifier
            .onSizeChanged { size = it }
            .pointerInput(bitmap, placement) {
                detectTransformGestures { _, delta, gestureZoom, _ ->
                    // dragging ON a handle must move the handle, not the view: the drag gesture below
                    // wins when a handle is active, so this only runs on empty space
                    if (active != null) return@detectTransformGestures
                    val newZoom = (zoom * gestureZoom).coerceIn(1f, 8f)
                    val (cx, cy) = placement.clampPan(pan.x + delta.x, pan.y + delta.y)
                    zoom = newZoom
                    pan = Offset(cx, cy)
                }
            }
            .pointerInput(bitmap, placement) {
                detectDragGestures(
                    onDragStart = { p ->
                        active = nearest(p)
                        onPicked(active)
                    },
                    onDragEnd = { active = null },
                    onDragCancel = { active = null },
                    onDrag = { change, _ ->
                        val idx = active ?: return@detectDragGestures
                        change.consume()
                        val bmp = placement.canvasToSource(change.position.x, change.position.y)
                            ?: return@detectDragGestures
                        // reported in bitmap pixels, unclamped: a user may legitimately pull a
                        // landmark outside the current zoom window
                        onDrag(idx, bmp.first, bmp.second)
                    },
                )
            }
            .pointerInput(bitmap, placement) {
                detectTapGestures { p ->
                    if (zoom > 1.001f) {
                        // a tap at high zoom selects the handle under the finger
                        onPicked(nearest(p))
                    }
                }
            },
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer(scaleX = zoom, scaleY = zoom, translationX = pan.x, translationY = pan.y)) {
            Image(
                bitmap = remember(bitmap) { bitmap.asImageBitmap() },
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
                alignment = Alignment.Center,
            )
            overlay?.invoke()
        }

        if (showHandles) {
            Canvas(Modifier.fillMaxSize()) {
                val radius = 9f * density
                for (i in 0 until TeeShape.COUNT) {
                    val handle = shape.get(i)
                    val c = placement.sourceToCanvas(handle.x, handle.y) ?: continue
                    val center = Offset(c.first, c.second)
                    // only draw what is on screen: at 8x zoom most handles are outside the viewport
                    if (center.x < -radius || center.y < -radius ||
                        center.x > size.width + radius || center.y > size.height + radius
                    ) continue
                    drawCircle(Color.White, radius + 1.5f * density, center)
                    drawCircle(
                        if (i == active) Color(0xFFFFB020) else accent,
                        radius,
                        center,
                    )
                    drawCircle(Color.White, radius, center, style = Stroke(2f * density))
                }
            }
            Text(
                // what the user can verify: the current zoom and the bitmap size this editor maps to
                "×${"%.1f".format(zoom)}  ·  ${bitmap.width}×${bitmap.height} px",
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
