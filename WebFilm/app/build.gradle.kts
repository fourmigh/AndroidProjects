import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("../keystore/keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

// TMDb API Key 只使用 https://www.themoviedb.org/settings/api 页面中的
// 「API 密钥（API Key）」字段（v3 auth，32 位十六进制）。
// 不要使用「API 读访问令牌（API Read Access Token）」，那是 v4 Bearer Token，
// 本工程通过 ?api_key=... 请求。
//
// 写入用户环境变量（任选其一，设置后需重启 Android Studio / 终端）：
//   PowerShell:
//     [Environment]::SetEnvironmentVariable('TMDB_API_KEY', '你的API密钥', 'User')
//   CMD:
//     setx TMDB_API_KEY "你的API密钥"
//
// 仅当前窗口临时生效：$env:TMDB_API_KEY = '你的API密钥'
val tmdbApiKey = System.getenv("TMDB_API_KEY") ?: ""

android {
    namespace = "org.caojun.webfilm"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "org.caojun.webfilm"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "TMDB_API_KEY", "\"$tmdbApiKey\"")
    }

    signingConfigs {
        create("shared") {
            storeFile = rootProject.file(
                keystoreProperties.getProperty("storeFile", "../keystore/shared.p12")
            )
            storePassword = keystoreProperties.getProperty("storePassword", "android")
            keyAlias = keystoreProperties.getProperty("keyAlias", "shared")
            keyPassword = keystoreProperties.getProperty("keyPassword", "android")
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("shared")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(libs.versions.javaVersion.get())
        targetCompatibility = JavaVersion.toVersion(libs.versions.javaVersion.get())
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(project(":traffic"))
    implementation(project(":player"))
    implementation(project(":series"))
    implementation(project(":lanlink"))
    implementation(project(":touchpad"))
    implementation(project(":widgets-theme"))
    implementation(project(":widgets-segmented-widgettheme"))
    implementation(project(":widgets-bottom-nav"))
    implementation(project(":widgets-multi-progress"))

    implementation(platform(libs.compose.bom))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.reorderable)
    implementation(libs.bundles.compose.ui)

    debugImplementation(libs.compose.tooling)
}
