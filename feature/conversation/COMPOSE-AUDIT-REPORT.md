# Jetpack Compose Audit Report

Target: `feature/conversation/src/main/kotlin/dev/bipinnatus/messaging/feature/conversation/ConversationScreen.kt`
Date: 2026-10-28
Scope: 单文件审计（1298 行，HEAD 状态）；为验证结论读同包 `ConversationViewModel.kt` / `MessageTimeFormat.kt` / `ConversationRows.kt` / `MessageActions.kt` / `ComposerPanelExpansion.kt`，并统计了 `:feature:conversation` 模块的编译器报告。
Excluded from scoring: 测试源码、其他模块、`PeopleAndOptionsScreen.kt`（仅在核对重复时阅读）。
Confidence: Medium（单文件 + 单模块；无运行时重组计数）。
Overall Score: 68/100

## Scorecard

| Category | Score | Weight | Status | Notes |
|----------|-------|--------|--------|-------|
| Performance | 7/10 | 35% | solid | 键/`contentType`/分页接线正确；扣分在每行每帧的状态写、键击路径的实例重建 |
| State management | 6/10 | 25% | needs work | 分页 `LoadState.Error`（refresh + append）完全未处理，无重试面 |
| Side effects | 7/10 | 20% | solid | 效果键与生命周期正确；提交了性能测量桩 + 组合期游标突变 |
| Composable API quality | 7/10 | 20% | solid | 字符串/令牌/回调命名干净；参数序、VM 透传、无 Preview |

## Critical Findings

1. **State management: 分页错误态被折叠成"空会话"，追加失败无重试**
   - Severity: High（用户可见的静默失败）
   - Why it matters: `loadState.refresh is LoadState.Error` 时 `itemCount == 0` 走空态文案，用户看到"没有消息"而不是错误 + 重试；`loadState.append is LoadState.Error` 完全没有分支，滚到底只剩固定高度占位盒，没有任何恢复入口。
   - Evidence: `ConversationScreen.kt:320-324`（只看 `refresh is Loading`）、`:1241-1248`（空态文案）、全文件无 `LoadState.Error` / `append` 引用（`grep -n "loadState"` 仅 `:322` 一处）。
   - Fix direction: `itemCount == 0` 分支增加 `refresh is Error` → 错误文案 + `retry()`；列表尾部增加 `append is Error` 页脚 + `retry()`。
   - References: <https://developer.android.com/topic/libraries/architecture/paging/v3-compose>, <https://developer.android.com/develop/ui/compose/state>

2. **Side effects: 生产路径提交了性能测量桩，且 `SideEffect` 每次重组都打点**
   - Severity: High（提交物是临时代码，读数语义还是错的）
   - Why it matters: `SideEffect { Log.i(PERF_TAG, "screen.firstComposition") }` 在**每次成功重组**后执行，标签却叫 "firstComposition"；`LaunchedEffect(Unit) { snapshotFlow { … }.collect { Log.i(…) } }` 在整个屏幕存活期持续打点。代码自述"临时，量完移除"，但 `docs/` 下对 `ConvEntryPerf` 零登记、无删除票据。
   - Evidence: `ConversationScreen.kt:148-159`（两处）、`:838-841`（`PERF_TAG` 常量，且其上方 KDoc 实际挂在 `PERF_TAG` 上、`CLUSTER_WINDOW_MILLIS` 无文档）。
   - Fix direction: 连桩删除（探针文件删净的仓内惯例）；确实需要常驻指标时挂 `BuildConfig.DEBUG` 门并改成真正的"首次组合"标志。
   - References: <https://developer.android.com/develop/ui/compose/side-effects>, <https://developer.android.com/develop/ui/compose/performance/tooling>

3. **Performance: 每个气泡行的布局回调都在写快照状态**
   - Severity: Medium
   - Why it matters: `onGloballyPositioned { rowRect = it.boundsInWindow() }` 挂在每个可见行上，滚动时每帧每行都执行一次 `MutableState` 写；但 `rowRect` 只在长按事件里读一次，组合期从不读——写的是订阅无人监听的状态。这是每帧 N 次的快照写放大。
   - Evidence: `ConversationScreen.kt:916`（`var rowRect by remember { mutableStateOf<Rect?>(null) }`）、`:944`（布局回调写）、`:924`（唯一读取点，在 `onBubbleLongPress` 事件内）。
   - Fix direction: 换成非快照持有（例如 `remember { Ref<Rect?>() }` 或普通数组槽位），在长按瞬间读取；`anchor` 保持状态不变（它在组合期被浮层读取）。
   - References: <https://developer.android.com/develop/ui/compose/performance/phases>, <https://developer.android.com/develop/ui/compose/performance/bestpractices>

4. **Performance: `draftText` 读在 Scaffold content 作用域，键击使列表容器一起重组**
   - Severity: Medium
   - Why it matters: 每次键击都让包含 `LazyColumn`、composer、面板的整个 content lambda 重组；列表本身因参数相等而跳过，但 content lambda 会重新求值 `attachments.map { ChatComposerAttachment(…) }`（分配新列表 + 每个附件一次 `context.getString`）。这是实例重建 churn，不是渲染问题。
   - Evidence: `ConversationScreen.kt:447-448`（`sendEnabled` 读 `draftText`）、`:428`（`text = draftText`）、`:460-471`（每次求值分配新列表）。
   - Fix direction: 抽出 `ComposerSection` 私有 Composable（或给 `ChatComposerBar` 传 `text: () -> String`），让 `draftText` 的失效范围收在该子树；附件映射用 `remember(attachments)` 键控。
   - References: <https://developer.android.com/develop/ui/compose/performance/bestpractices>, <https://developer.android.com/develop/ui/compose/performance/stability/strongskipping>

5. **Side effects: `BubbleMessageSections` 在组合期推进游标**
   - Severity: Low
   - Why it matters: `var firstSection` + `sectionTop()` 在 `Modifier` 工厂里改游标，靠"分区按固定顺序求值"成立；一旦分区顺序/条件变化（例如新增状态行或提前 return）就会静默错位。当前确定，不是 bug，但是时序耦合。
   - Evidence: `ConversationScreen.kt:1062-1070`。
   - Fix direction: 改为有序 section 列表 + `forEachIndexed`，或显式传 `isFirst`；删除组合期可变游标。
   - References: <https://developer.android.com/develop/ui/compose/side-effects>, <https://android.googlesource.com/platform/frameworks/support/+/androidx-main/compose/docs/compose-component-api-guidelines.md>

## Adjacent Findings

### Android Launch UX

- Android 12+ splash icon status: **not configured**（全仓 `windowSplashScreenAnimatedIcon` 零命中）。
- Evidence: `grep -rn "windowSplashScreenAnimatedIcon" --include=*.xml .` 无结果；无 `drawable-v31` 覆盖需求。
- Finding: 无（不适用）。
- References: <https://developer.android.com/develop/ui/views/launch/splash-screen>

## Category Details

### Performance — 7/10

**Ceiling check**

- Strong Skipping: **on**（编译器报告 `featureFlags.StrongSkipping = true`；Kotlin 2.4.20）
- Ceiling table applied: SSM-on
- Module-wide `skippable%`: 90/105 = 85.7%
- Named-only `skippable%`: 13/14 = 92.9%；唯一未跳过项是 `rememberReverseScrollbarAdapter`（`restartable=0` 的非 UI 辅助函数），**本文件 8 个具名 Composable = 8/8 = 100%**。
- Unstable shared types from compiler: 4 个推断不稳定类（`ConversationRow.MessageRow`、`ConversationViewModel`、`PeopleAndOptionsUiState`、`PeopleAndOptionsViewModel`）；进入本文件的：`ConversationViewModel` → `ConversationTopBar(viewModel=…)`，`Message`（含 `List<MessageAttachment>`）→ `MessageBubbleRow(message=…)`。
- SSM-on binding evidence: 实例重建 churn（`attachments.map{…}` 每次 content lambda 求值、`listOf(selectAction, ChatBubbleAction(…))` 每次行重组）+ `Message` 的深比较。
- Qualitative score: 7/10
- Ceiling: **cap at 8**（SSM-on 表；92.9% 落在表未覆盖的 90–95% 带，`<90% → cap 4` 未触发，按 churn 行取 cap 8；本文件自身 100% 可跳过）
- Applied score: **7/10**（未触顶）

**What is working**

- 分页列表正确接线：`items(count, key = rows.itemKey{…}, contentType = …)`，占位 `null` 走显式分支而非 `!!`（`ConversationScreen.kt:343-364`），`enablePlaceholders = true` 来自 `RoomConversationRepository.kt:143-149`。
- `remember(selectedIds, rows.itemSnapshotList.items)` 把 O(n) 过滤挡在键击路径外（`:166-171`）。
- 「现在」一次读入组合（`:162`），全文件仅一处 `System.currentTimeMillis()`。
- 尺寸全部走 design-system 令牌，零裸 dp（全文件 `.dp` 零命中）。

**What is hurting the score**

- 每行每帧的布局回调状态写（Critical 3）。
- 键击引起的 content lambda 重组 + 附件映射实例重建（Critical 4）。
- 组合期查询系统服务：`context.packageManager.hasSystemFeature(FEATURE_TELEPHONY)` 在顶栏 `actions` 组合 lambda 内，每次顶栏组合走一次系统查询（`:636-638`）。
- 每次行重组分配动作列表（`:978-992`）；`simOptions` 在页面作用域每次重组重建列表（`:209-219`）。

**Animation performance signals**

- Status: clean。本文件只用 `AnimatedVisibility` + `expandVertically/shrinkVertically`（`:507-511`），无逐帧动画值在组合期读取，无 `Animatable`/`rememberInfiniteTransition`。

**Paging list signals**

- Status: clean（Performance 维度）。key 与 `contentType` 齐备；`itemSnapshotList` 只用于选中集派生（次要路径），主列表走 `items(count=…)`。

**Evidence**

- `ConversationScreen.kt:944` — 布局回调写快照状态 · References: <https://developer.android.com/develop/ui/compose/performance/phases>
- `ConversationScreen.kt:447-448` — 键击状态读在 content 作用域 · References: <https://developer.android.com/develop/ui/compose/performance/bestpractices>
- `ConversationScreen.kt:460-471` / `:978-992` / `:209-219` — 每次重组重建列表参数 · References: <https://developer.android.com/develop/ui/compose/performance/stability/strongskipping>
- `ConversationScreen.kt:636-638` — 组合期系统服务查询 · References: <https://developer.android.com/develop/ui/compose/performance/bestpractices>
- `ConversationScreen.kt:343-355` — 正向：key + contentType · References: <https://developer.android.com/develop/ui/compose/lists>

### State Management — 6/10

**What is working**

- 10 处 `collectAsStateWithLifecycle`（`:124-134`）；无 `collectAsState` 裸收集。
- 面板三态 `expansion` 归本页所有、`rememberSaveable`（`:195`）；`multiSim` / `selectedSimLabel` / `simOptions` 全部派生自 `selfSubs` + `selectedSubId`，无重复状态（`:205-229`）。
- 分页用 `LazyPagingItems` + null 槽位处理，没有影子 `isLoading` 标志；空/载态只在 `itemCount == 0` 时出现（`:320-324`）。
- `selectedIds` 用 `remember` 而非 `rememberSaveable` 是**可接受折衷**：Activity 声明了 `configChanges="orientation|screenSize|keyboardHidden"`（`AndroidManifest.xml:106` 等），旋转不重建；进程死亡丢失选择态可接受。

**What is hurting the score**

- **Paging load-state handling**：`refresh is Error` 无分支（空库路径显示"没有消息"而不是错误），`append is Error` 无分支（无重试页脚）。两处都是官方 paging-compose 明确要求的 `LoadState` 分档。

**Paging load-state signals**

- Status: **risky** — 忽略 `LoadState.Error`（refresh + append），无 `retry()` 路径；`itemCount == 0` 守卫本身正确，不会用全屏错误冲掉已加载内容。

**Evidence**

- `ConversationScreen.kt:320-324` — 只看 `refresh is Loading` · References: <https://developer.android.com/topic/libraries/architecture/paging/v3-compose>
- `ConversationScreen.kt:1241-1248` — 错误被折叠成空态文案 · References: <https://developer.android.com/topic/libraries/architecture/paging/v3-compose>
- `ConversationScreen.kt:195` — 正向：`rememberSaveable` 三态 · References: <https://developer.android.com/develop/ui/compose/state>

### Side Effects — 7/10

**What is working**

- `LifecycleEventEffect(ON_RESUME/ON_PAUSE)` 承载进出屏动作（`:232-237`）；`LaunchedEffect` 键正确（`expansion != COLLAPSED`、`isKeyboardVisible`，`:490-502`）；`BackHandler` 只在意选择态启用（`:188-190`）。
- `rememberCoroutineScope` 只用于事件驱动的保存附件（`:258-263`），无组合期协程/IO。
- Coil `AsyncImage` 走线程感知加载器（`:1075-1095`），属于"组合期无 IO"的官方豁免面。

**What is hurting the score**

- 提交的性能测量桩：`SideEffect` 每次重组打点 + `snapshotFlow` 常驻日志（Critical 2）。
- `BubbleMessageSections` 组合期游标突变（Critical 5）。

**Animation side-effect signals**

- Status: clean。无反相位的动画驱动；`AnimatedVisibility` 的显隐由 `expansion` 状态直接驱动，无手工 `animateTo`。

**Paging side-effect signals**

- Status: clean。无 `refresh()`/`retry()` 组合期调用。

**Evidence**

- `ConversationScreen.kt:150` — `SideEffect` 日志 · References: <https://developer.android.com/develop/ui/compose/side-effects>
- `ConversationScreen.kt:151-159` — 常驻 `snapshotFlow` 日志 · References: <https://developer.android.com/develop/ui/compose/side-effects>
- `ConversationScreen.kt:1062-1070` — 组合期游标突变 · References: <https://developer.android.com/develop/ui/compose/side-effects>

### Composable API Quality — 7/10

**What is working**

- 根 `modifier` 落在 `Scaffold`（`:240`），`innerPadding` 被 `Column` 消费（`:303-307`）。
- 全部文案走 `stringResource`，零硬编码字符串；无 `Color(0xFF…)` 字面量。
- 回调一律 `onXxx` 事件名；面板经 `MediaPickerPanelSlot` 槽位注入；`BubbleMessageSections` 用 `ColumnScope` 显式声明布局作用域（`:1053`）；`EmptyMessageList` 带 `modifier` 且落在根（`:1232-1237`）。

**What is hurting the score**

- `ConversationScreen` 的必填参数 `mediaPickerPanel` 排在 5 个可选参数之后（`:111-122`）——参数序应为 必填 → `modifier` → 可选。
- 私有 Composable 缺少 `modifier` 形参：`ConversationTopBar`、`MessageSelectionTopBar`、`MessageBubbleRow`、`BubbleMetaCaption`、`DateSeparatorLabel`。
- 叶子组件直接收 `ConversationViewModel` + `Context`（`:598-609`），且 `MessageSelectionTopBar` 是 12 形参（3 状态 + 9 回调，`:726-739`）——建议收 `archived: Boolean` + 小回调集/状态持有者；`Context` 在组件内取 `LocalContext.current`（同文件 `BubbleMetaCaption:1182` 就是内部取）。
- 模块内无任何 `@Preview`（`grep -rn "@Preview" feature/conversation/src/main` 零命中）。
- `AnimatedVisibility` 未给 `label`（`:507-511`）——工具链可见的动画缺少可读名。

**Evidence**

- `ConversationScreen.kt:111-122` — 必填参数在可选参数之后 · References: <https://android.googlesource.com/platform/frameworks/support/+/androidx-main/compose/docs/compose-component-api-guidelines.md>
- `ConversationScreen.kt:598-609` — VM + Context 透传到叶子 · References: <https://android.googlesource.com/platform/frameworks/support/+/androidx-main/compose/docs/compose-component-api-guidelines.md>
- `ConversationScreen.kt:726-739` — 11 个回调的抓包式签名 · References: <https://android.googlesource.com/platform/frameworks/support/+/androidx-main/compose/docs/compose-component-api-guidelines.md>
- `ConversationScreen.kt:507-511` — 动画缺 `label` · References: <https://developer.android.com/develop/ui/compose/animation/customize>
- 无 `@Preview` · References: <https://developer.android.com/develop/ui/compose/tooling/previews>

## Prioritized Fixes

1. **补齐分页错误态**（`ConversationScreen.kt:320-324`、`:355-403`）：`itemCount == 0 && refresh is Error` 显示错误 + `retry()`；列表尾部加 `append is Error` 页脚 + `retry()`。
   - References: <https://developer.android.com/topic/libraries/architecture/paging/v3-compose>
2. **删除性能测量桩**（`ConversationScreen.kt:148-159`、`:838-841`）：`SideEffect` 日志、`snapshotFlow` 日志、`PERF_TAG` 连根移除；顺带修好错挂的 `CLUSTER_WINDOW_MILLIS` KDoc。
   - References: <https://developer.android.com/develop/ui/compose/side-effects>
3. **把 `rowRect` 换成非快照持有**（`ConversationScreen.kt:916`、`:944`）：长按瞬间读布局坐标，消除滚动期每帧每行的快照写。
   - References: <https://developer.android.com/develop/ui/compose/performance/phases>
4. （可选）抽出 `ComposerSection` 让 `draftText` 失效范围收窄，并用 `remember(attachments)` 键控附件映射（`:447-471`）。

## Notes And Limits

- 只审计了一个文件；模块级指标用于 ceiling 检查，其他模块不参与打分。
- Confidence Medium：无运行时重组计数（Layout Inspector / 计数测试），"键击重组"结论来自源码作用域推断。
- 权重取默认 35/25/20/20；无 N/A 类目，未重归一化。
- Compiler diagnostics used: **yes** — `:feature:conversation` 的 `compileDebugKotlin` 注入 Compose Compiler reports（输出 `feature/conversation/build/compose_audit/`）。模块 `skippable%` 90/105 = 85.7%；具名-only 13/14 = 92.9%（未跳过项为非 UI 辅助函数）；`StrongSkipping=true`；`inferredUnstableClasses=4`。
- Adjacent coverage notes: 模块有 9 个 Robolectric Compose 测试文件；无截图测试、无 `@Preview`、无 focus/keyboard 专项测试、非 KMP。
- Android Launch UX resources: not configured（无 splash icon 主题项）。
- Strong Skipping mode: on（仓库级，Kotlin 2.4.20）。
- 性能相关配置：release `isMinifyEnabled = false`（`app/build.gradle.kts:62`），无 baseline profile——不作为本文件扣分项，仅记录。

## Suggested Follow-Up

- 若需设计系统/M3 视角，另跑 `material-3` 审计。
- paging 错误态修复涉及列表尾部结构，建议随 `compose-agent focus on paging` 做文件级改写。
- 动画面本文件无风险，无需 `compose-agent focus on animation`。

---

## Remediation Status (2026-10-28)

整改按用户裁定的边界执行（仅会话屏及直接依赖），文件拆为 `ConversationScreen.kt` /
`ConversationTopBars.kt` / `MessageBubbleRow.kt` / `ConversationFormatting.kt`。

- 已修：分页 refresh/append 错误态 + 重试（新增 en/zh 资源串）；测量桩连根删除
  （`SideEffect` / `snapshotFlow` / `PERF_TAG`）；`rowRect` 改非快照引用；`draftText`
  收进 `ComposerSection`；附件映射与订阅选项 `remember` 键控；动作项补
  `SelectAll` / `ContentCopy` 图标（D20）；说明件间距改 `MessagingSpacing.xs`（§11.3）；
  顶栏去 VM/Context、改收 `archived` 布尔、`hasSystemFeature` remember；选择动作打包
  `SelectionActions`；分区改显式列表；TestTags 常量化；图标命名空间统一。
- 时钟：按用户裁定改为「消息集变化（`itemCount`）时刷新」，注释已如实描述。
- 有意保留：`sendAllowed`/`sendEnabled` 双胞胎（chatui 公共 API，超出边界）；气泡动作
  列表的每次重组分配（lambda 由 SSM 记忆化，列表规模 ≤2）；`selectedIds` 用 `remember`
  （Activity 已声明 `configChanges`，进程死亡丢失可接受）；本模块无 `@Preview`
  （未声明 tooling-preview 依赖）。
- 验证：`:feature:conversation:testDebugUnitTest` 66 项全绿；`:app:compileDebugKotlin` 通过。
- 未验证：新增的分页错误 UI 无自动化测试（测试替身 `StaticPagingSource` 不产错），
  建议后续补一个可失败的分页源测试。
