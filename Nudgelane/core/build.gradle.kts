import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
}

fun resolveSharedDir(): File {
    providers.gradleProperty("nudgelane.shared.dir").orNull?.let { return rootProject.file(it) }
    val local = rootProject.file("local.properties")
    if (local.exists()) {
        val props = Properties()
        local.inputStream().use { props.load(it) }
        props.getProperty("nudgelane.shared.dir")?.let { return rootProject.file(it) }
    }
    // 默认：与 AndroidProjects 同级的 Nudgelane 仓库
    return rootProject.file("../../Nudgelane/shared")
}

val sharedDir = resolveSharedDir()

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

tasks.test {
    systemProperty("nudgelane.shared.dir", sharedDir.absolutePath)
    inputs.dir(sharedDir)
    testLogging {
        events("passed", "skipped", "failed")
    }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
