import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":shared:desktop"))
    implementation(compose.desktop.currentOs)
}

// jpackage needs a major version of at least 1; untagged builds package as 1.0.0.
val versionName = providers.gradleProperty("versionName").orNull?.substringBefore('-')
val installerVersion = versionName?.takeIf { (it.substringBefore('.').toIntOrNull() ?: 0) >= 1 } ?: "1.0.0"
// A DEV build (-PksVariant=dev) installs next to the released app and has its own data.
val dev = providers.gradleProperty("ksVariant").orNull == "dev"
val appName = if (dev) "Dhan Khata DEV" else "Dhan Khata"

compose.desktop {
    application {
        mainClass = "com.ks.expense.desktop.MainKt"
        if (dev) jvmArgs += "-Dkhata.variant=dev"
        jvmArgs += listOf(
            "-Dapple.awt.application.appearance=system",
            "-XX:+UseG1GC",
            "-Xms64m",
            "-Xmx512m",
            "-XX:MinHeapFreeRatio=20",
            "-XX:MaxHeapFreeRatio=40",
        )
        nativeDistributions {
            targetFormats(TargetFormat.Dmg)
            packageName = appName
            packageVersion = installerVersion
            vendor = "KS Labs"
            modules("java.desktop", "java.sql", "jdk.unsupported")
            macOS {
                bundleID = if (dev) "com.ks.expense.dev" else "com.ks.expense"
                iconFile.set(project.file("packaging/icon.icns"))
            }
        }
    }
}
