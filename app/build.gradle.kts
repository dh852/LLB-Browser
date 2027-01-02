plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.learnbrowser"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.learnbrowser"
        minSdk = 26
        // 37 needs a separate permission for the local network, where the AI computer is.
        targetSdk = 36
        versionCode = 38
        versionName = "0.15.10"
        // Real phones only; x86_64 is for the emulator.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }
    // The system compiles only apps that are not for debugging, and without that they are several times slower.
    buildTypes { debug { isDebuggable = false } }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1,LICENSE*,NOTICE*,DEPENDENCIES,INDEX.LIST}", "META-INF/*.md")
        // The natural voice is too slow for other phones; they keep the voice of the system.
        jniLibs.excludes += setOf("lib/armeabi-v7a", "lib/x86", "lib/x86_64").map { "$it/libsherpa-onnx-jni.so" }
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.webkit:webkit:1.18.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.1")
    implementation("androidx.media3:media3-exoplayer:1.11.2")
    // Sounds that phones often cannot decode, see tools/build-ffmpeg.sh.
    implementation(files("libs/ffmpeg-sound.jar"))
    implementation("androidx.media3:media3-decoder:1.11.2")
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.google.mlkit:language-id:17.0.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.11.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("k2-fsa:sherpa-onnx-static-link-onnxruntime:2.0.4@aar")
    implementation("org.apache.commons:commons-compress:1.28.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
}
