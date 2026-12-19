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
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "ks-expense-manager"
include(":mobile:android")

// Shared generic utilities (git submodule). Gradle builds it from source and substitutes it
// for the "com.ks:utility" dependency, so that dependency has no version.
includeBuild("ks-utility/kotlin")
// Its encrypted file format and its Android Keystore key wrapper (com.ks:file-engine-android).
includeBuild("ks-utility/kotlin/file-engine-android")
// The shared app lock, an Android library (com.ks:utility-applock-android).
includeBuild("ks-utility/kotlin/utility-applock-android")
// The shared "Updates" section of Settings, in its form for an app that never goes online (com.ks:utility-app-update-ui).
includeBuild("ks-utility/kotlin/utility-app-update-ui")
