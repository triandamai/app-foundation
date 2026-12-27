import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    jvmToolchain(libs.versions.jvm.toolchain.get().toInt())
}

dependencies {
    implementation(projects.shared.app)
    implementation(compose.desktop.currentOs)
    implementation(libs.coroutines.swing)
}

val appName = providers.gradleProperty("app.name").get()

compose.desktop {
    application {
        mainClass = "app.foundation.desktop.MainKt"
        jvmArgs += "-Dapp.name=$appName"
        jvmArgs += "-Dapp.serverUrl=${if (buildsRelease()) releaseServerUrl() else debugServerUrl()}"
        // A second copy with its own account: ./gradlew :desktopApp:run -Papp.folder=/tmp/second
        providers.gradleProperty("app.folder").orNull?.let { jvmArgs += "-Dapp.folder=$it" }

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = appName
            // Installers don't accept a version that starts with 0.
            packageVersion = providers.gradleProperty("app.versionName").get().replace(Regex("^0\\."), "1.")
            // Debian allows no capitals or spaces.
            linux { packageName = appName.lowercase().replace(Regex("[^a-z0-9]+"), "-") }
            macOS { bundleID = providers.gradleProperty("app.id").get() }
            // Java's own modules that the libraries need.
            modules("java.net.http", "java.sql", "jdk.httpserver", "jdk.unsupported")
        }
    }
}
