plugins {
    id("com.android.application")
    // No org.jetbrains.kotlin.android: AGP 9 has built-in Kotlin support
    // and applying the plugin is an error (CI run 48913501100).
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.claristatus.app"
    compileSdk = 37
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "com.claristatus.app"
        minSdk = 29 // Android 10+: CapCraft's floor (cargo-ndk --platform 29). Drops API 26-28.
        targetSdk = 36
        // Only public client parameters intended for embedding. No user or service secrets.
        for (key in listOf("ESEI_GOOGLE_API_KEY", "ESEI_REQUEST_KEY")) {
            val value = providers.gradleProperty(key).orElse("").get()
            require(value.matches(Regex("[a-zA-Z0-9_-]*")))
            buildConfigField("String", key, "\"$value\"")
        }
        // Only the emulator walk lacks the WhatsApp JNI library. Never
        // enable UI fixtures in a distributed or ordinary debug build.
        buildConfigField("boolean", "CONNECTION_WALK", "false")
        versionCode = 23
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
                // CapCraft engine + whatsapp-rust .so are arm64-v8a only.
                abiFilters += "arm64-v8a"
            }
            signingConfig = if (!System.getenv("CLARISTATUS_KEYSTORE_PATH").isNullOrBlank())
                signingConfigs.getByName("persistent") else signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            if (System.getenv("GITHUB_WORKFLOW") == "Android Emulator UI Check") {
                buildConfigField("boolean", "CONNECTION_WALK", "true")
            }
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
                abiFilters += "arm64-v8a"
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
        buildConfig = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// Esei e957dc9 · GPL-3.0 · one Android-compatible NewPipe Utils definition.
val newPipeExtractorRaw: Configuration by configurations.creating {
    isTransitive = false
    isCanBeConsumed = false
}
dependencies {
    newPipeExtractorRaw("com.github.TeamNewPipe:NewPipeExtractor:v0.26.3")
}
val newPipeExtractorStripped = tasks.register<org.gradle.api.tasks.bundling.Jar>(
    "stripNewPipeExtractorUtils"
) {
    archiveFileName.set("NewPipeExtractor-v0.26.3-noutils.jar")
    destinationDirectory.set(layout.buildDirectory.dir("stripped-libs"))
    from(provider { newPipeExtractorRaw.map { zipTree(it) } }) {
        // The class itself, plus any nested or synthetic siblings the upstream
        // compiler emitted alongside it, so nothing from the jar's Utils survives.
        exclude("org/schabi/newpipe/extractor/utils/Utils.class")
        exclude("org/schabi/newpipe/extractor/utils/Utils\$*.class")
    }
}

dependencies {
    implementation("io.ktor:ktor-client-core:3.5.2")
    implementation("io.ktor:ktor-client-okhttp:3.5.2")
    implementation("io.ktor:ktor-client-content-negotiation:3.5.2")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.5.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("io.ktor:ktor-client-websockets:3.5.2")
    implementation("com.github.MetrolistGroup.innertubex:innertubex-android:v0.7.0")
    implementation(files(newPipeExtractorStripped))
    implementation("com.github.TeamNewPipe:nanojson:e9d656ddb49a412a5a0a5d5ef20ca7ef09549996")
    implementation("org.jsoup:jsoup:1.22.2")
    implementation("com.google.code.findbugs:jsr305:3.0.2")
    implementation("com.google.protobuf:protobuf-javalite:4.35.0")
    implementation("org.mozilla:rhino:1.8.1")
    implementation("org.mozilla:rhino-engine:1.8.1")
    implementation("io.github.dokar3:quickjs-kt-android:1.0.14")

    // CapCraft video editor (AGPL-3.0-or-later, imported library module).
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
