package com.cemil.tshirtlab

import android.app.Application
import android.util.Log
import com.cemil.tshirtlab.ai.ModelRepository
import org.opencv.android.OpenCVLoader

/**
 * Application entry point.
 *
 * Everything below is created lazily and lives on-device only:
 *  - [OpenCVLoader.initLocal] loads the native OpenCV libraries bundled through the AAR.
 *  - [ModelRepository] opens the MobileSAM ONNX files from `assets/models`.
 */
class TShirtLabApp : Application() {

    val models: ModelRepository by lazy { ModelRepository(this) }

    override fun onCreate() {
        super.onCreate()
        val openCvReady = OpenCVLoader.initLocal()
        Log.i(TAG, "OpenCV initLocal -> $openCvReady")
    }

    companion object {
        private const val TAG = "TShirtLab"
    }
}
