package com.cemil.tshirtlab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cemil.tshirtlab.ui.components.CheckerBoard
import com.cemil.tshirtlab.ui.components.ProgressCard

/**
 * Stage 1-3 screen: photo + tap-to-segment + brush corrections + transparent preview.
 */
@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    onBack: () -> Unit,
    onOpenFit: (android.graphics.Bitmap, com.cemil.tshirtlab.mannequin.GarmentShape?) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(state.goToFit) {
        val cutout = state.cutout
        if (state.goToFit && cutout != null) {
            viewModel.consumeFitRequest()
            onOpenFit(cutout, state.garmentShape)
        }
    }

    if (state.showMaskWarning) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = viewModel::dismissMaskWarning,
            title = { Text("Maske güvenilir değil") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Ayrılan alan tişört için beklenen büyüklükte değil " +
                            "(kapsama %${(state.coverage * 100).toInt()}).",
                    )
                    state.refineNotes.forEach { note -> Text("• $note", style = MaterialTheme.typography.bodySmall) }
                    Text("Tişörtün eksik kalan yerine dokunarak maskeyi tamamlayabilirsiniz.")
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::dismissMaskWarning) { Text("Düzeltmeye dön") }
            },
            dismissButton = {
                TextButton(onClick = viewModel::forceFit) { Text("Yine de mankende dene") }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Geri") }
            Column(Modifier.weight(1f)) {
                Text("Düzenle", style = MaterialTheme.typography.titleMedium)
                val info = state.image
                if (info != null) {
                    Text(
                        "${info.width}×${info.height} px · ${com.cemil.tshirtlab.image.ImageLoader.formatRatio(info.width, info.height)} · " +
                            com.cemil.tshirtlab.image.ImageLoader.formatBytes(info.byteSize),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (state.loading) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.size(12.dp))
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
        ) {
            val bitmap = state.bitmap
            if (bitmap == null) {
                Text(
                    "Fotoğraf yüklenmedi.",
                    modifier = Modifier.align(Alignment.Center),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (state.cutout != null && !state.showOriginal) {
                // v0.6.0: the cut-out is the *default* preview after a successful separation (the
                // v0.5.0 screen kept showing the original photo, which read as "nothing happened").
                // The checkerboard makes the transparency visible, and the label removes any doubt.
                CheckerBoard(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp)),
                ) {
                    ImageCanvas(
                        bitmap = state.cutout!!,
                        modifier = Modifier.fillMaxSize(),
                        brushRadius = if (state.mode != ToolMode.SELECT) state.brushRadius else 0f,
                        onTap = { x, y -> viewModel.onTap(x, y) },
                        onDrag = if (state.mode != ToolMode.SELECT) {
                            { x, y -> viewModel.onTap(x, y) }
                        } else null,
                    )
                }
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                        .clickable { viewModel.toggleShowOriginal() }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Orijinali göster", color = Color.White, style = MaterialTheme.typography.labelMedium)
                }
                Text(
                    "Arka plan kaldırıldı — damalı alan şeffaftır",
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(10.dp)
                        .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                )
            } else {
                ImageCanvas(
                    bitmap = bitmap,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp)),
                    showPoints = state.points.map { Offset(it.x, it.y) to it.positive },
                    onTap = { x, y -> viewModel.onTap(x, y) },
                )
                if (state.points.isEmpty() && !state.loading) {
                    Text(
                        if (state.sourceMode == ExtractionMode.WORN) {
                            "\"Tişörtü otomatik ayır\" düğmesine basın"
                        } else {
                            "Tişörtün ortasına dokunun"
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 24.dp)
                            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ProgressCard(state.progress)

            // v0.5.0 flow, step 1: how was this garment photographed?
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToolChip(
                    label = "Giymiş (üzerinde)",
                    selected = state.sourceMode == ExtractionMode.WORN,
                    icon = { Icon(Icons.Default.Person, null, Modifier.size(16.dp)) },
                    onClick = { viewModel.setSourceMode(ExtractionMode.WORN) },
                )
                ToolChip(
                    label = "Tek başına / düz",
                    selected = state.sourceMode == ExtractionMode.STANDALONE,
                    icon = { Icon(Icons.Default.Checkroom, null, Modifier.size(16.dp)) },
                    onClick = { viewModel.setSourceMode(ExtractionMode.STANDALONE) },
                )
            }

            if (state.sourceMode == ExtractionMode.WORN) {
                if (state.experimentalParserAvailable) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Deneysel BGR ayrıştırma", style = MaterialTheme.typography.bodyMedium)
                            Text("Yalnızca test sürümünde. Bir sonraki ayrıştırmaya uygulanır; örtülü kumaşı tamamlamaz.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        androidx.compose.material3.Switch(
                            checked = state.experimentalParser,
                            onCheckedChange = viewModel::setExperimentalParser,
                            enabled = !state.loading,
                        )
                    }
                }
                androidx.compose.material3.Button(
                    onClick = viewModel::extractWornGarment,
                    enabled = !state.loading && state.bitmap != null,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.AutoAwesome, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(if (state.hasMask) "Tişörtü yeniden ayır" else "Tişörtü otomatik ayır")
                }
                if (state.parsePasses > 1) {
                    Text(
                        "Ayrıştırma iki geçişte yapıldı (kişi kırpılarak), model güveni " +
                            "artırıldı. Giysi türü: ${state.garmentType}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (!state.hasMask) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolChip(
                        label = "Tişört",
                        selected = !state.markBackground,
                        icon = { Icon(Icons.Default.TouchApp, null, Modifier.size(16.dp)) },
                        onClick = { viewModel.setMarkBackground(false) },
                    )
                    ToolChip(
                        label = "Arka plan",
                        selected = state.markBackground,
                        icon = { Icon(Icons.Default.Remove, null, Modifier.size(16.dp)) },
                        onClick = { viewModel.setMarkBackground(true) },
                    )
                }
            }

            // Verification summary: what the refiner actually did, and whether the mask can be
            // trusted for the next stage. Shown before any warp (brief §5).
            if (state.hasMask) {
                MaskReport(state)
            }

            if (state.hasMask) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolChip(
                        label = "Dokun",
                        selected = state.mode == ToolMode.SELECT,
                        icon = { Icon(Icons.Default.TouchApp, null, Modifier.size(16.dp)) },
                        onClick = { viewModel.setMode(ToolMode.SELECT) },
                    )
                    ToolChip(
                        label = "Ekle",
                        selected = state.mode == ToolMode.ADD,
                        icon = { Icon(Icons.Default.Brush, null, Modifier.size(16.dp)) },
                        onClick = { viewModel.setMode(ToolMode.ADD) },
                    )
                    ToolChip(
                        label = "Sil",
                        selected = state.mode == ToolMode.ERASE,
                        icon = { Icon(Icons.Default.Delete, null, Modifier.size(16.dp)) },
                        onClick = { viewModel.setMode(ToolMode.ERASE) },
                    )
                    ToolChip(
                        label = "Arka plan",
                        selected = state.mode == ToolMode.SELECT && state.markBackground,
                        icon = { Icon(Icons.Default.Remove, null, Modifier.size(16.dp)) },
                        onClick = {
                            viewModel.setMode(ToolMode.SELECT)
                            viewModel.setMarkBackground(!state.markBackground)
                        },
                    )
                }
                if (state.mode != ToolMode.SELECT) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Remove, null, Modifier.size(16.dp))
                        Slider(
                            value = state.brushRadius,
                            onValueChange = viewModel::setBrushRadius,
                            valueRange = 4f..120f,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 8.dp),
                        )
                        Icon(Icons.Default.Add, null, Modifier.size(16.dp))
                    }
                }
            }

            if (state.iouScores.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.iouScores.forEachIndexed { index, score ->
                        ToolChip(
                            label = "Aday ${index + 1} · %${(score * 100).toInt()}",
                            selected = state.selectedMask == index,
                            icon = { Icon(Icons.Default.Layers, null, Modifier.size(16.dp)) },
                            onClick = { viewModel.selectCandidate(index) },
                        )
                    }
                }
            }

            Text(
                state.statusMessage.ifBlank { "Tişörtün üzerine dokunun." },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { viewModel.export(com.cemil.tshirtlab.image.GallerySaver.Format.PNG) }, enabled = state.hasMask) {
                    Text("PNG kaydet")
                }
                TextButton(onClick = { viewModel.export(com.cemil.tshirtlab.image.GallerySaver.Format.JPEG) }, enabled = state.hasMask) {
                    Text("JPEG kaydet")
                }
                Spacer(Modifier.weight(1f))
                if (state.hasMask) {
                    TextButton(onClick = viewModel::clearMask) { Text("Maskeyi sıfırla") }
                }
            }
            androidx.compose.material3.Button(
                onClick = viewModel::requestFit,
                enabled = state.hasMask,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Mankene yerleştir →")
            }

            if (state.error != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        state.error!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = viewModel::dismissError) { Text("Tamam") }
                }
            }
        }
    }
}

@Composable
private fun ToolChip(
    label: String,
    selected: Boolean,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    AssistChip(
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = icon,
        colors = if (selected) {
            AssistChipDefaults.assistChipColors(
                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f),
                labelColor = MaterialTheme.colorScheme.primary,
                leadingIconContentColor = MaterialTheme.colorScheme.primary,
            )
        } else {
            AssistChipDefaults.assistChipColors()
        },
        border = if (selected) {
            androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
        } else null,
    )
}

/**
 * One-line-per-fact report of the garment refiner, shown on the verification screen:
 * what was removed from the model mask and how much of the frame the garment covers.
 */
@Composable
private fun MaskReport(state: EditorUiState) {
    val ok = state.maskPlausible
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            if (ok) "Tişört maskesi: %${(state.coverage * 100).toInt()} kapsama"
            else "Maske güvensiz: %${(state.coverage * 100).toInt()} kapsama",
            style = MaterialTheme.typography.labelLarge,
            color = if (ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
        )
        state.refineNotes.take(3).forEach {
            Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
