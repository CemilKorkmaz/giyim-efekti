package com.cemil.tshirtlab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun HomeScreen(
    modelAvailable: Boolean,
    onPickPhoto: () -> Unit,
    onDownloads: () -> Unit,
    onBenchmark: () -> Unit,
    onRefreshModels: () -> Unit,
    onShowMannequins: () -> Unit,
    onOpenLab: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Text("TShirtLab", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        Text(
            "Tişörtü fotoğraftan kes, şeffaf PNG olarak dışa aktar. Tüm işlemler telefonun içinde çalışır.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistChip(onClick = {}, label = { Text("Çevrimdışı") }, leadingIcon = {
                Icon(Icons.Default.WifiOff, null, Modifier.size(16.dp))
            })
            AssistChip(onClick = {}, label = { Text("On-device AI") }, leadingIcon = {
                Icon(Icons.Default.AutoAwesome, null, Modifier.size(16.dp))
            })
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(20.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("1 · Fotoğraf seç", style = MaterialTheme.typography.titleMedium)
            Text(
                "Düz zemin, askı ya da tek başına çekilmiş bir tişört fotoğrafı en iyi sonucu verir.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = onPickPhoto,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Icon(Icons.Default.PhotoLibrary, null, Modifier.size(20.dp))
                Spacer(Modifier.size(10.dp))
                Text("Galeriden fotoğraf seç")
            }
            Text(
                "2 · Tişörtün üzerine dokun → MobileSAM maskeyi çıkarır → OpenCV kenarları temizler.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(20.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Bolt, null, Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text("Model durumu", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                if (modelAvailable) "İnsan ayrıştırma modeli cihazda hazır (giyilmiş tişört otomatik ayrılır)."
                else "Model dosyaları bulunamadı. README → “Model dosyaları” adımlarını izleyin.",
                style = MaterialTheme.typography.bodyMedium,
                color = if (modelAvailable) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
            )
            OutlinedButton(onClick = onDownloads, modifier = Modifier.fillMaxWidth()) {
                Text("Model kurulum adımlarını göster")
            }
            OutlinedButton(onClick = onRefreshModels, modifier = Modifier.fillMaxWidth()) {
                Text("Modeli yeniden kontrol et")
            }
            OutlinedButton(onClick = onShowMannequins, modifier = Modifier.fillMaxWidth()) {
                Text("2D mankenler")
            }
            // v0.6.0: developer tools are behind one menu instead of three buttons in the main flow
            var devMenuOpen by remember { mutableStateOf(false) }
            OutlinedButton(
                onClick = { devMenuOpen = !devMenuOpen },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (devMenuOpen) "Geliştirici araçlarını kapat" else "Geliştirici araçları")
            }
            if (devMenuOpen) {
                OutlinedButton(onClick = onBenchmark, modifier = Modifier.fillMaxWidth()) {
                    Text("Performans / benchmark")
                }
                OutlinedButton(onClick = onOpenLab, modifier = Modifier.fillMaxWidth()) {
                    Text("Segmentation Lab (14 aşama + ZIP rapor)")
                }
            }
        }

        Text(
            "Model: MobileSAM (Apache-2.0) · Runtime: ONNX Runtime Mobile · Görüntü işleme: OpenCV 4.10",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 24.dp),
        )
    }
}
