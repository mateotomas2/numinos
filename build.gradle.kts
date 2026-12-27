plugins {
    id("com.android.application") version "9.5.0" apply false
    // Readium is built with this Kotlin version, so the app's compiler has to be able to read it.
    id("org.jetbrains.kotlin.android") version "2.4.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.20" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.20" apply false
}
