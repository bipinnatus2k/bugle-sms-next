import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType

// Hilt convention: Hilt Gradle plugin + KSP annotation processing + the
// hilt-android / hilt-android-compiler dependency pair. Consumed by :app in
// phase 0b (applied alongside the Kotlin Android plugin) and by any future
// Android module that needs DI.
plugins {
    id("com.google.dagger.hilt.android")
    id("com.google.devtools.ksp")
}

// Version catalog type-safe accessors are unavailable inside precompiled
// script plugins, so resolve the shared `libs` catalog programmatically.
val libs = extensions.getByType(VersionCatalogsExtension::class.java).named("libs")

dependencies {
    add("implementation", libs.findLibrary("hilt-android").get().get())
    add("ksp", libs.findLibrary("hilt-android-compiler").get().get())
    // Kotlin 2.5 metadata(2.5.0)超出 Hilt 2.61 内嵌 kotlin-metadata-jvm 的读取上限
    // (实测 :app:hiltJavaCompileDebug 报 "maximum supported version is 2.4.0");
    // 参照仓同款修复 —— 把新版 metadata 库放进 ksp 处理器 classpath。
    add("ksp", libs.findLibrary("kotlin-metadata-jvm").get().get())
}
