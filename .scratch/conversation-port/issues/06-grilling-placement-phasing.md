# 06 — 落位、命名与执行分期(烤问)

Type: grilling
Status: resolved
Blocked by: 05

## Question

范围定了之后,移植代码放在哪、怎么分阶段推进需要裁定:

1. **落位**(推荐 A):
   - A 就地改造 `:feature:conversation`:新增与参照同构的子包(`screen/`、`messages/`、
     `metadata/`、`links/`、`attachment/`、`model/`),先并存、验证后删除旧
     `ConversationScreen.kt`(1,473 行)/`ConversationRows.kt`/`MessageActions.kt` 等。
   - B 新建 `:feature:conversation2` 并行开发,末尾切换并删除旧模块。
   - C 把消息列表/气泡下沉 `:core:chatui`,页面骨架留 feature。
2. **命名**:包名沿用本仓 `dev.bipinnatus.messaging.feature.conversation.*`(参照为
   `com.android.messaging.ui.conversation.*`),类名保留参照原名(许可票若选 B 则需全部重命名)。
3. **DI/装配**:参照是单模块 `hiltViewModel()` + Nav3 目的地;本仓会话是 Activity 桥
   (`ConversationActivity` + `ConversationScreenBindings`),VM 用 assisted factory
   (`conversationId/focusMessageId/initialSeed`)。推荐:**保持本仓 Activity 桥与 assisted 形状**,
   不改 Nav3 宿主;把参照的 `onConversationIdChanged` 语义映射到 assisted 参数。
4. **分期**(推荐):
   **P0 编译尖峰**(搬 10–15 个代表文件验证 BOM/Kotlin 兼容,见 02 票)→
   P1 骨架(Scaffold/顶栏/空列表/主题/seam)→ P2 消息列表只读渲染 + 窗口加载 →
   P3 交互(选择模式/长按/动作)→ P4 附件与富内容 → P5 顶栏动作/归档/删除/拉黑 →
   P6 底栏适配(本仓 `ChatComposerBar` 接参照 screenModel)→ P7 清理旧实现 + 门禁。
   每期必须 `assembleDebug` + 模块测试 + detekt 绿;截图轨(P?)后议。
5. **门禁**:每期跑 `:feature:conversation:test`(Robolectric)+ `lint`/`detekt`;
   是否把会话屏纳入截图三轨(参照有 screenshotTest)由 09 票给结论。

## Answer

**落定(基于用户 2026-12-09 裁定「全部按上游设计、能复用就复用」)**:

1. **落位 = A(就地改造 `:feature:conversation`)**:新增与上游同构子包
   `screen/`、`messages/`、`metadata/`、`links/`、`attachment/`、`model/`;
   上游 `ui/common/components` 子集落到 `:core:chatui`/`:core:designsystem`(按 08 票落位表,
   但**按上游实现原样搬**,不重画)。旧 `ConversationScreen.kt`(1,473)/`ConversationRows.kt`/
   `MessageActions.kt` 并存后在 P7 删除。
2. **命名**:包名 `dev.bipinnatus.messaging.feature.conversation.*`;类名/函数名**保留上游原名**
   (许可票已裁定可复制;改名只会增加对照成本)。
3. **DI/装配**:保持本仓 Activity 桥(`ConversationActivity` + `ConversationScreenBindings`)
   与 assisted factory;把上游 `onConversationIdChanged` 语义映射到 assisted 参数。
   不引入 Nav3 宿主。
4. **分期**:
   - **P0 编译尖峰**:`ConversationTextSelectionContainer.kt` → `ConversationMessageClickable.kt`
     (`LocalInputModeManager` 用 `LocalView.current.isInTouchMode` 替代)→
     `ConversationMessages.kt`/`ConversationMessageRows.kt`/`ConversationMessage.kt`/
     `ConversationTopAppBar.kt`/`ConversationScreenContent.kt` + model/mapper。
     同时加 `kotlinx-collections-immutable 0.5.2`。
   - **P1** 骨架接入:上游 `Scaffold/TopAppBar/Content`(ADR-0006 已豁免)+ 本仓 Activity 桥。
   - **P2** 消息列表 + 数据缝(14 票**窗口保真**:域窗口查询 + 复用上游窗口委托)+ 只读渲染。
   - **P3** 交互:选择模式、长按、动作(10 票)。
   - **P4** 附件/富内容:图/视频/音频/vCard/文件/YouTube。
   - **P5** 顶栏动作、归档/撤销、删除、拉黑、阻塞横幅。
   - **P6** 底栏缝:本仓 `ChatComposerBar` + `MediaPickerPanelSlot` 接到上游
     `ConversationScreenBottomBar` 位置(媒体选择器/相机属底栏,排除)。
   - **P7** 删旧实现 + detekt baseline + 模块测试 + 覆盖率门禁。
5. **每期门禁**:`:feature:conversation:assembleDebug` + `:feature:conversation:test` +
   `detekt`;`./gradlew --stop` 后再跑(Windows 文件锁)。截图轨留 P7 后单独票。
