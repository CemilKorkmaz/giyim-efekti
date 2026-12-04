package com.cemil.tshirtlab

import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cemil.tshirtlab.ui.BenchmarkScreen
import com.cemil.tshirtlab.ui.FitScreen
import com.cemil.tshirtlab.ui.FitViewModel
import com.cemil.tshirtlab.ui.EditorScreen
import com.cemil.tshirtlab.ui.EditorViewModel
import com.cemil.tshirtlab.ui.HomeScreen
import com.cemil.tshirtlab.ui.MannequinGalleryScreen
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

    /** Hand-over bitmap between the cut-out editor and the mannequin fitter (not parcelled). */
    private var pendingCutout by mutableStateOf<Bitmap?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TShirtLabTheme {
                AppRoot(
                    screen = screen,
                    pendingCutout = pendingCutout,
                    viewModel = viewModel,
                    onPickPhoto = {
                        pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onNavigate = { screen = it },
                    onCutoutReady = { cutout ->
                        pendingCutout = cutout
                        screen = Screen.Fit
                    },
                )
            }
        }
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        // The cut-out bitmap is not parcelled: after a process death start from home again.
        pendingCutout = null
        screen = Screen.Home
    }
}

enum class Screen { Home, Editor, Fit, Mannequins, Downloads, Benchmark }

@Composable
private fun AppRoot(
    screen: Screen,
    pendingCutout: Bitmap?,
    viewModel: EditorViewModel,
    onPickPhoto: () -> Unit,
    onNavigate: (Screen) -> Unit,
    onCutoutReady: (Bitmap) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val fitViewModel: FitViewModel = viewModel()
    LaunchedEffect(pendingCutout) {
        pendingCutout?.let { fitViewModel.initialise(it) }
    }
    when (screen) {
        Screen.Home -> HomeScreen(
            modelAvailable = state.modelAvailable,
            onPickPhoto = onPickPhoto,
            onDownloads = { onNavigate(Screen.Downloads) },
            onBenchmark = { onNavigate(Screen.Benchmark) },
            onRefreshModels = viewModel::refreshModelAvailability,
            onShowMannequins = { onNavigate(Screen.Mannequins) },
        )
        Screen.Editor -> EditorScreen(
            viewModel = viewModel,
            onBack = { onNavigate(Screen.Home) },
            onOpenFit = onCutoutReady,
        )
        Screen.Fit -> FitScreen(
            viewModel = fitViewModel,
            onBack = { onNavigate(Screen.Editor) },
        )
        Screen.Mannequins -> MannequinGalleryScreen(onBack = { onNavigate(Screen.Home) })
        Screen.Downloads -> ModelDownloadsScreen(onBack = { onNavigate(Screen.Home) })
        Screen.Benchmark -> BenchmarkScreen(viewModel = viewModel, onBack = { onNavigate(Screen.Home) })
    }
}