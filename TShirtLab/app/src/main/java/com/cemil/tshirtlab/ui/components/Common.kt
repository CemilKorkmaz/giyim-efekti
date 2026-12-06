package com.cemil.tshirtlab.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import com.cemil.tshirtlab.core.WorkProgress
import com.cemil.tshirtlab.ui.theme.CheckerDark
import com.cemil.tshirtlab.ui.theme.CheckerLight

/**
 * Checkerboard backdrop so the user can actually see the transparent areas of the cut-out
 * (transparent pixels over a dark UI otherwise look like nothing happened).
 */
@Composable
fun CheckerBoard(modifier: Modifier = Modifier, cell: Float = 18f, content: @Composable () -> Unit) {
    Box(modifier = modifier) {
        Canvas(Modifier.matchParentSize()) {
            // read the themed colours inside the draw scope, not at composition
            val light = CheckerLight
            val dark = CheckerDark
            val cellPx = cell * density
            val cols = (size.width / cellPx).toInt() + 1
            val rows = (size.height / cellPx).toInt() + 1
            drawRect(dark)
            for (row in 0 until rows) {
                for (col in 0 until cols) {
                    if ((row + col) % 2 == 0) {
                        drawRect(
                            color = light,
                            topLeft = Offset(col * cellPx, row * cellPx),
                            size = Size(cellPx, cellPx),
                        )
                    }
                }
            }
        }
        content()
    }
}

@Composable
fun InfoChip(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
fun ProgressCard(progress: WorkProgress?, modifier: Modifier = Modifier) {
    when (progress) {
        is WorkProgress.Preparing -> Row(
            modifier = modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(progress.message, style = MaterialTheme.typography.bodyMedium)
        }

        is WorkProgress.Running -> Column(
            modifier = modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                .padding(16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(progress.stage, style = MaterialTheme.typography.titleSmall)
                Text("${(progress.fraction * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
            }
            if (progress.detail.isNotBlank()) {
                Text(
                    progress.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LinearProgressIndicator(
                progress = { progress.fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .height(6.dp),
            )
        }

        is WorkProgress.Done -> Text(
            "İşlem ${progress.millis} ms sürdü",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
            modifier = modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        )

        null -> Unit
    }
}

