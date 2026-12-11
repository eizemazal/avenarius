import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.time.Duration

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.ktlint)
    jacoco
}

configure<JacocoPluginExtension> {
    toolVersion = "0.8.16"
}

// ktlint: style/format checks. `./gradlew ktlintCheck` to verify, `ktlintFormat`
// to auto-fix. Rules are tuned in the repo-root .editorconfig.
ktlint {
    version.set(libs.versions.ktlintTool.get())
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    // ----- Android target (produces the APK) -----
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    // ----- Desktop target (JVM) — reuses everything in commonMain -----
    jvm("desktop") {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        val desktopMain = getByName("desktopMain")

        // Both targets run on the JVM, so plain-JVM helpers (the file-backed blob
        // storage behind AppStorage) are kept in one file and compiled into each,
        // rather than copied into androidMain and desktopMain by hand.
        val jvmSharedDir = "src/jvmShared/kotlin"
        androidMain.get().kotlin.srcDir(jvmSharedDir)
        desktopMain.kotlin.srcDir(jvmSharedDir)

        // commonMain = the code shared by Android AND desktop:
        // the Max protocol client, data models, repository, ViewModel and Compose UI.
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(compose.components.resources)

            implementation(libs.androidx.lifecycle.viewmodel)
            implementation(libs.androidx.lifecycle.runtime.compose)

            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)

            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.websockets)

            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor3)
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.ktor.client.mock)
            @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
            implementation(compose.uiTest)
        }

        androidMain.dependencies {
            implementation(compose.preview)
            implementation(libs.androidx.activity.compose)
            implementation(libs.androidx.profileinstaller)
            implementation(libs.ktor.client.okhttp) // Ktor engine for Android
            implementation(libs.androidx.media3.exoplayer) // in-app video playback
            implementation(libs.androidx.media3.ui)
            // Some videos are only offered as HLS; without this module ExoPlayer's default
            // factory can't load HLS and throws ClassNotFoundException on play.
            implementation(libs.androidx.media3.exoplayer.hls)
            // QR scanning (web-login authorize)
            implementation(libs.androidx.camera.camera2)
            implementation(libs.androidx.camera.lifecycle)
            implementation(libs.androidx.camera.view)
            implementation(libs.mlkit.barcode.scanning)
            // WebRTC media stack for voice/video calls (standard Google WebRTC,
            // BSD-licensed — NOT VK's binaries). Native .so per ABI.
            implementation(libs.stream.webrtc.android)
        }

        desktopMain.dependencies {
            implementation(compose.desktop.currentOs)
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.ktor.client.cio) // Ktor engine for desktop JVM
        }
    }
}

android {
    namespace = "com.avenarius.app"
    compileSdk {
        version =
            release(
                libs.versions.android.compileSdk
                    .get()
                    .toInt(),
            ) {
                // Coil 3.7 and Compose 1.13 AARs require API 37.1+ to be compiled against.
                minorApiLevel = 2
            }
    }

    defaultConfig {
        applicationId = "com.avenarius.app"
        minSdk =
            libs.versions.android.minSdk
                .get()
                .toInt()
        targetSdk =
            libs.versions.android.targetSdk
                .get()
                .toInt()
        // Version is overridable from CI (tag-driven release): AVENARIUS_VERSION_NAME
        // comes from the git tag, AVENARIUS_VERSION_CODE from the CI run number.
        versionCode = System.getenv("AVENARIUS_VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = System.getenv("AVENARIUS_VERSION_NAME") ?: "1.0.0"
        // Launcher label; the debug build overrides it to distinguish the dev copy.
        manifestPlaceholders["appLabel"] = "@string/app_name"
    }

    // Signing: in CI we inject a keystore via env vars (see .github/workflows).
    // Locally, with no keystore configured, the release APK is left unsigned
    // and the debug APK (auto-signed with the debug key) is what you install.
    val storeFilePath = System.getenv("AVENARIUS_KEYSTORE")
    if (storeFilePath != null) {
        signingConfigs {
            create("release") {
                storeFile = file(storeFilePath)
                storePassword = System.getenv("AVENARIUS_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("AVENARIUS_KEY_ALIAS")
                keyPassword = System.getenv("AVENARIUS_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        getByName("debug") {
            // Distinct package id so the dev build installs ALONGSIDE the Play
            // release (com.avenarius.app) instead of conflicting with it. Gives
            // a separate icon, separate data, and avoids the signature-mismatch
            // install failure. Label override (see AndroidManifest) tells them apart.
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            manifestPlaceholders["appLabel"] = "Avenarius Dev"
        }
        getByName("release") {
            // R8 code shrinking + obfuscation. Library consumer rules (Ktor, Coil,
            // kotlinx-serialization, coroutines) are applied automatically; our extra
            // keeps live in proguard-rules.pro.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (storeFilePath != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    // Enables function-level Jetpack Compose recomposition slices in Perfetto on debug builds.
    debugImplementation(libs.androidx.compose.runtime.tracing)
    debugImplementation(libs.androidx.tracing.perfetto)
    debugImplementation(libs.androidx.tracing.perfetto.binary)
    debugImplementation(libs.leakcanary)
}

// Generate the resource accessors (Res.drawable.*) under a stable, explicit
// package so UI code imports `com.avenarius.app.resources.Res` predictably.
compose.resources {
    publicResClass = true
    packageOfResClass = "com.avenarius.app.resources"
}

compose.desktop {
    application {
        mainClass = "com.avenarius.app.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "Avenarius"
            packageVersion = "1.0.0"
        }
    }
}

val desktopTest =
    tasks.named<Test>("desktopTest") {
        maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        timeout.set(Duration.ofSeconds(240))
    }

tasks.register<JacocoReport>("jacocoDesktopTestReport") {
    dependsOn(desktopTest)
    executionData(
        desktopTest.map {
            it.extensions.getByType<JacocoTaskExtension>().destinationFile!!
        },
    )
    val desktopMainCompilation =
        kotlin
            .jvm("desktop")
            .compilations
            .getByName("main")
    sourceDirectories.setFrom(
        files(
            "src/commonMain/kotlin",
            "src/jvmShared/kotlin",
            "src/desktopMain/kotlin",
        ),
    )
    classDirectories.setFrom(
        desktopMainCompilation.output.classesDirs.asFileTree.matching {
            exclude(
                "com/avenarius/app/resources/**",
                "**/ComposableSingletons*",
                "**/*\$\$serializer*",
                "**/*\$Companion*",
                "**/*\$DefaultImpls*",
                "com/avenarius/app/MainKt*",
                "com/avenarius/app/debug/**",
                "**/TlsSocket*",
                "**/MediaPicker_jvmKt*",
                "**/VoiceRecorder_jvmKt*",
                "**/VoiceAudio*",
                "**/VideoPlayer_jvmKt*",
                "**/Downloader_jvmKt*",
                "**/Sharer_jvmKt*",
                "**/QrScanner_jvmKt*",
                "**/AppReview_jvmKt*",
                "**/DeviceContacts_jvmKt*",
                "**/CallVideoRenderer_jvmKt*",
                "**/BackHandler_jvmKt*",
                "**/DynamicColor_jvmKt*",
                "**/SpreadsheetPlatform_jvmKt*",
            )
        },
    )
    reports {
        xml.required.set(true)
        html.required.set(true)
        csv.required.set(true)
    }
}

// Convenience task matching standard KMP `compileKotlin<Target>` task naming convention.
tasks.register("compileKotlinAndroid") {
    group = "build"
    description = "Compiles Kotlin code for the Android target (debug build)."
    dependsOn("compileDebugKotlinAndroid")
}
