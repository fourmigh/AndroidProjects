plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "org.caojun.shizuku.waitingoverlay"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.toVersion(libs.versions.javaVersion.get())
        targetCompatibility = JavaVersion.toVersion(libs.versions.javaVersion.get())
    }
}

dependencies {
    implementation(project(":shizuku-return"))
    implementation(libs.androidx.core.ktx)
}
