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
        // SPAKE2（ADB 无线调试配对）只发布在 JitPack。
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.MuntashirAkon.spake2-java")
            }
        }
    }
}

rootProject.name = "AutoLedger"
include(":app")
include(":shizuku")
project(":shizuku").projectDir = file("../ShizukuKit/shizuku")

include(":shizuku-automation")
project(":shizuku-automation").projectDir = file("../ShizukuKit/shizuku-automation")

include(":shizuku-return")
project(":shizuku-return").projectDir = file("../ShizukuKit/shizuku-return")

include(":waiting-overlay")
project(":waiting-overlay").projectDir = file("../ShizukuKit/waiting-overlay")

include(":accounting")
project(":accounting").projectDir = file("../ShotOCR/accounting")
include(":database")
project(":database").projectDir = file("../ShotOCR/database")
include(":classification")
project(":classification").projectDir = file("../ShotOCR/classification")
include(":prefs")
project(":prefs").projectDir = file("../ShotOCR/prefs")
include(":translate-ui")
project(":translate-ui").projectDir = file("../ShotOCR/translate-ui")
include(":translate-api")
project(":translate-api").projectDir = file("../OnDeviceTranslate/api")
include(":translate-provider-api")
project(":translate-provider-api").projectDir = file("../OnDeviceTranslateHub/api")
include(":widgets-segmented-common")
project(":widgets-segmented-common").projectDir = file("../ComposeWidgets/segmented/common")
include(":widgets-segmented-material3")
project(":widgets-segmented-material3").projectDir = file("../ComposeWidgets/segmented/material3")
include(":app-picker")
project(":app-picker").projectDir = file("../AppPicker/app-picker")
