import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":sharedUi"))
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("com.microsoft.onnxruntime:onnxruntime:1.20.0")
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.26.3")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.0.4")
}

compose.desktop {
    application {
        mainClass = "com.music.zenith.desktoporiginal.MainKt"
        jvmArgs(
            "-Dskiko.vsync.enabled=true",
            "-Dsun.java2d.noddraw=false",
        )
        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Msi, TargetFormat.Dmg)
            packageName = "Lyrisp"
            packageVersion = "1.0.0"
            windows {
                iconFile.set(project.file("src/main/resources/lyrisp-icon.ico"))
            }
            macOS {
                bundleID = "com.music.zenith.desktop"
                minimumSystemVersion = "12.0"
                val icns = project.file("src/main/resources/lyrisp-icon.icns")
                if (icns.exists()) {
                    iconFile.set(icns)
                }
            }
            linux {
                iconFile.set(project.file("src/main/resources/lyrisp-icon.png"))
            }
        }
    }
}
