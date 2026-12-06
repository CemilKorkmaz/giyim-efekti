package com.cemil.tshirtlab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cemil.tshirtlab.image.GallerySaver
import com.cemil.tshirtlab.mannequin.Mannequins
import com.cemil.tshirtlab.mannequin.TeeShape
import com.cemil.tshirtlab.ui.components.CheckerBoard

/**
 * Stage 4-5 screen.
 *
 * v0.7.0 change (the brief's P1 item): **two fully separate editing modes**, chosen with a segmented
 * control at the top:
 *
 *  1. *Ürün* (garment) — the photographed tee's cut-out with its nine points, its own zoom/pan state.
 *  2. *Manken* (mannequin) — the rendered body with its nine anchors, its own zoom/pan state.
 *
 * Each mode gets its own [LandmarkEditor] instance (keyed by mode and bitmap) so zoom, pan and the
 * grabbed handle cannot leak from one mode into the other. The controls live in a scrollable column
 * with a maximum height, so nothing spills off a phone screen in landscape or a tablet.
 */
@Composable
fun FitScreen(
    viewModel: FitViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val configuration = LocalConfiguration.current
    // landscape phones have very little vertical room: keep the canvas small and the controls
    // scrollable instead of letting the buttons overlap the image
    val compact = configuration.screenHeightDp < 560

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Geri") }
            Column(Modifier.weight(1f)) {
                Text("Mankene yerleştir", style = MaterialTheme.typography.titleMedium)
                Text(
                    "${state.mannequin.displayName} · ${state.warpMillis} ms",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        }

        // ---- mode switch: the two edits are separate, and the label says which space you are in
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            FitEditMode.entries.forEachIndexed { index, mode ->
                SegmentedButton(
                    selected = state.mode == mode,
                    onClick = { viewModel.switchMode(mode) },
                    shape = SegmentedButtonDefaults.itemShape(index, FitEditMode.entries.size),
                ) {
                    Text(if (mode == FitEditMode.GARMENT) "1 · Ürün" else "2 · Manken")
                }
            }
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            val bitmap = viewModel.activeBitmap(state)
            val shape = viewModel.activeShape(state)
            if (bitmap == null || shape == null) {
                Text(
                    "Hazırlanıyor…",
                    Modifier.align(Alignment.Center),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                CheckerBoard(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp)),
                ) {
                    // `key` per mode+bitmap: a new editor instance per mode, so zoom/pan/active
                    // handle state physically cannot cross over
                    androidx.compose.runtime.key(state.mode, bitmap) {
                        LandmarkEditor(
                            bitmap = bitmap,
                            shape = shape,
                            showHandles = state.showHandles,
                            accent = if (state.mode == FitEditMode.GARMENT) Color(0xFF7C5CFF) else Color(0xFF20A060),
                            onDrag = viewModel::moveHandle,
                            onPicked = { viewModel.setSelectedHandle(it) },
                        )
                    }
                }
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = if (compact) 190.dp else 300.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // what this mode edits, in one line, so the user never has to guess
            Text(
                state.mode.hint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Mannequins.ALL.forEach { mannequin ->
                    FilterChip(
                        selected = state.mannequin.id == mannequin.id,
                        onClick = { viewModel.selectMannequin(mannequin) },
                        label = { Text(mannequin.displayName) },
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { viewModel.setShowHandles(!state.showHandles) }) {
                    Text(if (state.showHandles) "Noktaları gizle" else "Noktaları göster")
                }
                TextButton(onClick = {
                    if (state.mode == FitEditMode.GARMENT) viewModel.resetSourceShape() else viewModel.resetTargetShape()
                }) {
                    Icon(Icons.Default.Refresh, contentDescription = null, Modifier.size(16.dp))
                    Text(if (state.mode == FitEditMode.GARMENT) " Ürün noktalarını sıfırla" else " Manken noktalarını sıfırla")
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Gölge", style = MaterialTheme.typography.labelMedium)
                Switch(checked = state.shadow, onCheckedChange = viewModel::setShadow)
                Spacer(Modifier.size(12.dp))
                Text("Ön kol katmanı", style = MaterialTheme.typography.labelMedium)
                Switch(checked = state.showForeground, onCheckedChange = viewModel::setUseForeground)
            }

            val selected = state.selectedHandle
            Text(
                if (selected != null) {
                    val point = viewModel.activeShape(state)?.get(selected)
                    "${selected + 1}. ${TeeShape.LABELS[selected]} · x=${point?.x?.toInt()} y=${point?.y?.toInt()}"
                } else {
                    state.status
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Start,
            )
            state.placement?.let { p ->
                Text(
                    "Otomatik yerleşim: ölçek ×%.2f, genişlik düzeltmesi ×%.2f, sapma %d%%".format(
                        p.scale, p.widthCorrection, (p.distortion * 100).toInt(),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.warnings.firstOrNull()?.let {
                Text("⚠ $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { viewModel.export(GallerySaver.Format.PNG) }, enabled = state.composed != null) {
                    Text("PNG kaydet")
                }
                TextButton(onClick = { viewModel.export(GallerySaver.Format.JPEG) }, enabled = state.composed != null) {
                    Text("JPEG kaydet")
                }
                Spacer(Modifier.weight(1f))
            }

            state.error?.let {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(it, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = viewModel::dismissError) { Text("Tamam") }
                }
            }
        }
    }
}
