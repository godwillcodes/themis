plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
    id("org.jetbrains.kotlin.jvm") version "2.0.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21" apply false
    // KSP releases are tied to one Kotlin version: 2.0.21-1.0.28 is the last for Kotlin 2.0.21.
    id("com.google.devtools.ksp") version "2.0.21-1.0.28" apply false
    // Same version as the Room libraries in app/build.gradle.kts.
    id("androidx.room") version "2.6.1" apply false
}
