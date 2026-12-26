plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "org.caojun.shizuku"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    buildFeatures {
        aidl = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(libs.versions.javaVersion.get())
        targetCompatibility = JavaVersion.toVersion(libs.versions.javaVersion.get())
    }
}

dependencies {
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)

    // 这里不用 version catalog：本模块被多个宿主工程 include，各宿主的 catalog 不共享。
    // Conscrypt 提供公开的 TLS 1.3 与 exportKeyingMaterial（配对需要通道绑定）。
    implementation("org.conscrypt:conscrypt-android:2.5.3")
    // SPAKE2（ADB 无线调试配对用），来自 JitPack，纯 Java 实现，无需 NDK。
    implementation("com.github.MuntashirAkon.spake2-java:spake2-java:3.0.0")

    testImplementation(libs.junit)
}
