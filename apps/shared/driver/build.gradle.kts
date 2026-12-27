plugins {
    alias(libs.plugins.foundation.library)
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(projects.shared.proto)
            api(libs.coroutines.core)
            implementation(projects.shared.sdk)
        }
        androidMain.dependencies {
            implementation(libs.tink.android)
        }
        getByName("desktopMain").dependencies {
            implementation(libs.java.keyring)
        }
    }
}
