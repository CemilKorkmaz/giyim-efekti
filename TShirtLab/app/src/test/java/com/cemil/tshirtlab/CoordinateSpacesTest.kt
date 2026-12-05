package com.cemil.tshirtlab

import com.cemil.tshirtlab.core.CoordinateSpaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the coordinate systems, which is where v0.3.0 broke.
 *
 * Every one of these cases corresponds to a real defect: a tap that selected the wrong object because
 * the SAM padding was not removed, a handle that drifted because the canvas scale was ignored, or a
 * landmark that shifted when the image/machine/aspect changed.
 */
class CoordinateSpacesTest {

    @Test
    fun `letterbox of a landscape photo pads the bottom only`() {
        val lb = CoordinateSpaces.Letterbox.of(1920, 1080, 1024)
        assertEquals(1024, lb.contentWidth)
        assertEquals(576, lb.contentHeight)
        assertTrue(lb.padded)
        // the image centre stays the model-input centre in x, but moves up in y
        val (mx, my) = lb.imageToModel(960f, 540f)
        assertEquals(512f, mx, 0.5f)
        assertEquals(288f, my, 0.5f)
    }

    @Test
    fun `letterbox of a portrait photo pads the right`() {
        val lb = CoordinateSpaces.Letterbox.of(1080, 1920, 1024)
        assertEquals(576, lb.contentWidth)
        assertEquals(1024, lb.contentHeight)
        val (mx, my) = lb.imageToModel(540f, 960f)
        assertEquals(288f, mx, 0.5f)
        assertEquals(512f, my, 0.5f)
    }

    @Test
    fun `model to image round-trips inside the content area`() {
        val lb = CoordinateSpaces.Letterbox.of(318, 582, 1024)
        for (p in listOf(10f to 20f, 100f to 300f, 300f to 500f)) {
            val model = lb.imageToModel(p.first, p.second)
            val back = lb.modelToImage(model.first, model.second)
            assertEquals(p.first.toDouble(), back.first.toDouble(), 1.0)
            assertEquals(p.second.toDouble(), back.second.toDouble(), 1.0)
        }
    }

    @Test
    fun `model coordinates never leave the frame even for a point in the padding`() {
        val lb = CoordinateSpaces.Letterbox.of(318, 582, 1024)
        val (mx, my) = lb.imageToModel(5000f, 5000f)
        assertTrue(mx in 0f..1023f)
        assertTrue(my in 0f..1023f)
    }

    @Test
    fun `fit placement centres the bitmap with letterboxing`() {
        // 1000x500 bitmap in a 400x400 view: scale 0.4, vertical padding 100 px each side
        val fit = CoordinateSpaces.FitPlacement(1000f, 500f, 400f, 400f)
        assertEquals(0.4f, fit.scale, 1e-4f)
        assertEquals(0f, fit.offsetX, 1e-3f)
        assertEquals(100f, fit.offsetY, 1e-3f)
        val (sx, sy) = fit.canvasToSource(200f, 200f)!!
        assertEquals(500f, sx, 1e-3f)
        assertEquals(250f, sy, 1e-3f)
    }

    @Test
    fun `taps in the letterbox bands are rejected instead of clamped`() {
        val fit = CoordinateSpaces.FitPlacement(1000f, 500f, 400f, 400f)
        assertNull(fit.canvasToSource(200f, 20f))   // above the bitmap
        assertNull(fit.canvasToSource(200f, 390f))  // below the bitmap
        assertNull(fit.canvasToSource(-5f, 200f))
    }

    @Test
    fun `canvas and source coordinates round-trip`() {
        val fit = CoordinateSpaces.FitPlacement(318f, 582f, 1080f, 1920f)
        val (cx, cy) = fit.sourceToCanvas(120f, 400f)!!
        val (bx, by) = fit.canvasToSource(cx, cy)!!
        assertEquals(120f, bx, 1e-2f)
        assertEquals(400f, by, 1e-2f)
    }

    /**
     * The brief's stability requirement: a landmark must describe the same garment pixel no matter
     * which screen size or aspect the editor is rendered at.
     */
    @Test
    fun `landmarks are stable across screen sizes and aspects`() {
        val screens = listOf(1080f to 1920f, 1440f to 3200f, 800f to 600f, 2340f to 1080f)
        val landmark = 150f to 420f // cut-out pixel
        for ((w, h) in screens) {
            val fit = CoordinateSpaces.FitPlacement(1000f, 1600f, w, h)
            val canvas = fit.sourceToCanvas(landmark.first, landmark.second)
            if (canvas == null) continue
            val back = fit.canvasToSource(canvas.first, canvas.second)!!
            assertEquals(landmark.first.toDouble(), back.first.toDouble(), 0.05)
            assertEquals(landmark.second.toDouble(), back.second.toDouble(), 0.05)
        }
    }

    @Test
    fun `alpha crop offsets are invertible`() {
        val crop = CoordinateSpaces.AlphaCrop(left = 40, top = 90, width = 300, height = 500)
        val (cx, cy) = crop.photoToCrop(140f, 290f)
        assertEquals(100f, cx, 0f)
        assertEquals(200f, cy, 0f)
        val (px, py) = crop.cropToPhoto(cx, cy)
        assertEquals(140f, px, 0f)
        assertEquals(290f, py, 0f)
    }

    @Test
    fun `cutout and mannequin coordinates round-trip`() {
        val (mx, my) = CoordinateSpaces.cutoutToMannequin(100f, 200f, 400, 800, 1200, 1600)
        assertEquals(300f, mx, 1e-3f)
        assertEquals(400f, my, 1e-3f)
        val (cx, cy) = CoordinateSpaces.mannequinToCutout(mx, my, 400, 800, 1200, 1600)
        assertEquals(100f, cx, 1e-3f)
        assertEquals(200f, cy, 1e-3f)
    }

    @Test
    fun `zero-sized views degrade to no transform instead of NaN`() {
        val fit = CoordinateSpaces.FitPlacement(100f, 100f, 0f, 0f)
        assertEquals(0f, fit.scale, 0f)
        assertNull(fit.canvasToSource(10f, 10f))
        assertNull(fit.sourceToCanvas(10f, 10f))
        assertFalse(fit.scale.isNaN())
    }
}
