// :feature:photoviewer (S3a): 全屏照片查看(Coil + 自写捏合缩放/平移/双击),
// 替换 vendor photoviewer 的现代面(vendor 依赖保留至 S7 随 :legacy 删除)。
plugins {
    id("messaging.android.library")
    alias(libs.plugins.kotlin.android)
    id("messaging.compose")
}

android {
    namespace = "dev.bipinnatus.messaging.feature.photoviewer"

    kotlinOptions {
        jvmTarget = JavaVersion.VERSION_17.toString()
    }
}

dependencies {
    implementation(project(":core:designsystem"))

    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines)
    // 返回箭头(extended 图标集)+ Coil 全屏图(designsystem 的 implementation 不传递)。
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.coil3)
    implementation(libs.coil3.compose)

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)
}
