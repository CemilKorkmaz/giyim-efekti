package com.cemil.tshirtlab.dev

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.cemil.tshirtlab.TShirtLabApp
import com.cemil.tshirtlab.ai.HumanParsingEngine
import com.cemil.tshirtlab.image.DecodeRequest
import com.cemil.tshirtlab.image.ImageLoader
import com.cemil.tshirtlab.ui.components.CheckerBoard
import com.cemil.tshirtlab.ui.theme.TShirtLabTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Developer screen for the segmentation pipeline (v0.6.0 P0-5).
 *
 * Reachable from the in-app developer menu and directly:
 * ```
 * adb shell am start -n com.cemil.tshirtlab/.dev.SegmentationLabActivity
 * ```
 *
 * Shows original / semantic classes / raw mask / refined mask / overlay / cut-out on
 * transparent, white and black, pinch-zoom + pan (a 1-px mask defect is invisible at fit-to-screen),
 * save-one-stage-as-PNG, and "Test raporu (ZIP)" → the full `TShirtLab-Test-Report.zip` through the
 * Android share sheet. The app has no INTERNET permission, so nothing can leave the device on its own.
 */
class SegmentationLabActivity : ComponentActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** Registered once in onCreate; the Compose screen triggers it through [onPickRequested]. */
    private var pickAction: (() -> Unit)? = null
    private var photo: Bitmap? = null
    private var report: SegmentationLab.Report? = null

    private var busy by mutableStateOf(false)
    private var message by mutableStateOf("")
    private var stageFiles by mutableStateOf<List<File>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as TShirtLabApp

        fun pick(uri: android.net.Uri) {
            scope.launch {
                busy = true
                message = "Fotoğraf okunuyor…"
                runCatching {
                    val loaded = withContext(Dispatchers.IO) {
                        ImageLoader.importFrom(contentResolver, uri, cacheDir)
                    }
                    val bmp = withContext(Dispatchers.Default) {
                        ImageLoader.decode(loaded, DecodeRequest(ImageLoader.MAX_FULL_EDGE))
                    }
                    photo = bmp
                    stageFiles = emptyList()
                    message = "Hazır — ${bmp.width}×${bmp.height}. 'Aşamaları üret' düğmesine basın."
                }.onFailure { message = "Fotoğraf okunamadı: ${it.message}" }
                busy = false
            }
        }

        fun run() {
            val bmp = photo
            if (bmp == null) {
                message = "Önce fotoğraf seçin."
                return
            }
            scope.launch {
                busy = true
                message = "Model yükleniyor…"
                runCatching {
                    val parser = HumanParsingEngine(
                        modelFile = app.models.parsingFile,
                        options = HumanParsingEngine.EngineOptions(dataset = HumanParsingEngine.Dataset.LIP),
                    )
                    try {
                        parser.load { }
                        message = "14 aşama üretiliyor…"
                        val built = withContext(Dispatchers.Default) {
                            SegmentationLab.buildReport(this@SegmentationLabActivity, bmp, parser)
                        }
                        report = built
                        stageFiles = built.files
                        message = "Rapor hazır: ${built.millis / 1000} sn, ${built.files.size} PNG. ZIP paylaşabilirsiniz."
                    } finally {
                        parser.close()
                    }
                }.onFailure { message = "Hata: ${it.message ?: it::class.java.simpleName}" }
                busy = false
            }
        }

        fun share() {
            val zip = report?.zip
            if (zip == null || !zip.exists()) {
                message = "Önce rapor üretin."
                return
            }
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", zip)
            startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = "application/zip"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    },
                    "Test raporunu paylaş",
                ),
            )
        }

        val launchPicker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) pick(uri)
        }
        pickAction = {
            launchPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }

        setContent {
            TShirtLabTheme {
                LabScreen(
                    busy = busy,
                    message = message,
                    stages = stageFiles,
                    onPick = { pickAction?.invoke() },
                    onRun = ::run,
                    onShare = ::share,
                )
            }
        }
    }

}

@Composable
private fun LabScreen(
    busy: Boolean,
    message: String,
    stages: List<File>,
    onPick: () -> Unit,
    onRun: () -> Unit,
    onShare: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Segmentation Lab · geliştirici", style = MaterialTheme.typography.titleMedium)
        Text(
            "Her aşama ayrı PNG. Hiçbir şey yüklenmez; rapor yalnızca siz paylaşırsanız cihazdan çıkar.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onPick) { Text("Fotoğraf seç") }
            Button(onClick = onRun, enabled = !busy) { Text("Aşamaları üret") }
            OutlinedButton(onClick = onShare) { Text("ZIP paylaş") }
        }
        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text("  $message", style = MaterialTheme.typography.bodySmall)
            }
        } else {
            Text(message, style = MaterialTheme.typography.bodySmall)
        }

        if (stages.isNotEmpty()) {
            var selected by remember { mutableStateOf(0) }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(stages) { i, f ->
                    FilterChip(
                        selected = selected == i,
                        onClick = { selected = i },
                        label = { Text(f.nameWithoutExtension, fontSize = 11.sp) },
                    )
                }
            }
            val file = stages[selected.coerceIn(stages.indices)]
            val bitmap = remember(file) { BitmapFactory.decodeFile(file.absolutePath) }
            if (bitmap != null) {
                ZoomableImage(bitmap)
            }
        }
    }
}

/** Pinch-zoom + pan on a decoded stage PNG. */
@Composable
private fun ZoomableImage(bitmap: Bitmap) {
    var scale by remember(bitmap) { mutableStateOf(1f) }
    var offset by remember(bitmap) { mutableStateOf(Offset.Zero) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(420.dp)
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
            .pointerInput(bitmap) {
                detectTransformGestures { _, pan, zoom, _ ->
                    scale = (scale * zoom).coerceIn(1f, 8f)
                    offset = if (scale <= 1.01f) Offset.Zero else offset + pan
                }
            },
    ) {
        CheckerBoard(Modifier.fillMaxSize()) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y,
                    ),
                contentScale = ContentScale.Fit,
            )
        }
    }
}
