package com.cemil.tshirtlab

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cemil.tshirtlab.ui.BenchmarkScreen
import com.cemil.tshirtlab.ui.EditorScreen
import com.cemil.tshirtlab.ui.EditorViewModel
import com.cemil.tshirtlab.ui.HomeScreen
import com.cemil.tshirtlab.ui.ModelDownloadsScreen
import com.cemil.tshirtlab.ui.theme.TShirtLabTheme

class MainActivity : ComponentActivity() {

    private val viewModel: EditorViewModel by viewModels()

    /** Android Photo Picker — no storage permission, no full gallery access. */
    private val pickPhoto = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            viewModel.pickImage(uri)
            screen = Screen.Editor
        }
    }

    private var screen by mutableStateOf(Screen.Home)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TShirtLabTheme {
                AppRoot(
                    screen = screen,
                    viewModel = viewModel,
                    onPickPhoto = {
                        pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onNavigate = { screen = it },
                )
            }
        }
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        // Screen selection is cheap state; restart from home is fine and avoids stale jobs.
        screen = Screen.Home
    }
}

enum class Screen { Home, Editor, Downloads, Benchmark }

@Composable
private fun AppRoot(
    screen: Screen,
    viewModel: EditorViewModel,
    onPickPhoto: () -> Unit,
    onNavigate: (Screen) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    when (screen) {
        Screen.Home -> HomeScreen(
            modelAvailable = state.modelAvailable,
            onPickPhoto = onPickPhoto,
            onDownloads = { onNavigate(Screen.Downloads) },
            onBenchmark = { onNavigate(Screen.Benchmark) },
            onRefreshModels = viewModel::refreshModelAvailability,
        )
        Screen.Editor -> EditorScreen(viewModel = viewModel, onBack = { onNavigate(Screen.Home) })
        Screen.Downloads -> ModelDownloadsScreen(onBack = { onNavigate(Screen.Home) })
        Screen.Benchmark -> BenchmarkScreen(viewModel = viewModel, onBack = { onNavigate(Screen.Home) })
    }
}