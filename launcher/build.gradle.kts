plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// The launcher pipeline provides these. Local builds work without them.
val keystorePath: String? = System.getenv("SIGNING_KEYSTORE_PATH")

android {
    namespace = "io.github.mateotomas2.numinos.launcher"
    buildFeatures.compose = true
    compileSdk { version = release(37) { minorApiLevel = 2 } } // Compose asks for it.

    defaultConfig {
        applicationId = "io.github.mateotomas2.numinos.launcher" // NuminOS was another app until 0.7.0, with the name without ".launcher".
        minSdk = 29
        targetSdk = 36
        versionCode = System.getenv("VERSION_CODE")?.toInt() ?: 1
        versionName = "0.31.0"
        versionNameSuffix = System.getenv("VERSION_SUFFIX")
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true // The reader asks for it.
    }

    packaging.jniLibs {
        useLegacyPackaging = true // Compressed, or every update would be twice as large.
        excludes += listOf("armeabi-v7a", "x86", "x86_64").map { "lib/$it/libonnxruntime*.so" } // Other phones go without the search.
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("SIGNING_PASSWORD")
                keyAlias = "numinos"
                keyPassword = System.getenv("SIGNING_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (keystorePath != null) signingConfig = signingConfigs.getByName("release")
        }
    }
}

// Only the chat and the reader use these. The home screen is built with plain views, so it stays quick to start.
dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("com.mikepenz:multiplatform-markdown-renderer-m3:0.47.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("androidx.media3:media3-transformer:1.11.2") // Makes videos small enough to send.
    implementation("androidx.media3:media3-effect:1.11.2")

    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0") // Runs the models of the search.

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation("androidx.fragment:fragment:1.9.0")
    implementation("org.readium.kotlin-toolkit:readium-shared:3.4.0")
    implementation("org.readium.kotlin-toolkit:readium-streamer:3.4.0")
    implementation("org.readium.kotlin-toolkit:readium-navigator:3.4.0")
}
