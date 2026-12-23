import java.security.MessageDigest
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "uk.co.gitwork.foundry.os"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "uk.co.gitwork.foundry.os"
        ndk { abiFilters += "arm64-v8a" } // Pixel; debug adds the emulator
        minSdk = 29
        targetSdk = 37
        // CI sets this to its run number so every release is newer than the last (updaters need that).
        val build = System.getenv("FOUNDRY_VERSION_CODE")?.toIntOrNull() ?: 1
        versionCode = build
        versionName = "0.1.$build"
    }

    signingConfigs {
        // Shared DEBUG key so every CI build can update the last one on a test phone.
        // Not a secret and never used for release: release signing comes from CI secrets (not set up yet).
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    // Release signing comes from the environment (a local shell or CI secrets), never the repo.
    // See docs/guides/release-signing.md. Without it, assembleRelease builds an unsigned APK.
    val keystore = System.getenv("FOUNDRY_KEYSTORE")?.let(::file)?.takeIf { it.exists() }
    if (keystore != null) {
        signingConfigs.create("release") {
            storeFile = keystore
            storePassword = System.getenv("FOUNDRY_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("FOUNDRY_KEY_ALIAS") ?: "foundry"
            keyPassword = System.getenv("FOUNDRY_KEY_PASSWORD") ?: System.getenv("FOUNDRY_KEYSTORE_PASSWORD")
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".dev"
            ndk { abiFilters += "x86_64" }
            versionNameSuffix = "-dev"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (keystore != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // RealSpeechTest runs the real models when these are set (docs/guides/on-phone-speech.md).
        unitTests.all { t ->
            System.getenv("FOUNDRY_SHERPA_JNI")?.let { t.systemProperty("java.library.path", it) }
            t.testLogging.showStandardStreams = System.getenv("FOUNDRY_SPEECH_MODELS") != null
            t.maxHeapSize = "2g"
        }
    }
}

// sherpa-onnx (on-phone transcription benchmark) is published only as a GitHub release AAR. It is
// downloaded once into third_party/ and checked against a pinned SHA-256 before every build.
val sherpaVersion = "2.0.2"
val sherpaSha256 = "6420cfb86c2ef8462dadd77b2202b7430487bdfb2bc715e9ce2864871209a80e"
val sherpaAar = rootProject.file("third_party/sherpa-onnx-$sherpaVersion.aar")
val fetchSherpa by tasks.registering {
    outputs.file(sherpaAar)
    doLast {
        fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        if (!sherpaAar.exists() || sha(sherpaAar) != sherpaSha256) {
            sherpaAar.parentFile.mkdirs()
            uri("https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-$sherpaVersion.aar")
                .toURL().openStream().use { input -> sherpaAar.outputStream().use { input.copyTo(it) } }
            check(sha(sherpaAar) == sherpaSha256) { "sherpa-onnx AAR checksum mismatch; refusing to build" }
        }
    }
}
tasks.named("preBuild") { dependsOn(fetchSherpa) }

dependencies {
    implementation(files(sherpaAar))
    implementation(project(":core:model"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:database"))
    implementation(project(":core:audio"))
    implementation(project(":core:sync"))
    implementation(project(":core:device"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.work.runtime)
    implementation(libs.unifiedpush.connector)
    implementation(libs.okhttp)
    testImplementation(libs.junit)
    testImplementation(libs.work.testing)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    implementation(libs.kotlinx.coroutines.android)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
