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
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.TeamNewPipe")
                includeGroup("com.github.MetrolistGroup.innertubex")
            }
        }
    }
}

rootProject.name = "ClariStatus"
include(":app")

// CapCraft editor as a library module, straight from the imported folder
// (formerly fork banishwor/capcraft-android; see capcraft/PROVENANCE.md:
// proper library conversion + ClariStatus export handoff, no patches).
include(":capcraft")
project(":capcraft").projectDir =
    file("../capcraft/src/crates/capcraft-android/android/app")
