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

    /** Fallback picker for devices without the Photo Picker. */
    private val pickDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            viewModel.pickImage(uri)
            screen = Screen.Editor
        }
    }

    private var screen by mutableStateOf(Screen.Home)

    /** Hand-over bitmap between the cut-out editor and the mannequin fitter (not parcelled). */
    private var pendingCutout by mutableStateOf<Bitmap?>(null)

    /** Automatic landmarks computed by the segmentation screen for that same cut-out. */
    private var pendingShape by mutableStateOf<com.cemil.tshirtlab.mannequin.GarmentShape?>(null)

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
                        // Some minimal ROMs/emulators ship without a photo picker: fall back to a
                        // plain "open document" intent instead of crashing with ActivityNotFound.
                        runCatching {
                            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }.onFailure {
                            runCatching { pickDocument.launch(arrayOf("image/*")) }
                                .onFailure { viewModel.showMessage("Bu cihazda fotoğraf seçici bulunamadı.") }
                        }
                    },
                    onNavigate = { screen = it },
                    pendingShape = pendingShape,
                    onCutoutReady = { cutout, shape ->
                        pendingCutout = cutout
                        pendingShape = shape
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
        pendingShape = null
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
    pendingShape: com.cemil.tshirtlab.mannequin.GarmentShape?,
    onNavigate: (Screen) -> Unit,
    onCutoutReady: (Bitmap, com.cemil.tshirtlab.mannequin.GarmentShape?) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val appContext = androidx.compose.ui.platform.LocalContext.current
    val fitViewModel: FitViewModel = viewModel()
    LaunchedEffect(pendingCutout) {
        // the seed comes from the editor, so the handles are already where the fabric is
        pendingCutout?.let { fitViewModel.initialise(it, pendingShape) }
    }
    when (screen) {
        Screen.Home -> HomeScreen(
            modelAvailable = state.modelAvailable,
            onPickPhoto = onPickPhoto,
            onDownloads = { onNavigate(Screen.Downloads) },
            onBenchmark = { onNavigate(Screen.Benchmark) },
            onRefreshModels = viewModel::refreshModelAvailability,
            onShowMannequins = { onNavigate(Screen.Mannequins) },
            onOpenLab = {
                // the Lab is a separate activity: it needs its own picker + share intent
                appContext.startActivity(
                    android.content.Intent(appContext, com.cemil.tshirtlab.dev.SegmentationLabActivity::class.java),
                )
            },
        )
        Screen.Editor -> EditorScreen(
            viewModel = viewModel,
            onBack = { onNavigate(Screen.Home) },
            onOpenFit = { cutout, shape -> onCutoutReady(cutout, shape) },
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