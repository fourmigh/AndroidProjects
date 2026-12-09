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
    versionCatalogs {
        create("libs") {
            from(files("../ShotOCR/gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "AutoOcrTask"
include(":app")

listOf(
    "shizuku",
    "shizuku-automation",
    "shizuku-return"
).forEach { name ->
    include(":$name")
    project(":$name").projectDir = file("../ShizukuKit/$name")
}

listOf(
    "prefs",
    "expandable-card",
    "floating-button"
).forEach { name ->
    include(":$name")
    project(":$name").projectDir = file("../ShotOCR/$name")
}

include(":widgets-segmented-common")
project(":widgets-segmented-common").projectDir = file("../ComposeWidgets/segmented/common")
include(":widgets-segmented-material3")
project(":widgets-segmented-material3").projectDir = file("../ComposeWidgets/segmented/material3")

include(":ocr-api")
project(":ocr-api").projectDir = file("../OnDeviceOcr/api")
