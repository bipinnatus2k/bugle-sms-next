// :feature:widgets (S5): Glance 双小部件——会话列表 + 单会话(legacy RemoteViews
// 实现的现代替换面,legacy 类保留至 S7)。数据经 :core:domain 仓库 Flow
// (Room 失效桥驱动 legacy 写入重放,widget 随库实时刷新)。
plugins {
    id("messaging.android.library")

    alias(libs.plugins.ksp)
    id("messaging.compose")
    id("messaging.hilt")
}

android {
    namespace = "dev.bipinnatus.messaging.feature.widgets"
    // 模块暂无测试文件(仅 junit 依赖占位)——AGP 9 默认把"注册了测试源集但零测试"
    // 当失败;测试面待补前先豁免,否则全量门无法跑通。
    testOptions {
        unitTests.all { it.failOnNoDiscoveredTests = false }
    }
}

dependencies {
    implementation(project(":core:domain"))
    // S7a/P6: 单会话小部件绑定读点 = ConversationWidgetBindings 域接口(hygiene
    // T2.3 越层修复:DataStore 实现留在 :core:data,本模块只见 domain 契约)。

    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.kotlinx.coroutines)

    testImplementation(libs.junit4)
}
