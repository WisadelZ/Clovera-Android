// 界面截图预览（Roborazzi，仅测试源集）：插件的 Gradle 元数据只声明 KMP 根模块，
// 显式补 JVM 产物，否则插件类加载时找不到 CaptureResults。
buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        classpath("io.github.takahirom.roborazzi:roborazzi-core-jvm:1.80.0")
    }
}

plugins {
    id("com.android.application") version "9.2.1" apply false
    id("org.jetbrains.kotlin.android") version "2.4.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.0" apply false
    id("com.chaquo.python") version "17.0.0" apply false
    // Roborazzi：JVM 上渲染 Compose 页面并截图（仅人工预览，不出 APK）
    id("io.github.takahirom.roborazzi") version "1.80.0" apply false
}