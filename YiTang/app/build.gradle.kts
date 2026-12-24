import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val keystoreProperties = Properties().apply {
    val file = rootProject.file("../keystore/keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

// 高德 Key 从 local.properties 读取，不进 git（见 README「申请 Key」一节）
//   amap.web.key=xxx       Web 服务 Key：算路 / POI / 逆地理编码
//   amap.android.key=xxx   Android 平台 Key：地图 / 定位 / 搜索 SDK
val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val amapWebKey: String = localProps.getProperty("amap.web.key", "")
val amapAndroidKey: String = localProps.getProperty("amap.android.key", "")

android {
    namespace = "org.caojun.yitang"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "org.caojun.yitang"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1"

        // 高德 Android SDK Key 通过 meta-data com.amap.api.v2.apikey 注入
        manifestPlaceholders["amapKey"] = amapAndroidKey
        // Web 服务 Key 注入 BuildConfig，供算路请求使用
        buildConfigField("String", "AMAP_WEB_KEY", "\"$amapWebKey\"")

        ndk {
            // 工作区约定：只带 arm64-v8a
            abiFilters += "arm64-v8a"
        }
    }

    // full：保留高德 Android SDK（地图 / 定位 / 搜索）
    // lite：不依赖高德 Android SDK，仅保留 Web 服务 API；地图改为 Compose Canvas 自绘、定位用系统定位
    flavorDimensions += "sdk"
    productFlavors {
        create("full") {
            dimension = "sdk"
            buildConfigField("boolean", "AMAP_SDK_ENABLED", "true")
        }
        create("lite") {
            dimension = "sdk"
            buildConfigField("boolean", "AMAP_SDK_ENABLED", "false")
        }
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

    // `.\gradlew.bat :app:testDebugUnitTest -Pskip.integration=true` 只跑离线单测，
    // 不消耗高德配额。两个 *IntegrationTest 会读这个属性决定是否跳过。
    testOptions {
        unitTests.all {
            it.systemProperty(
                "skip.integration",
                (findProperty("skip.integration") as String?) ?: "",
            )
        }
    }
}

dependencies {
    // 共享层（算法 / 解析 / 缓存编解码 / suspend 网络编排）：Android 用 Android 目标，JS 目标给小程序
    implementation(project(":shared"))

    implementation(platform(libs.compose.bom))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.bundles.compose.ui)

    implementation(libs.kotlinx.coroutines.android)

    // 3D 地图 + 定位 + 搜索（已包含 so，无需再手动拷 libs），仅 full flavor 引入
    add("fullImplementation", libs.amap.sdk)

    // 工作区通用控件（胶囊分段选择器，见 ComposeWidgets/README.md）
    implementation(project(":widgets-theme"))
    implementation(project(":widgets-segmented-widgettheme"))

    debugImplementation(libs.compose.tooling)

    testImplementation(libs.junit)
    // 单元测试中 android.jar 的 org.json 是未实现的桩类，用真实实现替换
    testImplementation(libs.org.json)
}
