// Top-level build file. Versions match CapCraft's toolchain (see
// android/gradle/libs.versions.toml, mirrored from the imported capcraft folder):
// AGP 9.2.1, Kotlin 2.3.21, Gradle 9.5.1.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    // org.jetbrains.kotlin.android intentionally absent: AGP 9 built-in Kotlin.
    alias(libs.plugins.kotlin.compose) apply false
}
