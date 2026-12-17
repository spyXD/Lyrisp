pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // NewPipeExtractor is published via JitPack.
        maven("https://jitpack.io")
    }
}

rootProject.name = "Zenith"

// Build speed: reuse task outputs from earlier builds and run modules in parallel.
// Needs ~/.gradle/caches/build-cache-1 persisted between CI runs (see workflow).
gradle.startParameter.isBuildCacheEnabled = true
gradle.startParameter.isParallelProjectExecutionEnabled = true
val skipAndroid = System.getenv("ZENITH_SKIP_ANDROID").equals("true", ignoreCase = true) ||
    providers.gradleProperty("skipAndroid").orNull.equals("true", ignoreCase = true)
val hasAndroidSdk = !skipAndroid && (
    !System.getenv("ANDROID_HOME").isNullOrBlank() ||
        !System.getenv("ANDROID_SDK_ROOT").isNullOrBlank() ||
        file("local.properties").takeIf { it.exists() }?.readText()?.contains("sdk.dir=") == true
    )

include(":shared")
include(":sharedUi")
include(":desktop")
include(":desktopOriginal")

// Closed-source renderer: optional on public checkouts.
if (file("private/applemusicblur/build.gradle.kts").exists()) {
    include(":applemusicblur")
    project(":applemusicblur").projectDir = file("private/applemusicblur")
}

if (hasAndroidSdk) {
    include(":app")
}
