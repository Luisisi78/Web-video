import org.gradle.api.tasks.Exec

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val rustDir = layout.projectDirectory.dir("../rust")
val jniLibsDir = layout.projectDirectory.dir("src/main/jniLibs")

android {
    namespace = "com.streamrust.player"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.streamrust.player"
        minSdk = 24
        targetSdk = 35
        versionCode = 4
        versionName = "4.0.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging { jniLibs { useLegacyPackaging = false } }
}

val buildRust by tasks.registering(Exec::class) {
    group = "build"
    description = "Compila el extractor Rust para Android."
    workingDir = rustDir.asFile
    doFirst {
        val ndk = System.getenv("ANDROID_NDK_HOME")
            ?: System.getenv("ANDROID_NDK_ROOT")
            ?: error("Define ANDROID_NDK_HOME apuntando al Android NDK.")
        environment("ANDROID_NDK_HOME", ndk)
        commandLine(
            "cargo", "ndk",
            "-t", "arm64-v8a",
            "-t", "armeabi-v7a",
            "-t", "x86_64",
            "-o", jniLibsDir.asFile.absolutePath,
            "build", "--release"
        )
    }
    inputs.dir(rustDir)
    outputs.dir(jniLibsDir)
}
tasks.named("preBuild").configure { dependsOn(buildRust) }

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.activity:activity-ktx:1.10.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-datasource:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
}
