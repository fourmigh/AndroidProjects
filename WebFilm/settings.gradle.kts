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
    }
}

rootProject.name = "WebFilm"
include(":app")
include(":traffic")
include(":player")
project(":player").projectDir = file("../PlayerKit/player")
include(":widgets-theme")
project(":widgets-theme").projectDir = file("../ComposeWidgets/theme")
include(":widgets-segmented-common")
project(":widgets-segmented-common").projectDir = file("../ComposeWidgets/segmented/common")
include(":widgets-segmented-widgettheme")
project(":widgets-segmented-widgettheme").projectDir = file("../ComposeWidgets/segmented/widgettheme")
include(":widgets-bottom-nav")
project(":widgets-bottom-nav").projectDir = file("../ComposeWidgets/bottom-nav")
include(":widgets-multi-progress")
project(":widgets-multi-progress").projectDir = file("../ComposeWidgets/multi-progress")
include(":series")
project(":series").projectDir = file("../MovieDb/series")
include(":lanlink")
project(":lanlink").projectDir = file("../LanLink/link")
include(":touchpad")
project(":touchpad").projectDir = file("../WirelessTouchpad/touchpad")
