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

rootProject.name = "Nudgelane"

include(":app")
include(":core")

// 工作区可复用模块（见 AndroidProjects/README.md）
include(":mihomo")
project(":mihomo").projectDir = file("../MihomoKit/mihomo")

include(":qrscan")
project(":qrscan").projectDir = file("../QrScanKit/qrscan")
