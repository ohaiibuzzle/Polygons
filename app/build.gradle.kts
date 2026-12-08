plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.ohaiibuzzle.polygons"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "dev.ohaiibuzzle.polygons"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose = true }
    // Hexagon skels (libggml-htp-v*.so) must exist as real files on disk for FastRPC to load them.
    packaging {
        jniLibs {
            useLegacyPackaging = true
            // The app runs GGUF through the llama.cpp plugin only; GenieX's QAIRT/QNN runtime is ~200 MB of unused libs.
            excludes += listOf(
                "**/libgeniex_plugin_qairt.so", "**/libgeniex_vlm.so", "**/libgeniex_core.so", "**/libgeniex-proc*.so",
                "**/libQnn*.so", "**/libhta_*.so", "**/libPlatformValidatorShared.so", "**/libCalculator_skel.so",
                "**/libcalculator.so", "**/libomp.so",
            )
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // shortcut: signed with the debug key so it installs over dev builds; add a real keystore before publishing.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation("com.qualcomm.qti:geniex-android:0.12.0")
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("com.mikepenz:multiplatform-markdown-renderer-m3:0.46.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20260814")
}
