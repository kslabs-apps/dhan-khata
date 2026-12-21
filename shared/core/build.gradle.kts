import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Plain Kotlin shared by the Android and desktop apps: no Android SDK, no Compose, no third-party code.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(libs.ks.utility)
    testImplementation(libs.junit)
}
