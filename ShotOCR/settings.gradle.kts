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

rootProject.name = "ShotOCR"
include(":app")
include(":prefs")
include(":screenshot-monitor")
include(":accounting")
include(":database")
include(":classification")
include(":translate-ui")
include(":llm-parser")
include(":shizuku")
project(":shizuku").projectDir = file("../ShizukuKit/shizuku")
include(":screen-capture")
include(":floating-button")
include(":shizuku-return")
project(":shizuku-return").projectDir = file("../ShizukuKit/shizuku-return")
include(":widgets-segmented-common")
project(":widgets-segmented-common").projectDir = file("../ComposeWidgets/segmented/common")
include(":widgets-segmented-material3")
project(":widgets-segmented-material3").projectDir = file("../ComposeWidgets/segmented/material3")
include(":shizuku-automation")
project(":shizuku-automation").projectDir = file("../ShizukuKit/shizuku-automation")
include(":expandable-card")

// 三个本地 AI 能力由独立工程提供，这里只引用它们的客户端契约模块。
include(":ocr-api")
project(":ocr-api").projectDir = file("../OnDeviceOcr/api")
include(":translate-api")
project(":translate-api").projectDir = file("../OnDeviceTranslate/api")

// 多模型翻译 provider 的契约（OnDeviceTranslateHub 提供）
include(":translate-provider-api")
project(":translate-provider-api").projectDir = file("../OnDeviceTranslateHub/api")
include(":llm-api")
project(":llm-api").projectDir = file("../OnDeviceLlm/api")
