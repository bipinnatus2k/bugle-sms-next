# 0001 - 采用绞杀者模式原地迁移(strangler-fig),而非整体重写

状态: 已接受 (2026-09-30;修订 2026-10-06:布局措辞对齐实际、平台构建四件套删除、src/ 现状登记)

## 背景

Bugle 是默认短信应用,收发链路横跨 Receiver/Service/Provider/数据库/通知,378 个 Java 文件、17 态状态机、跨进程死亡自愈等隐性语义极多,且仓库没有任何测试设施。要求"保留所有功能"迁移到 Kotlin + 严格 Clean Architecture。

## 决定

在原仓库内绞杀式迁移:旧 Java 代码留在 `:app` 主源集(`src/`)原样共存,AOSP 树内源码依赖以独立 `:vendor:*` Gradle 模块收编;新代码全部 Kotlin 按 `:core:*` / `:feature:*` 多模块落地;构建从 Soong(Android.bp)切换到 Gradle + AGP(applicationId 换为 `dev.bipinnatus.messaging`,namespace 保留 `com.android.messaging` 使旧源零改动编译);每个切片替换一片旧代码,删除一片,应用在任意中间态都可正常收发。

旧 Action 框架(Action → ActionService → BackgroundWorker)与新 UseCase 之间就是天然接缝:绞杀到某模块时,旧 Action 的方法体改写为对新 UseCase 的委托,直到整类 Action 删除。

## 考虑过的替代方案

- **大爆炸重写**:无测试兜底,双写时序/重试窗口/auto-switch SIM 等隐性语义必然丢失,且迁移期应用不可用。否决。
- **仅重写数据层、UI 保留**:无法达成"严格 Clean Architecture + Kotlin"目标。否决。

## 后果

- **Gradle 构建绿是第 0 道门**:Soong/make 时代文件(`Android.bp`、CleanSpec.mk、ForceProguard.mk)与 `com.android.messaging.allowlist.xml` 四件套已于 2026-10-06 删除(hygiene-boundaries 票 T2.6——彼时 `Android.bp` 的 `srcs: ["src/**/*.java"]` 已因 src/ 全 Kotlin 化成为空集,不再可能参与构建);Phase 0 曾以旧代码零改动达成 `./gradlew assembleDebug` 为第一道门,此后才允许新代码进入。
- 存储层因此必须两步走(见 ADR-0003 与路线图):绞杀共存期新 UI 与旧 UI 共享同一个 `bugle_db` 文件,第一步 Room 直接映射现有 5 表 3 视图 2 触发器 schema;绞杀完成、`src/` 遗留栈删除后才允许 schema 重设计(作为普通 Room migration)。
- schema 所有权在数据层切片时一次性转移:Room 成为唯一持有 SQLiteOpenHelper 的组件,旧 `DatabaseWrapper` 改为桥接 Room 打开的同一个数据库句柄,旧 SQL 原样继续执行;禁止两个 schema owner 并存。
- AOSP 内部依赖(`libchips`、`libphotoviewer`、`com.android.vcard`、AOSP `libphonenumber`、`colorpicker`)不在 Maven 上,绞杀期以源码 vendor 进独立 `:vendor:*` 模块保编译,随后由 Compose 重写件逐步替换;`libframesequence` vendor 由 Coil 的 GIF 解码取代(2026-10-06 修订:`jni/GifTranscoder` 本体仍在岗——经 `ImageUtils` 内的承载存活,媒体栈 26 件删除后是其余量;删除动作未执行,归 src/ 收官票)。
- 产品形态随之改变:从 LineageOS 系统应用变为独立第三方应用(sysconfig allowlist、`product_specific` 等系统化配置移除)。
- 收官定义(2026-10-03 补充):迁移以**零 Java** 为完成线——`src/` 与 vendor 模块全删,BugleApplication/receiver/UIIntents 等薄壳 Kotlin 化;R8 混淆与 schema 重设计均为"应用稳定期"门槛(真机长跑无回归后),不排在删除票内。
- **src/ 现状(2026-10-06 登记)**:存 75 个 Kotlin 类(378 Java 经 S7b L1-L4 转换/删除后的余量,经 app/build.gradle.kts 并入 :app 编译);主源集 Java 残 32 件(mmslib 24 + app 8,P8 例外——用户手工 Kotlin 化后的跟进修正已在 roadmap 在案)。
- **`:mmslib` 抽取(c9034e8e,2026-10-06)**:android/support/v7/mms 全量 + PduComposer 抽为独立 Gradle 模块、:app 侧 PduPersister 族迁 app/src/main/java——对"旧 Java 原样零改动"(P8)的一次票据外豁免(仅移动非改写),已追认入 s8-polish 池。
