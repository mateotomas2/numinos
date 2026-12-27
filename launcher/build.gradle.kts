plugins {
    id("com.android.application")
}

// The launcher pipeline provides these. Local builds work without them.
val keystorePath: String? = System.getenv("SIGNING_KEYSTORE_PATH")

android {
    namespace = "io.github.mateotomas2.numinos.launcher"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.mateotomas2.numinos.launcher" // Its own app, so it installs next to NuminOS.
        minSdk = 29
        targetSdk = 36
        versionCode = System.getenv("VERSION_CODE")?.toInt() ?: 1
        versionName = "0.5.0"
        versionNameSuffix = System.getenv("VERSION_SUFFIX")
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
            if (keystorePath != null) signingConfig = signingConfigs.getByName("release")
        }
    }
}
