plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.cemil.tshirtlab"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.cemil.tshirtlab"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // ONNX Runtime Mobile: only the operators used by MobileSAM are needed.
        ndk {
            abiFilters += listOf("arm64-v8a") // Galaxy S25 (Snapdragon 8 Elite) is arm64 only
        }
        vectorDrawables { useSupportLibrary = true }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
        // OpenCV AAR ships all ABIs; we only ship arm64 (keeps the APK small).
        jniLibs.useLegacyPackaging = false
    }

    androidResources {
        noCompress += listOf("onnx") // ONNX Runtime memory-maps the model file
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.exifinterface)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.navigation.compose)
    debugImplementation(libs.androidx.compose.ui.tooling)

    // On-device inference (CPU / NNAPI / XNNPACK). No network calls are made by this library.
    implementation(libs.onnxruntime.android)

    // On-device classic CV: mask clean-up, morphology, alpha matting.
    implementation(libs.opencv)

    testImplementation(libs.junit)
}
