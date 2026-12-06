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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cemil.tshirtlab.image.GallerySaver
import com.cemil.tshirtlab.mannequin.Mannequins
import com.cemil.tshirtlab.mannequin.TeeShape
import com.cemil.tshirtlab.ui.components.CheckerBoard

/**
 * Stage 4-5 screen: pick a mannequin, drag the nine t-shirt landmarks, see the mesh warp with
 * body / garment / forearm layers composed, export the result.
 */
@Composable
fun FitScreen(
    viewModel: FitViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Geri") }
            Column(Modifier.weight(1f)) {
                Text("Mankene yerleştir", style = MaterialTheme.typography.titleMedium)
                Text(
                    "${state.mannequin.displayName} · ${state.warpMillis} ms warp",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
        ) {
            val preview = state.composed
            val cutout = state.cutout
            if (preview == null || cutout == null || state.sourceShape == null) {
                Text(
                    "Hazırlanıyor…",
                    Modifier.align(Alignment.Center),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                // While editing, show the garment over a checkerboard so the silhouette is visible;
                // with handles off, show the real composition (body + tee + forearms).
                if (state.showHandles) {
                    CheckerBoard(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp)),
                    ) {
                        val warped = state.warped ?: cutout
                        HandleCanvas(
                            bitmap = warped,
                            handles = if (state.mode == FitEditMode.DRAG_SOURCE) state.sourceShape!!.toTeeShape() else state.targetShape,
                            handlesVisible = true,
                            onDrag = viewModel::moveHandle,
                        )
                    }
                } else {
                    HandleCanvas(
                        bitmap = preview,
                        handles = state.targetShape,
                        handlesVisible = false,
                        onDrag = { _, _, _ -> },
                    )
                }
            }
        }

        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // mannequin picker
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
                AssistChip(
                    onClick = {
                        viewModel.setMode(
                            if (state.mode == FitEditMode.DRAG_SOURCE) FitEditMode.DRAG_TARGET else FitEditMode.DRAG_SOURCE,
                        )
                    },
                    label = {
                        Text(if (state.mode == FitEditMode.DRAG_SOURCE) "Tişört noktaları" else "Manken noktaları")
                    },
                )
                IconButton(onClick = { viewModel.setShowHandles(!state.showHandles) }) {
                    Icon(
                        if (state.showHandles) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                        contentDescription = "Noktaları göster/gizle",
                    )
                }
                IconButton(onClick = { viewModel.setUseForeground(!state.showForeground) }) {
                    Icon(Icons.Default.Check, contentDescription = "Ön kol katmanı")
                }
                IconButton(onClick = {
                    if (state.mode == FitEditMode.DRAG_SOURCE) viewModel.resetSourceShape() else viewModel.resetTargetShape()
                }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Noktaları sıfırla")
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Gölge", style = MaterialTheme.typography.labelMedium)
                Switch(checked = state.shadow, onCheckedChange = viewModel::setShadow)
                Spacer(Modifier.size(8.dp))
                Text("Ön kol katmanı", style = MaterialTheme.typography.labelMedium)
                Switch(checked = state.showForeground, onCheckedChange = viewModel::setUseForeground)
            }

            val selected = state.selectedHandle
            Text(
                if (selected != null) {
                    val point = (if (state.mode == FitEditMode.DRAG_SOURCE) state.sourceShape?.toTeeShape() else state.targetShape)
                        ?.get(selected)
                    "${selected + 1}. ${TeeShape.LABELS[selected]} · " +
                        "x=${point?.x?.toInt()} y=${point?.y?.toInt()}"
                } else {
                    state.status
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Start,
            )
            state.placement?.let { p ->
                Text(
                    // v0.6.0: this printed a literal "%d"; it is now a real percentage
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
