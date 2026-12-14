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

rootProject.name = "QuickSettings"
include(":app")

include(":shizuku")
project(":shizuku").projectDir = file("../ShizukuKit/shizuku")

include(":shizuku-return")
project(":shizuku-return").projectDir = file("../ShizukuKit/shizuku-return")

include(":waiting-overlay")
project(":waiting-overlay").projectDir = file("../ShizukuKit/waiting-overlay")

include(":widgets-theme")
project(":widgets-theme").projectDir = file("../ComposeWidgets/theme")
