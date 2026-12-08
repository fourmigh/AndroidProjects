pluginManagement {
    repositories {
        google()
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

rootProject.name = "ComposeWidgets"
include(":widgets-theme")
project(":widgets-theme").projectDir = file("theme")
include(":widgets-segmented-common")
project(":widgets-segmented-common").projectDir = file("segmented/common")
include(":widgets-segmented-material3")
project(":widgets-segmented-material3").projectDir = file("segmented/material3")
include(":widgets-segmented-widgettheme")
project(":widgets-segmented-widgettheme").projectDir = file("segmented/widgettheme")
include(":widgets-bottom-nav")
project(":widgets-bottom-nav").projectDir = file("bottom-nav")
include(":widgets-multi-progress")
project(":widgets-multi-progress").projectDir = file("multi-progress")
