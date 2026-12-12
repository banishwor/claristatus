plugins {
    id("com.android.application")
    // No org.jetbrains.kotlin.android: AGP 9 has built-in Kotlin support
    // and applying the plugin is an error (CI run 48913501100).
    id("org.jetbrains.kotlin.plugin.compose")
}

// Native ABIs to package, driven by the same property :capcraft builds
// for (default arm64-v8a = shipped phone build). The emulator workflow
// passes -Pcapcraft.abis=x86_64 so the APK carries x86_64 native libs
// the x86_64 AVD can load; without this the app-level filter below
// would strip them and install would fail with NO_MATCHING_ABIS.
val nativeAbis: List<String> =
    providers.gradleProperty("capcraft.abis").getOrElse("arm64-v8a")
        .split(',').map { it.trim() }.filter { it.isNotEmpty() }

android {
    namespace = "com.claristatus.app"
    compileSdk = 37
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "com.claristatus.app"
        minSdk = 29 // Android 10+: CapCraft's floor (cargo-ndk --platform 29). Drops API 26-28.
        targetSdk = 36
        versionCode = 9
        versionName = "1.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        create("persistent") {
            val ksPath = System.getenv("CLARISTATUS_KEYSTORE_PATH")
            if (!ksPath.isNullOrBlank()) {
                storeFile = file(ksPath)
                storePassword = System.getenv("CLARISTATUS_STORE_PASSWORD")
                keyAlias = System.getenv("CLARISTATUS_KEY_ALIAS")
                keyPassword = System.getenv("CLARISTATUS_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            ndk {
                // CapCraft engine + whatsapp-rust .so are arm64-v8a only
                // in shipped builds (nativeAbis defaults to arm64-v8a).
                abiFilters += nativeAbis
            }
            signingConfig = if (!System.getenv("CLARISTATUS_KEYSTORE_PATH").isNullOrBlank())
                signingConfigs.getByName("persistent") else signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            isMinifyEnabled = false
            if (!System.getenv("CLARISTATUS_KEYSTORE_PATH").isNullOrBlank()) {
                signingConfig = signingConfigs.getByName("persistent")
            }
            // Combined test build gets its own package identity so it
            // installs alongside both the real app and the spike build
            // without clobbering either. arm64-only so the whatsapp-rust
            // .so in src/debug/jniLibs/arm64-v8a is the only native lib
            // packaged.
            applicationIdSuffix = ".combined"
            versionNameSuffix = "-combined-test"
            ndk {
                abiFilters += nativeAbis
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // AGP 9 / Kotlin 2.3: kotlinOptions DSL is gone; use the kotlin extension.
    // (Configured below, outside the android block.)

    buildFeatures {
        compose = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    // CapCraft video editor (AGPL-3.0-or-later, submodule library module).
    implementation(project(":capcraft"))

    // Core AndroidX & Coroutines
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Jetpack Compose (BOM)
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.11.0")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    // AndroidX Media3 (Transformer, Player, Effects)
    val media3Version = "1.5.0"
    implementation("androidx.media3:media3-transformer:$media3Version")
    implementation("androidx.media3:media3-effect:$media3Version")
    implementation("androidx.media3:media3-common:$media3Version")
    implementation("androidx.media3:media3-muxer:$media3Version")
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")

    // Networking (PC Companion Communication)
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Testing
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
