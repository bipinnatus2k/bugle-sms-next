// :feature:mediapicker (U4): 附件选择器 Compose 移植(图库/相机/录音/文档四页签 +
// 底部面板↔全屏拖拽)。骨架照 :feature:conversation(messaging.android.library +
// compose;本模块无 DI 面,面板以纯参数回调接入会话屏,故不套 messaging.hilt)。
plugins {
    id("messaging.android.library")

    id("messaging.compose")
}

android {
    namespace = "dev.bipinnatus.messaging.feature.mediapicker"
}

dependencies {
    // 规格 ⑤ D11/§8.2:面板四档几何与两个速度阈值收进 :core:designsystem 的
    // MessagingAttachmentPanel,数值真相只留一处(门 G7 要求本模块零 `215.dp` /
    // 零 `CONFIRM_BAR_HEIGHT`)。feature→core 依赖合法(feature→feature 才禁)。
    implementation(project(":core:designsystem"))
    implementation(libs.androidx.core) // androidx FileProvider(scratch 体系,MP3 产物落点)
    implementation(libs.androidx.activity.compose) // ActivityResult 契约(TakePicture/CaptureVideo/OpenDocument/权限)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.kotlinx.coroutines)
    // MP2:图库缩略图。
    implementation(libs.coil3)
    implementation(libs.coil3.compose)
    // MP3:应用内相机(catalog 现钉 CameraX 1.6.2 同线;camera-compose = 用户拍板的
    // Compose 原生取景器,stable,勿引 1.7.0-alpha)。camera-video 为录像用例面
    // (Recorder/VideoCapture/FileOutputOptions)。
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.video)
    implementation(libs.androidx.camera.compose)

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)
}
