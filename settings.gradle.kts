pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        // Google's copy of Maven Central, used when Central refuses a CI runner (rate limits).
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Google's copy of Maven Central, used when Central refuses a CI runner (rate limits).
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
    }
}

rootProject.name = "ks-expense-manager"
// The phone app, and the desktop apps (D73): shared/core is plain Kotlin used by all three, shared/desktop
// the interface and lock both desktop apps use, and desktop/mac and desktop/windows their entry points.
include(":mobile:android")
include(":shared:core", ":shared:desktop")
include(":desktop:mac", ":desktop:windows")

// Shared generic utilities (git submodule). Gradle builds it from source and substitutes it
// for the "com.ks:utility" dependency, so that dependency has no version.
includeBuild("ks-utility/kotlin")
// Its encrypted file format and its Android Keystore key wrapper (com.ks:file-engine-android).
includeBuild("ks-utility/kotlin/file-engine-android")
// The shared app lock, an Android library (com.ks:utility-applock-android).
includeBuild("ks-utility/kotlin/utility-applock-android")
// The shared "Updates" section of Settings, in its form for an app that never goes online (com.ks:utility-app-update-ui).
includeBuild("ks-utility/kotlin/utility-app-update-ui")
