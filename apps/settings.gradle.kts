rootProject.name = "foundation"

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
    }
}

include(
    ":shared:proto",
    ":shared:sdk",
    ":shared:driver",
    ":shared:designsystem",
    ":shared:navigation",
    ":shared:testing",
    ":shared:files",
    ":shared:devtools",
    ":shared:feature:account",
    ":shared:feature:notes",
    ":shared:feature:settings",
    ":shared:app",
    ":androidApp",
    ":desktopApp",
)
