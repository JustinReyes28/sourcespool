plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.sourcespool.android"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.sourcespool.android"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-spike.1"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

val upstreamFfmpegAar by configurations.creating { isTransitive = false }
val upstreamLibraryAar by configurations.creating { isTransitive = false }

val patchedFfmpegAar = layout.buildDirectory.file("patched-deps/ffmpeg-0.18.1-16kb.aar")

val patchFfmpegAar = tasks.register<Exec>("patchFfmpegAar") {
    val patchScript = rootProject.file("scripts/patch-ffmpeg-aar.py")
    val patchDir = rootProject.file("native-patches/arm64-v8a")
    inputs.files(upstreamFfmpegAar, upstreamLibraryAar)
    inputs.file(patchScript)
    inputs.dir(patchDir)
    outputs.file(patchedFfmpegAar)

    val pythonBin = if (System.getProperty("os.name").lowercase().contains("windows")) "python" else "python3"
    doFirst {
        val outFile = patchedFfmpegAar.get().asFile
        outFile.parentFile.mkdirs()
        commandLine(
            pythonBin,
            patchScript.absolutePath,
            "--ffmpeg-aar", upstreamFfmpegAar.singleFile.absolutePath,
            "--library-aar", upstreamLibraryAar.singleFile.absolutePath,
            "--patch-dir", patchDir.absolutePath,
            "--out", outFile.absolutePath,
        )
    }
}

dependencies {
    upstreamFfmpegAar("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1@aar")
    upstreamLibraryAar("io.github.junkfood02.youtubedl-android:library:0.18.1@aar")

    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation(files(patchedFfmpegAar) { builtBy(patchFfmpegAar) })

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
}
