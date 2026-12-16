package com.cemil.garmentsmoke

import android.net.Uri
import android.util.Log
import com.cemil.tshirtlab.engine.GarmentPreviewSession
import com.cemil.tshirtlab.engine.LocalGarmentBridge
import expo.modules.kotlin.functions.Coroutine
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import expo.modules.kotlin.records.Field
import expo.modules.kotlin.records.Record
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class SmokePoint : Record {
    @Field var x: Double = Double.NaN
    @Field var y: Double = Double.NaN
    @Field var positive: Boolean = false
}

class GarmentSmokeModule : Module() {
    private val context get() = checkNotNull(appContext.reactContext).applicationContext
    private val adapter = lazy { LocalGarmentBridge(context) }

    override fun definition() = ModuleDefinition {
        Name("GarmentSmoke")

        // Isolated test fixture helper; not part of the host application's API.
        AsyncFunction("fixtureUri").Coroutine<String> {
            withContext(Dispatchers.IO) {
                val source = File(context.cacheDir, "expo-garment-fixture.jpg")
                context.assets.open("sample/tee_sample.jpg").use { input ->
                    source.outputStream().use { input.copyTo(it) }
                }
                Uri.fromFile(source).toString()
            }
        }

        AsyncFunction("extractFlat") Coroutine { uri: String, points: List<SmokePoint> ->
            val value = adapter.value.extractFlat(uri, points.map {
                LocalGarmentBridge.Point(it.x, it.y, it.positive)
            })
            mapOf("id" to value.id, "cutoutUri" to value.cutoutUri, "width" to value.width,
                "height" to value.height, "warnings" to value.warnings)
        }

        AsyncFunction("preview") Coroutine { id: String, mannequinId: String, shaped: Boolean ->
            when (val result = adapter.value.preview(id, mannequinId, shaped)) {
                is GarmentPreviewSession.Preview.Blocked -> mapOf("status" to "blocked", "reasons" to result.reasons)
                is GarmentPreviewSession.Preview.Ready -> mapOf("status" to "preview", "imageUri" to result.imageUri,
                    "coverage" to result.coverage.toDouble())
            }
        }

        AsyncFunction("release") Coroutine { id: String -> adapter.value.release(id) }

        Function("reportSmoke") { success: Boolean ->
            if (success) Log.i("GarmentExpoSmoke", "EXPO_GARMENT_BRIDGE_OK")
            else Log.e("GarmentExpoSmoke", "EXPO_GARMENT_BRIDGE_FAILED")
            Unit
        }

        OnDestroy {
            if (adapter.isInitialized()) CoroutineScope(Dispatchers.IO).launch { adapter.value.close() }
        }
    }
}
