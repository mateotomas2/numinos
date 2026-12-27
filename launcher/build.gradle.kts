plugins {
    id("com.android.application")
}

android {
    namespace = "io.github.mateotomas2.numinos.launcher"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.mateotomas2.numinos.launcher" // Its own app, so it installs next to NuminOS.
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
}
