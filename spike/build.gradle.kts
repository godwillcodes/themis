// Throwaway app for phase 1: proves that an app installed over USB can read and
// receive SMS on the target phone. Shows counts only. Not part of the real app.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "codes.godwill.themis.spike"
    compileSdk = 35
    defaultConfig {
        applicationId = "codes.godwill.themis.spike"
        minSdk = 31
        targetSdk = 35
        versionCode = 1
        versionName = "spike-1"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
}
