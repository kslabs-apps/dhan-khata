import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The interface, lock and encrypted store of the two desktop apps (specs/desktop.md).
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

// Three JDK-only files of ks-utility that live in modules a desktop app cannot take (an Android
// library, and the file engine with its archive libraries). Compiled from the pinned submodule, never
// copied into this repository.
val sharedSources by tasks.registering(Sync::class) {
    into(layout.buildDirectory.dir("generated/ksUtilitySources"))
    from(rootProject.file("ks-utility/kotlin/file-engine/src/main/kotlin")) { include("**/crypto/OsSecretStore.kt") }
    from(rootProject.file("ks-utility/kotlin/utility-applock-android/src/main/kotlin")) {
        include("**/applock/Kdf.kt", "**/applock/Secrets.kt")
    }
}
sourceSets.main { kotlin.srcDir(sharedSources) }

dependencies {
    api(project(":shared:core"))
    api(libs.compose.mp.runtime)
    api(libs.compose.mp.foundation)
    api(libs.compose.mp.ui)
    api(libs.compose.mp.material3)
    api(libs.kotlinx.coroutines.core)
    implementation(libs.ks.utility.lang)
    implementation(libs.sqlite.jdbc)
    api(libs.ks.utility.theme)

    testImplementation(libs.junit)
    testImplementation(compose.desktop.currentOs)
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.uiTest)
}

// The interface tests start AWT, which on macOS would take the keyboard from whoever is working.
tasks.test { systemProperty("apple.awt.UIElement", "true") }

// ---- Interface text: src/main/lang and the shared catalogue, packed as they are ------------------
tasks.processResources {
    from("src/main/lang") { into("lang/app") }
    from(rootProject.file("ks-utility/lang/common")) { into("lang/common") }
}
val checkDesktopLanguageFiles by tasks.registering(Exec::class) {
    group = "verification"
    description = "Checks the desktop apps' English and Hindi language files."
    commandLine("node", rootProject.file("ks-utility/typescript/tools/lang.mjs"), "check", file("src/main/lang"))
}
tasks.named("check") { dependsOn(checkDesktopLanguageFiles) }
