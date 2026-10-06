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

## 回写(2026-10-06 完成)

- **T2.1 ✓** core/common 目录与 settings include 删除;libs.versions.toml 注释同步。
  复核:AppDispatchers 全仓零消费(仅 toml 注释与票面引用)。
- **T2.2 ✓** 新缝 `MediaPickerPanelSlot`/`MediaPick`(feature:conversation,面板回调面
  与 MediaPickerPanel 签名同形:onUnselect 走 uri 字符串);ConversationScreen 以必填
  `mediaPickerPanel` 参数收面板,:app ConversationAccess 聚合装配(MediPick ↔
  MediaPickerItem 映射 + fillMaxWidth),:app 新增 :feature:mediapicker implementation。
  对接冒烟测试自 feature 迁 :app(PermissionCheckScreenSmokeTest 同款坑:application
  模块测试 APK 不并入 ui-test-manifest,需运行时补登记空 Activity 宿主);feature 内
  SmokeTest 4 处调用点以空面板缝补参。工程注意:函数类型值(缝)调用不可用命名实参。
- **T2.3 ✓** 新 domain 契约 `ConversationWidgetBindings`(widgetConversationId 读点);
  MessagingDataStore 实现之(override 委托 getWidgetConversationId),DataModule 增
  @Provides;WidgetsAccess/GlanceConversationWidget 改走契约;feature:widgets 摘除
  :core:data 依赖(只见 domain)。
- **T2.4 ✓** 新约定 messaging.android.application(:app 落地,phase-0b "later ticket"
  欠账清);jvmTarget 收口至 messaging.android.library/application 两约定
  (tasks.withType<KotlinJvmCompile> 惰性匹配,mmslib Java-11 世界不套约定不受扰);
  Robolectric testOptions(jvmArgs 三件 + 2g 堆 + merged resources)同收口,模块侧
  10 处 kotlinOptions + 8 处 testOptions 全部摘除;messaging.compose 保留 buildFeatures
  + BOM 供给,jvmTarget 声明移交模块形状约定。
- **T2.5 ✓** mmslib ExampleUnitTest.kt 删除。
- **T2.6 ✓** Android.bp(srcs 已空集)/CleanSpec.mk/ForceProguard.mk/
  com.android.messaging.allowlist.xml 四件删除;ADR-0001 修订(docs-closeout)已补记。

验收门实测:./gradlew :app:assembleDebug 绿;:app + :core:{data,mms-protocol,domain} +
:feature:{conversation,widgets,conversationlist,mediapicker,settings,contactpicker,
photoviewer} 单测全绿(基线零偏移)。
