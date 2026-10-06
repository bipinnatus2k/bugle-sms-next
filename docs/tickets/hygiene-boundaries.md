# hygiene-boundaries 票面:边界与构建卫生(2026-10-06 立案)

来源:2026-10-06 架构评审(Standards 轴 #4-#9)+ grilling 会话确认。全部低风险、
互不纠缠,一个分支一次收口;同时是 S9 写路径收口的构建面前置。

## 任务分解

- **T2.1** 删 `:core:common` 死模块(AppDispatchers.kt 全仓零消费;settings.gradle.kts
  同步摘除)。
- **T2.2** 解除 feature:conversation → `:feature:mediapicker` 跨 feature 依赖
  (feature/conversation/build.gradle.kts:41):聚合逻辑上移 :app,
  feature 只依 :core。
- **T2.3** widgets 越层修复(feature:widgets/build.gradle.kts:23 直取 `:core:data`
  MessagingDataStore,绕过 domain 接口):`:core:domain` 定义接口、`:core:data`
  实现、feature:widgets 改依接口。
- **T2.4** 构建收口:kotlinOptions.jvmTarget ×10 收进约定插件;Robolectric
  testOptions.jvmArgs ×8 收口;:app 落地 messaging.android.application 约定
  (phase-0b 登记"later ticket"欠账)。
- **T2.5** 删 mmslib ExampleUnitTest.kt 模板残留。
- **T2.6** 删平台构建四件套:Android.bp(`srcs` 已因 src/ 全 Kotlin 化成空集)、
  CleanSpec.mk、ForceProguard.mk(make 时代残留)、com.android.messaging.allowlist.xml;
  ADR-0001 修订已补记(docs-closeout 分支)。

## 验收门

- :app 48+48 + mms-protocol 测试全绿;
- ./gradlew assembleDebug 通过。

## 回写

(执行时逐条销账)
