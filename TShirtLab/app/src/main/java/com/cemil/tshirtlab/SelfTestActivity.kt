package com.cemil.tshirtlab

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.cemil.tshirtlab.ai.MobileSamEngine
import com.cemil.tshirtlab.ai.PromptPoint
import com.cemil.tshirtlab.image.CutoutComposer
import com.cemil.tshirtlab.image.ImageComposer
import com.cemil.tshirtlab.image.ImageLoader
import com.cemil.tshirtlab.image.MaskProcessor
import com.cemil.tshirtlab.image.MeshWarper
import com.cemil.tshirtlab.mannequin.LandmarkEstimator
import com.cemil.tshirtlab.mannequin.MannequinRenderer
import com.cemil.tshirtlab.mannequin.Mannequins
import com.cemil.tshirtlab.ui.theme.TShirtLabTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

/**
 * Head-less-on-UI self test that can be started on a real phone with:
 *
 * ```
 * adb shell am start -n com.cemil.tshirtlab/.SelfTestActivity \
 *     --es photo /sdcard/Download/tee.jpg
 * ```
 *
 * It performs the *whole* pipeline with the real model and prints timings / mask statistics, so a
 * device test does not depend on a human tapping around. Without an extra the bundled sample
 * photo (`assets/sample/tee_sample.jpg`) is used.
 */
class SelfTestActivity : ComponentActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var log by mutableStateOf("Test başlıyor…\n")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val photoPath = intent.getStringExtra("photo")
        setContent {
            TShirtLabTheme {
                ReportScreen(log)
            }
        }
        scope.launch {
            runCatching { runPipeline(photoPath) }
                .onFailure { append("HATA: ${it.message}\n${it.stackTraceToString().take(1500)}") }
                .also { append("Bitti.\n") }
        }
    }

    private fun append(line: String) {
        Log.i(TAG, line.trim())
        log += line
    }

    private suspend fun runPipeline(photoPath: String?) {
        val models = (application as TShirtLabApp).models
        append("model dosyaları: ${models.installedBytes() / 1_000_000} MB\n")
        val encoder = models.encoderFile
        val decoder = models.decoderFile
        append("encoder=${encoder.name} decoder=${decoder.name}\n")

        val photo = loadPhoto(photoPath)
        append("fotoğraf: ${photo.width}×${photo.height}\n")

        val engine = MobileSamEngine(encoder, decoder)
        var t = System.currentTimeMillis()
        engine.load()
        append("model yükleme: ${System.currentTimeMillis() - t} ms\n")

        t = System.currentTimeMillis()
        val encMillis = engine.prepare(photo)
        append("encoder: $encMillis ms\n")

        t = System.currentTimeMillis()
        val result = engine.segment(listOf(PromptPoint(photo.width * 0.5f, photo.height * 0.5f, true)), null, true)
        append("decoder: ${result.decoderMillis} ms, adaylar=${result.scores.joinToString { "%.2f".format(it) }} seçilen=${result.selected}\n")

        t = System.currentTimeMillis()
        val samMask = result.renderCandidate(result.selected)
        val alpha = MaskProcessor.toAlpha(
            samMask, MobileSamEngine.SAM_SIZE, MobileSamEngine.SAM_SIZE,
            photo.width, photo.height, photo.width, photo.height,
        )
        val binary = Mat()
        Imgproc.threshold(alpha, binary, 127.0, 255.0, Imgproc.THRESH_BINARY)
        alpha.release()
        val coverage = org.opencv.core.Core.countNonZero(binary) / (photo.width * photo.height).toFloat()
        val cleaned = MaskProcessor.clean(binary)
        val cleanedCoverage = org.opencv.core.Core.countNonZero(cleaned) / (photo.width * photo.height).toFloat()
        append("maske: kapsama %.3f → temizlik sonrası %.3f (%d ms)\n".format(coverage, cleanedCoverage, System.currentTimeMillis() - t))

        val photoMat = Mat()
        org.opencv.android.Utils.bitmapToMat(photo, photoMat)
        val refined = com.cemil.tshirtlab.image.GarmentRefiner.refine(photoMat, cleaned)
        photoMat.release()
        append("tişört arıtma: kapsama %.3f, ten=%s, pantolon=%s, %s, %d ms\n".format(
            refined.coverage, if (refined.skinRemoved) "çıkarıldı" else "yok",
            if (refined.hipCut) "kesildi" else "yok",
            if (refined.plausible) "makul" else "GÜVENSİZ",
            System.currentTimeMillis() - t,
        ))

        val feathered = MaskProcessor.featherEdges(refined.mask, 2)
        val cutout = CutoutComposer.applyAlpha(photo, feathered)
        var transparent = 0L
        var total = 0L
        val pixels = IntArray(photo.width * photo.height)
        cutout.getPixels(pixels, 0, photo.width, 0, 0, photo.width, photo.height)
        for (p in pixels) { total++; if ((p ushr 24) == 0) transparent++ }
        append("şeffaf PNG: %d/%d piksel saydam (%.1f%%) — alpha kanalı %s\n".format(
            transparent, total, 100.0 * transparent / total,
            if (transparent > total / 10) "DOĞRULANDI" else "SORUNLU",
        ))

        // stage 5: landmarks + warp + composition
        t = System.currentTimeMillis()
        val silhouette = CutoutComposer.silhouetteMask(cutout)
        val shape = LandmarkEstimator.estimate(silhouette)
        append("landmark: yaka=${shape.collar.x.toInt()},${shape.collar.y.toInt()} " +
            "omuz=%.0f..%.0f kol=%.0f,%.0f etek=%.0f,%.0f\n".format(
                shape.leftShoulder.x, shape.rightShoulder.x,
                shape.leftSleeveEnd.x, shape.leftSleeveEnd.y,
                shape.leftHem.x, shape.leftHem.y))
        silhouette.recycle()
        val mannequin = Mannequins.ALL[1]
        val warp = MeshWarper.warp(cutout, shape, com.cemil.tshirtlab.mannequin.GarmentShape.derive(mannequin.anchors), mannequin.canvasWidth, mannequin.canvasHeight)
        val body = MannequinRenderer.renderBody(mannequin)
        val fg = MannequinRenderer.renderForeground(mannequin)
        val composed = ImageComposer.compose(mannequin.canvasWidth, mannequin.canvasHeight, body, warp.bitmap, fg)
        append("warp + kompozisyon: ${warp.millis} ms (${warp.validTriangles} üçgen, ${warp.foldedTriangles.size} katlanmış), toplam ${System.currentTimeMillis() - t} ms\n")

        // alpha of the warped garment must not be empty
        val warpedPixels = IntArray(warp.bitmap.width * warp.bitmap.height)
        warp.bitmap.getPixels(warpedPixels, 0, warp.bitmap.width, 0, 0, warp.bitmap.width, warp.bitmap.height)
        val warpedOpaque = warpedPixels.count { (it ushr 24) > 128 }
        append("warped tişört: %d opak piksel (%.1f%% tuval), katmanlı çıktı %d×%d\n".format(
            warpedOpaque, 100.0 * warpedOpaque / warpedPixels.size, composed.width, composed.height,
        ))

        // memory probe: decode the same photo at three lower resolutions
        for (edge in listOf(3840, 2048, 1024)) {
            val before = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()
            val small = ImageLoader.scaleToFit(photo, edge, edge)
            val after = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()
            append("bellek: %d px kenar → %d×%d, Δ %.0f MB (heap max %.0f MB)\n".format(
                edge, small.width, small.height, (after - before) / 1_000_000.0,
                Runtime.getRuntime().maxMemory() / 1_000_000.0,
            ))
            if (small !== photo) small.recycle()
        }

        engine.close()
        append("TAMAM: uçtan uca akış cihazda tamamlandı.\n")
    }

    private fun loadPhoto(path: String?): Bitmap {
        if (path != null) {
            val file = java.io.File(path)
            require(file.isFile) { "fotoğraf bulunamadı: $path" }
            val bounds = ImageLoader.readBounds(file)
            val loaded = com.cemil.tshirtlab.image.LoadedImage(
                uri = android.net.Uri.EMPTY,
                localCopy = file,
                width = bounds.first,
                height = bounds.second,
                byteSize = file.length(),
                rotationDegrees = ImageLoader.readExifRotation(file),
                mimeType = "image/*",
            )
            return ImageLoader.decode(loaded, com.cemil.tshirtlab.image.DecodeRequest(2048))
        }
        return assets.open("sample/tee_sample.jpg").use { BitmapFactory.decodeStream(it) }
            ?: throw IllegalStateException("örnek fotoğraf açılamadı")
    }

    companion object {
        private const val TAG = "TShirtLabSelfTest"
    }
}

@Composable
private fun ReportScreen(text: String) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("TShirtLab · cihaz içi test", style = MaterialTheme.typography.titleLarge)
        Text(
            text,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
    }
}
