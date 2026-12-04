package com.cemil.tshirtlab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun ModelDownloadsScreen(onBack: () -> Unit) {
    InfoPage(title = "Model dosyaları", onBack = onBack) {
        Text(
            "Bu uygulama modeli internetten indirmez (INTERNET izni yok). Ağırlıkları bir kez " +
                "bilgisayardan telefona kopyalamanız gerekir.",
            style = MaterialTheme.typography.bodyMedium,
        )
        CodeBlock(
            """
            # 1) Repo kökünde (Mac)
            cd TShirtLab
            pip install -r exporter/requirements.txt
            python exporter/export_mobilesam.py \
              --checkpoint weights/mobile_sam.pt \
              --out app/src/main/assets/models

            # 2) Ya uygulamayı yeniden derleyin (Gradle) ya da doğrudan cihaza atın:
            adb push app/src/main/assets/models/mobilesam_encoder.onnx \
              /data/local/tmp/
            adb shell run-as com.cemil.tshirtlab mkdir -p files/models
            adb shell "cat /data/local/tmp/mobilesam_encoder.onnx | \
              run-as com.cemil.tshirtlab sh -c 'cat > files/models/mobilesam_encoder.onnx'"
            """.trimIndent(),
        )
        Text(
            "Model: MobileSAM (ChaoningZhang/MobileSAM, Apache-2.0). Şekiller: encoder girişi " +
                "[1,3,1024,1024], decoder çıkışı [1,3,256,256] + [1,3] IoU.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun BenchmarkScreen(viewModel: EditorViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    InfoPage(title = "Performans", onBack = onBack) {
        Text(
            "Değerler son çalıştırılan görselden gelir; hepsi cihaz üzerinde ölçülür.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        state.benchmark.lines().forEach { (label, value) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(label, style = MaterialTheme.typography.bodyMedium)
                Text(value, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)
            }
        }
        Text(
            "İpucu: Galaxy S25’te XNNPACK ile encoder ~1-2 s, decoder ~150-300 ms beklenir. " +
                "NNAPI bazı sürümlerde daha yavaş olabilir; sağlayıcıyı değiştirmek için " +
                "MobileSamEngine.EngineOptions.provider kullanılır.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun InfoPage(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Geri") }
            Text(title, style = MaterialTheme.typography.titleLarge)
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }
}

@Composable
private fun CodeBlock(text: String) {
    Text(
        text,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
            .padding(14.dp),
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
    )
}