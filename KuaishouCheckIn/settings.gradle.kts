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
    versionCatalogs {
        create("libs") {
            from(files("../ShotOCR/gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "KuaishouCheckIn"
include(":app")

listOf(
    "shizuku",
    "shizuku-automation",
    "shizuku-return"
).forEach { name ->
    include(":$name")
    project(":$name").projectDir = file("../ShizukuKit/$name")
}

include(":floating-button")
project(":floating-button").projectDir = file("../ShotOCR/floating-button")

include(":ocr-api")
project(":ocr-api").projectDir = file("../OnDeviceOcr/api")
