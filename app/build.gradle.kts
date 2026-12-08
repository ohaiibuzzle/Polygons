import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Tagged releases take their version from the tag: v1.2.3 is name "1.2.3", code 10203.
val releaseTag = System.getenv("RELEASE_TAG")?.let {
    Regex("""v(\d+)\.(\d{1,2})(?:\.(\d{1,2}))?""").matchEntire(it) ?: error("Release tag $it must be vMAJOR.MINOR[.PATCH], minor and patch under 100")
}

// The run_command sandbox's Alpine userland, fetched at build time and verified, bundled as an asset.
val alpineUrl = "https://dl-cdn.alpinelinux.org/alpine/v3.25/releases/aarch64/alpine-minirootfs-3.25.0-aarch64.tar.gz"
val alpineSha256 = "d5b86450b26f7c28fd3a9384615e5b7054d1fb16addcabd8444478598dfb7672"
val alpineDir = layout.buildDirectory.dir("generated/alpine")
val fetchAlpine by tasks.registering {
    val out = alpineDir.map { it.file("alpine.tgz") }
    inputs.property("sha256", alpineSha256)
    outputs.file(out)
    doLast {
        val bytes = URI(alpineUrl).toURL().readBytes()
        val sum = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        check(sum == alpineSha256) { "Alpine rootfs checksum mismatch: $sum" }
        out.get().asFile.apply { parentFile.mkdirs() }.writeBytes(bytes)
    }
}
tasks.named("preBuild") { dependsOn(fetchAlpine) }

android {
    namespace = "dev.ohaiibuzzle.polygons"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "dev.ohaiibuzzle.polygons"
        minSdk = 31
        targetSdk = 36
        versionCode = releaseTag?.groupValues?.let { (_, major, minor, patch) -> major.toInt() * 10000 + minor.toInt() * 100 + (patch.toIntOrNull() ?: 0) } ?: 1
        versionName = releaseTag?.value?.removePrefix("v") ?: "0.1"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose = true }
    sourceSets["main"].assets.directories += alpineDir.get().asFile.path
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
    // Release signing comes from the environment (the release workflow fills it from repo secrets).
    val keystore = System.getenv("RELEASE_KEYSTORE_FILE")
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("RELEASE_STORE_PASSWORD")
            keyAlias = System.getenv("RELEASE_KEY_ALIAS")
            keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Local release builds without the keystore use the debug key so they install over dev builds.
            signingConfig = signingConfigs.getByName(if (keystore != null) "release" else "debug")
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
