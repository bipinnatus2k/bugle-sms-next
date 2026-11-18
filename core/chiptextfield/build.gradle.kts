// :core:chiptextfield — vendored dokar3/chiptextfield (S10/T10.4).
//
// 收件人 chips 输入框。上游 maven 构件在本仓不可用:0.7.x 线以 Kotlin 2.3/2.4 元数据
// 编译(项目 Kotlin 2.1 读不了),0.6.5 线对旧 material3 内部 API 有二进制依赖
// (NoSuchMethodError)。按票据预授权(用户 Q6:依赖有问题可提取源码引入),提取
// 0.7.3 的 commonMain + androidMain 源码为本模块,包名 com.dokar.chiptextfield 原样
// 保留(免改内部交叉引用);Apache-2.0,上游 https://github.com/dokar3/chiptextfield。
// 本地适配(如有)在文件头部注记。以本仓 Kotlin/material3 编译 = 二进制面与宿主永久对齐。
plugins {
    id("messaging.android.library")
    id("messaging.compose")
}

android {
    namespace = "com.dokar.chiptextfield"
}

// 本模块源码 = dokar3/chiptextfield 0.7.3 上游提取(见文件头政策:原样保留,仅本地
// 适配才注记)。静态检查(detekt/ktlint/Compose 规则)不覆盖 vendored 源 —— 修它
// = 无谓地偏离上游。按任务名关闭(不依赖 detekt 任务类名,连 baseline 任务一并豁免)。
tasks.matching { it.name.startsWith("detekt") }.configureEach {
    enabled = false
}
