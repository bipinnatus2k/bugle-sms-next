# 22 — P7 清旧实现 + 移植层测试(任务)

Type: task
Status: resolved
Blocked by: —

## Question

新会话页已上线(`dev` 合并 `d6207aef`);清掉旧屏/旧 VM/旧测试/未用的 park 源,
给移植层补最小单测,并重新生成 detekt baseline。

## Answer(2026-12-10)

### 删除(旧实现与死代码)

- `feature/conversation` 主源:旧 `ConversationScreen.kt`(1,473)、`ConversationViewModel.kt`
  (359)、`ConversationRows.kt`、`MessageActions.kt`、`MessageTimeFormat.kt`、
  `ReverseScrollbarAdapter.kt`。
- 旧测试 8 个:ConversationBubbleGestureTest / ConversationComposerPanelTest /
  ConversationRowsTest / ConversationScreenSmokeTest / ConversationViewModelTest /
  MessageActionsVisibilityTest / ReverseScrollbarAdapterTest / PagingTestHelpers。
- `:app` 旧槽冒烟 `ConversationMediaPanelTest`(它驱动旧 `ConversationScreen`/VM;
  新 slot 由 :app 桥装配,后续补等价冒烟)。
- `feature/conversation/port-hold/`(未接线的上游副本:route/effects/dialogs/sim sheet/
  旧 VM/entry/action/participant/draft-impl/旧 repository 实现;上游源仍可复取)。

### 保留

- `MediaPickerPanelSlot.kt` / `ComposerPanelExpansion.kt`(本仓底栏/媒体 slot 契约,:app 用)。
- `PeopleAndOptionsScreen/ViewModel` + 其测试(独立屏,仍由 :app 使用)。
- 旧 `conversation_*` 字符串(桥的底栏文案、People&Options 仍用)。

### 新增测试

`PortConversationViewModelTest`(纯 JVM + fake 三委托/域仓储,4 例):
1. 草稿回流填充 composer(未编辑时);
2. 发送清空输入 + 存空草稿 + `sendMessage` 载荷;
3. 附件即选即入框 / 移除;
4. 非默认短信应用时发送被门禁拦截。

### Baseline 与门禁

- `detektBaseline` 重生成(conversation.xml 去掉旧屏 findings、纳入新测试)。
- 门禁:`:app:assembleDebug`、`:feature:conversation:test`、`:feature:conversation:detekt`、
  `:app:detekt`(见最终提交验证)。

### 遗留(票 23)

- 会话屏截图三轨(Roborazzi/官方/Paparazzi)与 :app 槽冒烟;适配器映射测试;
  上游同步策略按 ADR-0007 重放 diff。
