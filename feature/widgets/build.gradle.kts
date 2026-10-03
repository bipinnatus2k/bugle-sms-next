// :feature:widgets (S5): Glance 双小部件——会话列表 + 单会话(legacy RemoteViews
// 实现的现代替换面,legacy 类保留至 S7)。数据经 :core:domain 仓库 Flow
// (Room 失效桥驱动 legacy 写入重放,widget 随库实时刷新)。
plugins {
    id("messaging.android.library")
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    id("messaging.compose")
    id("messaging.hilt")
}

android {
    namespace = "dev.bipinnatus.messaging.feature.widgets"

    kotlinOptions {
        jvmTarget = JavaVersion.VERSION_17.toString()
    }
}

dependencies {
    implementation(project(":core:domain"))
    // S7a/P6: 单会话小部件绑定读点切 DataStore(MessagingDataStore 类型进本模块编译面)。
    implementation(project(":core:data"))

    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.kotlinx.coroutines)

    testImplementation(libs.junit4)
}
