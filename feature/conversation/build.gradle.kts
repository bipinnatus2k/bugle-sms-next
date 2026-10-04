// :feature:conversation (phase-5 U2): 会话页(消息流 + 发送栏)。骨架照 U1 的
// :feature:conversationlist(messaging.android.library + compose + hilt 三约定;
// 依赖只朝 :core:domain / :core:designsystem;Robolectric 测试栈同款)。
plugins {
    id("messaging.android.library")
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    id("messaging.compose")
    id("messaging.hilt")
}

android {
    namespace = "dev.bipinnatus.messaging.feature.conversation"

    // 与约定插件的 Java 17 对齐(同 :app/:core:data:Kotlin 缺省会跟运行 JDK 走到 23,
    // 触发 JVM-target 一致性检查失败)。
    kotlinOptions {
        jvmTarget = JavaVersion.VERSION_17.toString()
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { test ->
                test.maxHeapSize = "2g"
                test.jvmArgs(
                    "-Djava.io.tmpdir=D:/Android/gradle-home/tmp",
                    "-Duser.home=D:/Android/gradle-home/test-user-home",
                    "-Drobolectric.dependency.dir=D:/Android/gradle-home/robolectric-deps",
                )
            }
        }
    }
}

dependencies {
    implementation(project(":core:domain"))
    implementation(project(":core:designsystem"))
    // U4:附件选择器面板(替代 U4-lite 的系统选择器启动器;mediapicker 以纯参数
    // 回调接入,无反向依赖)。
    implementation(project(":feature:mediapicker"))

    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.kotlinx.coroutines)
    // S3a:气泡内图片附件缩略图。
    implementation(libs.coil3)
    implementation(libs.coil3.compose)

    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)
}
