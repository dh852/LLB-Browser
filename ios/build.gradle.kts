plugins {
    id("org.jetbrains.kotlin.multiplatform") version "2.4.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
    id("org.jetbrains.compose") version "1.13.0"
}

// Screens and rules come from the Android app as they are; only what touches the phone is written anew in src/iosMain.
val takeShared by tasks.registering(Exec::class) {
    inputs.dir("../app/src/main/java")
    inputs.dir("../app/src/main/res")
    inputs.file("take-shared.py")
    outputs.dir(layout.buildDirectory.dir("shared"))
    commandLine("python3", "take-shared.py", layout.buildDirectory.dir("shared").get().asFile.path)
}

kotlin {
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "Shared"
            isStatic = false
        }
    }
    compilerOptions {
        freeCompilerArgs.addAll("-opt-in=kotlinx.cinterop.ExperimentalForeignApi", "-opt-in=kotlinx.cinterop.BetaInteropApi", "-Xexpect-actual-classes")
    }
    sourceSets {
        iosMain {
            kotlin.srcDir(takeShared)
            dependencies {
                implementation("org.jetbrains.compose.runtime:runtime:1.13.0")
                implementation("org.jetbrains.compose.foundation:foundation:1.13.0")
                implementation("org.jetbrains.compose.ui:ui:1.13.0")
                implementation("org.jetbrains.compose.material3:material3:1.13.0")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
                implementation("com.squareup.okio:okio:3.19.0")
            }
        }
    }
}
