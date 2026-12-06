package com.cemil.tshirtlab.tools

import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import com.cemil.tshirtlab.TShirtLabApp
import com.cemil.tshirtlab.mannequin.FloatPoint
import com.cemil.tshirtlab.mannequin.Mannequin
import com.cemil.tshirtlab.mannequin.MannequinPreview
import com.cemil.tshirtlab.mannequin.MannequinRenderer
import com.cemil.tshirtlab.image.GarmentWarper
import com.cemil.tshirtlab.image.MeshWarper
import com.cemil.tshirtlab.mannequin.Mannequins
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream

/**
 * DEBUG-ONLY tool. Renders real PNGs in `/sdcard/Android/data/com.cemil.tshirtlab/files/preview/`
 * and prints the paths, so the screenshots can be pulled with `adb pull` and attached to the
 * README / release notes. It is compiled into the debug variant only.
 *
 * ```
 * adb shell am start -n com.cemil.tshirtlab/.tools.PreviewToolActivity
 * adb pull /sdcard/Android/data/com.cemil.tshirtlab/files/preview .
 * ```
 */
class PreviewToolActivity : ComponentActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scope.launch {
            runCatching { renderAll() }
                .onFailure { Log.e(TAG, "preview failed: ${it.javaClass.simpleName}: ${it.message}", it) }
                .also { finish() }
        }
    }

    private fun renderAll() {
        val app = application as TShirtLabApp
        val outDir = File(getExternalFilesDir(null), "preview").apply { mkdirs() }
        Log.i(TAG, "output: $outDir")

        // 1) mannequin bodies (all six) — proves the catalogue renders without any model
        for (mannequin in Mannequins.ALL) {
            val preview = MannequinRenderer.renderPreview(mannequin)
            save(preview, File(outDir, "mannequin_${mannequin.id}.png"))
            preview.recycle()
        }

        // 2) real cut-out of the bundled sample photo (MobileSAM, one tap)
        val photo = assets.open("sample/tee_sample.jpg").use { android.graphics.BitmapFactory.decodeStream(it) }
        val cutout = MannequinPreview.cutout(
            encoder = app.models.encoderFile,
            decoder = app.models.decoderFile,
            photo = photo,
            tapX = photo.width * 0.5f,
            tapY = photo.height * 0.5f,
        )
        save(cutout, File(outDir, "cutout_sample.png"))

        // 3) template placement: the garment's own landmarks replaced by the mannequin's, which
        // demonstrates the warp with a perfectly reasonable seed shape.
        for (id in listOf("m_regular", "f_regular")) {
            val mannequin = Mannequins.byId(id)
            val srcShape = com.cemil.tshirtlab.mannequin.LandmarkEstimator.estimate(cutout)
            val placed = com.cemil.tshirtlab.mannequin.GarmentPlacer.place(srcShape, mannequin)
            Log.i(TAG, "placement $id: scale=${placed.scale} width=${placed.widthCorrection} distortion=${placed.distortion}")
            Log.i(TAG, "source $id: ${srcShape.toTeeShape().toArray().toList()}")
            Log.i(TAG, "target $id: ${placed.target.toArray().toList()}")
            val rendered = MannequinPreview.compose(
                mannequin, cutout, srcShape, com.cemil.tshirtlab.mannequin.GarmentShape.derive(placed.target),
            )
            save(rendered.bitmap, File(outDir, "fit_${id}_template.png"))
            rendered.bitmap.recycle()
            Log.i(TAG, "fit_$id template warp ${rendered.warpMillis} ms")
        }

        // 3b) intermediate layers of the *estimated* fit, so a visual defect can be attributed to
        // the warp, the shadow or the body/foreground layering instead of guessing.
        run {
            val mannequin = Mannequins.byId("m_regular")
            val shape = com.cemil.tshirtlab.mannequin.LandmarkEstimator.estimate(cutout)
            val placement = com.cemil.tshirtlab.mannequin.GarmentPlacer.place(shape, mannequin)
            val target = com.cemil.tshirtlab.mannequin.GarmentShape.derive(placement.target)
            @Suppress("DEPRECATION")
            val meshWarp = MeshWarper.warp(cutout, shape, target, mannequin.canvasWidth, mannequin.canvasHeight)
            save(meshWarp.bitmap, File(outDir, "debug_warp_v050_mesh.png"))
            val warp = GarmentWarper.warp(cutout, shape, target, mannequin.canvasWidth, mannequin.canvasHeight)
            Log.i(TAG, "fit warp ${warp.millis} ms, fabric retention %.3f".format(warp.fabricRetention))
            save(warp.bitmap, File(outDir, "debug_warp_only.png"))
            save(
                com.cemil.tshirtlab.image.ImageComposer.shadowFor(warp.bitmap),
                File(outDir, "debug_shadow_only.png"),
            )
            val body = MannequinRenderer.renderBody(mannequin)
            save(body, File(outDir, "debug_body_only.png"))
            warp.bitmap.recycle(); body.recycle()
        }

        // 4) estimated landmarks on the real cut-out (the app's default seed) for comparison
        for (id in listOf("m_regular", "f_regular")) {
            val mannequin = Mannequins.byId(id)
            val rendered = MannequinPreview.compose(mannequin, cutout)
            save(rendered.bitmap, File(outDir, "fit_${id}_estimated.png"))
            rendered.bitmap.recycle()
            Log.i(TAG, "fit_$id estimated warp ${rendered.warpMillis} ms")
        }
        cutout.recycle()
        photo.recycle()
        Log.i(TAG, "done — Bitti")
    }

    /**
     * Simple, explainable seed: the cut-out's own vertical landmark bands (collar, shoulders,
     * armpits, hem are detected from the alpha channel) with the *mannequin's* horizontal
     * proportions applied. Useful to show the warp with a neutral, non-hand-tuned shape.
     */
    @Suppress("unused")
    private fun templateShapeFor(cutout: Bitmap, mannequin: Mannequin): com.cemil.tshirtlab.mannequin.GarmentShape {
        val estimated = com.cemil.tshirtlab.mannequin.LandmarkEstimator.estimate(cutout).toTeeShape()
        val target = mannequin.anchors
        val w = cutout.width.toFloat()
        fun tx(fractionOfMannequin: Float) = w * fractionOfMannequin
        val f = { v: Float, total: Float -> v / total }
        return com.cemil.tshirtlab.mannequin.GarmentShape.derive(estimated.copy(
            collar = FloatPoint(tx(f(target.collar.x, mannequin.canvasWidth.toFloat())), estimated.collar.y),
            leftShoulder = FloatPoint(tx(f(target.leftShoulder.x, mannequin.canvasWidth.toFloat())), estimated.leftShoulder.y),
            rightShoulder = FloatPoint(tx(f(target.rightShoulder.x, mannequin.canvasWidth.toFloat())), estimated.rightShoulder.y),
            leftArmpit = FloatPoint(tx(f(target.leftArmpit.x, mannequin.canvasWidth.toFloat())), estimated.leftArmpit.y),
            rightArmpit = FloatPoint(tx(f(target.rightArmpit.x, mannequin.canvasWidth.toFloat())), estimated.rightArmpit.y),
            leftHem = FloatPoint(tx(f(target.leftHem.x, mannequin.canvasWidth.toFloat())), estimated.leftHem.y),
            rightHem = FloatPoint(tx(f(target.rightHem.x, mannequin.canvasWidth.toFloat())), estimated.rightHem.y),
            leftSleeveEnd = FloatPoint(estimated.leftSleeveEnd.x, estimated.leftSleeveEnd.y),
            rightSleeveEnd = FloatPoint(estimated.rightSleeveEnd.x, estimated.rightSleeveEnd.y),
        ))
    }

    private fun save(bitmap: Bitmap, file: File) {
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Log.i(TAG, "saved ${file.absolutePath} ${file.length()} bytes")
    }

    companion object {
        private const val TAG = "TShirtLabPreview"
    }
}
