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
            "-XX:+UseG1GC",
            "-Xms64m",
            "-Xmx512m",
            "-XX:MinHeapFreeRatio=20",
            "-XX:MaxHeapFreeRatio=40",
        )

        nativeDistributions {
            targetFormats(TargetFormat.Exe)
            packageName = appName
            packageVersion = installerVersion
            vendor = "KS Labs"
            modules("java.desktop", "java.sql", "jdk.unsupported")
            windows {
                iconFile.set(project.file("packaging/icon.ico"))
                menu = true
                perUserInstall = true
                upgradeUuid = if (dev) "EF702A70-2001-45BF-BDCB-20CFF0B648E4" else "F885F149-F5B0-49BC-BB78-B785F833865D"
            }
        }
    }
}
