# 规格 ⑦：会话列表行重构 + reveal-in-place 侧滑 + 列表长按浮层

> 状态:**规格就绪，待实现**。写票日期 2026-10-22,工具链 = Kotlin 2.4.20 / AGP 9.4.1 /
> Gradle wrapper 9.7.1 / compileSdk 37 / Compose BOM 2026.09.00,解析出的实际构件
> **foundation 1.12.1 / material3 1.4.0**(证据见 §3.5)。
> **同日追加裁定已折进本票**:R-2 = 选中态**用底色**(→ G-H / D11 / §5.2 / §3.8 / T13 / G11 / W7),
> R-1 = 删除确认**根据行为修改**措辞(→ G-I / D13 / §8.3 / §8.5 / T14,连带 D14 的可测性外提)。
> **⑦-r2(§16)已交付并折进本票**(行去 m3 化 + 揭示层 `matchParentSize()`)。
> **⑦-r3(§17)是最新一轮追加裁定:侧滑的触发模型改成 reveal-then-tap(滑开驻留,点动作格才执行),
> 每侧支持 1–2 个动作,揭示态外提到 Screen。** 取代范围表在 §17.0:§6.1/§6.2/§6.4、§10.2 整表、
> §10.3 的手法、§12 W6 的"自动回弹"半边**都被它覆盖了**——照那些旧文本实现就是回退,不是交付。
> 写票人 = 设计方 A。实现方 B 照本票逐字执行;发现规格与代码矛盾 **停下来报告,不要自行改数值**
> (`docs/adr/0005` 的流程约束)。

---

## 0. 本票为什么存在，以及它**不是**什么

三件事本来不是同一票,2026-10-22 由用户逐字裁定合并:

1. **task #10(列表行长按翻选失败)——"归 ⑦ 一并修（推荐）"**。
   根因本票已用探针**证死**(§3.1),不是猜测:行上 `combinedClickable` 之后又叠了 `selectable`,
   后者把整个触摸流吃掉,长按永远到不了 `combinedClickable`。修法就在行的形状里,
   所以归 ⑦。
2. **侧滑引擎——"AnchoredDraggable 自绘揭示（推荐）"**。
   现网走的是 material3 的 `SwipeToDismissBox`,它天生是**dismiss(划走并移除)**语义:
   锚定 ±整行宽,行一路平移出屏。本票要的是 **reveal-in-place(原地处揭示 + 回弹)**,
   所以自己持有 `AnchoredDraggableState`,阈值/锚点/回弹全由我们掌控(§3.3 记了三连败的历史)。
3. **落地位置——"迁进 :core:chatui（推荐）"**。
   行原语(`ChatListRow` + `ChatSwipeToReveal`)落 `:core:chatui`;
   `:core:components`(整个模块只剩一个 `ListItem` 包装)随之**删除**(§9)。

**本票不是**:
- 不是 ③(气泡操作浮层)。③ 在**会话页**,本票在**列表页**;两处不共用浮层组件
  (`docs/spec/README.md` "③ 与 ⑦ 分属两个页面,不存在裁决冲突")。
- 不是多选工具条重构。`SelectionTopBar` 的归档/删除/拉黑/加联系人维持现状,本票**不动**它。
- ~~不是"给选中行加底色"~~ **本条已被 2026-10-22 的追加裁定推翻**:用户裁 **R-2 = 用底色**,
  所以本票**要**给选中行加底色。画法不是自由发挥:实测只有一条路画得出来
  (§3.8)——`ListItemDefaults.colors(containerColor = …)`,色取 `colorScheme.surfaceVariant`(D11)。
- 不改动删除确认的**分支语义**(按下=放弃、不按=执行,逐字照现网)。2026-10-22 追加裁定
  **R-1 = 根据行为修改**只落到**措辞**上:动作键从"撤销"改成"取消",正文点明"不取消即删除"(D13/§8.5)。

---

## 1. 目标 / 非目标

**目标**
- G-A 列表行的指针栈收成**一层**:`combinedClickable` 唯一持有触摸;选中态走
  `Modifier.semantics { selected = … }`。task #10 转绿并永久锁死(§10.1 T1–T5、§11 G4)。
- G-B 行原语与侧滑原语迁入 `:core:chatui`,名字 `ChatListRow` / `ChatSwipeToReveal`。
- G-C 侧滑改 reveal-in-place:阈值 56dp、揭示上限 96dp、~~触发后**弹簧回弹**~~
  **⑦-r3:停稳后驻留,动作挂在动作格自己的 `onClick` 上(D16;§17.3)**,行移除仍由
  分页数据失效 + `removedIds` 乐观过滤驱动(不改数据面)。
- G-D 长按行 → `ModalBottomSheet`,**首项"多选"接入既有多选流程**(①§9.1 登记的契约)。
- G-E 把 `swipeToDelete` 偏好真正接上(今天从 VM 一路传到 Screen 却无人读它,§3.2)。
- G-F 删除 `:core:components` 模块(含 `settings.gradle.kts` 的 include、feature 依赖、AGENTS.md 三处)。
- G-G 行内的裸 dp 全部收敛到 `:core:designsystem` 令牌,新增 `MessagingSwipe.revealLimit` +
  `MessagingRowBadge`,并把 ① 遗留的两条 provenance 锚点改到活的调用点(C9)。
- G-H(2026-10-22 追加裁定 R-2)**选中行加底色**,走 §3.8 实测可画的 containerColor 路线,
  并由像素断言锁死(T13)。
- G-I(2026-10-22 追加裁定 R-1)**删除确认的措辞对齐它的行为**:动作键"取消",正文说明
  不取消即删除;分支语义一个字不动,由 T14 锁死。

**非目标**
- 不动 `ConversationListViewModel` / `pagedItems` / `removedIds` 的任何数据语义。
- 不动 `:app` 的 Nav3 宿主与 `ConversationListEntries.kt` 的 entry 装配(只改它传给 Screen 的
  实参形状,§8.6)。
- 不做 RTL 镜像(§3.4:material3 1.4.0 的 `SwipeToDismissBox` 自己也没有 RTL 处理,本票不引入
  回归,也**不新增**该能力)。
- 不加依赖、不 bump 版本(§13.1)。
- 不碰 `src/com/android/messaging/**`、`NotificationImages.kt`、`feature/widgets/**`。

---

## 2. 前置：①②②b 已建立、本票不得违反的契约

| # | 契约 | 出处 |
|---|---|---|
| P1 | 聊天 UI 的每个 dp 都经 `:core:designsystem` 令牌解析;`feature/*` 里不写新的裸字面量 | AGENTS.md 常见坑 7、① §4.3 |
| P2 | provenance 的证据 = **可 grep 的字面片段 + 文件名**,绝不写行号;KDoc 的每条 provenance 断言打开必须对得上(C9) | ② §13 R13-3 |
| P3 | `:core:chatui` 只 `api(:core:designsystem)`,**不依赖 `:core:domain`**;域形状→原语形状由调用点一行映射(`toChatAvatarSpec` 那两个 file-private 函数) | ① 裁决 R8、②b D4 |
| P4 | 头像档走 `MessagingAvatarSize`,列表行是 `MessagingAvatarSize.list`;`ChatAvatar`/`AvatarStack` 的 `size` 无默认值,调用点必须点名令牌 | ② §5、②b §6.1 |
| P5 | `AvatarStack` 单层时直接委托 `ChatAvatar`(不变式 I3),所以"行首永远有一个头像形"是 ⑦ 可以依赖的前提 | ②b §6.2 |
| P6 | 净室:不使用上游 Stream 的源码/类名/函数名/资源名/字符串字面量/包名/Gradle 坐标,不 vendoring | `docs/adr/0005` |
| P7 | 门禁写法:零命中门 `--untracked`;`--no-index` 变体排 `**/build/**`;断言**语法形态**不断言词面;pathspec 只圈交付面;净室门永不 `-- .`;命令不接 `tail`/`head`;`test` 与 `assembleDebug` **不写在同一条命令**;**门命令里不写竖线**("或"用多个 `-e`,见 §11 末) | `docs/spec/README.md` "门禁写法约定" |

---

## 3. 证据表（写票时实测；每条都给了核验命令）

> 行号是 2026-10-22 的**时间切片**,允许漂移;核验用片段。

### 3.1 长按失败的归因：2×2 矩阵（task #10 的根因，已证死）

一次性探针 `ProbeLongClickAttributionTest`(本票交付时删除,源码见 §15.1)。
两个变量:行是否裹在 `SwipeToDismissBox` 里 × `combinedClickable` 之后是否再叠 `selectable`。

```bash
./gradlew :core:chatui:testDebugUnitTest --tests "*ProbeLongClickAttribution*" --offline
```

| 组合 | 结果 | 失败信息(原文) |
|---|---|---|
| 裸行 + 只有 `combinedClickable` | 绿 | — |
| 裸行 + 叠 `selectable` | **红** | `stacked selectable: long press expected:<1> but was:<null>` |
| `SwipeToDismissBox` + 只有 `combinedClickable` | 绿 | — |
| `SwipeToDismissBox` + 叠 `selectable` | **红** | `boxed + stacked: long press expected:<1> but was:<null>` |

`tests="4" failures="2"`。**结论**:吃掉长按的是**叠在后面的 `selectable`**,与外层
`SwipeToDismissBox` 无关。点击之所以"看起来还能用",是因为 `selectable` 的 `onClick`
恰好传的是同一个回调。被污染的形状就是 `:core:components/ListItem.kt`:

```kotlin
// core/components/src/main/java/dev/bipinnatus/messaging/core/components/ListItem.kt
.combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick, role = Role.Button, …)
.selectable(enabled = enabled, selected = selected, onClick = onClick, role = Role.Checkbox)
```

### 3.2 现网行的其余既有事实（本票要动的东西）

`feature/conversationlist/…/ConversationListScreen.kt`(片段级锚点):

- 唯一的 `core.components` 调用点:`dev.bipinnatus.messaging.core.components.ListItem(`。
- 死常量,全仓零消费者(核验:`git grep -n --untracked "SwipeThreshold" -- app core feature`):
  `private val SwipeThreshold = 56.dp`、`private const val SwipeStartToEnd = 1`、
  `SwipeEndToStart = -1`、`internal const val SwipeLogTag = "ConvListSwipe"`。
- `swipeToDelete: Boolean = false` 是 Screen 的形参,`ConversationListEntries.kt` 两个 entry
  都 `collectAsStateWithLifecycle()` 传了进来,但 Screen 体内**从未读它**——
  `startToEndAction = SwipeAction.Delete()` 是硬编码。即:偏好开关在设置页能改、VM 能发、
  UI 收到就丢(核验:`git grep -n --untracked "swipeToDelete" -- feature/conversationlist/src/main`)。
- 删除确认串是硬编码中文且**内嵌会话 id**:`message = "你要删除对话 $id 吗？该操作不可撤销！"`。
- 删除动作背景色:`override val color: Color = Color.Red`(非主题色)。
- 行内裸 dp(全部 8 处,本票清零):
  `git grep -n --untracked -E "[0-9]+(\.[0-9]+)?\.dp" -- feature/conversationlist/src/main/kotlin/dev/bipinnatus/messaging/feature/conversationlist/ConversationListScreen.kt`
  → `56.dp`(死常量)、`padding(horizontal = 24.dp)`(背景层内缩)、`.size(18.dp)`(失败徽标)、
  `.size(10.dp)` / `.border(2.dp, Color.Transparent, CircleShape)` / `.size(8.dp)`(未读点)、
  两处 `Spacer(modifier = Modifier.width(6.dp))`(在**竖排** `Column` 里放横向 Spacer = 无效布局,删)。
- **选中态零视觉的真实机制**(本条在追加裁定回合被重写:原先这里写"m3 `ListItem` 的
  `selectedContainerColor` 是 `Color.Transparent`"——那是**旧版 m3** 的说法,`material3 1.4.0`
  里根本没有这个槽位,属于 C9 级失实,在此更正):
  1. m3 1.4.0 的 `ListItem` **没有 `selected` 形参**(实测形参表:`headlineContent, modifier,
     overlineContent, supportingContent, leadingContent, trailingContent, colors,
     tonalElevation, shadowElevation`),`ListItemColors` 也只有 `containerColor` + 内容色。
  2. 旧包装 `core.components.ListItem` 的 `selected` 只进了 `.selectable(selected = …)`
     ——那是**语义/交互**,一个字节的像素都不画。
  3. 行的底色来自 `Surface(color = colors.containerColor())`,默认
     `ListTokens.ListItemContainerColor = ColorSchemeKeyTokens.Surface`(**不透明**,不是透明)。
     第 3 点是 §3.8 那条陷阱的根因。

### 3.3 为什么不用 `SwipeToDismissBox` 做揭示（源码级，不是"不好用"）

`material3-android-1.4.0` 的 `SwipeToDismissBox.kt` 实测:

```kotlin
SwipeToDismissBoxValue.Settled at 0f
SwipeToDismissBoxValue.StartToEnd at width      // 锚 = 整行宽
SwipeToDismissBoxValue.EndToStart at -width
```

- 锚定在**整行宽**,语义是 dismiss:行一路走到屏外,没有"揭示 96dp 就回弹"这种形状可配置。
- `confirmValueChange` 那条构造在 1.4.0 已弃用(现网 KDoc 的 v2 失败记录与此吻合)。
- 现网 `onDismiss = { … }` 之后**没有** `reset()`(注释掉的 `swipeResetScope` 还躺在文件里):
  行会停在划开位等分页把它移除,若数据没动就永远停在那儿——真机"划不掉/卡住"的机制。
- `LaunchedEffect(state.settledValue, onDismiss)` 之类把**调用方 lambda 当 key** 的写法,
  lambda 每次重组都是新实例 → 效果每帧重放。本票用 `rememberUpdatedState` 规避(§6.4)。

### 3.4 RTL：本票不新增、也不回归

```bash
grep -n -i "layoutdirection\|reverseDirection\|rtl" \
  /tmp/m3src/commonMain/androidx/compose/material3/SwipeToDismissBox.kt   # 零命中
```
m3 自己的实现锚点就是裸像素(`StartToEnd at width`),不随 `LayoutDirection` 翻转。
`Modifier.offset` 在本工具链**没有** `rtlAware` 形参(§3.5 的编译探针报错原文)。
→ 结论:⑦ 的锚点也用裸像素,行为与今天一致;RTL 镜像另票(§13 R-3)。

### 3.5 引擎 API 面（对**解析后**的 1.12.1 实测，不是查文档）

编译探针 `ProbeApiSurface.kt`(§15.1,交付时删除)对
`androidx.compose.foundation:foundation-android:1.12.1` /
`androidx.compose.material3:material3-android:1.4.0` / `ui 1.12.1` 取证:

| 断言 | 结果 | 备注 |
|---|---|---|
| `Modifier.offset { IntOffset(…) }` | ✅ | 候选签名只有 `offset(x: Dp, y: Dp)` 与 `offset(offset: Density.() -> IntOffset)` |
| `Modifier.offset(rtlAware = true) { … }` | ❌ 不存在 | 编译原文:`No parameter with name 'rtlAware' found.` |
| `Modifier.semantics { selected = isSelected }` | ✅ | 导入 `androidx.compose.ui.semantics.selected` + `.semantics` |
| `Modifier.anchoredDraggable(state, Orientation.Horizontal, reverseDirection = false, enabled = …)` | ✅ | 形参名逐字可用 |
| `AnchoredDraggableDefaults.flingBehavior(state = , positionalThreshold = )` | ✅ | `@Composable`;阈值是 `(totalDistance: Float) -> Float`,px |
| `animateTo` / `snapTo` 是 `AnchoredDraggableState` 的**扩展函数** | ✅(需显式 import) | 写票时先按成员函数写过一次,`Unresolved reference 'animateTo'` |
| `state.requireOffset()` / `.offset` / `.currentValue` / `.targetValue` / `.settledValue` | ✅ | 后三者只读 |
| `AnchoredDraggableState(initialValue, anchors, positionalThreshold = …)` | ❌ **不存在** | 编译器原文 `No parameter with name 'positionalThreshold' found.`;可用的构造器形态只有 `(initialValue)` / `(initialValue, anchors)` / `(initialValue, confirmValueChange)` / `(initialValue, anchors, confirmValueChange)` |
| 6 形参工厂 `AnchoredDraggableState(initialValue, anchors, positionalThreshold, velocityThreshold, snapAnimationSpec, decayAnimationSpec)` | ⚠️ 能编译,整只 **@Deprecated** | 警告原文"…Please pass thresholds and animation specs to `AnchoredDraggableDefaults.flingBehavior(..)` instead"。**照它做了,落位边界不动**(§3.10)→ 交付不用它 |
| `AnchoredDraggableState(initialValue, anchors, confirmValueChange)` | ⚠️ 能编译,**@Deprecated**("without replacement",替代 = 动态锚点) | 实测**有效**:回调里 `self.requireOffset()` 读到手势瞬间的实时位移,阈值判定落在这里(§3.10、§6.3) |
| `rememberAnchoredDraggableState` / `AnchoredDraggableDefaults.DefaultPositionalThreshold` 等常量 | ❌ 均 `Unresolved reference` | foundation 与 material3 两边都没有;`AnchoredDraggableDefaults` 上只取得到 `flingBehavior(...)` |
| `Orientation` 的 import | ✅ `androidx.compose.foundation.gestures.Orientation` | `androidx.compose.foundation.Orientation` / `ui.orientation` / `ui.unit` / `ui.geometry` / `foundation.layout` / `material3` 六种候选**全部** `Unresolved reference`(别名 import 一次编译取证) |
| `SemanticsNodeInteraction.getBoundsInRoot()` / `.positionInRoot()` | ~~❌ ui-test 1.12.1 没有~~ → **一个有一半没有**:两个 `getBounds*` 变体**在**,`positionInRoot` **不在**(⑦-r3 C-8 翻案,见 §17.10) | 本行当年记的 `Unresolved reference … on receiver of type 'SemanticsNodeInteraction'` 是**漏 import** 的读数,不是 API 缺席:单独一轮编译探针里 `import androidx.compose.ui.test.getBoundsInRoot` 与 `…getUnclippedBoundsInRoot` 两行都解析、两个调用 `EXIT=0`,删掉那两行 import 即原样复现当年那句 `e:`;`positionInRoot` / `boundsInRoot` 则是**成员写法与 import 写法各红一次**。运行时也读得到,返回 `DpRect`、单位 **dp**、**不需要** `@GraphicsMode`(`LazyColumn` 一行 `Box(height = 48.dp)` 量到 `l=0 t=0 r=320 b=48.dp`)。**但看不见 `Modifier.offset` 的位移**:同一个 `Box` 挂上 `.offset { IntOffset(50, 0) }` 仍报 `left=0.0.dp`,与未偏移的参照一字不差(两轮运行时探针)——§3.14 那类"画走了/命中区没走"它一概读不到,那条仍以像素与真点击为脸。同族 `assertWidthIsEqualTo(Dp)` / `assertHeightIsEqualTo(Dp)` 一并 `EXIT=0`、非 experimental,而**本仓 ②/②b 的交付测试一直在用它们**(`ChatAvatarSizeTest.kt`、`AvatarStackTest.kt` 的 import 就是现成的锚),③ 用的 `SemanticsNode.boundsInRoot` 又是**另一个接收者**(节点属性,不是 interaction 扩展函数)——"几何只有两面"这句与本仓测试文件自相矛盾,正是 C-8 浮出的方式 |
| `@GraphicsMode(Mode.NATIVE)` 的包 | ✅ `org.robolectric.annotation.GraphicsMode` | **不在** `androidx.compose.ui.test`(那边写出来就是 `Unresolved reference 'GraphicsMode'`) |
| `LocalViewConfiguration.current.touchSlop` | ✅,返回 **Float** | 本环境(density 1.0)读到 16.0;写成 `with(density) { it.toPx() }` 反而不编译(`Candidate 'fun Dp.toPx(): Float' is inapplicable because of a receiver type mismatch.`)。用途见 §3.10 第 2 条 |

### 3.6 状态机可行性：Robolectric 下实测通过

`ProbeSheetAndAnchoredDraggableTest`(交付时删除,源码 §15.1),4 条全绿(该探针 XML 记的正是
`tests="4" failures="0"`;本节标题下原来写"3 条",而下面列了四条并以 `tests="4"` 收尾——计数以 XML 为准):

> ⚠️ 第 3、4 条里"每次自动回弹""`fired` 恰好一次"是**写票期旧契约**(`onTriggered` + 回弹)的读数,
> 那张脸随 D16 一起作废(§17.1);这里保留的是"Robolectric 撑得住 `AnchoredDraggable` 这套状态机"
> 那半边结论,驻留时代的可测面以 §17.4 为准。

1. `probe_dialogWindowIsReachable`:`ModalBottomSheet` 里 `onNodeWithText(…)` 能命中、
   `performClick()` 能打到回调 → **⑦ 的浮层测试可写**(仓库里此前没有一条在 Dialog 窗内断言过的测试,
   必须先量)。
2. `probe_anchoredDraggableSettlesOnSwipeLeft`:锚 ±96dp / 阈值 56dp,对**整行宽**的节点
   `swipeLeft()` → `settledValue == EndToStart`。
   ⚠️ 写票时踩过的坑:第一版把断言目标选成了行内那个 `Text`(窄节点),
   `swipeLeft()` 的位移是**目标节点宽度的 80%**,48px < 56dp 阈值,手势永远不过线,`waitUntil` 超时。
   → **手势测试必须打在满宽节点上**。这条是 ⑦ 测试规格的硬约束(T7/T8)。
3. `probe_revealFiresOncePerSwipeAndSpringsBack`:连续两次 `swipeLeft()` 各**恰好触发一次**
   (`fired == [EndToStart, EndToStart]`),每次自动回弹,静置后 `offset ≈ 0`(容差 0.6f)。
4. `probe_duringDragRevealsBeforeReleaseAndDoesNotFireEarly`:手指**按住未抬**(`down(center)` +
   `moveTo(...)`,拖到行宽 60%)时——
   - `state.offset ≈ -96dp`(行连续跟手,被锚点夹住,不会滑出揭示上限);
   - 按 `state.targetValue` 画的那一侧动作节点**已经存在**(→ §6.2 的背景层形状成立:
     揭示是"途中"就露出来,不是松手才亮);
   - `fired` 仍为空且 `settledValue == None`(→ **不提前触发**,D4 成立)。
   抬手后:`fired == [EndToStart]` 恰好一次,回弹到静置,动作节点消失。

### 3.7 删除可行性

```bash
git grep -n --untracked "core\.components\|core:components" -- app core feature build-logic '*.kts'
```
命中面(2026-10-22):`settings.gradle.kts` 的 `include(":core:components")`、
`core/components/build.gradle.kts` 的 `namespace`、`core/components/**/ListItem.kt` 的 `package`、
`feature/conversationlist/build.gradle.kts` 的 `implementation(project(":core:components"))`、
`ConversationListScreen.kt` 的全限定调用,外加 `ChatAvatar.kt` **两条 KDoc provenance 提及**
(它们是历史指称、带 commit 锚 `07d0f7c1`,§9.4 已确认该 commit 就是 `ContactAvatar` 的落地,
不是代码依赖 → **不改、不动**)。模块总文件数 6,源码 1 个。

### 3.8 选中底色的两条路(2026-10-22 追加裁定 R-2 回合实测)

一次性探针 `ProbeSelectedFillTest`(交付时删除,形状见 §15.4)。类上带
`@GraphicsMode(GraphicsMode.Mode.NATIVE)`,采样点取**行右侧空白**(trailing 为空 → 不打到文字)。

```bash
./gradlew :core:chatui:testDebugUnitTest --tests "*ProbeSelectedFill*" --offline
```

`tests="4" failures="1"` —— 那条红**就是本票要的结论**,不是探针写坏了:

| 断言 | 结果 | 采样值 |
|---|---|---|
| `captureToImage()` 在 Robolectric 下读得到底色 | 绿 | `0xFF112233`(探针填的色) |
| **路 A**:`Modifier.background(fill)` 挂在 `ListItem` 的 `modifier` 上 | **红 = 被盖住** | 行右侧量到 `0xfffef7ff`(M3 默认 light `surface`),fill 一点没露 |
| **路 B**:`colors = ListItemDefaults.colors(containerColor = fill)` | 绿 | fill |
| 默认 container **不透明** | 绿 | alpha = `FF` |

机制在 m3 1.4.0 源码里(`ListItem.kt`:`Surface(modifier = Modifier.semantics(…) {}.then(modifier),
color = colors.containerColor(), …)`;`ListTokens.ListItemContainerColor = ColorSchemeKeyTokens.Surface`):
用户的 `background()` 排在 Surface 自己的不透明 container **之前**,所以被整层盖掉。
→ **底色只能走路 B**,路 A 写出来就是"编译过、测试红、屏幕上什么都没有"。

像素读法的两个实测坑(照抄别猜):
- `captureToImage().asAndroidBitmap().getPixel(x, y)` —— **`toBitmap()` 在这一面不可用**
  (编译原文:`Unresolved reference 'toBitmap'.`)。
- 没有 `@GraphicsMode(NATIVE)` 就读不到真像素;主题相关色**不要写死十六进制**,
  在 composition 里把 `MaterialTheme.colorScheme.surfaceVariant / .surface` 取进变量再比
  (设备 S+ 的动态色下仍然成立)。

→ **本节的"画法只能走 containerColor"结论已被 §16.4 取代**:那是 m3 `ListItem` 自带不透明
`Surface` 的性质。行自实现之后底色走 `Modifier.background`,门 G11 随之翻转。两条实测红样
仍是证据(留着是因为它们记的是**为什么当时那样写**)。

### 3.9 反馈面的可测性(2026-10-22 追加裁定 R-1 回合实测)

一次性探针 `ProbeSnackbarTest`(交付时删除,形状见 §15.4),`tests="2" failures="0"`:

1. `SnackbarDuration.Indefinite` 的**正文与动作键**在 `waitForIdle()` 之后就能
   `onNodeWithText(…)` 命中,`performClick()` 打得动,`showSnackbar` 返回
   `SnackbarResult.ActionPerformed` —— **不需要推主时钟**。
2. `host.currentSnackbarData?.dismiss()` 让 `showSnackbar` 返回 `SnackbarResult.Dismissed`
   —— **前提是测试手里握着这个 host**。
3. **负面结论(第二轮探针量出来的,`ProbeSnackbarDismissGestureTest` +
   `ProbeSnackbarDismissFromOutsideTest`,4 条全红 `ComposeTimeoutException`)**:
   host 藏在 composable 内部 `remember` 时,从外部**划不走** snackbar ——
   `performTouchInput { swipeRight() }` 打在正文节点、打在带 tag 的 `SnackbarHost` 节点、
   `performGesture { swipeRight() }` 两种打法**全部超时**,`showSnackbar` 永远不返回。
   (`performGesture` / `GestureScope.swipeRight` 在 ui-test 1.12.1 已弃用,且
   `GestureScope` 里**没有** `swipeEnd` —— 编译原文 `Unresolved reference 'swipeEnd'.`。)
   → **Dismissed 半边只能靠 host 外提才测得到**,于是有 **D14**。

**写票期快照**:仓库此前没有任何一条断言过 snackbar 的测试(当时核验:
`git grep -n --untracked -i "snackbar" -- feature/conversationlist/src/test` → 零命中),
所以这是新形状:B 照 §15.4 写,不要自己发明等待策略。
⑦-c 交付后该门**已翻转成"有命中"**,读数:`git grep -c -i "snackbar" -- feature/conversationlist/src/test`
→ `ConversationListScreenTest.kt:9`(就是 D14 外提 host 之后 T14 那一条)。**别再按零命中读这一行。**

### 3.10 阈值落位的真规则与 touch slop(⑦-b 实现期实测,2026-10-22)

**写票时 D3 与 §6.3 那条"阈值挂在 `positionalThreshold` 上"是错的。** 边界探针
(`ChatSwipeToRevealTest` 里两条 `scratch*` 方法,跑完即删;手法:`down(center)` +
`moveTo(center.x - N.dp.toPx())` + `up()`,每档把 `fired` 增量印进断言消息,
`./gradlew :core:chatui:testDebugUnitTest --offline --tests "*ChatSwipeToRevealTest.scratch*"`
→ 从 test-results XML 的 failure message 读数):

| 配置 | 实测触发边界(指针位移) | 行让出量 |
|---|---|---|
| §6.3 原形状(两形参构造器,不接任何阈值) | 未定位,只量到 **57dp 不触发** | — |
| 阈值经 6 形参工厂喂给 state 的 `positionalThreshold`,**并**按弃用提示再传 `flingBehavior(positionalThreshold = { limitPx - thresholdPx })` | **64dp**(63 不触发 / 64 触发) | 48dp = `revealLimit / 2` |
| 同上,但把 `threshold` 令牌改成 **20dp**(敏感性对照) | **64dp,一动不动** | 48dp |
| `confirmValueChange = { next -> next == None \|\| abs(requireOffset()) >= thresholdPx }` | **72dp** | **56dp = `threshold`** ✅ |

两条结论,都已落进交付面:

1. **1.12.1 抬手后的落位只看"离哪个锚点近"**,边界恒等于 `revealLimit / 2`;`positionalThreshold`
   的两个入口(那只 @Deprecated 的 6 形参工厂 + 它提示的 `AnchoredDraggableDefaults.flingBehavior`)
   在这条路径上**都不参与**。于是"行至少让出 threshold 才吸附"只能写进 `confirmValueChange`
   ——它在落位前读到的是**手势瞬间的实时位移**,实测有效(边界正好 = slop + 阈值)。
   代价要记账:① `confirmValueChange` 自己也 @Deprecated("without replacement",官方替代是
   **动态锚点**——但动态锚点要把实时位移额外镜像进 composition 才能表达同一条判定,本票取直的
   这条并把警告留在编译输出里);② 这一票只能把过半边界**收紧**,不能放松,所以令牌需要第三条
   不变式 `threshold >= revealLimit / 2`(§7、T9)。
2. **起手有 `ViewConfiguration.touchSlop`(本环境实测读到 16.0)被吃掉、不计入让出量** ——
   "让出 Xdp"的手势必须把指针拖过 `slop + X`。于是 T8 写成
   `yieldContentLeftBy(55.dp / 57.dp)`,slop 从 composition 里读
   (`LocalViewConfiguration.current.touchSlop`),不写死。记账一条:这一版的 `touchSlop`
   返回的是 **Float**,直接进 px 算术在本环境成立是因为 `density = 1.0` 下 px 与 dp 同值;
   想按 Dp 换算会撞编译原文
   `Candidate 'fun Dp.toPx(): Float' is inapplicable because of a receiver type mismatch.`

顺带两条本轮新证的 API 面,§3.5 表已补:`@GraphicsMode` 属 `org.robolectric.annotation`,
不在 `androidx.compose.ui.test`;~~ui-test 1.12.1 的 `SemanticsNodeInteraction` **没有**
`getBoundsInRoot()` / `positionInRoot()`,所以 T7 的"回弹到静置位"只能走像素
(§10.2 T7 已改写成 `captureToImage()` 采样)~~ —— **⑦-r3 C-8 翻案**:那两个 `getBounds*` 一直在,
当年是漏 import 的编译读数;真正不存在的是 `positionInRoot` / `boundsInRoot`。
**结论不受影响,理由作废**:T7 当年仍然只能走像素,因为那一版实现里没有可被测的"静置位"节点,
而且 `getBoundsInRoot()` 读的是**布局坐标**,`Modifier.offset { … }` 那种"画走了但命中区没走"的位移
(§3.14)它照样读成原处(C-8 那轮实测:挂了 `.offset { IntOffset(50, 0) }` 的 `Box` 仍报 `left=0.0.dp`,
与未偏移的参照一字不差),所以 §10.2 T7 当年的改法**不必**回滚 —— 命中区一类的事像素与真点击仍是唯一的脸。

3. **连带后果(⑦-b 第三条实测,一次性探针 `scratchMidDragBelowThreshold`,已删)**:
   `confirmValueChange` 也参与**拖拽途中**的 target 判定,所以让出量还没到阈值(实测打在 30dp)时
   背景动作层**不画** —— `end-side` 节点不存在、`fired` 为空。§3.6-4 那句"手指未抬时 `targetValue`
   已翻到该侧"因此要读成"**过线之后**未抬指就已翻";T11 用 80dp 让出量,测的正是过线那一侧。
   现象 = 阈值以内的小幅拖拽只看到行平移、背后是空的。要改成"露多少画多少",得把 §6.2 背景层的
   判据从 `targetValue` 换成实时位移 —— 那是视觉裁定,**不在本票动**(登记 R-6)。

### 3.11 trailing 槽里的 `Modifier.weight(…)` 一直是死代码(⑦-c 实现期实测,2026-10-22)

HEAD 的行在 `SwipeToDismissBox(content = …)` 里写 `trailingContent = { Column(Modifier.weight(1f), …) }`。
迁到 `ChatListRow`(§5 的槽形参按票面是 plain `@Composable () -> Unit`,不带 `RowScope`)之后编译原文
`Unresolved reference 'weight'`,于是去查它到底做过什么:

- **源码级**:`material3-android-1.4.0-sources.jar` 的 `ListItem.kt` 里 `ListItemLayout` 用的是
  `Layout(contents = listOf(headline, overline, supporting, leading, trailing), measurePolicy =
  ListItemMeasurePolicy())`,**不是 `Row`**;trailing 拿到的是 `paddedLooseConstraints`
  (wrap,减去 leading 的宽度)。`weight` 写的 parent data 只有 `rowColumnMeasurePolicy` 会读,
  自定义 `Layout` 从头到尾不碰它。
- **像素级**:`ChatListRowTest.weightModifierOnSlotContentChangesNoPixels` —— 外层套一个真 `Row`
  只为了让 `weight` 写得出来(行的直接父节点仍是那个自定义 Layout),同一 composition 里
  `weight(1f)` ↔ 无 `weight` 两态各截一张全图,`getPixels` 逐像素相等;前置两条
  `assertTrue` 钉住"截到的确实是画出来的行"(`size > 1000` 且色板 > 1 色),否则空图两次也相等。
  核验命令:`./gradlew :core:chatui:testDebugUnitTest --offline --tests
  "*ChatListRowTest.weightModifierOnSlotContentChangesNoPixels"`

结论:那行 `weight(1f)` 能编译只是因为隐式接收者来自外层 `SwipeToDismissBox`,**像素上一直是空的**。
§8.1 "内容一个不改" 的唯一例外就是删掉它,登记 **W9**;同一段里的 `Arrangement.SpaceBetween`
没动过,它是否有效不在本票裁定范围。→ **这句已被 §16.3 取代**(⑦-r2 追加裁定:尾列撑满行高)。

### 3.12 揭示层的尺寸只能取 `matchParentSize()`(⑦-r2 修 bug 回合实测,2026-10-22)

用户报的现象:「侧滑按钮未填充 parent 高度并且 icon 未居中」。根因在 §6.2 背景层的尺寸来源——
那一层当时写的是 `Modifier.fillMaxSize()`。两条探针(跑完即删)在**两种容器**里量同一件事:
`LazyColumn` 的 item 形状由一次性探针 `ScratchRevealOverlayHeightProbeTest` 量(内容层 48dp +
一个 24dp 实心图标块),有限高容器那半由 `ChatSwipeToRevealTest` 的 T15 量。

| 容器 | `fillMaxSize()` 实测 | `matchParentSize()` 实测 |
|---|---|---|
| `LazyColumn` 的 item(**现网形状**) | 揭示层只剩 **24dp** = 图标自身高(行 48dp);行中点靠右缘那个像素读到**内容白** `0xFFFFFFFF` → 那里根本没有画揭示层 | 揭示层 **48dp**,与行同高;同一采样点读到图标色(只有垂直居中才落得到) |
| Compose 测试根节点(**有限高**) | 反向溢出:48dp 的行被顶到**父高**,`expected:<48> but was:<470>` | 节点高 == 内容层高,T15 绿 |

`matchParentSize()` 的语义正好是本票要的"**尺寸由兄弟内容层决定,与外层约束无关**",两种容器都对。
两个实测坑(与 `weight` 同族,已进 AGENTS.md 的 import traps):
- 它是 **`BoxScope` 的成员扩展**,**不能 import**:写
  `import androidx.compose.foundation.layout.matchParentSize` 得编译原文
  `Unresolved reference 'matchParentSize'.`
- 图标在揭示层里"居中"**没有可测面**(空心 `ImageVector` 一个像素都不画),所以 T15 用**实心**方块
  图标,并通过 `CompositionLocalProvider(LocalContentColor provides …)` 上色。注意 m3 `Icon` 的 tint
  取的是 **`androidx.compose.material3.LocalContentColor`**(它自己 `compositionLocalOf { Color.Black }`,
  见 `ContentColor.kt`),**不是** foundation 那份。

### 3.13 一个 `Measurable` 只能 `measure()` 一次(⑦-r2 实现期实测,2026-10-22)

自实现行(§16.4)要"先按尾列的宽算出 body 的可用宽,再把尾列撑满到最终内容高"——**同一槽位量两次**。
`Layout` 下第二次 `measure()` 直接抛(原文):

```
java.lang.IllegalStateException: measure() may not be called multiple times on the same Measurable.
If you want to get the content size of the Measurable before calculating the final constraints,
please use methods like minIntrinsicWidth()/maxIntrinsicWidth() and minIntrinsicHeight()/maxIntrinsicHeight()
```

- 核验:换成 `SubcomposeLayout` 之前跑 `ChatListRowTest` → `tests="9" failures="2"`,红的两条
  (T17/T18)都是这一句 `IllegalStateException`,不是断言失败。
- 消息里给的替代(intrinsics)对**任意**槽内容不可用:`ChatListRow` 的槽是调用点给的任意 composable
  (头像叠层、徽标列),内在尺寸没有保证,拿它当测量只是换一类崩溃。
- 正解 = `SubcomposeLayout`:同一份内容以**两个不同 slotId** 各子组合一次,两个 `Measurable` 各量一次
  (`TrailingMeasureSlot` 取宽与期望高,`TrailingFillSlot` 取固定成内容高之后那份)。代价记账:尾列每次
  测量被组合两遍;一行只有一个尾列,内容是文本 + 徽标,量级可控。
- 顺带一条签名事实(与旧直觉相反,踩过编译错):ui 1.12.1 的
  `Layout(content, modifier, measurePolicy)` 的 policy 是
  `MeasureScope.(List<Measurable>, Constraints) -> MeasureResult`——**measurables 是形参**,不是 receiver
  属性;而 `SubcomposeLayout` 的是 `SubcomposeMeasureScope.(Constraints) -> MeasureResult`,内容从
  `subcompose(slotId) { … }` 取。编译原文
  `Argument type mismatch: actual type is 'MeasureScope.(List<Measurable>) -> MeasureResult', but 'MeasureScope.(List<Measurable>, Constraints) -> MeasureResult' was expected.`

### 3.14 内容层的 modifier 排法决定**命中区**(⑦-r3 探针实测,2026-10-22)

**§6.3 第 5 步与 §15.2 交付的那个顺序是错的**,而且错得静悄悄:组件能编译、能拖、能回弹、
揭示层也画得出来——唯独**点不到那个图标**。

一次性探针 `ScratchRevealTapProbeTest.kt`
(`core/chatui/src/test/kotlin/dev/bipinnatus/messaging/core/chatui/`,四轮迭代,跑完即删):

```bash
./gradlew :core:chatui:testDebugUnitTest --offline --tests "*ScratchRevealTapProbe*"
```

| 轮 | 形状 / 断言 | 结果 |
|---|---|---|
| 1 | 交付原样(揭示层在内容层**之下** + `anchoredDraggable → offset`),点右缘那一格 | **红**:`bandTaps` 与 `bodyTaps` **双空**——点击既没进揭示格,也没进正文 |
| 1 | 同一形状的**语义面**:揭示格节点 `assertHasClickAction()`(合并树与未合并树两种取法都试) | 绿:语义上**有** `OnClick` → 排除"语义挂了却没接"这一类 |
| 2 | 摘掉拖拽层与正文,只留揭示格,单点它 | 绿:点击送得到 → 排除"格子本身不可点" |
| 2 | 让位后行右缘**像素**采样(`width-2` = 格底色、`width-24` = 图标) | 绿:揭示层**确实画在那儿** → 排除"没画所以点不到" |
| 3 | 内容层换成 **`offset` 在前、`anchoredDraggable` 在后** | 绿,`tests="10" failures="0"`:格可点、正文仍可导航、滑开不退化、双动作两格不串台 |
| 3 | 另一种改法:揭示层翻到内容层**之上** | 也能点,但**拖拽途中**就用不透明的 96dp 条盖住还没让完的行 → **出局**(与 §3.12 修的那条 bug 同类) |

**机制**:`Modifier.offset { … }` 挪的是**绘制与子节点**,不改它自己所在那个节点的命中区;
而 `anchoredDraggable` 的 pointer input 挂在**它自己**那一层。按 §15.2 的顺序写,拖拽层自身
仍是**满宽、停在原位**,让出来的那一条被它的触摸过滤器占着——揭示格在它下面,`down` 先到它,
它把手势解释成拖拽,于是既不派发点击给格子、也不给正文。反过来排(`offset` 先、
`anchoredDraggable` 后),被偏移的是整条链的**下游**,拖拽层跟着视觉走,让出来的那一条上面
就只剩揭示格。

→ **§6.3 第 5 步与 §15.2 的顺序已被 §17.3 取代(D22)**。当初那句"两种顺序的命中区差异本票
**未实测**,不要顺手试另一种排法"是本票自己留下的坑:它把一个**必错**的顺序标成了
"未验证但安全",于是实现方没有任何理由去量它(§17.1)。

### 3.15 "点正文只收回"要用一层**只在开着时画**的 shield(⑦-r3 第四轮实测)

裁定原文:揭示态下点正文 = **"只收回,不进会话"**。实现面就是往正文**之上**再放一层只吞点击的
命中面,而 AGENTS.md 常见坑 9 警告过"别在可点的行上叠第二层指针输入",所以必须把三件事量穿:
吞不吞得掉正文点击、揭示格还收不收得到、反手一划还关不关得掉。

第四轮把 shield 做成三档开关 `Shield { None, TapOnly, TapAndDrag }` 同批跑,
`tests="7" failures="1"`(下表是按读数归纳的**结论**;逐条方法名随探针一起删了,门 G16 负责它不残留):

| 断言 | 结果 | 读法 |
|---|---|---|
| 揭示态下点正文区(避开让出来的那一条)→ 收回,而正文自己的 `onClick` **不**被调用 | 绿 | shield 确实接住了点击,且没有把事件漏给正文 |
| 揭示态下 `padding(<开的那一侧> = revealLimit)` 之后,揭示格仍收得到 | 绿 | 命中面**没有**盖住让出来的那一条(这就是那句 padding 的全部作用) |
| shield 的链上多挂一只 `anchoredDraggable`,轻点仍归 `clickable` | 绿(`TapAndDrag` 档) | 常见坑 9 在这一形状下**不成立**:两层是 Box 的**兄弟**且命中区不相交,不是同一节点上叠两个 modifier |
| 揭示态下从正文那一片**反手一划** → 能关回去 | 绿 | 开着时的手势由 shield 层持有,收回路径可手势化 |
| 对照组:同一形状下 `Shield.None`(不画那一层)时,点正文仍归正文 | 绿 | 证明上面第 1 行是 shield 的功劳,不是手势时序的巧合 |
| 探针自己那条"收回后 Screen 的 `revealed` 应为 `null`" | **红**(`expected:<null> but was:<(A, EndToStart)>`) | **探针缺陷,不是设计结论**:第四轮里 shield 只记录点击,没有把 `revealed` 置 `null` 的代码(真实组件里那是 Screen 的职责,见 §17.5)。不算负样本 |

交付形状(逐字,含实测过的三段链次序):

```kotlin
// 只在**停稳开着**时存在;扣掉的必须是**开的那一侧**,揭示格才仍收得到(§3.15)。
val openSide = state.settledValue
if (openSide != RevealValue.None) {
    val excluded = when (openSide) {
        RevealValue.StartToEnd -> Modifier.padding(start = revealLimit)
        else -> Modifier.padding(end = revealLimit)      // EndToStart:右侧揭示
    }
    Box(
        modifier = Modifier
            .matchParentSize()
            .then(excluded)
            .anchoredDraggable(state, Orientation.Horizontal, reverseDirection = false, enabled)
            .clickable { onRevealedChange(null) },          // 收回是 Screen 的职权(D17)
    )
}
```

一条尾巴要记账:shield 只挂 `clickable`,所以**揭示态下长按没有接收者**,浮层不弹(§17.8 W12,
并由 T21b 钉住)。

---

## 4. 决定

| # | 决定 | 理由 / 被否的方案 |
|---|---|---|
| D1 | 行的指针栈只有一层:`combinedClickable` 独占触摸,选中态走 `Modifier.semantics { selected = … }` | §3.1 证死的根因。**否**:`selectable` 放前面、`combinedClickable` 放后面——两个 `pointerInput` 叠在一个节点上仍然互吃事件,只是换个方向坏 |
| D2 | 引擎 = `foundation 1.12.1` 的公开 `AnchoredDraggable`;**不用** `material3` 的 `SwipeToDismissBox`,也不用 m3 内部那份 | §3.3 + §3.5 实测:m3 那份形状是 dismiss、阈值构造已弃用;m3 自己的 `SwipeToDismissBox` 也是转发到 foundation 这份 |
| D3 | 揭示几何:锚 = `±MessagingSwipe.revealLimit`(96dp),静置 = 0f;阈值 = `MessagingSwipe.threshold`(56dp),判定式写在 `AnchoredDraggableState` 的 `confirmValueChange` 里(`abs(requireOffset()) >= thresholdPx`) | **⑦-b 更正**:原写"走 `flingBehavior(positionalThreshold = …)`",实测对落位边界**无影响**——1.12.1 抬手后只按"离哪个锚点近"落位(边界恒 = `revealLimit/2`),`positionalThreshold` 两个入口都是死的,`confirmValueChange` 是唯一能收紧它的公开口(§3.10)。不变式多一条 `threshold >= revealLimit / 2`(§7) |
| D4 | ~~触发动作看 `settledValue`,回调后回弹~~ **⑦-r3 已被 D16 取代**(驻留 + 点击执行);这一行的实测理由仍然活着,因为它换成了"收回/落位"的判据 | §3.6-3 实测形状。看 `targetValue` 触发会在慢拖过线但未松手时提前发——**否** |
| D5 | 动作图标由调用方以 `ImageVector` 参数传入(不是由 chatui 自己 import 图标) | 于是 chatui **零新增依赖**(§13.1);① 预判的"⑦ 给 chatui 加 `material-icons-extended`"**作废** |
| D6 | `swipeToDelete` 偏好接回:`swipeToDelete == true` 时**右滑 = 删除**,否则右滑与左滑同动作(归档/取消归档) | legacy 文案就是这条语义(`res/values*/cm_strings.xml` 的 `swipe_to_delete_conversation_pref_summary` = "Swipe to the right to delete a conversation");今天 UI 收了不用(§3.2)。**行为变更**,见 §12 W2 |
| D7 | 长按行的语义从"直接翻选"改成"弹行操作浮层,首项翻选" | ①§9.1 登记的契约。**否**:长按直接翻选、浮层只当附加入口——那样浮层和长按是两个平行真相,③ 还要再抄一遍 |
| D8 | 浮层挂在 **Screen 级**(一个实例,持有被长按的 `ConversationListItem?`),不挂在行内 | 每行一个 sheet 会随 LazyColumn 复用重建;且 snackbar 已经是屏幕级(§8.5) |
| D9 | 删除确认文案进资源,且**不内嵌会话 id** | 现在 `"你要删除对话 $id 吗？…"` 把数据库 id 打给用户看,且是硬编码中文(§3.2)。新串无参。`SnackbarDuration.Indefinite` 保留 |
| D10 | 删除动作背景色 `Color.Red` → `MaterialTheme.colorScheme.error` | 主题一致性。**视觉变更**,见 §12 W4 |
| D11 | **选中行加底色**(用户 2026-10-22 追加裁定 R-2 = 用底色):`selected` 同时驱动语义**与**底色,色取 `MaterialTheme.colorScheme.surfaceVariant`,且**只能**经 `ListItemDefaults.colors(containerColor = …)` 落(§3.8 路 B) | 路 A(`Modifier.background`)实测被 `Surface` 自己的不透明 container 整层盖掉(§3.8)。**不用** `secondaryContainer`:那是 §6.2 归档揭示的底色,两个语义不该同色(多选态下侧滑本就停用,今天撞不上,但同色仍是设计债)。**不用** `primaryContainer`:它读作"当前一项",而多选会同时亮 0..n 条 |
| D12 | 整个 `:core:components` 删除,不做"保留空模块"或"移到 chatui"之外的第三种 | 模块只剩 1 个文件 1 个消费者(§3.7);②b 之后 `chatui` 才是聊天 UI 原语的家(AGENTS.md) |
| D13 | 删除确认的**措辞按行为写**(用户 2026-10-22 追加裁定 R-1 = 根据行为修改):动作键换成新 key `conversation_list_action_cancel`("取消"),正文改成陈述句 + 点明"不取消即删除";**两条分支的语义一个字不动**(§8.5 真值表照旧) | 现网键叫"撤销"却起"取消"的作用,正文问"你要删除对话 X 吗",而按"不"什么都不做、放着不动反倒**真的**执行删除。裁的是文案与行为对齐,**不是**改成对话框、**不是**交换分支(那会动数据面,超出 ⑦) |
| D14 | `ConversationListScreen` 加一个**带默认值的**形参 `snackbarHostState: SnackbarHostState = remember { SnackbarHostState() }`(Compose 的标准 state hoisting),`Scaffold` 与 §8.5 两个函数都用它 | 唯一能让 **Dismissed 半边 = 真删除**可测的办法(§3.9-3:host 藏在内部时,外部三种划法全超时)。今天这条半边**零覆盖**(`git grep -n --untracked -i "snackbar" -- feature/conversationlist/src/test` 零命中),而它是不可撤销动作。默认值 = 调用点不传就与现网等价,两个 entry 不需要改 |
| D15 | **行不铺在 m3 `ListItem` 上**(⑦-r2 追加裁定):`ChatListRow` 的实现体换成 `SubcomposeLayout` 自实现布局(§16),而签名(§5.1)一字不动 | 用户原话:「ListItem 说过参考 stream 这边样式自己实现,不要基于 m3 库的,一方面 m3 布局不能实现一些功能,另一方面 m3 库频繁改动设计」。两条实测撑这条:§3.11 + §16.1(m3 给尾列的是宽松高 → `SpaceBetween` 摊不开,T17 的红样就是它)与 §16.2(56/72/88 与 8dp 内缩都是 m3 的私有常量,漂了不会有人来问本仓,T16 的红样 `expected:<64> but was:<56>`)。**否**:继续用 `ListItem`、把尾列改成手写 offset —— 那是绕开一层布局,而不是自己有一层 |
| D16 | **触发模型 = reveal-then-tap**(取代 D4):行滑到揭示位后**驻留**,动作挂在动作格自己的 `onClick` 上;组件不再自动回弹,`onTriggered` 整个出局 | 用户原话:「要求像 stream 这边的滑动样式,最终实现的却是 m3 的双侧滑动即触发 action。」—— 这是**规格自己裁错**(§17.1),不是实现方跑偏。**否**:保留 `onTriggered` 再加一层"点击也能触发" = 两个真相,而"滑过线就执行"的行为一个字没改 |
| D17 | **揭示态外提到 Screen**(受控):组件收 `revealed: ChatSwipeDirection?` + `onRevealedChange: (ChatSwipeDirection?) -> Unit`,Screen 持 `Pair<行 id, 方向>?` ⇒ 同屏至多一行开着 | 用户裁"揭示态外提到 Screen"。"点开这行、那行该自己合上"这种互斥只在 Screen 级表达得出来;而行的**局部**状态随组合销毁而作废(第一轮探针那条"滚出再滚回后揭示格应还在"是红的,`assertIsDisplayed`)。外提之后回收路径改成什么,登记 **R-7**(未实测)。双向同步形状见 §17.3 |
| D18 | **一侧支持 1–2 个动作**,每格自带 `onClick`;调用点本票**仍每侧 1 个**(§8.2 真值表一字不增) | 用户裁"支持每侧 1–2 个动作"。做能力不做内容:现在没有第二个动作有合法语义,硬塞就是超纲。两格形状的可测面在 §17.4 T20 |
| D19 | **揭示态下点正文 = 只收回,不进会话**(新增一层只在开着时画的 shield) | 用户裁"只收回,不进会话(推荐)"。尾巴:shield 只挂 `clickable`,所以开着时**长按也没有接收者**,浮层不弹(T21b 钉住)。实测面与形状见 §3.15 |
| D20 | **单动作维持今天外观**:整条带宽铺满 `revealLimit`、图标按 `backgroundPadding` 内缩;双动作才拆成两格各 `actionCell`、图标各自居中 | 用户裁"维持今天外观(推荐)"。这条把 §3.12/T15 的既有回归锁**原样保住**——单动作路径的像素形状一个都不动 |
| D21 | 删除确认那道 `SnackbarDuration.Indefinite` 条**原样保留**,只是触发点从"停稳"挪到"点删除图标" | 用户裁"保留确认条(推荐)"。D13/§8.5 的矩阵与 T14 的五步一个字节不改;§8.2 真值表的**语义**不变,变的只是"什么时候执行"(§17.5) |
| D22 | 内容层 modifier 顺序换成 **`offset` 在前、`anchoredDraggable` 在后**(取代 §6.3 第 5 步与 §15.2) | §3.14 实测:原顺序下拖拽层自身满宽停在原位,把让出来的那一条的 `down` 全吃掉,揭示格与正文**双双收不到点击**。**否**:把揭示层翻到内容层之上——也能点,但拖拽途中就用不透明 96dp 条盖住还没让完的行(§3.14 第 3 轮第 2 行) |

---

## 5. `ChatListRow` 契约（`:core:chatui`，新建 `ChatListRow.kt`）

### 5.1 签名（逐字）

```kotlin
@Composable
fun ChatListRow(
    onClick: () -> Unit,
    headlineContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    selected: Boolean = false,
    leadingContent: @Composable (() -> Unit)? = null,
    supportingContent: @Composable (() -> Unit)? = null,
    trailingContent: @Composable (() -> Unit)? = null,
)
```

- 形参名沿用 m3 `ListItem` 的槽位名(`headlineContent` / `supportingContent` / `leadingContent`
  / `trailingContent`),**不再**用旧包装那个 `content`(它只是 `headlineContent` 的别名,
  是读代码时的一次无谓翻译)。
- 旧包装里这些形参**全部删掉**,因为零调用点:`enabled`、`onClickLabel`、`onLongClickLabel`、
  `onDoubleClick`、`overlineContent`、`colors`、`tonalElevation`、`shadowElevation`。
  (`colors` 删的是**对外形参**:底色由组件内部按 `selected` 自己决定,见 §5.2/D11,
  不是让调用点去传 `ListItemColors`。)
- `onClick` 与 `headlineContent` 无默认值(必填);其余有默认值。

### 5.2 实现体（逐字）

> **本节已被 §16.4 取代**(⑦-r2 追加裁定 D15:行不铺在 m3 `ListItem` 上)。下面的 `ListItem`
> 实现体是 ⑦-a 的交付原样,留着是为了让 §3.8 那条实测有落点;**签名(§5.1)与不变式(§5.3)照旧生效**。

```kotlin
// D11:选中底色只能走 containerColor(§3.8 路 B);挂 Modifier.background 会被
// ListItem 自己的不透明 Surface container 盖掉(§3.8 路 A 实测红)。
val containerColor = if (selected) {
    MaterialTheme.colorScheme.surfaceVariant
} else {
    MaterialTheme.colorScheme.surface // = m3 1.4.0 的默认 container(§3.2 第 3 点),像素不变
}
ListItem(
    modifier = modifier
        .combinedClickable(onClick = onClick, onLongClick = onLongClick, role = Role.Button)
        .semantics { this.selected = selected },
    colors = ListItemDefaults.colors(containerColor = containerColor),
    headlineContent = headlineContent,
    leadingContent = leadingContent,
    supportingContent = supportingContent,
    trailingContent = trailingContent,
)
```

- **底色不许写成 `Modifier.background(…)`**(§3.8 路 A 实测被盖);`ChatListRow.kt` 里
  因此**不应**出现 `import androidx.compose.foundation.background`(门 **G11**)。
- 内容色不用另调:`ListItemDefaults.colors(containerColor = …)` 只覆盖 container,
  文字/图标色仍走默认(`onSurface`),在 `surfaceVariant`(浅 `0xFFDFE2EB` / 深 `0xFF43474E`)上
  对比度足够(本仓 `Color.kt` 的两套备用色;动态色下仍由 colorScheme 自洽)。
- **不加颜色令牌**:底色是"角色色",直接取 `colorScheme.*`;`:core:designsystem` 的令牌只管
  dp/形状(P1),这里没有新裸 dp。
- **不写 `if (onLongClick != null) … else clickable(…)` 两条分支**:`combinedClickable` 的
  `onLongClick` 本就是可空形参,传 null 即"没有长按",第二条 `clickable` 分支是多余形状。
- `semantics { this.selected = selected }` 里的 **`this.` 不能省**,但省掉之后的失败**不是**"静默
  同义反复":简单名按词法作用域绑到外层函数的同名形参(优先级高于隐式接收者
  `SemanticsPropertyReceiver` 上的扩展属性),于是赋值目标是那个 `val` 形参,编译器直接报
  `'val' cannot be reassigned`(③ §10.5 变异 A 实测)。**本条早先那句"这种写法能编译、只能靠
  T4 的 false 半边杀、别指望编译器"失实,已由 ③ 翻案**——那个变异不存在。
  T4 两半边仍然都要,但它们杀的是"写死":true 半边杀"漏挂 semantics / 恒 false",false 半边杀"恒 true"。
  (另一种等价写法:把入参改名 `isSelected`,则 `selected = isSelected` 自然无歧义 —— 按上面的绑定
  规则推断,**未实测**。二选一即可。)
- **本票交付的 `ChatListRow.kt` 不得出现** `import androidx.compose.foundation.selection.selectable`
  与 `import androidx.compose.foundation.selection.toggleable`(门 **G4**)。
- `combinedClickable` 的 `role = Role.Button`:与今天一致(今天外层就是这个 role),不改成
  `Role.Checkbox`——`Role.Checkbox` + `selected` 会让 TalkBack 把整行念成复选框,而行的主语义是打开。

### 5.3 不变式

- **I-1**:一个行节点上至多一个 `pointerInput` 来源。
- **I-2**:`selected` 驱动**两处**——语义 `selected` 属性 **和** container 底色(D11);两处都只能
  从同一个 `selected` 形参派生,不许出现第二条通路。
- **I-3**:行自身**不**持有 `InteractionSource`、不写 `indication`——旧调用点那句
  `.indication(indication = null, interactionSource = remember { … })` 作用面在子树,
  对行自身的点击波纹是否生效**未实测**;⑦ 删掉它,观感若变化按 §12 W5 记账(不谎称"无变更")。
- **I-4**:选中行**不可能**处于揭示态,所以 D11 的底色与 §6.2 的归档揭示底色不会同屏撞色——
  `ConversationListUiState.selectionMode = selectedIds.isNotEmpty()`,而调用点传
  `swipeable = !state.selectionMode`(实测两处,⑦ 不改该接线)。

---

## 6. `ChatSwipeToReveal` 契约（`:core:chatui`，新建 `ChatSwipeToReveal.kt`）

### 6.1 公开类型（逐字）

> **⑦-r3 更正(2026-10-22):本节整块已被 §17.2 取代。** 下面的 `onTriggered` 形状是 ⑦-a 的
> 交付原样,留着是因为它记的是"当时为什么那样裁";新契约是每格自带 `onClick` + 揭示态外提(D16/D17)。

```kotlin
/** 一次滑动的方向:StartToEnd = 向右(+x),EndToStart = 向左(-x)。裸像素,不随 RTL 翻转(§3.4)。 */
enum class ChatSwipeDirection { StartToEnd, EndToStart }

/** 一侧的揭示外观。icon 由调用方传入,chatui 不 import 任何图标集(D5)。 */
@Immutable
data class ChatSwipeAction(
    val icon: ImageVector,
    val backgroundColor: Color,
    val contentDescription: String? = null,
)

@Composable
fun ChatSwipeToReveal(
    startToEndAction: ChatSwipeAction,
    endToStartAction: ChatSwipeAction,
    revealLimit: Dp,
    threshold: Dp,
    onTriggered: (ChatSwipeDirection) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
)
```

- `revealLimit` / `threshold` **无默认值**,调用点必须点名 `MessagingSwipe.*` 令牌(P1/D3)。
- 内部状态值类型 file-private:`private enum class RevealValue { StartToEnd, None, EndToStart }`。

### 6.2 结构

> **⑦-r3 更正(2026-10-22)**:本图整块被 **§17.3** 取代,且图里三处按今天已经落地的代码算**失实**
> (清理登记 §17.10,原样留着只为记"当时那样写过"):
> 1. 背景层的 `fillMaxSize()` → 实测应为 `matchParentSize()`(§3.12,那条"没铺满 + 图标不居中"的 bug);
> 2. `flingBehavior = fling` → 与下面 §6.3 第 3 步自相矛盾,实测那只阈值是死的,交付里**没有**它(§3.10);
> 3. 内容层 `anchoredDraggable → offset` 的顺序 → 命中区实测反了,应为 **`offset` 在前**(§3.14 / D22)。

```
Box(modifier.fillMaxWidth())               // 容器,给背景层当尺寸参照
 ├─ 背景层(与容器同尺寸,不随偏移动)
 │    Box(fillMaxSize().background(color).padding(horizontal = MessagingSwipe.backgroundPadding),
 │        contentAlignment = …) { Icon(action.icon, action.contentDescription,
 │                                     modifier = Modifier.size(MessagingSwipe.iconSize)) }
 └─ 内容层(被拖走的那层)
      Box(Modifier.fillMaxWidth()
             .anchoredDraggable(state, Orientation.Horizontal,
                                reverseDirection = false, enabled = enabled,
                                flingBehavior = fling)
             .offset { IntOffset(state.requireOffset().roundToInt(), 0) }) { content() }
```

背景层的 `color` / `icon` / `contentAlignment` 由 `state.targetValue` 决定
(**§3.6-4 实测**:手指未抬时 `targetValue` 已翻到该侧,动作节点已能命中;
`settledValue` 那时仍是 `None`,所以回调不会提前发):
`StartToEnd` → `startToEndAction` + `Alignment.CenterStart`;`EndToStart` → `endToStartAction`
+ `Alignment.CenterEnd`;`None` → **什么都不画**(不是画一个透明的占位)。
`color` 为 `Color.Unspecified` 时落 `MaterialTheme.colorScheme.secondaryContainer`
——这条是现网行为,原样搬(`if (color == Color.Unspecified) swipeArchiveColor else color`)。

### 6.3 状态机（逐步骤实现，别自由发挥）

> **⑦-b 更正(2026-10-22)**:本票原写的第 3 步(`flingBehavior(positionalThreshold = …)`)实测**是
> 死的**,阈值判定改挂 `confirmValueChange`,理由与逐档数据见 §3.10。下面是交付形状。
>
> **⑦-r3 更正(2026-10-22)**:第 1–3 步(`LocalDensity` → 两 px 派生值 → `confirmValueChange` 阈值门)
> **原样生效**,但有两处要改:第 2 步这里写的 `remember { … }` 与交付不符,真实形状带 key =
> `remember(limitPx, thresholdPx) { … }`(锚点与阈值都来自**首帧**的 px 快照,少了 key 会在 density
> 变化时按旧 px 落位——`ChatSwipeToReveal.kt` 的那条注释是证据,清理登记 §17.10);
> 第 4 步(触发与回弹)整块被 **D16/§17.3** 取代,第 5 步(modifier 顺序)被 **D22/§3.14** 反过来。

1. `val density = LocalDensity.current`;
   `val limitPx = with(density) { revealLimit.toPx() }`;
   `val thresholdPx = with(density) { threshold.toPx() }`。
2. `val state = remember { … }`,里面:
   ```kotlin
   lateinit var self: AnchoredDraggableState<RevealValue>
   val initialState = AnchoredDraggableState(
       initialValue = RevealValue.None,
       anchors = DraggableAnchors {
           RevealValue.StartToEnd at limitPx
           RevealValue.None at 0f
           RevealValue.EndToStart at -limitPx
       },
       confirmValueChange = { next ->
           next == RevealValue.None || abs(self.requireOffset()) >= thresholdPx
       },
   )
   self = initialState
   initialState
   ```
   `self` 这个自引用是必需的:`confirmValueChange` 是构造器形参,而它要读的是**这只 state 自己的**
   实时位移。局部 `lateinit var` 在 Kotlin 里可以被闭包捕获,回调只可能在赋值之后被调到。
   返回值里 `next == RevealValue.None` 这一支必须**永远放行**——回弹用的 `animateTo(None, …)`
   也走这道门,把它挡住行就再也回不到静置位了。
3. ~~`AnchoredDraggableDefaults.flingBehavior(...)`~~ **不要**:实测对落位边界无影响(§3.10),
   白拿一个 @Deprecated 警告。`Modifier.anchoredDraggable(state, orientation, reverseDirection, enabled)`
   用默认 fling 即可。
4. 触发与回弹(§6.4)。
5. 内容层 modifier(§6.2)。**照 §15.2 实测顺序写**:`anchoredDraggable` 在前、`offset` 在后。
   两种顺序的命中区差异本票**未实测**,不要"顺手试一下"另一种排法。
6. `Orientation` 的 import 是 `androidx.compose.foundation.gestures.Orientation`(§3.5 补的实测行)。

### 6.4 触发（**关键**：lambda 稳定性 + 恰好一次）

> **⑦-r3 更正(2026-10-22):本节整块出局。** `onTriggered` 这个"停稳即回调 + 自动回弹"的收集器
> 被 **D16** 换成"停稳驻留 + 每格自己 `onClick`",新收集器(推/拉两条 `LaunchedEffect`)在 §17.3。
> 本节里仍然活着的两条**手法**结论,原样迁移到新形状上:① lambda 不能当 `LaunchedEffect` 的 key,
> 要用 `rememberUpdatedState`(§3.3 最后一条);② 一次手势恰好一次回调,靠 `distinctUntilChanged()`
> 而不是靠 `filter`(T6 的"恰好一次"半边因此继续有效)。

```kotlin
val latestOnTriggered by rememberUpdatedState(onTriggered)   // 不用 onTriggered 做 LaunchedEffect 的 key
val settleScope = rememberCoroutineScope()
LaunchedEffect(state) {
    snapshotFlow { state.settledValue }
        .distinctUntilChanged()
        .filter { it != RevealValue.None }
        .collect { value ->
            latestOnTriggered(value.toChatSwipeDirection())
            settleScope.launch { state.animateTo(RevealValue.None, spring()) }
        }
}
```
- `enabled = false`(多选态)时**仍然**跑这个收集器没问题:手势被 `anchoredDraggable` 挡了,
  `settledValue` 不会离开 `None`。不要为此再加一层 `if (enabled)`(多余分支,且会把已经
  在途的回弹掐掉)。
- 回弹必须开在**子 `launch`** 里:直接 `suspend` 在 `collect` 里等 `animateTo`,下一次拖拽抢
  同一把 mutex 时效果是把收集器一起取消,现象 = "第二下不触发"。§3.6-3 就是锁这条的。
- 需要的 import(写票时踩过:`Unresolved reference 'animateTo'`):
  `androidx.compose.foundation.gestures.animateTo`、`androidx.compose.runtime.rememberUpdatedState`、
  `androidx.compose.runtime.snapshotFlow`、`kotlinx.coroutines.flow.distinctUntilChanged`、
  `kotlinx.coroutines.flow.filter`、`kotlinx.coroutines.launch`、`androidx.compose.animation.core.spring`。

---

## 7. 令牌追加（`:core:designsystem` `Dimens.kt`）

> 本节的 `MessagingSwipe` 追加照旧交付。**⑦-r2 另外新增一档 `MessagingRow`(行几何基线),
> 表与契约测试见 §16.3**,不在下面这段原样文本里。
> **⑦-r3 再追加一档 `MessagingSwipe.actionCell`(一侧两动作时每格宽),见 §17.6**;本节四个值
> (`threshold` / `backgroundPadding` / `iconSize` / `revealLimit`)一个数字不改。

`MessagingSwipe` 增一档,并**改掉两条死锚点**(C9:`threshold` 与 `backgroundPadding` 的
provenance 现在指着 `ConversationListScreen.kt` 的字面量,本票把字面量删了):

```kotlin
object MessagingSwipe {
    /** 触发阈值 = **行至少要让出的距离**(不是指针行程:起手有 16dp 的 `touchSlop` 被吃掉,
     *  不计入让出量)。provenance = `current-code` + `m3-default`:
     *  证据锚 = 本仓令牌消费点本身(`git grep -n "MessagingSwipe.threshold" -- feature`),
     *  数值另由 §10 T8 的行为测试锁死(让出 55dp 不触发 / 57dp 触发)。
     *  (m3 那个 56dp 属仓库外默认值,见 ① 的裁决 R12;⑦ 之后它的**行为**在本仓可测,
     *   不再依赖对 m3 源码的转述。)
     *
     *  下界来自 ⑦-b 实测:foundation 1.12.1 抬手后**只按"离哪个锚点近"落位**(= revealLimit/2),
     *  `positionalThreshold` 在这条路上是死的,组件只能用 `confirmValueChange` 把它**收紧**。
     *  所以 `threshold < revealLimit / 2` 会被静默忽略 —— 不变式 `threshold >= revealLimit / 2`。 */
    val threshold: Dp = 56.dp

    /** 动作图标与行边缘的内缩。provenance = `current-code`
     *  (锚 = `ChatSwipeToReveal.kt` 里 `padding(horizontal = MessagingSwipe.backgroundPadding)`)。 */
    val backgroundPadding: Dp = 24.dp

    /** 动作图标边长。provenance = `m3-default`(Icon 默认 24dp)。 */
    val iconSize: Dp = 24.dp

    /** 揭示上限 = 锚点离静置位的距离。provenance = `us`:reveal-in-place 是 ⑦ 的新行为,
     *  96dp 让行最多让出 backgroundPadding + iconSize + 一点呼吸(24 + 24 + 余量),
     *  又远小于整行宽,行始终在视线里。不变式:`revealLimit > threshold >= revealLimit / 2` 且
     *  `revealLimit >= backgroundPadding + iconSize`(§10 T9 钉死;第二条下界的理由见
     *  [threshold])。⑦ 落地后允许视觉微调。 */
    val revealLimit: Dp = 96.dp
}

/** 列表行尾部徽标几何。provenance = `current-code`:数值 = 迁移前本行请求的裸 dp
 *  (快照见本规格 §3.2),使用锚 = `git grep -n "MessagingRowBadge\." -- feature`。 */
object MessagingRowBadge {
    val failureIcon: Dp = 18.dp
    val unreadOuter: Dp = 10.dp
    val unreadRing: Dp = 2.dp
    val unreadDot: Dp = 8.dp
}
```

不要新增 `6.dp`:那两处 `Spacer(Modifier.width(6.dp))` 在竖排 `Column` 里是无效布局,直接删。

---

## 8. 调用点改造表（`feature/conversationlist`）

> **⑦-r3 更正(2026-10-22)**:本节里出现 `onTriggered` 的两处(§8.1 表的那一行、§8.2 的标题)
> 换成**每格自带的 `onClick`**,新调用点形状在 **§17.5**;§8.2 真值表的**格子内容一个字不改**,
> 变的只是执行时机("停稳即执行"→"点图标才执行",D16/D21)。资源串(§8.3)、浮层(§8.4)、
> 反馈链路(§8.5)三节**原样生效**——`Indefinite` 确认条按用户裁定保留。

### 8.1 行(`ConversationListEntry` → 改名 `ConversationListRowContent`,private)

| 位置 | 现在 | ⑦ 之后 |
|---|---|---|
| 行组件 | `dev.bipinnatus.messaging.core.components.ListItem(content = …, selected = …, onClick = …, onLongClick = …)` | `ChatListRow(headlineContent = …, selected = …, onClick = …, onLongClick = …)` |
| 侧滑 | `SwipeToDismissBox(state = rememberSwipeToDismissBoxState(…), gesturesEnabled = swipeable, onDismiss = …, backgroundContent = …, content = …)` | `ChatSwipeToReveal(startToEndAction = …, endToStartAction = …, revealLimit = MessagingSwipe.revealLimit, threshold = MessagingSwipe.threshold, enabled = swipeable, onTriggered = { direction -> … })` |
| 外层测试标签 | `conversation_list_item_${item.id}` 打在 `ListItem` 的 `modifier` 上 | **保持**打在 `ChatListRow` 的 `modifier` 上(既有手势测试靠它命中满宽节点,§3.6-2 的坑);另外给 `ChatSwipeToReveal` 的 `modifier` 加 `conversation_list_reveal_${item.id}` |
| 行内 dp | `.size(18.dp)` / `.size(10.dp)` / `.border(2.dp, …)` / `.size(8.dp)` / `horizontal = 24.dp` / 两处 `Spacer(.width(6.dp))` | `MessagingRowBadge.failureIcon` / `.unreadOuter` / `.unreadRing` / `.unreadDot`;背景层内缩归 chatui 的 `MessagingSwipe.backgroundPadding`(§6.2);两处横向 `Spacer` 删 |
| `SwipeAction` sealed class(`Archive`/`Unarchive`/`Delete`,含 `Color.Red`) | 私有于本文件 | **删除**,由 chatui 的 `ChatSwipeAction(icon, backgroundColor, contentDescription)` 取代;`Delete` 的颜色按 D10 用 `colorScheme.error`,图标 `Icons.Filled.Delete` 由 feature 传入 |

`headlineContent/supportingContent/trailingContent/leadingContent` 里的**内容**一个不改
(标题加粗规则、草稿前缀、`AvatarStack` 那段、时间戳、失败/未读徽标的可见条件)。
唯一例外:trailing `Column` 上的 `Modifier.weight(1f)` **删**——它一直是死代码(§3.11,W9),
且 §5 的槽形参不带 `RowScope`,留着就编不过。

### 8.2 方向 → VM 回调的映射（`onTriggered` 的逐字真值表）

`ConversationListScreen` 已有的形参不动:`onSwipeArchive` / `onSwipeUnarchive` /
`onSwipeDelete(id, timestamp)` / `onUndoSwipeArchive` / `onUndoSwipeUnarchive`。

| `archiveMode` | `swipeToDelete` | `StartToEnd`(右滑) | `EndToStart`(左滑) |
|---|---|---|---|
| ACTIVE | false | 归档 + undo snackbar | 归档 + undo snackbar |
| ACTIVE | true | **删除确认**(Indefinite) | 归档 + undo snackbar |
| ARCHIVED | false | 取消归档 + undo snackbar | 取消归档 + undo snackbar |
| ARCHIVED | true | **删除确认**(Indefinite) | 取消归档 + undo snackbar |

对应地,两action实参:

```kotlin
val archiveSide = if (archiveMode == ARCHIVED) unarchiveAction else archiveAction
ChatSwipeToReveal(
    startToEndAction = if (swipeToDelete) deleteAction else archiveSide,
    endToStartAction = archiveSide,
    …
)
```

`swipeToDelete == false` 时右滑从"删除"变"归档"——**这是行为变更**,§12 W2,
由 §10.3 新增的两条 `swipeRight…` 测试锁死,门 **G7** 保证偏好真的被读。

### 8.3 资源串（`feature/conversationlist/src/main/res/values/strings.xml` + `values-zh-rCN`）

| key | en | zh-rCN | 用途 |
|---|---|---|---|
| `conversation_list_swipe_delete_confirm` | `This conversation will be deleted. This action cannot be undone. Tap Cancel to keep it.` | `将删除此对话，且无法撤销。点“取消”可保留。` | D9 + **D13**(措辞按行为写:陈述句 + 点明不动手即删除)。**无占位符** |
| `conversation_list_action_cancel` | `Cancel` | `取消` | **D13**:删除确认的动作键。**只**给 `confirmDestructive` 用 |
| `conversation_list_action_select` | `Select` | `多选` | 浮层首项(未选中时) |
| `conversation_list_action_deselect` | `Deselect` | `取消多选` | 浮层首项(已选中时) |

- `conversation_list_action_undo`("撤销")**保留**,但只留在**可撤销**路径
  (归档/取消归档)——那里"撤销"名副其实。
- en 串**不含撇号**(`cannot` 而非 `can\'t`):避免 Android XML 转义在文案里多活一次。
- zh 用本仓既有弯引号风格(核验:`“` 在 `feature/contactpicker`/`feature/conversation` 的
  zh-rCN 里已在用)。

浮层标题就是会话名本身(`item.name ?: …orEmpty()`),**不新增资源**、不带占位符串。

复用既有 key:`conversation_list_action_archive` / `_unarchive` / `_delete` / `_undo`。
`values-zh-rCN/strings.xml` 里本票新增的 4 个 key 必须同批出现(否则中文环境回落到 en,
是可测的缺陷,门 G6)。

### 8.4 长按浮层（Screen 级，D7/D8）

> 下面是**形状示意**(`…` 处按 §8.2 的真值表与 §8.5 的两个函数填),不是逐字节抄;
> 但 `sheetRow` 的所有权、三个 `testTag`、首项的 `onToggleSelection` 三元签名是**契约**。

```kotlin
var sheetRow: ConversationListItem? by remember { mutableStateOf(null) }
…
if (sheetRow != null) {
    val row = sheetRow!!   // 局部不可变快照,下面都用它
    ModalBottomSheet(onDismissRequest = { sheetRow = null }) {
        Text(text = row.titleOrNull(), modifier = Modifier.testTag("conversation_list_sheet_title"))
        SheetItem("conversation_list_sheet_select",
            icon = Icons.Default.Checklist, label = selectLabel,
            onClick = { onToggleSelection(row.id, row.timestamp, row.otherParticipantNormalizedDestination); sheetRow = null })
        SheetItem("conversation_list_sheet_archive",
            icon = if (archived) Icons.Default.Unarchive else Icons.Default.Archive,
            label = archiveLabel, onClick = { run{ … 归档/取消归档 … }; sheetRow = null })
        SheetItem("conversation_list_sheet_delete",
            icon = Icons.Default.Delete, label = deleteLabel,
            onClick = { run{ 删除确认(§8.5) }; sheetRow = null })
    }
}
```

- 行长按回调:`onLongClick = { sheetRow = item }`(**不再**直接 `onToggleSelection`,D7)。
- `SheetItem` 是本文件内一个 private composable:`Text` 包在 `Column` 里、整项 `clickable`,
  每子项带上面的 `testTag`(§10.3 的 `longClickOpensActionSheet` /
  `actionSheetSelectItemTogglesSelection` 两条测试用)。图标用 `Icons.Default.Checklist` 是
  `material-icons-extended` 里的,**feature 已有该依赖**、chatui 不引(D5)。
- `row.titleOrNull()` = `item.name ?: item.otherParticipantNormalizedDestination.orEmpty()`
  的现有表达式提取,别复制两遍。
- 浮层里的归档/删除**复用** §8.5 那两个屏幕级函数,不新写第二条 snackbar 链路
  (否则 undo 语义就分叉了,这正是"单一真相"要求)。
- `ModalBottomSheet` 是 `@ExperimentalMaterial3Api` → 文件已 `@OptIn`(TopAppBar 那处就有),
  新增的私有 composable 记得带上。

### 8.5 反馈链路（把现有 `showSwipeFeedback` 收口成两个具名动作）

现存 `showSwipeFeedback(id, message, actionText, duration, onUndo, onExecute)` 一个函数背了
两种语义(可撤销型 vs 不可撤销型),靠调用方给不给 `onExecute` 来区分,读起来要来回跳。
⑦ 拆成两个 private 局部函数(host 用 **D14** 外提的 `snackbarHostState` 形参,scope 仍用
现有 `snackbarScope`),**分支语义逐字保留现网**,只是把空分支藏进函数里:

```kotlin
/** 可撤销动作(归档/取消归档):Short + 键"撤销"(`conversation_list_action_undo`)。 */
fun announceReversible(id: String, message: String, onUndo: (String) -> Unit)

/** 不可撤销动作(删除):Indefinite + 键"取消"(`conversation_list_action_cancel`,D13)。 */
fun confirmDestructive(id: String, message: String, onExecute: (String) -> Unit)
```

| 函数 | duration | 键文案 | `SnackbarResult.ActionPerformed`(按下键) | `Dismissed`(超时/被划走) |
|---|---|---|---|---|
| `announceReversible` | Short | 撤销 | `onUndo(id)` = 撤销 | **什么都不做**(等价于认可) |
| `confirmDestructive` | Indefinite | **取消** | **什么都不做** = 放弃删除 | `onExecute(id)` = 执行删除 |

- 这就是现网 `if (result == ActionPerformed) onUndo(id) else onExecute(id)` 的两个特化,
  矩阵里"哪一格是空的"是**已生效的用户可见行为**,⑦ 一个字都不改(§12 W3)。
- **D13(2026-10-22 追加裁定 R-1 = 根据行为修改)只落到措辞**:键从"撤销"换成
  `conversation_list_action_cancel`,正文换成 §8.3 的陈述句(点明"不动手即删除")。
  **不**改成对话框、**不**交换分支、**不**把 `onExecute` 挪到按键半边——那些是数据面,超出 ⑦。
- 两条分支在测试里都可观测(§3.9 实测:键点击 → `ActionPerformed`;
  `host.currentSnackbarData?.dismiss()` → `Dismissed`),由 **T14** 锁死。
- 侧滑与长按浮层**共用这一对函数**(§8.4),不要出现第二条 snackbar 链路。

### 8.6 两个 entry 的实参（`ConversationListEntries.kt`）

`swipeToDelete = swipeToDelete` 已经在传(§3.2 实测),本票只是**开始使用**它。
除 `onLongClick` 语义变化(§8.4)外,两个 entry 的传参形状不变;**D14** 新增的
`snackbarHostState` 带默认值,两个 entry **不传**(只有测试传)。若 §8.5 的拆分导致
Screen 形参再增减,同步改这两处即可,**不要**新增 VM public API。

### 8.7 文件尾的 `@Preview` 宿主也在交付面（写票时差点漏掉的一条）

`ConversationListScreen.kt` 尾部(自 `// 调试预览(@Preview` 起,含 `SwipeRemovePreviewContent`)
现在**直接用** `startToEndAction = SwipeAction.Delete()` / `endToStartAction = SwipeAction.Archive()`
(实测两处命中)。§8.1 删掉 `SwipeAction` 之后这里会**编译不过**,所以预览宿主必须同步改到
`ChatSwipeAction` + `ChatSwipeToReveal` 的新形状,并和主文件一起过 **G5**(裸 dp 零命中:
实测预览段里没有 dp 字面量,改动时也别写进去)。

顺带把 D6 的真值表画进预览:四个 `@Preview` = (`ACTIVE`/`ARCHIVED`) × (`swipeToDelete` 开/关),
每格标出左右滑各自动作。现网只有一个
`name = "移除效果 · swipeToDelete(右滑=删除/左滑=归档)"` 的预览,而"右滑=删除"在偏好关闭时是**假的**。
预览是给下一个读代码的人看规格的地方,措辞必须与 §8.2 一致。

---

## 9. 删除 `:core:components`（逐文件清单）

```
core/components/.gitignore
core/components/build.gradle.kts
core/components/consumer-rules.pro
core/components/proguard-rules.pro
core/components/src/main/AndroidManifest.xml
core/components/src/main/java/dev/bipinnatus/messaging/core/components/ListItem.kt
```
（核验:`git ls-files core/components` 就是这 6 行。）

删除面还包括:
- `settings.gradle.kts`:`include(":core:components")` 那一行。
- `feature/conversationlist/build.gradle.kts`:`implementation(project(":core:components"))`
  连同它上面那行注释 `// 共享 Compose 组件(列表行 ListItem)。`。
- `AGENTS.md` 三处:L15 的模块清单行、L107 的 "not `:core:components`" 对比句、L112 的
  "For non-chat shared UI, `:core:components` still works the same way" 整段——
  模块不存在了,这三处按"删掉该模块条目、保留 chatui 指路"改,不要把死模块留在文档里当选项。

## 10. 测试规格

### 10.1 `:core:chatui` 新增 `ChatListRowTest`（Robolectric + `createComposeRule`）

| # | 断言 | 为什么必须存在 |
|---|---|---|
| T1 | `combinedClickable` 行:长按 → `onLongClick` 恰好 1 次 | task #10 的正面锁 |
| T2 | 同一行 `selected = true` 时长按仍触发 1 次 | 旧 bug 的触发形状就是"选中态叠 selectable",这是回归面 |
| T3 | 单击 → `onClick` 1 次,且 `onLongClick` 0 次 | 收口"点击其实一直能用"的假象 |
| T4 | `selected = true` → `assertIsSelected()`;`selected = false` → `assertIsNotSelected()` | 两半边各杀一种"写死":true 半边杀"漏挂 semantics / 恒 false",false 半边杀"恒 true";只测 true 等于没测。**本节早先"杀 `selected = selected` 自赋值,那版能编译"失实,③ 已翻案**:省掉 `this.` 赋值目标绑到同名形参,编译直接报 `'val' cannot be reassigned`,那个变异不存在 |
| T5 | 长按 → `onClick` 不被调用(旧形状下 `selectable` 会把长按尾巴变成点击) | 指针栈唯一性的行为面证据。**⑦-a 落点更正**:长按打在**标题文本子节点**上(`onNodeWithText("hello").performTouchInput { longClick() }`),比规格原本打在整行上更严——它是 §3.1 那个真实回归的形状(子节点抢父节点长按),而 `fired` 记的是"回调种类序列",`== ["long"]` 同时钉住"长按发了"和"点击没被尾巴带出来" |
| T13 | **选中底色像素锁**:`selected = true` 时行右侧采样 = `colorScheme.surfaceVariant`,`selected = false` 时 = `colorScheme.surface` | G-H/D11 的唯一硬锁。类必须 `@GraphicsMode(GraphicsMode.Mode.NATIVE)`;用 `captureToImage().asAndroidBitmap().getPixel(…)`(**不是** `toBitmap()`,§3.8);两个色值在 composition 里取进变量再比(动态色下不写死十六进制);`selected` 用 `mutableStateOf` 驱动,**一次** `setContent`。形状见 §15.4 |

⑦-r2 之后本节**追加** T16/T17(行几何基线与尾列整高)并把原 §3.11 那条像素相等测试登记为 T18,
逐条见 **§16.5**。T1–T5 与 T13 的断言文本一个字不改——它们锁的是 D1/D11 的语义面,与实现体无关。

### 10.2 `:core:chatui` 新增 `ChatSwipeToRevealTest`

> **⑦-r3 更正(2026-10-22):本节整表被 §17.4 取代。** 原因在契约层:D16 之后没有 `onTriggered`
> 可数了,"恰好一次"的观测面从回调计数换成**动作格的 `onClick`**,而"自动回弹"根本不再发生
> (T7 的后半、T11b 的"回弹后节点消失"、§10.4 的"回弹从子 `launch` 挪回 `collect`"三条变异一起出局)。
> 表里**仍然有效**的两行:T9(不变式,追加第三条 `revealLimit == 2 × actionCell`)与 T15(揭示层几何,
> 单动作路径按 D20 一字不改);表里**手法**结论(手势必须打满宽节点、`yieldContentLeftBy` 加 slop、
> 一次 `setContent`)全部原样迁移到 §17.4。

| # | 断言 | 备注 |
|---|---|---|
| T6 | 右滑过线 → `onTriggered` 收到 `StartToEnd` 恰好 1 次 | §3.6-3 的形状 |
| T7 | 连续两次左滑 → 各 1 次(`fired.size == 2`),第二次后仍回弹到静置位 | 必须在**满宽节点**上打手势(§3.6-2 的坑)。**⑦-b 更正**:回弹的观测面换了——`settledValue` 是组件内部 file-private 状态,测试拿不到;当时又误记 ui-test 1.12.1 **没有** `getBoundsInRoot()` / `positionInRoot()`(§3.5,⑦-r3 C-8 已翻案:前者的两个 `getBounds*` 变体一直在,只是漏 import 的编译读数把它当成了 API 缺席;真不存在的是 `positionInRoot`),所以用两处替代:揭示层在 `None` 时什么都不画 → `onNodeWithContentDescription("end-side").assertDoesNotExist()`,加上行右缘像素仍是内容底色(T13 的 `captureToImage()` 手法)。**翻案不改这一行的结论**:bounds 读不到 `offset` 的位移(§3.5),而这一条要读的正是"回没回位"之外的"画没画"。 |
| T8 | 阈值行为门:行**让出** 55dp 不触发、让出 57dp 触发 | **闭合 ① 的 R12**:以前只能说"56dp 同 m3 默认",现在在本仓可证。手势用 `down(center)` + `moveTo(...)` + `up()` 自己控距(**不要**用 `swipeLeft()`:位移由节点宽度决定,与 dp 阈值无关)。**⑦-b 补**:指针行程还要加一段 `ViewConfiguration.touchSlop`(实测 16.0),它被起手吃掉、不计入让出量 —— 交付写成 `yieldContentLeftBy(55.dp / 57.dp)`,边界实测在指针位移 72dp(§3.10) |
| T9 | 不变式 `revealLimit > threshold >= revealLimit / 2` 且 `revealLimit >= backgroundPadding + iconSize` | 纯值断言,复用 `DesignTokenContractTest` 的手法。**⑦-b 补的下界**理由是 §3.10:`confirmValueChange` 只能把"过半即吸附"收紧,`threshold < revealLimit/2` 会静默失效 |
| T10 | `enabled = false` 时左滑 → `onTriggered` 0 次 | 多选态停手势。交付还多钉了一条:行根本没让位(`end-side` 节点不存在) |
| T11 | **拖拽途中**(按住未抬)断言三件事:该侧动作节点已存在、对侧不存在、`onTriggered` 尚未被调用 | §3.6-4 实测过的形状(揭示是"途中"露出 + 不提前触发)。手势用 `performTouchInput { down(center); moveTo(…) }`,**不要**抬指;让出量取 80dp(过阈值、未到 `revealLimit`),`moveTo` 目标 = `Offset(center.x - (slop + 80.dp.toPx()), center.y)`。`TouchInjectionScope : InjectionScope : Density`,所以 `center` / `width` / `height` / `toPx()` 在 lambda 里直接可用,但**没有 `size` 属性**(②b 之后写票时踩了一次编译错) |
| T11b | ~~抬指后恰好触发一次,回弹后动作节点消失~~ | **⑦-b 并入 T6/T7**:同一方法里"抬指"要再起一次 `performTouchInput`,而 mid-drag 那一拍的注入指针归属不明(重抬可能报错),于是这两半由 T6(恰好一次)与 T7(回弹 + 节点消失)分头锁。记账,不算漏测 |
| T12 | lambda 稳定性:重组后换一个新 `onTriggered`,再滑一次,只触发新 lambda 1 次 | 锁 `rememberUpdatedState`(§6.4)。交付用 `enabled` 这一次 toggle 逼重组,新旧 lambda 各挂一个独立 list,断言旧的那只一次都没收到 |
| T15 | **揭示层的几何**(⑦-r2 追加):节点高 == 内容层高;底色采样落在 `y=2` 与 `y=h−3`(上下都铺到),图标色采样落在 `h/3` 与 `2h/3`(垂直居中) | §3.12 那条 bug(用户报"没铺满 + 图标不居中")的正面回归锁。两个交付细节别自己发明:宿主必须用**实心**图标 + `LocalContentColor` 上色(空心 `ImageVector` 一个像素都不画),内容替身固定 48dp 高,好让"揭示层高 == 内容层高"成为可断的等式 |

一条测试方法**只调一次 `setContent`**,多状态用 `mutableStateOf` 驱动 + `waitForIdle()`
(②b R15-10,别踩第二次 setContent)。

### 10.3 `feature/conversationlist` 既有测试的改动（动语义相关的两条，其余保持）

> **⑦-r3 更正(2026-10-22):本节所有"滑一下就如何"的测试都要改写成两段式**(滑到揭示位 → 点动作格),
> 逐条形状见 §17.5;真值表**语义**与 T14 的五步**内容**一字不改,改的是到达那一格的手法。

- `ConversationListScreenTest.longClickTogglesSelection` → **改名拆成两条**:
  - `longClickOpensActionSheet`:长按 → 三个 sheet 项的 tag 可见。
  - `actionSheetSelectItemTogglesSelection`:长按 + 点首项 → `onToggleSelection` 收到
    `(id, timestamp, otherParticipantNormalizedDestination)` 三个实参都正确。
  这是 D7 的**语义变更**,不是"测试写错了"。此前把它登记为"唯一允许的既有失败"
  (`docs/spec/README.md` 门禁约定最后一条),⑦ 之后**该例外作废**。
- `swipeLeftInActiveMode_invokesSwipeArchive` / `swipeInArchivedMode_invokesSwipeUnarchive`:
  保持(它们打在 `conversation_list_item_1` 满宽行上,§8.1 保留了该 tag)。
- 新增右滑四格 + 左滑补格,把 §8.2 的 **8 格**真值表逐格锁死(写票时本节曾写"其余两行由
  既有归档方向测试覆盖"——**失实**:既有两条只覆盖 `(ACTIVE,false,左)` 与
  `(ARCHIVED,false,左)`,另 4 格零覆盖。交付版按 8 格补齐):
  - `swipeRightWithoutPreference_archives` —— `(ACTIVE,false,右)` = 归档(**W2** 的行为变更)。
  - `swipeRightWithPreference_defersDelete` —— `(ACTIVE,true,右)` = 删除确认。
  - `swipeLeftWithPreference_stillArchives` —— `(ACTIVE,true,左)` = 归档(锁"偏好泄漏进左列")。
  - `swipeRightInArchivedMode_unarchives` —— `(ARCHIVED,false,右)` = 取消归档。
  - `swipeRightInArchivedModeWithPreference_defersDelete` —— `(ARCHIVED,true,右)` = 删除确认。
  - `swipeLeftInArchivedModeWithPreference_stillUnarchives` —— `(ARCHIVED,true,左)` = 取消归档。
  后两条右滑格断"过线后 `onSwipeDelete` **还没**被调用、确认文案已浮出"——删除是
  `Dismissed` 半边的事,不在这里。
- 新增 **T14** `deleteConfirmWordingMatchesBehavior`(锁 **D9 + D13 + §8.5 矩阵**):
  1. 测试自己 `val host = SnackbarHostState()` 并把它传给 Screen(**D14** 的形参),`setContent` 一次;
  2. 偏好开 + 右滑过线 → `onNodeWithText(confirm 串)` 存在,**且渲染出来的正文里没有行
     id**"1"(D9)。这一条**必须**从 `host.currentSnackbarData?.visuals?.message` 读来断
     (material3 1.4.0 的属性是 `visuals`/`message`,**不是** `visualValues`/`text`,后者
     `Unresolved reference`);断常量 `confirmText.contains("1")` 是同义反复,永远红不了;
  3. 键节点 = `"取消"` 存在、`"撤销"` **不**存在(D13:措辞与行为对齐);
  4. `onNodeWithText("取消").performClick()` → `onSwipeDelete` **仍不被调用**(Performed 半边空);
  5. 再滑一次 → `host.currentSnackbarData?.dismiss()` → `waitUntil { deleted == "1" }`
     (Dismissed 半边执行删除,这条半边今天**零覆盖**,是 T14 的主要价值)。
  形状照 §15.4 的实测片段写:正文/键在 `waitForIdle()` 后即可命中,**不要**推主时钟,
  也**不要**试图用手势划走 snackbar(§3.9-3 三条路全红,已实测不可行)。

### 10.4 变异检验（C 专用，非交付物）

| 变异 | 必须转红 |
|---|---|
| 把 `combinedClickable` 后再叠一次 `selectable` | T1/T2 |
| `semantics { this.selected = false }`(或整条 `semantics` 漏挂) | T4 的 true 半边 |
| `semantics { this.selected = true }`(写死) | T4 的 false 半边 |
| `revealLimit` 锚改成 ±整行宽 | T7 |
| 回弹从子 `launch` 挪回 `collect` 里直接 suspend | T7 的第二次触发 |
| `distinctUntilChanged()` 删掉 | T6/T7 的"恰好一次" |
| `confirmValueChange` 的阈值判定写坏(删掉整道门,或把 `>= thresholdPx` 写成 `>= 0f`) | T8 的 57dp 半边 —— 边界退回库默认的"过半即吸附"= `revealLimit/2` = 48dp,让出 57dp 仍然不触发(§3.10)。**⑦-b 更正**:原写"把 `positionalThreshold` 改成 `{ 0f }`",那条变异**不会变红**——这个形参实测不参与落位判定 |
| 底色改挂 `Modifier.background(…)`(§3.8 路 A) | T13 的选中半边(实测就是这条红) |
| `containerColor` 恒取 `surface`(底色不再跟 `selected`) | T13 的选中半边 |
| 删除确认的键仍取 `conversation_list_action_undo` | T14 第 3 步 |
| 交换 §8.5 矩阵两格(Performed 执行 / Dismissed 放弃) | T14 第 4、5 步 |
| 确认串里塞回 `$id` | T14 第 2 步 |

> **⑦-r3 更正(2026-10-22)**:上表里三行随 D16 出局——"回弹从子 `launch` 挪回 `collect` 里直接
> suspend"(没有回弹了)、"`distinctUntilChanged()` 删掉 → 恰好一次"(那条判据换到了推/拉两条效果上,
> 新锁见 §17.4 T24)、"把 `revealLimit` 锚改成 ±整行宽 → T7"(T7 改写)。新增的四条变异在 §17.4 末,
> 其中**最重要的一条**是顺序变异:把内容层的 `offset` 挪回 `anchoredDraggable` 之后 → T19 必红
> (§3.14 第 1 轮那个"双空"现象就是它的原样)。

### 10.5 一次性探针的处置（写票后**已经删完**，本条是给 B 的说明，不是待办）

写票期 + 2026-10-22 追加裁定回合共立过 **7 个**一次性探针(清单与实测结果见 §15.1),
全部由写票人删除,证据以本票 §3 与 §15 的文字/片段形式留存。删干净后复跑
`./gradlew :core:chatui:testDebugUnitTest --offline` = **BUILD SUCCESSFUL(exit 0)**,
`AvatarStackTest 6 / ChatAvatarSizeTest 6 / DesignTokenContractTest 5 / InitialsRuleTest 10`,
共 27 条、0 失败——即模块已回到探针之前的绿。
→ **B 不需要删它们**(树里已经没有),G9 是防回归门:交付时 `class Probe[A-Z]` 仍须零命中。
本票 §3.1 的归因矩阵因此**不可复跑**,C 若要复核根因,照 §15.1 的形状重写一次性探针即可。

**⑦-b 追加(实现期的边界探针,同样跑完即删)**:实现时按上面的口径又立过 **3 条**一次性方法
(不是 `class Probe`,G9 看不见它们,所以更要删干净):
`scratchDragBoundaryProbe`(逐档定位触发边界)、`scratchThresholdSensitivityProbe`(把 threshold
令牌换成 20dp 的敏感性对照)、`scratchMidDragBelowThreshold`(阈值以下拖到一半,背景画不画)。
读数手法 = 把观测写进 `assertEquals` 的 message,跑红后从
`core/chatui/build/test-results/testDebugUnitTest/*.xml` 的 failure message 里取
(`./gradlew :core:chatui:testDebugUnitTest --offline --tests "*ChatSwipeToRevealTest.scratch*"`)。
三条结论都记在 §3.10,方法本体已删;删完复跑本模块 = 7 条全绿(T6–T12 + T9)。

---

## 11. 门禁（交付报告须逐条贴命令与退出码；命令不接管道）

| # | 门 | 命令 |
|---|---|---|
| G1 | 模块删除彻底 | `git grep -n --untracked -E -e "include\(\":core:components\"\)" -e "project\(\":core:components\"\)" -e "dev\.bipinnatus\.messaging\.core\.components" -- app core feature build-logic '*.kts'` → 零命中 |
| G2 | m3 dismiss API 不再被 import(语法形态,避开 KDoc 里的解释性文字) | `git grep -n --untracked -E -e "^import androidx\.compose\.material3\.SwipeToDismiss" -e "^import androidx\.compose\.material3\.rememberSwipeToDismiss" -- feature/conversationlist/src/main` → 零命中 |
| G3 | 死常量声明已删(每条 `-e` 各自锚在**行首**,避开 `Dimens.kt` 里那句提到 `SwipeThreshold` 的 provenance 说明——它必须按 §7 一起改掉,但注释行不是声明) | `git grep -n --untracked -E -e "^private val SwipeThreshold" -e "^private const val SwipeStartToEnd" -e "^private const val SwipeEndToStart" -e "^internal const val SwipeLogTag" -- app core feature` → 零命中 |
| G4 | 选择器 API 不进 chatui 行(整包出局,所以不必列具名成员) | `git grep -n --untracked -E "^import androidx\.compose\.foundation\.selection\." -- core/chatui/src/main` → 零命中 |
| G5 | 行文件裸 dp 清零 | `git grep -n --untracked -E "[0-9]+(\.[0-9]+)?\.dp" -- feature/conversationlist/src/main/kotlin/dev/bipinnatus/messaging/feature/conversationlist/ConversationListScreen.kt` → 零命中 |
| G6 | 硬编码中文串与行 id 泄漏清零;zh-rCN 同批 | `git grep -n --untracked "你要删除对话" -- app core feature` → 零命中;`git grep -n --untracked -E -e "conversation_list_swipe_delete_confirm" -e "conversation_list_action_cancel" -- feature/conversationlist/src/main/res/values-zh-rCN` → **≥ 2**(两个 key 都要有中文,否则回落 en);`git grep -n --untracked "conversation_list_action_cancel" -- feature/conversationlist/src/main/res/values` → ≥ 1 |
| G7 | `swipeToDelete` 真的被**分支使用** | `git grep -n --untracked -E "if \(swipeToDelete\)" -- feature/conversationlist/src/main/kotlin/dev/bipinnatus/messaging/feature/conversationlist/ConversationListScreen.kt` → ≥ 1。**别**用裸词计数当门:今天形参 + KDoc + 注释 + 预览宿主已经有 8 处 `swipeToDelete` 字样,计数门先天绿(§3.2) |
| G8 | 净室 | `git grep -n --untracked -i "getstream" -- app core feature build-logic gradle '*.kts' '*.pro'` → 零命中 |
| G9 | 探针已删(写票期共 7 个,见 §15.1;⑦-r3 的四轮另见 G16) | `git grep -n --untracked -E "class Probe[A-Z]" -- core feature` → 零命中 |
| G10 | 真跑(**三条命令分三次执行**,退出码分别贴) | `./gradlew :core:chatui:testDebugUnitTest --offline`<br>`./gradlew :feature:conversationlist:testDebugUnitTest --offline`<br>`./gradlew :app:assembleDebug --offline` |
| G11 | **(⑦-r2 翻转,见 §16.6)**选中底色走 `Modifier.background`:行自实现之后不再有 m3 `Surface` 那层遮挡,§3.8 的路 A 成了**唯一正路**,而 `containerColor` 这个 m3 概念整体出局 | `git grep -n --untracked -E "^import androidx\.compose\.foundation\.background" -- core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatListRow.kt` → **≥ 1(原为零命中)**;`git grep -n --untracked "ListItemDefaults" -- core/chatui/src/main` → 零命中 |
| G12 | **(⑦-r2 新增)**chatui 主源不 import m3 的行/列表高层组件——D15 的可执行形式。锚写**前缀**不写成员清单:`ListItem` / `ListItemDefaults` / `ListItemColors` 乃至任何 `ListItem*` 都在禁令里 | `git grep -n --untracked -E "^import androidx\.compose\.material3\.ListItem" -- core/chatui/src/main` → 零命中 |
| G13 | **(⑦-r3 新增)**"滑动即触发"这个旧契约在交付面**一个字节都不留** | `git grep -n --untracked "onTriggered" -- app core feature` → 零命中(形参、KDoc、注释、测试全算)。这条门天生比计数门硬:旧形状连词面都不许存在 |
| G14 | **(⑦-r3 新增)**揭示态是**受控**的(D17),不是组件私有真相 | `git grep -n --untracked -E "revealed: ChatSwipeDirection\?" -- core/chatui/src/main` → ≥ 1;`git grep -n --untracked -E "revealedRow" -- feature/conversationlist/src/main` → ≥ 1 |
| G15 | **(⑦-r3 新增,⑦-r3 实现回合改写法:见 §17.10 C-15)**内容层排法确实是 `offset` 在前(D22) | `git grep -n --untracked -A1 -e ".offset { IntOffset(state.requireOffset" -- core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatSwipeToReveal.kt` → 输出里**必须**出现 `.anchoredDraggable(`(两行调个位置就当场红)。原写法 `-A8 "\.anchoredDraggable("` + "不得出现 `.offset`" **自打脸**:那段注释里正写着 §3.14 的反面例子(`….anchoredDraggable(…).offset {…}`),正确代码天然让它红——门的禁令范围没变,只是把锚从"拖拽层往下看"换成"偏移行往下看"。顺序本身的行为锁仍是 T19 |
| G16 | **(⑦-r3 新增)**一次性探针删干净(§3.14 / §3.15 那四轮,文件名 `ScratchRevealTapProbeTest.kt`) | `git grep -n --untracked -E -e "class Probe[A-Z]" -e "class ScratchRevealTapProbe" -- core feature` → 零命中;并核 `git status --short -- core/chatui/src/test` 无未跟踪的 scratch 文件 |

**表内命令一律不含竖线**(⑦-r3 更正,原先 4 条门因此是死的)。这条不是排版洁癖,是两个坑的交集:
1. markdown 表格用 `|` 分列,单元格里的竖线**必须**写成 `\|` 才不折断这一行;
2. 但 `git grep -E` 里 `\|` **不是"或",是一个字面竖线**(实测:`-E "class Probe\[A-Z\]\|ScratchRevealTapProbe"`
   对着含这两种类名的文件返回 exit 1;去掉反斜杠即 exit 0。BRE 才把 `\|` 当或,所以 §3 证据表里那些不带 `-E` 的
   `\|` 写法是活的(如 `"core\.components\|core:components"`),别照抄到 `-E` 上)。
于是"为了让表格好看而转义"= **门先天绿**:零命中门永远过,`≥ N` 门永远红。正解是把"或"从竖线挪走——
多个 `-e` 天然相或(`-E -e "A" -e "B"`),或把锚收到共同前缀(G4/G12 就是这么写的)。
**每条门要证明它能红**:把该门禁的旧形状写进 pathspec 内的一个临时 `.txt`,新命令必须 exit 0、
旧命令必须 exit 1,双向都过再删。只跑零命中那一侧,永远看不出一扇门是死的。
本轮(r3 实现回合)对**本轮新/改的两条**跑了双向(G13、G15),读数:`onTriggered` 在交付面 exit 1(零行),
把该词写进 `feature/.../gate-inversion-G13.txt` 即 exit 0(1 行),删文件后回 exit 1;G15 的 `-A1` 锚在
`ChatSwipeToReveal.kt` 上读出的下一行是 `.anchoredDraggable(`(绿),对同一命令指向一个把两行**调了个**的
临时 `.txt`(同目录 `gate-inversion-G15.txt`,用完已删)读出的下一行是 `) {`(红)。G15 这一对证明它确实有判别力,
而不是只"在正确代码上碰巧 exit 0"——那正是 C-15 的失效形状。
收成"整包 / 整族"的两条(G4 `…foundation.selection.` 前缀、G12 `…material3.ListItem` 前缀)
禁令**比成员清单更宽**,这是有意的(选择器包与 `ListItem*` 全族本就该出局),并已对真实交付面复跑:
今天各自 exit 1(零命中),不是把 r2 已交付的代码判红。反例记在 ③ 的门禁表:那里的圆角门复活后
当场命中 6 行,变严的那一半属于 ③ 自己要在交付前裁的事。

**⑦-r4 复跑读数**(两处修法 + 两条新锁落地之后,同一批命令逐条重跑,不带管道):
G1/G2/G3/G4/G5/G6a/G8/G9 → `EXIT=1`(零命中门,过);G6b/G6c/G7 → `EXIT=0`(`≥ N` 门,过);
G11a ≥1 命中(`ChatListRow.kt` 的 `import …foundation.background`)、G11b/G12/G13 → `EXIT=1`;
G14a/G14b → `EXIT=0`;G15 的 `-A1` 读出下一行仍是 `.anchoredDraggable(`(绿);
G16a → `EXIT=1`,G16b(`git status --short -- core/chatui/src/test`)只剩两个**已跟踪**测试文件的 `M`,
无未跟踪 scratch。G10 三条 `./gradlew` 各一次 `EXIT=0`(`:core:chatui:testDebugUnitTest`、
`:feature:conversationlist:testDebugUnitTest`、`:app:assembleDebug`,都带 `--rerun`,不是 UP-TO-DATE)。
G13 的零命中面本轮**重新有意义**:`ChatSwipeToReveal.kt` 的 KDoc 在 r4 里被改写过一次,
`onTriggered` 仍然一个字节都没有。两条新锁的红/绿双向数据在 §18.4。

G10 的措辞变更(重要):`ConversationListScreenTest.longClickTogglesSelection` 不再是
"唯一被允许的既有失败"——⑦ 之后两条 feature 测试**必须全绿**。

---

## 12. 预期行为/视觉变更白名单（超出即超纲）

| # | 变更 | 性质 |
|---|---|---|
| W1 | 长按行不再直接翻选,而是弹浮层,首项"多选"翻选 | 交互变更(D7,①§9.1 登记的契约) |
| W2 | `swipeToDelete == false` 时右滑 = 归档(今天右滑 = 删除) | 行为变更(D6,偏好接回) |
| W3 | 删除确认文案换成无占位符的资源串,不再内嵌会话 id,且**措辞按行为重写**(键"撤销"→"取消",正文由疑问句改成"将删除…点取消可保留");两条分支的动作**逐字等价**于现网 `if (Performed) onUndo else onExecute` | 文案变更(D9 + **D13**);执行语义**不变**,由 T14 的第 4、5 步锁死 |
| W4 | 删除侧滑背景色 `Color.Red` → `colorScheme.error` | 视觉变更(D10) |
| W5 | 删掉行上那句 `indication(indication = null, …)`,点击波纹是否变化**未实测** | 待真机确认;若变红/变绿都算在 W5 范围内,但要写进交付报告 |
| W6 | 手势从"整行划出屏"改成"行最多让出 96dp ~~并自动回弹~~" | 交互变更(G-C,本票目的本身)。**⑦-r3:"自动回弹"这半被 W11 取代**,驻留才是今天的形状 |
| W7 | 选中行**新增底色** `colorScheme.surfaceVariant`(以前选中一个像素都不变) | **视觉变更**(用户 2026-10-22 裁 R-2 = 用底色;画法与实测落点见 §3.8/D11,T13 锁像素) |
| W8 | ~~未选中行的底色**不变**~~ | **⑦-r2 作废**(§16.7):行换自实现布局之后**行高必变**(从 m3 的 56/72/88 档换成本仓 64dp 基线),这条整体不成立。仍然成立的那一半是**颜色**:`T13` 的未选半边继续锁 `colorScheme.surface`,一字未改 |
| W9 | 删掉 trailing `Column` 上的 `Modifier.weight(1f)` —— §8.1 "内容一个不改" 的唯一例外 | **不变**(§3.11:自定义 `Layout` 不读 weight 节点,全图像素锁在 `ChatListRowTest`;实现换成 §16.4 之后该条(T18)仍绿) |
| W10 | **(⑦-r2 新增)**行几何变更:行高走 `MessagingRow.minHeight`(64dp 基线,44dp 头像行实测 68dp)、尾列从"包裹居中"改成"撑满上下内缩"(时间戳置顶 + 徽标置底)、`Arrangement.SpaceBetween` 自此**真的生效** | **视觉变更**(用户 2026-10-22 追加裁 D15 + §16.3 三条裁定);硬锁 = T16/T17 |
| W11 | ~~W6 的"并自动回弹"~~ → **(⑦-r3 翻转)** 滑到揭示位后行**停在让位态**,直到点动作格 / 反手一划 / 点正文 / 别行开;`onTriggered` 与自动回弹整体出局,改由动作格 `onClick` 执行 | **交互变更**(D16,用户原话"最终实现的却是 m3 的双侧滑动即触发 action");W6 剩下的那一半("行最多让出 96dp,永不整行划出屏")**不变** |
| W12 | 揭示态下**点正文不再进入会话**,只把行收回;连带开着时**长按也没有接收者**,浮层不弹 | **行为变更**(D19,用户裁"只收回,不进会话");锁 = T21 / T21b。浮层入口仍然只有"静置态长按"一条(D7 的契约没被削弱) |
| W13 | 一侧两个动作时,揭示带拆成**两格各 48dp**、图标各自居中(不再按 `backgroundPadding` 内缩) | **视觉变更**(D18/D20);单动作路径**维持今天外观**,所以 §3.12/T15 那条回归锁一字不改。本票调用点仍每侧 1 个动作 ⇒ 现网像素**不变**,只有 chatui 的测试会走到双格形状 |
| W14 | 同屏至多一行处于揭示态(Screen 持 `Pair<id, 方向>?`) | **交互变更**(D17);多选态进入前 Screen 主动清空揭示态(§17.5),与 §5.3 I-4 的"选中行不可能处于揭示态"同构 |

---

## 13. 明确不做 + 后续登记

### 13.1 依赖面：本票**零新增依赖**（作废 ① 的一处预判）

- chatui:`ChatSwipeAction(icon: ImageVector)` 让图标由调用方传 →
  `:core:chatui` 继续只用已在位的 `material-icons-core`(而且本票不新增任何图标引用),
  `foundation`/`material3`/`ui` 全部经 `messaging.compose` 已在。
- feature:`material-icons-extended` 已在位(`Checklist`/`Archive`/`Unarchive`/`Delete` 都够用)。
- 于是 ① §8/S4 与 `docs/spec/README.md` 里"⑦ 引入 `material-icons-extended` 到 chatui"
  这句预判**作废**,写票人在 `docs/spec/README.md` 同步改掉。

### 13.2 登记（本票不做，各自需要用户裁或独立票）

- **R-1** ~~删除确认的按钮措辞,属产品裁~~ **已裁(2026-10-22:"根据行为修改")** →
  D13 + §8.3 的新串 + §8.5 的键名,锁在 T14。**留下的尾巴**:交互本身没变,仍是
  "放着不动 = 真删除",没有改成对话框、也没有二次确认 —— 若要改成显式确认,那是交互与
  数据面的另一次裁定,不在 ⑦。
- **R-2** ~~选中态视觉(底色 / 勾选框 / 描边)三选一,属产品裁~~ **已裁(2026-10-22:"用底色")** →
  D11 + §5.2,锁在 T13。勾选框与描边两个方案作废。**留下的尾巴**:深浅是
  `surfaceVariant`(与 §6.2 的揭示底色错开);换色只改 §5.2 那一行,T13 的两个色值跟着换。
- **R-3** RTL 镜像:⑦ 保持与今天一致的裸像素语义,阿语/希伯来语下"右滑=删除"仍是屏幕右滑。
  要真镜像得同时翻 `contentAlignment`、锚符号与 `ChatSwipeDirection` 的含义,独立小票。
- **R-4** ③ 的气泡浮层与本页 `SheetItem` 可能形状相同,但**不要现在抽公共组件**:
  等 ③ 落地看第二个真实形状再说(避免投机抽象)。
- **R-5** ~~`ChatSwipeToReveal` 的 `state` 未外提:将来若需要"滑开状态下展开更多动作",
  再讨论 hoisting。⑦ 不做。~~ **已裁(2026-10-22 ⑦-r3:"揭示态外提到 Screen")** → D17 + §17.2/§17.3,
  锁在 T6/T24/T25。**留下的尾巴**:外提的是**揭示态**,不是 `AnchoredDraggableState` 本身
  (那只 state 仍在组件内,Screen 只见 `ChatSwipeDirection?`)——要真的把 engine state 交出去,
  得先把 `RevealValue` 从 file-private 提上来,而 §17.2 的受控形状已经够表达互斥与驻留了。
- **R-7** **滚出屏幕再滚回之后的揭示态**:`LazyColumn` 回收行 → 组合被销毁,而 Screen 手里的
  `revealedRow` 还在 ⇒ 滚回来时拉 Effect(§17.3 第 4 段)会把它**重新滑开**。
  这条路径 ⑦-r3 **没有实测**(探针那一版量的是**局部状态**,结论是"滚回来就关了"——见 D17 的读数;
  外提之后 Screen 仍握着 id,理论上会**重新滑开**,但没测过就别当成结论)。
  实现期用一次性探针量一次(`--tests "*Scratch*Recycle*"`,跑完即删),然后在两个里面选一个钉死:
  保留"回来还开着",或在滚动事件里清 `revealedRow`。**不要**两头都写。
  **⑦-r4 补记**:D23 之后这一条的**机制**变了(重进视口的那一行不再推首帧 `null`),
  预测随之翻成"回来还开着",但**仍未实测**——读数与理由见 §18.6,本节原文不改。
- **R-8** 一侧 **≥3 个动作**不做:现令牌 `revealLimit = 96dp == 2 × actionCell(48dp)`,三格就撞
  不变式(§17.6),要么改令牌要么改成可横滑——都是另一次裁定。
- **R-9** 揭示格的**无障碍面**只量到语义层(§3.14 第 1 轮:`assertHasClickAction()` 在合并树与
  未合并树都过)。TalkBack 怎么念"让位中的行 + 背后的动作格"、shield 那层要不要 `mergeDescendants`
  或 `hideFromAccessibility`,**未实测**,独立小票。
- **R-6** 阈值以内的拖拽途中背景**不画**(§3.10 第 3 条实测,是阈值门 `confirmValueChange`
  的连带后果)。要换成"露多少画多少",得把 §6.2 背景层的判据从 `state.targetValue` 换成
  `state.requireOffset()` —— 视觉裁定,需要用户点头,⑦ 按规格原形状交付。
- **R-10**(⑦-r4 登记)**单动作揭示格边缘那 24dp 画了却点不到**。形状来自 `ChatSwipeToReveal.kt` 单动作那一支的 modifier 链顺序:
  `.matchParentSize().background(…).padding(horizontal = MessagingSwipe.backgroundPadding).clickable(…)`
  —— `padding` 在 `clickable` **之前**,所以 clickable 拿的是**扣掉两端 24dp 之后**的那一片,
  而行缘那 24dp 仍被底色画着(底色在 `padding` 之前)。右侧揭示时让出来的 96dp 里,最外面 24dp
  是"看得见、点不动"的死区(§18.2 的采样列距缘 36dp 正好避开它,所以交付测试全绿看不见这条)。
  **未实测**(推导自链顺序,没有一条锁打在那一列上)。要修是 `background` 与 `padding` 换序、
  还是格宽改成 `revealLimit`,属视觉 + 命中区裁定。
- **R-11**(⑦-r4 登记)**G8 净室门的盲区**:门锚 `-i "getstream"`,而 `structure:stream` 这个
  provenance 标签和 `Dimens.kt` 里"Stream 式新基线"那类字样(活锚片段:`provenance = \`us\`(⑦-r2 追加裁定"Stream 式新基线":水平 16)`)
  都不含 `getstream`,一概不进门。这些字样按 §14 的读法是**结构引用**(允许的),但"允许"目前只写在
  散文里,门与字样之间没有一条可执行的约定;要不要把裸 `stream` 收进 G8、以及 docs/ 要不要进
  门禁 pathspec(今天只有 app/core/feature/build-logic/gradle/*.kts/*.pro),需要用户裁。
- **R-12**(⑦-r4 登记)**旧 upstream 的 `file.java:NNN` 锚一族是死的**:`AbstractConversationListActivity.java`
  不在工作区(`git ls-files "*AbstractConversationListActivity*"` 零命中,
  `src/com/android/messaging/ui/conversationlist/` 目录不存在),而这一族锚在
  `ConversationListScreen` / `ConversationListViewModel` / 两个测试文件里还有多处
  (`ConversationListItemView:237-238` 是同族的另一例)。AGENTS.md 常见坑 7 定的规矩是
  "provenance 证据 = 可 grep 的字面片段 + 文件名,**绝不写行号**",按这条它们全失实;
  但它们引用的本来就是**已删除的上游文件**,行号在 git 历史里查得到。两个选择:
  ①全仓一次性换成 `git log --diff-filter=D -- '*AbstractConversationListActivity.java'` 可查的写法;
  ②在 AGENTS.md 里承认"upstream 历史锚"是**例外约定**并写清核验命令。⑦-r4 只把 §18.5 C-18
  那一处换掉,余下不动(独立小票,避免混进交互票做大范围注释改写)。

---

## 14. Inspiration (clean-room)

本票借鉴的是**交互结构**,不是代码:目标形态是"行原地让出一点、背景动作从边缘揭示、
松手回弹",以及"长按行给一个动作浮层、首项接多选"。实现全部走本仓已解析的
`androidx.compose.foundation` 1.12.1 公开 API(`AnchoredDraggableState` /
`DraggableAnchors` / `anchoredDraggable` / `AnchoredDraggableDefaults.flingBehavior`)
与自己写的回弹逻辑;未复制、未移植、未改名引用上游 Stream Chat Android 的任何
源码、类名、函数名、资源名、字符串字面量或包名;`revealLimit = 96.dp` 是按本仓令牌
算术推出来的(`backgroundPadding + iconSize + 余量`),不是读上游常量。

⑦-r2(§16)把行改成自实现之后,这条判据**不松反紧**:用户说的"参考 stream 这边样式自己实现"
读作**样式意图**(水平 16 / 垂直 12 / minHeight 64 与"时间戳置顶、徽标置底")——数值来自用户
当场给的基线与本仓 `MessagingSpacing` 已在位的档位,`MessagingRow.slotGap` 那一档沿用 m3 1.4.0
的观感并已按 ① R12 标注为仓库外默认值。上游仓库的源码、类名、文件、常量一个都没读、没搬、没引用。

⑦-r3(§17)同样只借**交互结构**:"滑开驻留 + 点图标才执行 + 点正文只收回"是任何邮件/短信类
列表都有的通用手势语法,不是某个上游的实现细节。本票的所有形状都长在本仓已解析的
`androidx.compose.foundation` 1.12.1 公开 API 上(`anchoredDraggable` / `offset` /
`matchParentSize` / `clickable`),三段 modifier 链的次序是**自己测出来的**(§3.14/§3.15),
`actionCell = 48.dp` 是从本仓 `revealLimit` 与 `iconSize` 的算术推出来的(§17.6)。
上游的源码、类名、函数名、资源名、常量、包名依旧一个都没读、没搬、没引用;
门 **G8** 的净室 grep 在 r3 之后仍须零命中。

---

## 15. 附录：写票期一次性探针的留存（写票后已删除，实测形状留在本票）

### 15.1 探针清单

| 文件(均 `core/chatui/src/test/kotlin/dev/bipinnatus/messaging/core/chatui/`) | 目的 | 实测结果 |
|---|---|---|
| `ProbeLongClickAttributionTest.kt` | §3.1 的 2×2 矩阵 | `tests="4" failures="2"`(两条红都是叠 `selectable` 的组合) |
| `ProbeSheetAndAnchoredDraggableTest.kt` | §3.6 的四条:Dialog 可达 / 锚定 settle / 恰好一次 + 回弹 / 拖拽途中揭示 | `tests="4" failures="0"`(修正手势目标与回弹时序后) |
| `ProbeApiSurface.kt` | §3.5 的 API 形状裁决 | 编译门:`EXIT=0`(`rtlAware` 那一行删除后);失败信息原文见 §3.5 |
| `ProbeSelectedFillTest.kt` | §3.8:选中底色两条路 + `captureToImage` 可用性 | `tests="4" failures="1"`——**红的那条就是结论**(路 A `Modifier.background` 被 Surface 的不透明 container 盖掉) |
| `ProbeSnackbarTest.kt` | §3.9-1/2:Indefinite 的正文与动作键可断言、`dismiss()` 可观测 | `tests="2" failures="0"` |
| `ProbeSnackbarDismissFromOutsideTest.kt` | §3.9-3:host 藏在内部时,外部 `performTouchInput { swipeRight() }` 能否划走 | `tests="2" failures="2"`(`ComposeTimeoutException`)→ 催生 **D14** |
| `ProbeSnackbarDismissGestureTest.kt` | §3.9-3:换 `performGesture { swipeRight() }`(正文节点 / host tag 节点两种目标) | `tests="2" failures="2"`(同超时;另实测 `GestureScope` **没有** `swipeEnd`)→ 坐实 **D14** |
| `ScratchRevealTapProbeTest.kt`(**⑦-r3,四轮迭代同一个文件**) | §3.14 揭示格点不到的归因 + §3.15 shield 层的三条可测面 | 第 1 轮红在"bandTaps/bodyTaps 双空";第 2 轮把"语义有 `OnClick`""单点送得到""右缘确实画着"三条量绿;第 3 轮换 `offset` 前置后 **`tests="10" failures="0"`**;第 4 轮 `tests="7" failures="1"`(唯一那条红是探针自己的缺陷,§3.15 末行)→ 催生 **D16/D19/D22** |

### 15.2 已验证的实现骨架（`ChatSwipeToReveal` 的核心 12 行，探针实测形状，非示例伪码）

> **⑦-r3 更正(2026-10-22)**:下面 `AnchoredDraggableState` 那半段仍然逐字生效(锚点、初值、
> `DraggableAnchors` 的符号都不动),但两处已过期:① `AnchoredDraggableDefaults.flingBehavior`
> 那三行实测**是死的**(§3.10,§6.3 第 3 步已划掉),② 末句"`anchoredDraggable → offset` modifier
> 顺序"实测**反了**,交付形状与正确顺序在 **§17.3**(D22 / §3.14)。这段留着是因为它记的是写票当时
> 真跑通的那 12 行,删掉就等于把 §3.10 那条更正的对照物扔了。

```kotlin
val state = remember {
    AnchoredDraggableState(
        initialValue = RevealValue.None,
        anchors = DraggableAnchors {
            RevealValue.StartToEnd at limitPx
            RevealValue.None at 0f
            RevealValue.EndToStart at -limitPx
        },
    )
}
val fling = AnchoredDraggableDefaults.flingBehavior(
    state = state,
    positionalThreshold = { thresholdPx },
)
```
配 §6.4 的收集器与 §6.2 的 `anchoredDraggable → offset` modifier 顺序,即
`probe_revealFiresOncePerSwipeAndSpringsBack` 实测通过的完整链路。

### 15.3 已验证的手势形状（T8 / T11 照此写，别猜 API）

```kotlin
// 探针 D 实测通过的形状:按住未抬 = 行跟手平移 + 背景已揭示 + 回调未发。
compose.onNodeWithTag("probe-row").performTouchInput {      // 满宽节点!见 §3.6-2
    down(center)
    moveTo(position = Offset(center.x - width * 0.6f, center.y))
}
compose.waitForIdle()
// 此处断言:state.offset ≈ -revealPx、该侧背景节点 assertExists()、fired 为空
compose.onNodeWithTag("probe-row").performTouchInput { up() }
compose.waitUntil("release must fire exactly once") { fired.size == 1 }
```
- `width` / `center` 来自 `InjectionScope`;`toPx()` 也能在此直接用,因为
  `InjectionScope : Density`。**没有 `size` 属性**(踩过)。
- T8 要控距离就把 `width * 0.6f` 换成"**slop + 55.dp.toPx()** / slop + 57.dp.toPx()"
  (阈值两侧),`up()` 之后才该看到触发。**⑦-b 实测**:起手那段
  `LocalViewConfiguration.current.touchSlop`(本环境 16.0)被 draggable 吃掉、不计入让出量,
  所以"让出 55dp"要让指针走 71dp;交付把它收成一个私有 helper `yieldContentLeftBy(yield: Dp)`,
  slop 在 composition 里读进测试字段,不写死(§3.10)。
- 探针里 `fired` 是测试方法本地的 `mutableListOf` + 组合物里 `collect { fired += it }`,
  交付版测试请换 `mutableStateListOf` 或直接断言 mock 回调次数,别把可变列表漏进 composition。

### 15.4 已验证的像素与反馈形状（T13 / T14 照此写，别猜 API）

```kotlin
// T13(§3.8 实测通过):类上必须 @GraphicsMode(NATIVE);一次 setContent,selected 用状态驱动。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatListRowTest {
    @Test
    fun selectedRowPaintsContainerColor() {
        val selected = mutableStateOf(false)
        var expectedOn = Color.Unspecified
        var expectedOff = Color.Unspecified
        compose.setContent {
            expectedOn = MaterialTheme.colorScheme.surfaceVariant
            expectedOff = MaterialTheme.colorScheme.surface
            ChatListRow(
                onClick = {},
                selected = selected.value,
                modifier = Modifier.fillMaxWidth().testTag("row"),
                headlineContent = { Text("row") },
            )
        }
        compose.waitForIdle()
        fun sample(): Int {
            val bmp = compose.onNodeWithTag("row").captureToImage().asAndroidBitmap()
            return bmp.getPixel(bmp.width - 2, bmp.height / 2)   // 行右侧空白,不打文字
        }
        assertEquals(expectedOff.toArgb(), sample())   // 未选中 = 今天的 surface(W8 作废后的颜色半边)
        selected.value = true
        compose.waitForIdle()
        assertEquals(expectedOn.toArgb(), sample())    // 选中 = surfaceVariant(D11)
    }
}
```
- `asAndroidBitmap()`,**不是** `toBitmap()`(§3.8 的编译错)。
- 色值从 composition 里取、不写死十六进制 —— 深浅两套备用 scheme 与设备动态色下都成立。
- 局部 `fun sample()` 写在测试方法里就够,别为这个抽测试工具类。

```kotlin
// T14(§3.9 实测通过):host 由测试持有(D14),两条分支都能直接驱动。
val host = SnackbarHostState()
setContent(snackbarHostState = host, onSwipeDelete = { id, _ -> deleted = id }, …)
compose.onNodeWithText(confirmText).assertExists()   // Indefinite:waitForIdle() 后即命中,不推主时钟
compose.onNodeWithText("取消").performClick()          // Performed → deleted 仍为 null
// …第二次右滑之后:
host.currentSnackbarData?.dismiss()                    // Dismissed → deleted == "1"
compose.waitUntil("dismiss must execute delete") { deleted != null }
```
- **不要**试图从外部把 snackbar 划走:正文节点 / host tag 节点 × `performTouchInput` /
  `performGesture` 四种打法实测全部 `ComposeTimeoutException`(§3.9-3)。这就是 D14 存在的全部理由。
- `performGesture` / `GestureScope.swipeRight` 在 ui-test 1.12.1 **已弃用**,且
  `GestureScope` 里没有 `swipeEnd` —— 手势一律用 `performTouchInput`。

---

## 16. 追加裁定 ⑦-r2(2026-10-22):行去 m3 化

### 16.0 裁定原文与取代范围

用户两条反馈同批到达(原文):

1. 「侧滑按钮未填充 parent 高度并且 icon 未居中。」→ 证据 §3.12,回归锁 §10.2 T15。
2. 「ListItem 说过参考 stream 这边样式自己实现,不要基于 m3 库的,一方面 m3 布局不能实现一些功能,
   另一方面 m3 库频繁改动设计。」→ **D15**,实现契约 §16.4。

追问之后落定的三条视觉/几何裁定(同一天,逐项选定的选项原文):

- 尾列 = **时间戳置顶 + 徽标置底(撑满行高)**;
- 几何基线 = **Stream 式新基线:水平 16 / 垂直 12 / minHeight 64**;
- 摘要行数 = **维持现网:已读 1 行、未读 2 行**(§8.1 那句 `maxLines = if (item.isRead) 1 else 2` 不动)。

| 被取代的东西 | 原节 | 现在的落点 |
|---|---|---|
| `ChatListRow` 的实现体 | §5.2 | §16.4 |
| 选中底色的**画法**(`containerColor` 那条) | §3.8 结论、G11 | §16.4 + §16.6(G11 翻转、G12 新增) |
| "尾列 `SpaceBetween` 是否有效不在本票裁定范围" | §3.11 末句 | §16.1 + §16.3(裁:撑满行高) |
| "未选中行像素不变" | §12 W8 | §12 W10(W8 作废) |
| 行的测试规格 | §10.1 | §10.1 + §16.5(T16/T17/T18) |
| 令牌面 | §7 | §7 + §16.3(`MessagingRow`) |

**原节文本一律保留**,只加"已被 §16 取代"的指针(仓库惯例:规格是决策史,不是当下快照;
§3.8/§3.11 那两条实测红样是 D15 的证据,删掉就等于把理由扔了)。

### 16.1 动机一:m3 那一层给不了尾列的整高(实测)

`ListItem.kt`(material3 1.4.0)给 trailing 的是 **`paddedLooseConstraints`**(高度宽松),
而 `Arrangement.SpaceBetween` 在没有多余空间时等于没写。交付前 T17 的实测红样就是这个:

```
first trailing item must hug the top inset expected:<-65536> but was:<-67585>
```

`-67585` = `0xFFFEF7FF` = m3 浅色 `surface`,即**容器底色穿过去了**——首格没贴到上内缩,
整个尾列是包裹后垂直居中的一团。要改这个形状,m3 的 measure policy 是它的私有代码,本仓动不了。

### 16.2 动机二:m3 的档位是它的设计资产,会漂

`tokens/ListTokens.kt` 里 `ListItemOneLineContainerHeight = 56.0.dp` /
`ListItemTwoLineContainerHeight = 72.0.dp` / `ListItemThreeLineContainerHeight = 88.0.dp`,
`ListItemVerticalPadding = 8.dp`(三行才 12dp),`ListItemStartPadding`/`ListItemEndPadding = 16.dp`
——**全是 m3 的私有常量**。升级一次 m3,行高与内缩就跟着变,而不会有人来问本仓。
交付前 T16 的实测红样就是这条:

```
row height must equal MessagingRow.minHeight expected:<64> but was:<56>
```

自实现之后,行的每一个 dp 都在 `Dimens.kt` 里有名有姓(§16.3),m3 漂它的。
注意这与 §2 不冲突:② 定的"槽位名沿用 m3 `ListItem`"是 **API 命名**契约,不是实现依赖。

### 16.3 新几何基线(令牌)

`:core:designsystem` `Dimens.kt` 新增一档 `MessagingRow`(四个值,契约测试
`DesignTokenContractTest.row geometry scale is 16 12 64 16`):

| 令牌 | 值 | provenance |
|---|---|---|
| `horizontalPadding` | `MessagingSpacing.l` = 16dp | `us`(⑦-r2 裁定"水平 16") |
| `verticalPadding` | `MessagingSpacing.m` = 12dp | `us`(同上"垂直 12") |
| `minHeight` | `64.dp` | `us`(同上"minHeight 64",取代 m3 按行数分档) |
| `slotGap` | `MessagingSpacing.l` = 16dp | `m3-default`(1.4.0 的 `LeadingContentEndPadding` / `TrailingContentStartPadding` 都是 16dp,即换实现**之前**行里的观感;仓库外默认值,理由见 ① 的裁决 R12) |

排版算法(逐字在 `ChatListRow.kt`,这里只给形状):

- `inner = max(leading高, body高, 尾列期望高, minHeight − 2×verticalPadding)`,再 `0` 兜底;
- `行高 = inner + 2×verticalPadding`,然后才 `coerceIn(constraints.minHeight, maxHeight)`;
  所以令牌说的是行**高**,而算法是"内缩 + 内容":44dp 头像的行 = `44 + 24 = 68dp`,单行标题的行 = 64dp;
- `leading` 与 `body`(标题在上、摘要在下的一列)在 `inner` 内**垂直居中**;
- `trailing` **固定成 `inner` 高**、贴上下内缩放置 → 调用点的 `SpaceBetween` 从此真的摊得开;
- body 的可用宽 = 行宽 − 左右内缩 − leading 宽 − 尾列宽 − 两条 `slotGap`(所以尾列必须先量一次拿宽)。

摘要行数策略不动(§16.0 第三条):`maxLines` 仍由 `isRead` 决定,1 行 / 2 行。

### 16.4 实现契约(取代 §5.2)

```kotlin
SubcomposeLayout(
    modifier = modifier
        .background(containerColor)                     // 取代 ListItemDefaults.colors(containerColor=…)
        .combinedClickable(onClick = onClick, onLongClick = onLongClick, role = Role.Button)
        .semantics { this.selected = selected },
) { constraints -> /* 四个槽:LeadingSlot / BodySlot / TrailingMeasureSlot / TrailingFillSlot */ }
```

- **引擎用 `SubcomposeLayout`,不用 `Layout`**:尾列要量两次(先取宽、再按最终 `inner` 撑高),
  而 ui 1.12.1 里同一 `Measurable` 第二次 `measure()` 直接抛 `IllegalStateException`(§3.13)。
  四个 slotId 是 file-private `object`,跨测量稳定。代价记账:尾列每次测量被子组合两遍。
- 底色走 **`Modifier.background`**(§3.8 那条"会被盖住"是 m3 `Surface` 的性质,现在没有那层)
  → 门 **G11 翻转**、新增门 **G12**(§16.6)。
- §5.2 的其余结论**一条不改**,因为它们与本层无关:`combinedClickable` 的 `onLongClick` 可空形参
  不写第二条分支;`semantics { this.selected = selected }` 里的 `this.` 不能省(**理由已在 ③ 翻案**:
  省掉后赋值目标按词法作用域绑到同名形参,编译报 `'val' cannot be reassigned`,而不是"自赋值能编译、
  由 T4 的 false 半边杀";T4 两半边照旧要,它们杀"写死");G4 那两条 selector import 仍零命中;§5.3 的 I-1…I-4 四条不变式原样生效。
- `content` 侧不再有"发射顺序 = 索引顺序"的隐式约定(每槽独立子组合),空槽 `subcompose` 返回空表,
  `firstOrNull()` 即"这个槽没东西"。

### 16.5 测试追加(§10.1 表的续行)

| # | 断言 | 为什么必须存在 |
|---|---|---|
| T16 | 行**高** == `MessagingRow.minHeight`(像素等式);容器色采样落在 `y=1` 与右下角;leading 块落在 `h/2` | 几何基线的唯一硬锁。三个期望值都由 `readRowMetrics()` **从被测 composition 里读**(令牌 × `LocalDensity`,色取 `colorScheme.surface`),不是测试侧写死的像素——改令牌不用改测试,而 Layout 没照令牌排版就红 |
| T17 | 尾列两格(`Arrangement.SpaceBetween`)分别落在 `verticalPadding + 5` 与 `行高 − verticalPadding − 5` | **D15 的可执行理由**:尾列必须拿到整高。m3 实现下这条红(量到容器色,§16.1) |
| T18 | (= §3.11 那条 `weightModifierOnSlotContentChangesNoPixels`,全图像素相等) | 契约原样保留;"自定义 Layout"从 m3 的那份换成本仓这一份,所以它现在是**本仓**不读 weight 的锁 |

`ChatListRowTest` 交付后 9 条(T1–T5、T13、T16–T18)全绿;红→绿的中间态记在 §3.13
(两条 `IllegalStateException`)与 §16.1/§16.2 的两条红样里。

### 16.6 门禁翻转 + 新增

见 §11 表内 **G11(翻转:现在要求 `import …foundation.background` ≥ 1)** 与
**G12(新增:`core/chatui/src/main` 不得 import `androidx.compose.material3.ListItem*`,零命中)**。
G1–G10 一条不动,G10 仍是三条命令分三次跑。

### 16.7 白名单翻转

见 §12:**W8 作废**(行高必变;仍然成立的一半是**颜色**,`T13` 未选半边仍锁 `colorScheme.surface`),
**W10 新增**(行几何与尾列排布的视觉变更),W9 保持。

### 16.8 净室与"参考 stream"的读法

见 §14 末段:自实现之后判据不松反紧——样式意图由用户当场给(16/12/64 + 置顶/置底),
上游源码、类名、资源名、常量一个都没读、没搬、没引用。

---

## 17. 追加裁定 ⑦-r3(2026-10-22):侧滑改成 reveal-then-tap

### 17.0 裁定原文与取代范围

用户原话(本轮的起点,一条):

> 「除此之外还有滑动行为与预期不一致的问题,要求像 stream 这边的滑动样式,
> 最终实现的却是 m3 的双侧滑动即触发 action。」

追问之后落定的六条裁定(同一天,逐项选定的选项原文):

- 揭示态 = **外提到 Screen**(受控权威,同屏互斥);
- 点了删除图标之后 = **保留**那道 `Indefinite` 确认条;
- 一次滑出 = **支持每侧 1–2 个动作**;
- 审计里那 6 条纯文档/注释失实 = **并进 r3** 一起清(清单 §17.10);
- 揭示态下点正文 = **"只收回,不进会话"**;
- 一侧只有一个动作时 = **"维持今天外观"**(底色铺满整条 + 图标距行缘 24dp 内缩)。

| 被取代的东西 | 原节 | 现在的落点 |
|---|---|---|
| 触发模型(停稳即回调 + 自动回弹) | D4、§6.4、§15.2 末句 | D16 + §17.3 |
| `ChatSwipeToReveal` 的公开契约 | §6.1 | §17.2 |
| 组件结构与三段 modifier 链 | §6.2、§6.3 第 4–5 步 | §17.3(顺序另见 D22/§3.14) |
| 令牌面 | §7 | §7 + §17.6(`actionCell`) |
| `ChatSwipeToReveal` 的测试表 | §10.2 整表 | §17.4 |
| feature 侧"滑一下即执行"的测试手法 | §10.3 | §17.5(两段式) |
| §10.4 变异表的三行 | 回弹 / `distinctUntilChanged` / T7 | §17.4 末 |
| "state 未外提"这条登记 | §13.2 R-5 | 已裁 → D17 |
| W6 的"自动回弹"那一半、"点正文进取会话" | §12 W6 | W11、W12 |

**原节文本一律保留**,只加更正块/指针(§16.0 立的那条仓库惯例同样管本节:规格是决策史)。

### 17.1 这次是**规格自己裁错**,不是实现方跑偏

归因要写清楚,否则下一轮还会踩:

1. ⑦ 的目标 G-C 写的是"reveal-in-place(原地处揭示 + 回弹)",而 D4 把"揭示"和"执行"**焊在同一个
   时刻**(停稳 → 回调 → 回弹)。于是交付出来的交互逐字符合 §6.4,却与"像 stream 那样的滑动样式"
   无关——那类样式的承重面正是**驻留**:滑开→看见动作→点一下才执行。
2. 实现方 B 没有任何偏离:它照 §6.1/§6.4 写的,§12 W6 也把"自动回弹"当预期变更登进白名单了。
3. 本票那两轮审计(Standards + Spec)也没抓到它,因为它**发生在契约层**——两轴都在问
   "代码对不对得起规格",而这次是"规格对不对得起需求"。**已经**记进 `docs/spec/README.md`
   的"⑦-r3 写票期追加"一节:**触发时刻(松手即执行 / 驻留后点执行)是产品级契约,必须写进决定表
   并单独向用户确认一次**,它不属于"视觉微调"那一档。
4. 顺带把 §6.3 第 5 步那句"两种顺序的命中区差异本票未实测,不要顺手试另一种排法"记为**写票缺陷**:
   把一个必错的顺序标成了"未验证但安全"(§3.14)。

### 17.2 新公开契约(取代 §6.1)

```kotlin
/** 一次滑动的方向:StartToEnd = 向右(+x),EndToStart = 向左(-x)。裸像素,不随 RTL 翻转(§3.4)。 */
enum class ChatSwipeDirection { StartToEnd, EndToStart }

/** 一侧的一个动作:外观 + **它自己的**点击回调(D16)。 */
@Immutable
data class ChatSwipeAction(
    val icon: ImageVector,
    val onClick: () -> Unit,
    val backgroundColor: Color,
    val contentDescription: String? = null,
)

@Composable
fun ChatSwipeToReveal(
    startToEndActions: List<ChatSwipeAction>,
    endToStartActions: List<ChatSwipeAction>,
    revealLimit: Dp,
    threshold: Dp,
    revealed: ChatSwipeDirection?,
    onRevealedChange: (ChatSwipeDirection?) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
)
```

- `ChatSwipeAction.onClick` 是**必填**,且插在 `backgroundColor` **之前**:旧的
  `ChatSwipeAction(Icons.Default.Delete, MaterialTheme.colorScheme.error)` 那种**位置实参**写法
  当场**编译不过**(第二个实参是 `Color`,而新第二形参是 `() -> Unit`)——要的正是这个结果:
  编译错比静默换义好。→ 交付面所有构造点一律改用**命名实参**。
- 两侧列表的不变式 `1 <= size <= 2`(D18)。**代码里不写 `require`、不写 0 的分支**:空表 = 那一格
  都不画,行照样能滑开——那是调用点的 bug,不是组件要兜的场景(不做投机防御)。
- `revealed` / `onRevealedChange` **不给默认值**:给了就等于留一条"组件自己持真相"的后路,
  与 D17 直接冲突。
- `revealLimit` / `threshold` 继续**无默认值**,调用点点名 `MessagingSwipe.*`(P1/D3,一字不改)。
- 内部状态值类型仍 file-private:`private enum class RevealValue { StartToEnd, None, EndToStart }`。
- **双动作的读序是规格定义**(不是实测结论):`actions[0]` = **离静置内容最近**的那一格,
  `actions.last()` = 贴行边缘的那一格。落到 `Row` 上 = 右侧揭示用原序 + `Arrangement.End`,
  左侧揭示用反序 + `Arrangement.Start`(两侧都保持"从内容往边缘数"的顺序)。现网调用点每侧只有一个
  动作,所以这条今天**没有可见后果**,由 §17.4 T20 两侧各锁一次。

### 17.3 结构与 modifier 链(取代 §6.2、§6.3 第 4–5 步、§6.4、§15.2)

容器、`remember(limitPx, thresholdPx)` 的那只 `AnchoredDraggableState`(`confirmValueChange`
阈值门 + `lateinit var self` 自引用)、以及 §3.10 的整条阈值结论——**原样不动**。改的是四处:

```
Box(modifier.fillMaxWidth())
 ├─ 1. 揭示层(画在内容层**之下**;判据仍是 `state.targetValue` ⇒ 拖拽途中就露出,§3.6-4 不变)
 │      actions.size == 1 →  Box(Modifier.matchParentSize()
 │                                    .background(color)
 │                                    .padding(horizontal = MessagingSwipe.backgroundPadding)
 │                                    .clickable(onClick = actions[0].onClick),
 │                              contentAlignment = CenterStart | CenterEnd)
 │                             { Icon(a.icon, a.contentDescription, Modifier.size(iconSize)) }
 │      actions.size == 2 →  Row(Modifier.matchParentSize(),
 │                              horizontalArrangement = Arrangement.Start | Arrangement.End)
 │                             每格 = Box(Modifier.width(actionCell).fillMaxHeight()
 │                                            .background(a.backgroundColor)
 │                                            .clickable(onClick = a.onClick),
 │                                        contentAlignment = Alignment.Center)
 │                            { Icon(a.icon, a.contentDescription, Modifier.size(iconSize)) }
 ├─ 2. 内容层(**D22:顺序翻了**)
 │      Box(Modifier.fillMaxWidth()
 │             .offset { IntOffset(state.requireOffset().roundToInt(), 0) }        // ← 必须在前
 │             .anchoredDraggable(state = state, orientation = Orientation.Horizontal,
 │                                reverseDirection = false, enabled = enabled)) { content() }
 └─ 3. shield 层(只在 `settledValue != None` 时存在,画在最上;逐字形状见 §3.15 末)
```

4. **推**(组件 → Screen,取代 §6.4 那个 `filter { it != None }` 收集器):

```kotlin
val latestOnRevealedChange by rememberUpdatedState(onRevealedChange)
LaunchedEffect(state) {
    snapshotFlow { state.settledValue }
        .distinctUntilChanged()
        .collect { latestOnRevealedChange(it.toChatSwipeDirectionOrNull()) }  // None -> null
}
```

5. **拉**(Screen → 组件,取代 §6.4 那句 `settleScope.launch { animateTo(None, spring()) }`):

```kotlin
LaunchedEffect(revealed, state) {
    val target = when (revealed) {
        ChatSwipeDirection.StartToEnd -> RevealValue.StartToEnd
        ChatSwipeDirection.EndToStart -> RevealValue.EndToStart
        null -> RevealValue.None
    }
    if (state.settledValue != target) state.animateTo(target, spring())
}
```

- **驻留**由这两条 Effect 共同保证:落位后**没有**任何东西把行收回,收回只有四条路——
  点动作格(动作自己 `onClick` 里办,§17.5)、点正文(shield → `onRevealedChange(null)`,D19)、
  反手一划(§3.15)、或 Screen 换/清 `revealedRow`(D17 的互斥、T25 的受控开合)。
- **`onRevealedChange` 的两条实测读数**(调用方要按"幂等写回"来写,不能按"一次点击一个事件"来数):
  1. **首帧一次 `null`** —— `snapshotFlow` 从初值起算,而 `None` 现在是需要上报的内容(§17.2 的
     `toChatSwipeDirectionOrNull()`)。
  2. **点正文收回是两条 `null`** —— shield 的 `clickable` 先报一次(意图),`animateTo(None)`
     收敛后推 Effect 再报一次(事实)。所以 T21/T21b 的期望序列是 4 元素
     `[null, EndToStart, null, null]`,不是 3 个;`revealedRow = dir?.let { item.id to it }`
     对这两次都写成同一个 `null`,幂等。
- **阈值门不需要为程序驱动的开关开例外**(⑦-r3 实测,原票留的疑账在这里清):库把
  `confirmValueChange` 问在**两处**(拖/动画途中每次越过两锚点中点一次、动画收敛后落位前一次),
  途中那次被 `48 < 56` 否决只压住 `currentValue`,收敛后那次读到的实时 offset 已经是锚点值,
  所以 T25 的受控开合照样过门。为它加一道 `programmaticSettle` 门闩与不加,读数一模一样
  —— 那道闩是空转的机器,交付面**没有**它。
- `rememberCoroutineScope` 自此**不再需要**(回弹出局);两条 Effect 都用 `spring()` 的默认规格,
  不新增动画参数——本仓没有动画令牌,开一个不在 ⑦ 的范围。
- **删掉的 import**(§6.4 那张清单的连带后果):`kotlinx.coroutines.flow.filter`(不再过滤 `None`)、
  `kotlinx.coroutines.launch` 与 `androidx.compose.runtime.rememberCoroutineScope`(回弹出局)。
  `distinctUntilChanged` / `snapshotFlow` / `rememberUpdatedState` / `animateTo` / `spring` **留下**——
  推 Effect 仍然逐字依赖它们(lambda 稳定性 §3.3 最后一条的手法结论没变)。
- `RevealValue.toChatSwipeDirectionOrNull()` 取代 §6.4 那个 `toChatSwipeDirection()`:
  `StartToEnd -> StartToEnd`、`EndToStart -> EndToStart`、`None -> null`。
  原实现依赖"`filter` 掉了 None"才敢两路分支,现在 None 也要上报,那个前提没了。
- **I-1(§5.3)仍然成立**:"一个行节点上至多一个 `pointerInput` 来源"——行节点(`ChatListRow`)
  自己只有 `combinedClickable` 一层。shield 是**组件**在揭示态临时加的**兄弟层**,与正文的命中区
  不相交(它 `padding` 掉了开的那一侧),这形状实测过三条:轻点归 shield、揭示格仍可达、
  反手一划仍能关(§3.15)。**AGENTS.md 常见坑 9 的警告针对的是同一节点叠两个 modifier**,不是这个。

### 17.4 测试规格(取代 §10.2 整表;`:core:chatui` `ChatSwipeToRevealTest`)

手法约束一条不改:手势打在**满宽节点**上(§3.6-2)、控距用 `yieldContentLeftBy` 并把 `touchSlop`
从 composition 读进来(§3.10 第 2 条)、一条测试方法**只调一次** `setContent`(②b R15-10)、
几何断言面(⑦-r3 C-8 更正,原写"只有像素与语义节点两面"是**漏 import 换来的错**):除那两面,
`getBoundsInRoot()`(返回 `DpRect`,单位 dp,**不需要** `@GraphicsMode`)与
`assertWidthIsEqualTo(Dp)` / `assertHeightIsEqualTo(Dp)` 都可用,三个名字都要显式 import。
**但本票的几何锁仍走像素**,理由是分工不是有无:bounds 面读不到 `Modifier.offset` 的位移(§3.5),
也读不到颜色,而 T15/T23 要的正是"这一格画没画在这个位置"。尺寸档位类的断言(②的头像档)才是
`assertHeightIsEqualTo` 的地盘(现成的使用者:`ChatAvatarSizeTest.kt`、`AvatarStackTest.kt`)。

| # | 断言 | 备注 |
|---|---|---|
| T6 | 右滑过线 → `onRevealedChange` 收到 `StartToEnd` **恰好 1 次**,且**没有**回弹(见 T23) | 取代旧 T6;`distinctUntilChanged` 半边挪到 T24 |
| T7 | 连续两次左滑(中间由测试把 `revealed` 置回 `null`)→ 两次各 1 次 | 旧 T7 的"回弹到静置位"半边**删除**,由 T23 反向锁驻留 |
| T8 | 让出 55dp → 行不驻留(报告 `null`);让出 57dp → 报告该方向 | ① R12 的闭合不变,边界数据仍照 §3.10 |
| T9 | 不变式**三条**:`revealLimit > threshold >= revealLimit/2`、`revealLimit >= backgroundPadding + iconSize`、`revealLimit == 2 × actionCell` | 第三条来自 §17.6 |
| T10 | `enabled = false` 时左滑 → 行根本没让位(动作格节点不存在)且**点正文仍归正文**(`onClick` 1 次) | 旧 T10 + shield 不存在的**行为**证据(不靠 tag,§17.2 不给组件加生产 tag) |
| T11 | 拖拽途中(按住未抬,让出 80dp):该侧格节点已存在、对侧不存在、格的 `onClick` 与 `onRevealedChange` **都未**被调用 | "驻留前不执行"的正面锁;§3.6-4 的揭示时机不变 |
| T11b | ~~抬指后恰好触发一次,回弹后动作节点消失~~ | **⑦-r3 作废**:回弹不存在。恰好一次 → T24,节点消失 → 收回之后的 T21 |
| T12 | ~~lambda 稳定性(`onTriggered`)~~ | **⑦-r3 更名成 T26**,形状不变 |
| T15 | 揭示层几何(单动作) | **一字不改**,D20 就是为了让它继续绿 |
| T19 | **命中区**:右滑驻留后点在让出的那一条上(`centerRight` 那一侧)→ 该格 `onClick` 恰好 1 次,而 `content()` 里的 `onClick` **0** 次 | r3 **最重要**的一条。变异 = 把 `offset` 挪回 `anchoredDraggable` 之后 → 原样复现 §3.14 第 1 轮的"bandTaps 与 bodyTaps **双空**" |
| T20 | 双动作:左右两侧各点两格 → 靠内容那格 = `actions[0]`、贴边缘那格 = `actions[1]`,各 1 次不串台 | §17.2 读序定义的唯一可测面 |
| T21 | 揭示态下点正文区(shield 覆盖范围)→ `onRevealedChange` 收到 `null`,正文自己的 `onClick` **0** 次 | D19/W12;§3.15 第 1 行 |
| T21b | 揭示态下**长按**正文区 → 正文的 `onLongClick` **不**被调用 | W12 的尾巴钉死(§3.15 末句) |
| T22 | 揭示态下从正文区**反手一划**,两个行程都要走:让出 60dp(**不过**阈值)→ 收回并报告 `null`;让出 160dp(= `revealLimit + threshold`)→ **换边**驻留,反方向恰好 1 次 | shield 上那只 `anchoredDraggable` 的存在理由(§3.15 第 4 行)。**⑦-r3 实测更正**:换边的行程要从**当前锚点**起算(行已经偏了 96dp),只写"过线"会被人读成"再拖 threshold"——那条只能关回去,换不了边 |
| T23 | **驻留**:过线停稳 → `waitForIdle()` → 行右缘那一条(`width-2`)仍是格底色、`width-36` 仍是图标色 | W11 的正面锁;像素手法照 T13/§3.12(`@GraphicsMode(NATIVE)` + `captureToImage().asAndroidBitmap()`),采样点两个值都要读(`toArgb()`,**不是** `Color.value.toInt()`)。**⑦-r3 实测更正**:图标中心列 = `backgroundPadding 24 + iconSize/2 12` = 距缘 **36**,原写的 `width-24` 落在图标外缘那一侧,取到的是底色 |
| T24 | 一次手势只报告一次;落回 `None` 时报告 `null` | 新变异:`distinctUntilChanged()` 删掉 → 报告两次 |
| T25 | **受控开合**:外部把 `revealed` 由 `null` 置成 `EndToStart` → 行**自己**滑开并驻留 | D17 的拉半边;新变异 = 删掉第 5 段那条 `LaunchedEffect`。**⑦-r3 实测更正**:这条是全表唯一**没有手势参与**的开合,`waitUntil(1000ms)` 在这里收不到报告(行确实开了:节点与像素都在),要改用 `waitForIdle()`(实现里是 1 + `repeat(5)` 轮)再断——**别把"等法"当成契约的探针** |
| T26 | lambda 稳定性:用 `enabled` 逼一次重组,换一整套 `actions` 与 `onRevealedChange`,再滑一次只报告给**新**的那套、点格只调**新**的 `onClick` | 旧 T12 迁移;新变异 = 推 Effect 直接引用形参 lambda(不 `rememberUpdatedState`) |
| T27 | **⑦-r4 新增**:一次全新组合(无手势)→ 报告**空表**;随后一次过线手势 → 恰好 1 条。**两半都要**:只有空表那一半没有牙,把推流整条删掉同样得到空表 | D23;新变异 = 删 `drop(1)`。实测红证见 §18.4 |

`ChatSwipeToRevealTest` 交付后应当是 **17 条**全绿(⑦-r3 交付时 16 条:8 条底子,`T12` 改名成
`T26`,净新增 8 条 T19/T20/T21/T21b/T22/T23/T24/T25;`T11b` 从来不是一个方法,只是记账条目;
⑦-r4 再加 T27 → 17,读数和 XML 计数见 §18.4)。
§10.4 的旧表里另有两条随契约一起改写法:"把 `revealLimit` 锚改成 ±整行宽"(→ T7 仍然红,只是
观测面换成驻留像素)与"`confirmValueChange` 的阈值判定写坏"(→ T8 的红半边换成"报告了方向")。

### 17.5 调用点(`feature/conversationlist`,取代 §8.1 的侧滑行与 §10.3 的手法)

```kotlin
var revealedRow by remember { mutableStateOf<Pair<String, ChatSwipeDirection>?>(null) }
LaunchedEffect(selectionMode) { if (selectionMode) revealedRow = null }   // I-4 的同构
…
ChatSwipeToReveal(
    startToEndActions = listOf(if (swipeToDelete) deleteAction(item) else archiveAction(item)),
    endToStartActions = listOf(archiveAction(item)),
    revealLimit = MessagingSwipe.revealLimit,
    threshold = MessagingSwipe.threshold,
    revealed = revealedRow?.takeIf { it.first == item.id }?.second,
    onRevealedChange = { dir ->
        revealedRow = when {
            dir != null -> item.id to dir
            revealedRow?.first == item.id -> null
            else -> revealedRow
        }
    },
    modifier = Modifier.testTag("conversation_list_reveal_${item.id}"),
    enabled = swipeable,
) { ConversationListRowContent(…) }
```

> **⑦-r4 更正(D24)**:`onRevealedChange` 这里原写 `revealedRow = dir?.let { item.id to it }`,
> 也就是"`null` 无条件写"。两行探针实测:开第二行必然**两行同关**,列表一滚同样会把开着的那行抹回
> 静置位(§18.1 的原始读数)。写回要按**行 id 过滤**——`null` 只有来自当前权威那一行才生效。
> 文件尾的 `@Preview` 宿主(§8.7)同形,两处调用点逐字一致。

- **动作格里的 `onClick` 负责收尾**(两件事都做,少一件行就永远开着):
  `archiveAction(item).onClick = { run{ onSwipeArchive(…) ; announceReversible(…) }; revealedRow = null }` /
  `deleteAction(item).onClick = { confirmDestructive(…) ; revealedRow = null }`。
- §8.2 的 **8 格真值表语义一个字不改**,变的只是到达方式:原来"滑过线 = 执行",现在
  "滑过线 = 驻留,点图标 = 执行"(D16/D21)。`swipeToDelete` 仍然只影响**右侧那一格是哪个动作**。
- **测试改两段式**:第一段 `yield…` / `swipeLeft()`(过阈值,§3.10 手法)让行驻留,第二段
  **按坐标点那一格**才断回调。
  → 组件**不给动作格打 testTag**(公开 API 里没有生产 tag 这一项)。
  **⑦-r3 实测更正**:原票写"`onNodeWithContentDescription(<动作标签>).performClick()` 才断回调",
  这条手法**证伪了**。CD 挂在揭示层的 `Icon` 上,`Icon` 是 `clickable` 那层的**子节点**,语义合并
  之后 `onNodeWithContentDescription` 解析到的是**整只格子**,它的中心 = 行中点 = 正文那一片 shield
  的覆盖区,于是 `performClick()` 只把行收回、动作**永远不执行**(`:core:chatui` T26 与 feature
  侧首轮各复现一次)。可用的打点 = 距行缘 `backgroundPadding + iconSize/2` = 36dp 那一列
  (在 clickable 内、在 shield 外);`conversation_list_reveal_${item.id}` 仍是**手势**目标(满宽节点)。
  CD 本身照样要点名(它是朗读面,也是 feature 侧唯一写得出的动作标签),只是**不能当命中面**。
- T14 的五步**内容不改**,第 2 步与第 5 步各补一次"点删除图标";`Dismissed` 半边仍然由
  `host.currentSnackbarData?.dismiss()` 驱动(D14 不动)。
- 文件尾的 `@Preview` 宿主(§8.7)同步换形状,四个预览的措辞仍照 §8.2。
- **交付形状的两条补充**(实现时定,不改裁定):
  1. `ConversationListRowContent` 从此**只画行**(`ChatListRow`),`ChatSwipeToReveal` 挪到
     LazyColumn 的调用点。理由就是上面那段代码——包装层留在行里就得多背一次 `(行 id, 方向)` 的往返,
     而 D17 的真相本来就在 Screen。
  2. 动作格的 `contentDescription` 由 feature 点名:归档侧走 `archiveSideLabel(archiveMode)`
     (与 `archiveIcon` 同一条纪律:侧滑格 / 长按浮层 / 预览三处共用一份三元,不各写一遍),
     删除侧 = `conversation_list_action_delete`。取色与取串都必须发生在 composable 作用域里,
     所以两个动作工厂是**普通局部函数 + 外面读定的 val**(`@Composable` 局部函数在这一层是多余的)。

### 17.6 令牌追加(`:core:designsystem` `Dimens.kt`)

| 令牌 | 值 | provenance |
|---|---|---|
| `MessagingSwipe.actionCell` | `48.dp` | `us`(⑦-r3 D18:一侧两动作时每格宽)。推导 = `revealLimit / 2`,同时它是"图标居中后左右各留 `MessagingSpacing.m`"的最小宽(`iconSize 24 + 2 × 12 = 48`)。**不是**读上游常量(P6) |

不变式追加第三条 `revealLimit == 2 × actionCell`(§17.4 T9 钉死),等式而不是 `>=` 的理由:双格时
两格**正好**铺满让出来的那一条,不留 leftover;要三格得先动 `revealLimit`(登记 R-8)。
其余四档(`threshold` / `backgroundPadding` / `iconSize` / `revealLimit`)数字一字不改,
D20 的"单动作维持今天外观"就靠这个不变式撑着。

### 17.7 门禁翻转 + 新增

见 §11 表内 **G13–G16**。G1–G12 的**禁令内容**一条没变(G10 仍是三条命令分三次跑),但 **C-9 改了其中
6 行的命令写法**:G3/G12 的旧写法在 `-E` 里把"或"写成 `\|`,那是一个字面竖线,零命中门因此先天绿;
G6 的 zh-rCN 那一半同一形状,`≥ 2` 于是永远红;G1/G2 用的是裸竖线,命令活着但会折断表格那一行。
G4/G12 顺带把锚收成共同前缀(整包 / `ListItem*` 整族),禁令只增强不缩小,并已对真实交付面复跑确认为零命中。
逐条实测与手法见 §11 末的注。
**G13 是本轮的承重门**:`onTriggered` 在交付面必须**零命中**——"滑动即触发"这个旧契约连词面都不许留。

### 17.8 白名单追加

见 §12:**W11**(驻留 + 点图标执行,W6 的回弹半边作废)、**W12**(揭示态点正文只收回,
连带开着时长按不弹浮层)、**W13**(双动作的格子视觉;单动作像素不变)、**W14**(同屏至多一行开着)。

### 17.9 净室

见 §14 最后一段:reveal-then-tap 是通用交互语法,本票只借结构不借代码,
`actionCell` 由本仓令牌算术推出,G8 净室门在 r3 之后仍须零命中。

### 17.10 并进本回合的文档/注释失实清理(用户裁"并进 r3":审计那 6 条 + 写票自查 3 条)

计数说明:审计报出 6 条,即 C-1、C-2、C-4、C-5、C-6、C-7(C-7 有代码与规格**两处**同族残留);
C-3、C-8、C-9 是本轮改 §6 / 写探针 / 写 G16 时**自查**浮出的,C-9 还外溢到 ③ 的门禁表。
**C-10–C-15 是 r3 实现回合(#21)再自查浮出的一族**:全是"票里写的**手法**在真机上做不到 / 措辞
指向旧契约",不是裁定变了。按 C9 的规矩,这类只能就地改文档并留下实测出处,不许改代码去迁就手法。

| # | 失实的东西 | 处置 | 状态 |
|---|---|---|---|
| C-1 | `Dimens.kt` 里 `backgroundPadding` 上方那段 KDoc:"24dp = ConversationListScreen.kt 侧滑背景层的 `horizontal = 24.dp`" —— 该字面量早在 §8.1 被令牌取代,锚已**死** | 换成活锚(照同文件 `MessagingSwipe.threshold` 那两条的写法:`git grep -n "MessagingSwipe.backgroundPadding" -- core/chatui`,并明说字面量随 ⑦ 收进令牌后已不在工作区) | **已改**(锚是活的:`ChatSwipeToReveal.kt` 揭示层的 `.padding(horizontal = MessagingSwipe.backgroundPadding)`) |
| C-2 | §6.2 结构图三处(`fillMaxSize()`、`flingBehavior = fling`、`anchoredDraggable → offset`) | 本节已在图上方加更正块,并把正确顺序写进 §17.3 | **本票已改** |
| C-3 | §6.3 第 2 步写 `remember { … }`,交付是 `remember(limitPx, thresholdPx) { … }` | 已加更正块 | **本票已改** |
| C-4 | `ChatSwipeToReveal.kt` 的注释:"`positionalThreshold` 两头都是死的:**4 形参构造器**不接受它" —— §3.5 实测可用的构造形态最多 **3** 形参 | 改成"4 个构造形态里没有一个接受它(§3.5)"或直接引编译原文 | **已改**(交付注释引的是编译原文 `No parameter with name 'positionalThreshold' found.`,不再数形参) |
| C-5 | AGENTS.md 常见坑 8 说行用"a custom `Layout`",与 §16.4"引擎用 `SubcomposeLayout`,不用 `Layout`"矛盾 | 改成 `SubcomposeLayout`,并把"同一 `Measurable` 只能 `measure()` 一次"(§3.13)那条一起收进 Testing Quirks | **已改**(AGENTS.md 常见坑 8 现写 "a list row is a `SubcomposeLayout`",Testing Quirks 有那条 `measure()` 只许一次的坑;坑 8 里剩下的"custom `Layout`"指的是 m3 `ListItem` 的内部槽位行,那是**证据**不是本仓形状) |
| C-6 | `docs/spec/README.md` 里"`settle` 是扩展函数"这句**没有证据锚**(§3.5 只证过 `animateTo`/`snapTo`) | 补锚(编译原文或 grep 片段)或删句——不许留无锚断言(P2/C9) | **已改**(`docs/spec/README.md` 现在只把 `animateTo` / `snapTo` 写在实测那条上,`settle` 用删除线标明"探针没量过") |
| C-7 | `ChatListRowTest` T13 的注释残留"未选中像素不变(W8)",而 W8 已随 §16.7 作废;本票 §15.4 样例里同一句 | 两处都改成"颜色半边成立、行高半边见 W10" | **已改两处**(`ChatListRowTest` T13 的 KDoc 与断言消息 + 本票 §15.4 样例注释) |
| C-8 | 顺带一条**新浮出的矛盾**,不是审计原有 6 条:AGENTS.md 与 §3.5/本 `README.md` 都记着"ui-test 1.12.1 **没有** `getBoundsInRoot()`"(`Unresolved reference`),而 1.12.1 的 `ui-test` **源码 jar** 里 `BoundsAssertions.kt` 确实声明了 `getBoundsInRoot()` / `getUnclippedBoundsInRoot()`(无 experimental 注解) | **四轮 run,每轮只做这件事**:① 显式 import 两个 `getBounds*` + 两个调用 → `EXIT=0`;② 删掉那两行 import → 原样复现当年那句 `Unresolved reference 'getBoundsInRoot' on receiver of type 'SemanticsNodeInteraction'.`;③ `positionInRoot` / `boundsInRoot` 各试成员写法与 import 写法 → 四行 `e:`,两个名字都不存在;④ 运行时读数(需要 `@Config(sdk = [34])`:漏了它 Robolectric 会去要 `android-all-instrumented-17-…jar`,本机缓存里没有,于是 `Path is not a file` 在任何断言之前就把 run 打死 —— 已记进 AGENTS.md 的 Testing Quirks)→ 返回 `DpRect`、单位 **dp**、不需要 `@GraphicsMode`,而挂了 `.offset { IntOffset(50, 0) }` 的 `Box` 仍报 `left=0.0.dp`。按结果改了六处:§3.5 本行、§3.10 那句、§10.2 T7 的注、§17.4 的手法约束、AGENTS.md 一条、`docs/spec/README.md` 一条,另加 `ChatSwipeToRevealTest` 里重复那句的注释。两个探针文件(`ScratchBoundsApiProbe.kt`、`ScratchBoundsOffsetProbe.kt`)与其 test-results 已删 | **已裁**:两边各对一半——jar 说得对(API 在),AGENTS.md 那句是**漏 import 换来的错读**,再由 §3.5/README 复制传播。**不回滚任何交付测试**:bounds 面读不到 `offset` 位移、也读不到颜色,而本票的几何锁要的正是"画没画";`assertWidth/HeightIsEqualTo` 那一半本仓 ②/②b 早就在用,不构成新事实 |
| C-9 | **本轮写 G16 时自查浮出的第三类**,也不在审计那 6 条里:`-E` 模式里写成 `\|` 的"或"是一个**字面竖线**,于是这条门永远零命中。⑦ 的 G3/G6/G12/G16 与 ③ 的 G2/G4/G6/G7/G9 共 **9 条门**全是这个形状。失效方向按断言分:**带零命中断言的那一半先天绿**(⑦ G3/G12/G16 + ③ G2/G4/G6/G7/G9 的中文串与圆角两半——这些是危险的那一半,门"过了"其实是空跑);**`≥ N` 的那一半永远红**(⑦ G6 的 `≥ 2` 与 ③ G7 的 `≥ 5`;同一条门里两种断言并存,所以 G6/G7 各占两边)。根因是 markdown 表格拿分列符切列,单元格里的竖线**必须**转义才不折断这一行,而转义之后命令就死了——两个坑互相喂养 | 门命令改用多个 `-e`(天然相或)或把锚收到共同前缀,表内**不再出现竖线**;G4/G12 顺带从"列具名成员"收成"整包/整族出局",禁令只增强不缩小。③ 的 5 条同批改掉(该票未实现,留着就是让 B 对着死门交付)。另算 2 条**不是死门但同批一起改**的:⑦ G1/G2 当初写的是**裸**竖线,命令是活的,但表格那一行会被折断——同一张表里两种写法并存正是这 9 条的成因,所以一并收成 `-e`(改动共 11 行,死门 9 条)。手法与实测数据见 §11 末的注;规则回灌 `docs/spec/README.md` "门禁写法约定" | **本票已清**(纯命令写法,不动代码) |
| C-10 | §17.5 的测试手法第二条:`onNodeWithContentDescription(<动作标签>).performClick()` 才断回调 —— **实测证伪**。CD 挂在揭示层的 `Icon` 上,`Icon` 是 `clickable` 那层的子节点,语义合并把命中面变成**整只格子**,其中心 = 行中点 = shield 覆盖区,performClick() 于是只收回、不执行 | §17.5 改成**按坐标打点**(距行缘 36dp 那一列 = clickable 内、shield 外),CD 降级为朗读面。出处:`:core:chatui` T26 首轮 + feature 侧 `ConversationListScreenTest` 两段式改造 | **本票已改**(r3 实现回合) |
| C-11 | §17.4 T22 只写"反手一划过线 → 换边",读起来像"再拖一个 threshold 就换边"。实测:行已在 `-revealLimit`,换边需要**让出 `revealLimit + threshold`**(96 + 56 = 152dp),只拖 threshold 那一段的结果是**关回去** | T22 拆成两个行程各锁一次(短程 = 收回报告 `null` / 长程 160dp = 换边恰好 1 次),§3.15 的"能反手关"与"能换边"是同一只 shield 的两个读数 | **本票已改** |
| C-12 | §17.4 T23 的采样列写成 `width-24`。实测那一列落在图标**外缘之外**的底色上(图标中心 = `backgroundPadding 24 + iconSize/2 12` = 距缘 36) | 采样点改 `width-36`,并把推导写进表注(T15 的 `h/3`/`2h/3` 两点用的同一列) | **本票已改** |
| C-13 | §17.4 T25 是**全表唯一没有手势参与**的开合,原票按 T6–T8 的 `waitUntil` 写法会 1000ms 超时(而行确实开了:节点与像素都在)。另留了一笔疑账:"阈值门要不要为程序驱动的 `animateTo` 开例外" | 等法改 `waitForIdle`(实现里 1 + `repeat(5)` 轮),疑账由**源码 + 行为**两侧同批裁定:`confirmValueChange` 被问两处,收敛后那次读到的是锚点值,所以门**不需要**例外——交付面**没有** `programmaticSettle` 那道闩(加与不加读数一模一样,是空转机器)。两条都写进 §17.3/§17.4 | **本票已改** |
| C-14 | `ConversationListScreen.kt` 的两处注释还按**旧契约**说话:类 KDoc 写"松手回弹、行不落消失位",[ConversationListRowContent] 的 doc 写"`ChatSwipeToReveal` 包 `ChatListRow`" + `@param onTriggered` —— D16 之后这三样都不存在了 | 类 KDoc 换成"滑到揭示位**停住**、点图标才执行",行函数 doc 换成"只画行,侧滑在调用点",`@param onTriggered` 随形参一起消失(G13 的零命中面也包括注释里的这个词) | **本票已改**(r3 实现回合) |
| C-15 | **G15 这条门自己写得跑不过正确交付面**:`-A8 "\.anchoredDraggable("` 之后断言"不得出现 `.offset`",而内容层那 8 行窗口里既包着 `.offset {`(它本来就在前一行,正是我们要的形状),又包着注释里 §3.14 的反面例子 `….anchoredDraggable(…).offset {…}`。正确代码 → 门红,错误代码 → 也红:一条没有判别力的门 | 锚换成从 `.offset { IntOffset(state.requireOffset` 往下读一行,断言那里必须是 `.anchoredDraggable(`(调位置即红),禁令范围一字不缩。**归因**:这是 C-9 那一族的另一半——同一条门里"匹配"和"禁令"用的是同一个词,写票时只核了命令活着、没核它在**正确交付面**上跑得出绿。复跑数据见 §11 G15 行 | **已改门**(r3 实现回合,`-A1` 写法实测命中两行) |

## 18. 追加裁定 ⑦-r4(2026-10-22):跨行揭示的互斥闭环

### 18.0 裁定原文与取代范围

审计(⑦ 全票两轴审查,基准 = ⑦-r2 之后的 `b76a4bdd`)在 Spec 轴报出一条**行为级**缺陷:
W14"同屏至多一行开着"在**跨行**这一格没有闭合。用户对处置的裁定原文是
**"两处都修 + 双行回归锁"**,并另裁 **"全收,代码与文档分两笔"**(本轮失实清理见 §18.5)与
**`actionCell` 取值契约**(§18.5 C-22);其余三条待裁(边缘 24dp 死区、R-7 回收期行为、
厂牌字样与 G8 盲区)**进后续登记**,不阻塞本轮也不阻塞 ③(§13.2 的 R-10 / R-11 / R-12)。

取代范围很小:**只**动推流的**上报时机**与调用点的**写回判据**,§17 的契约(D16 驻留、
D17 受控、D18 每侧 1–2 动作、D19 点正文只收回、D20 单动作外观、D22 modifier 排法)
一个字不改。§17.4 的 T6–T26 断言**内容**不改,改的是它们的**期望序列**(§18.3),
§17.5 的调用点代码块加一条更正。

### 18.1 归因:`null` 有两个来源,各有一张实测脸

组件的推流是 `snapshotFlow { state.settledValue } … .collect { onRevealedChange(…) }`,
而 `None` 在 r3 之后是**合法上报内容**(收回也要走这条道,§17.3)。于是有两处会推 `null`:

- **来源 A:首次组合那一帧**。`snapshotFlow` 一起手就发**当前值**,那不是变化。每一只**新**
  进入组合的行都推一次 `null`。实测红证:去掉 `drop(1)` 之后,一条全新组合(没有任何手势)的
  报告是 `[null]` 而不是 `[]`——原文 `the first frame is not a change, so it must not be reported
  expected:<[]> but was:<[null]>`(T27 的半边,§18.4)。
- **来源 B:被挤回静置位的那一行**。行 2 开出去时,`AnchoredDraggable` 只保一个当前锚点值,行 1
  被动画拉回 `None` → 那是**真变化**,照实推 `null`。实测红证见下面探针原文。

调用点(§17.5 原代码块)收到什么就写什么:`revealedRow = dir?.let { item.id to it }`,`dir == null`
时**无条件**清权威。两个来源各自都能把别人的开合抹掉,合起来就是:

一次性探针 `ScratchTwoRowRevealProbe.openingSecondRowDoesNotCloseIt`(`:core:chatui`,两行 +
Screen 同形的宿主,跑完即删)的失败读数:

```
java.lang.AssertionError: after row 2 swipe expected:<(2, StartToEnd)> but was:<null>
	at dev.bipinnatus.messaging.core.chatui.ScratchTwoRowRevealProbe.openingSecondRowDoesNotCloseIt(ScratchTwoRowRevealProbe.kt:58)
```

**这不是竞态,是结构性必然**:滑开第二行的那一下,权威先被行 2 写成 `(2, …)`,再被行 1 的
`null` 抹成 `null` ⇒ 两行同关。同一形状在列表里表现为"滚动就把开着的那行关掉"(来源 A +
无条件写;探针量的是同屏双行,这一格是**推导**,不当实测结论)。

### 18.2 修法:D23(组件端)+ D24(调用点端),两处都要

- **D23**:推流加 `drop(1)` —— 丢掉**订阅那一帧的读数**,不是丢掉变化。落在
  `ChatSwipeToReveal.kt` 的 `LaunchedEffect(state)` 里,顺序是
  `snapshotFlow { … } → .drop(1) → .distinctUntilChanged() → .collect { … }`。
  `LaunchedEffect` 的 key 仍是 `state`,重组不会重新订阅,所以
  `drop(1)` 一辈子只作用在真正的首帧上(T26 换 lambda + 逼重组之后仍在报)。
- **D24**:调用点写回按**行 id 过滤**——`null` 只有当它来自**当前权威那一行**才生效:
  ```kotlin
  onRevealedChange = { dir ->
      revealedRow = when {
          dir != null -> item.id to dir
          revealedRow?.first == item.id -> null
          else -> revealedRow
      }
  }
  ```
  两个调用点**逐字同形**:Screen 的 LazyColumn 调用点(`revealed = revealedRow?.takeIf` 那一处)与文件尾的 `@Preview` 宿主
  (§8.7),预览宿主同时补上 `conversation_list_reveal_${item.id}` tag,这样"与 Screen 那一处
  同构"这句话仍然是字面为真。

**为什么一处不够**(这一条是本节存在的理由,不是修辞):
- 只修 D23 不够 —— **实测**:mutation (b) 那一轮就是"`drop(1)` 已在 + 写回无条件"的形状,
  双行锁当场红(`expected:<2> but was:<null>`,§18.4)。来源 B 推的是真变化,`drop(1)` 看不见它。
- 只修 D24 不够 —— 跨行那一格它**够**(旧行的 `null` 与权威不同 id,被挡);挡不住的是
  **同一行重新组合**:回收后重进视口的那一行,首帧 `null` 的 id 正等于权威自己。这条路径
  **未实测**,归 R-7(§18.6 只说机制变了,不给结论)。

### 18.3 既有期望序列的重算(改测试,不改契约)

`drop(1)` 之后,"首帧那条 `null`"从所有序列里消失。`ChatSwipeToRevealTest` 的期望逐条重算,
**断言语义一字未改**:

| 条 | 原期望 | 新期望 |
|---|---|---|
| T6 | `[null, StartToEnd]` | `[StartToEnd]` |
| T7 | `[null, EndToStart, null, EndToStart]` | `[EndToStart, null, EndToStart]` |
| T8 | 55dp 那半 `[null]`;57dp 那半 `[null, EndToStart]` | `[]`;`[EndToStart]` |
| T10 | `[null]` | `[]` |
| T11 | `[null]` | `[]` |
| T21 / T21b | `[null, EndToStart, null, null]` | `[EndToStart, null, null]`(两条 `null` 的推导注不变:shield 的意图 + 落回 `None` 的事实) |
| T22 | 短程 `[null, EndToStart, null]` | `[EndToStart, null]` |
| T24 | `[null, EndToStart]` 与 `[null, EndToStart, null]` | `[EndToStart]` 与 `[EndToStart, null]` |
| T25 | `[null, EndToStart]` | `[EndToStart]` |

T8 / T10 / T11 那三条从"只有一条首帧 null"变成"**空表**",顺带比原来更硬:它们现在同时锁住了
"没让位就不报"和"首帧不报"。`reports` 字段上方的注("首帧会先落一个 `null`")随之改写。

### 18.4 两条新锁的双向红证 + 交付读数

新增两条锁(`:core:chatui` T27 一屏一行,feature 侧双行锁一屏两行),各跑过红绿两侧:

| 锁 | 绿(交付形状) | 红(变异) |
|---|---|---|
| T27 `aFreshCompositionReportsNothingUntilTheRowActuallySettles` | 全新组合 → `[]`,随后一次过线手势 → `[EndToStart]` | 删 `.drop(1)` → `the first frame is not a change, so it must not be reported expected:<[]> but was:<[null]>`。同一轮 `ChatSwipeToRevealTest` 共 **11 条**红(§18.3 那张表里的每一条都是对应的同族读数) |
| `openingSecondRowKeepsTheSecondOpenAndClosesTheFirst`(`ConversationListScreenTest`) | 开行 1(不执行)→ 开行 2 → 点行 2 那一格 → `onSwipeArchive("2")`;再打行 1 右缘同一列 → 落 `onConversationClick("1")` 且 `onSwipeArchive` 不再动 | 写回换回无条件那一行 → **恰好 1 条**红:`expected:<2> but was:<null>`,其余 19 条全绿。这一对同时是 §18.2 "只修 D23 不够"的实测 |

"第一行确实收回"读**命中区**而不是节点计数:两行的动作格 `contentDescription` 是同一个串,数量
分不出是谁;而行关着时右缘那一列坐的是正文(§3.15 的 disjoint 命中区),那一下落到打开会话。
这条锁因此还顺带钉住了 D24 的另一半语义:被挤回去的那一行**视觉上真的合上了**。

交付读数(`--rerun`,不是 UP-TO-DATE):`ChatSwipeToRevealTest tests="17" failures="0"`,
`DesignTokenContractTest tests="7" failures="0"`,`ConversationListScreenTest tests="20" failures="0"`;
`:core:chatui` 全模块 6 个 suite 合计 **55** 条,`:feature:conversationlist` 合计 **44** 条;
`:app:assembleDebug` 同批 `EXIT=0`,`BUILD SUCCESSFUL in 50s`。门禁 G1–G16 复跑读数在 §11 末注。

### 18.5 并进本回合的失实清理(用户裁"全收")

| # | 失实的东西 | 处置 | 状态 |
|---|---|---|---|
| C-16 | `ChatSwipeToReveal.kt` 的 `@param onRevealedChange` 写着"**首帧会上报一次 `null`**" | D23 之后那句话正相反,改写为"首帧不上报,其余每次落位都报",并把"写回要按行 id 过滤"一起写进形参文档(它和 D17 的闭环是同一件事) | **已改**(与 D23 同批落地) |
| C-17 | §17.5 的调用点代码块给的是无条件写回,而 §17.5/§8.7 又宣称预览宿主与 Screen 同构 | 代码块换成 D24 的形状 + 一条更正块;预览宿主同形改造并补 reveal tag | **已改** |
| C-18 | `ConversationListScreen.kt` 里 onClick 的注释挂着一个**死锚**:`AbstractConversationListActivity.java:229-252` —— `git ls-files "*AbstractConversationListActivity*"` 零命中,`src/com/android/messaging/ui/conversationlist/` 目录根本不存在,这个行号没有任何东西可对 | 换成活锚:旧 `UIIntents.launchConversationActivity` 的落点由 `:app` 接(锚片段 `open fun launchConversationActivity(` 在 `app/src/main/kotlin/com/android/messaging/ui/UIIntents.kt` 里 `git grep` 命中) | **已改这一处**;同族其余各处见 R-12 的登记 |
| C-19 | `ConversationListRowContent` 上方注释:"既有手势测试靠它命中**满宽**节点",而 r3 之后滑动打的是调用点的 `conversation_list_reveal_*` | 收窄成两半:点选/长按仍打 `conversation_list_item_*`,滑动/揭示打 `conversation_list_reveal_*`,并写明理由(行坐在会偏移的那一层里,恒满宽的是外面那只容器) | **已改** |
| C-20 | 本节 §3.6 标题下写"**3 条全绿**",而下面列了四条、末尾又写该探针 `tests="4"` | 计数以探针 XML 为准(4),并把那条 trailing 计数收进开头一句(单一来源);同时补一条**契约时效注**:第 3/4 条里"回弹""`fired` 恰好一次"是写票期旧契约的读数,驻留时代的可测面以 §17.4 为准 | **已改** |
| C-21 | §3.9 末"仓库此前**没有**任何一条断言过 snackbar 的测试(零命中)" | 标成**写票期快照**,并记当前读数:`git grep -c -i "snackbar" -- feature/conversationlist/src/test` → `ConversationListScreenTest.kt:9`(D14 外提 host 之后 T14 那一条) | **已改** |
| C-22 | `MessagingSwipe.actionCell = 48.dp` 只有 §17.6 的表值和 T9 的**关系式**(`revealLimit == 2 × actionCell`)。关系式锁不住取值:`revealLimit` 与 `actionCell` 一起改成 60 / 30,T9 三条不变式照样全绿 | `DesignTokenContractTest` 的侧滑档补第五档 `assertEquals(48.dp, MessagingSwipe.actionCell)`,方法名同步成 `swipe geometry scale is 96 56 24 24 48`,并在 KDoc 里写明分工:**T9 管关系,这条管取值** | **已改**(用户待裁四项里勾选的一条) |

### 18.6 门禁、白名单与登记

- 门禁:**无新增、无翻转**。G13(`onTriggered` 零命中)本轮**重新跑过**——`ChatSwipeToReveal.kt`
  的 KDoc 被改写了一次,那个词仍然一个字节都没有;G14 的受控形状半边没动。全表复跑读数见 §11 末注。
- 白名单:**W14 的语义由"意图"变成"有锁的行为"**。本轮不改交互,只让既定裁定可执行,
  所以 §12 不新增行。
- 登记(§13.2 新增 **R-10 / R-11 / R-12**,均为本轮实测或复核时浮出;用户裁"进后续登记,
  不阻塞本轮与 ③"):**R-10** 单动作揭示格边缘那 24dp 画了却点不到(modifier 链顺序推导,
  **未实测**);**R-11** 净室门 G8 只锚 `getstream`,裸 "Stream" 字样与 `structure:stream`
  provenance 标签都在门外面,**收严与否属产品/净室裁定**;**R-12** 旧 upstream
  `file.java:NNN` 那类死锚(C-18 是其中一处,同族还有多处)要么全仓换成 `git log` 可查的写法,
  要么在 AGENTS.md 里承认"upstream 历史锚"是约定并给核验命令。
  **R-7**(回收期行为)本轮**照旧未做**,但记账一句:D23 之后它的机制变了——重进视口的那一行
  不再推首帧 `null`,而 `revealed` 仍由 Screen 握着,所以拉 Effect 会把它**重新滑开**。
  这条仍然**没有实测**,不许把"回来还开着"当结论写进交付面。

## 19. 追加裁定 ⑦-r5(2026-10-23):滚动与侧滑/点击的互斥三件

### 19.0 裁定原文与取代范围

用户原话两轮,以后一轮为准:

- 需求原文:**"conversation list 滚动列表时应当禁止侧滑手势"**。
- 细则重问(用户答"**禁用 + 收回 + 吞掉点击**",并说明第一次选错)三件全要:
  1. 滚动期间侧滑手势**不吃**;
  2. 已经在揭示位的行**立即收回**;
  3. 滚动期间**整行不吃点击**(点行不打开会话)。

取代范围:§17.5 调用点里 `swipeable` 那一只布尔的**取值来源**(此前只读 `selectionMode`);
§5.1/§16.4 的 `ChatListRow` 公开契约**新增一只形参**。`ChatSwipeToReveal` 的公开契约**不动**
——`enabled` 从 §17.2 起就在那里,本票只是第一次把它接到滚动上。

### 19.1 实测依据(每条都给了核验命令)

| # | 读数 | 核验 |
|---|---|---|
| M-1 | `LazyListState.isScrollInProgress` 在 foundation 1.12.1 **存在**:`public boolean isScrollInProgress();` | `javap -p -cp <foundation classes.jar> androidx.compose.foundation.lazy.LazyListState` |
| M-2 | 现网 `enabled` 的唯一来源是**多选态**一只:片段 `val swipeable = !state.selectionMode` | `git grep -nF "val swipeable = !state.selectionMode" -- feature/conversationlist/src/main` → 1 处 |
| M-3 | 写票时全仓 `isScrollInProgress` **零命中**——本票是第一次接它 | `git grep --untracked -F "isScrollInProgress" -- "*.kt"` → 0 |
| M-4 | `combinedClickable` 带 `enabled`:读数 `combinedClickable-f5TDLPQ(Modifier, boolean, String, Role, String, Function0, Function0, boolean, Function0)`,紧跟 `Modifier` 的那只 boolean 即它(门面类是 `androidx.compose.foundation.ClickableKt`,**不是** `CombinedClickableKt`,后者不存在) | `javap -p -cp <foundation classes.jar> androidx.compose.foundation.ClickableKt` |
| M-5 | 既有实测(AGENTS.md 已记):**侧滑层** `enabled = false` 时,横向 `performTouchInput` 会被当成**点击**派发给下面的 `combinedClickable`。本票反过来用这条:滚动期间两层**同时**关,那条手势落到"什么都没有"——于是"吞掉点击"不再只是产品要求,它是这条陷阱的唯一解 | AGENTS.md Testing Quirks,⑦-r3 实测条目 |
| M-6 | `ChatSwipeToReveal` 的 `enabled = false` **不挡**两条 Effect(KDoc §17.2 原文:"false 时手势被 `anchoredDraggable` 挡掉……两条 Effect 照跑")。所以"收回"能走**写回 `revealed = null` → 拉 Effect 动画**那条既有路,不需要为程序驱动的开关再开门闩(§17.3 已实测门闩是空转的机器) | `git grep -nF "两条 Effect 照跑" -- core/chatui/src/main` |
| M-7 | **滚动窗口要"多跳"手势才观察得到**(⑦-r5 实现回合一次性探针,12 行 × 96dp)。同一段**向下**的 60px 纵向拖拽:`down → moveTo(一跳)→ up` 让列表动了(行顶 86 → 130,正好 60 − `touchSlop` 16),但开着的那一行**原地不动**(未裁剪左缘仍 −96dp)——那一档里组合从没提交过 `isScrollInProgress = true` 的那一帧;把同一段路拆成**三跳**就观察到并收回了。补充读数:三跳那一档在**列表已到底、位移为 0** 的边界上也照样收回(行顶 86 → 86 而左缘 −96 → 0),所以门读的是 `isScrollInProgress` **本身**,不是位移量。整笔 `swipeUp()`(内部分步)同样收回 | 交付锁 = §19.4 T21;探针文件已按 G16 的形状删净,读数记在本行 |
| M-8 | **两种 bounds 读数都跟着 `offset` 走,但裁剪版在负方向被裁到 0**(一次性探针实测,同一行 `conversation_list_item_row8`,静置 clip/un 均 `l=0,r=320`):开到 `StartToEnd`(+96)→ clip `l=96,r=320`、un `l=96,r=416`;开到 `EndToStart`(−96)→ clip **`l=0`**`,r=224`、un `l=-96,r=224`。所以 `getBoundsInRoot()` 不是"读不到偏移",而是**归档侧那一档开与关都读 `l=0`**(越界部分被父容器求交裁掉),"收回了没有"在这一档就没有脸 | T21 的 `bodyLeft()` 取 **`getUnclippedBoundsInRoot()`**;与 §3.14、AGENTS 那条"带 `offset` 的 Box 自己仍报 `left=0`"**不冲突**——那两条读的是**挂着 `offset` 的节点自己**,这里读的是它的**子节点**(布局位被父级挪动) |
| M-9 | **fling 距离随手势分步数变,不许写死位移**(同探针,本环境行高实测 96dp、行顶静置 86dp):三跳 60px 向下拖 → 行顶 86 → **416**(+330);四跳同一段路 → 行顶 86 → **304**(+218)。另有组合基线一条:视口顶部让给 topBar 64dp,初始只组合 row0..row4,`swipeUp()` 一次把 row7..row11 送进屏 | T21 的前提写成不等式 `bodyTop > topBeforeDrag` + `assertIsDisplayed`,两个具体值都不出现在断言里 |

### 19.2 组件面契约(`:core:chatui`)

**`ChatListRow` 新增 `clicksEnabled: Boolean = true`**,单向驱动一处:`combinedClickable(enabled = clicksEnabled, …)`。

- 为什么必须开在组件上,而不是调用点在行外包一层:包一层就得再叠一只 `pointerInput`,
  那正是 §3.1 的 2×2 探针证死的形状(⑦ D1"指针栈只有一层"是这条组件存在的理由)。
- **不**新增第二层指针输入,也**不**改底色/几何/槽位规则。
- 语义:`false` 时单击与长按都不回调。按压指示是否随之消失,是 `clickableWithIndicationIfNeeded`
  的形状推导,**本票未实测**——所以 T19 只锁"回调不触发",**不锁语义位、不锁像素**;
  谁想把"没有水波"写进交付面,得先自己量出来。

`ChatSwipeToReveal` 无改动。

### 19.3 调用点契约(`feature/conversationlist`,取代 §17.5 的 `swipeable` 那一行)

**写票原形**(下面这一块是**提出**三件时写的,现网落地看紧随其后的两段更正:`swipeable` 与
`suppressReveal` 并成一只派生值、Effect 的 key 也随之改名):

```kotlin
// ⑦-r5:滚动的真相只取一次,三件都用它。
val scrolling = listState.isScrollInProgress
// ① 侧滑与滚动互斥(与多选态并列,§17.5 的来源在此扩成一词两指)。
val swipeable = !state.selectionMode && !scrolling
// ② 收回是副作用,不是组合期写状态。
LaunchedEffect(scrolling) {
    if (scrolling) revealedRow = null
}
```

行的那一处(§8.1 的行内容 + §8.6 的两个 entry 实参)加 **③**:`ChatListRow(…, clicksEnabled = !scrolling)`。

**写票后读现网代码更正的一处(本票自己的失实,先记在这里给 B):** 现网 `ConversationListScreen.kt`
**已经有**一只写 `revealedRow` 的 Effect——片段 `LaunchedEffect(state.selectionMode)` 是 §17.5 D17/W14
交付的(`git grep -nF "LaunchedEffect(state.selectionMode)" -- feature/conversationlist/src/main` 命中)。
所以②**不新开一只 Effect**,而是把既有那只的 key 与条件**并成一个派生值**:

```kotlin
// 一只 Effect、一个写者。多选态(§17.5)与滚动(⑦-r5)是同一件事的两个来源。
val suppressReveal = state.selectionMode || scrolling
LaunchedEffect(suppressReveal) {
    if (suppressReveal) revealedRow = null
}
```

另一个现网事实会影响落点顺序:`val listState = rememberLazyListState()` 声明在 `revealedRow` **之后**
(片段 `val listState = rememberLazyListState()`),而 `scrolling` 要在 `revealedRow` 那只 Effect 之前可读,
所以 B 要把 `listState` 的声明**上移**到 `revealedRow` 之上。这是同一文件里的纯声明挪动,不改语义。

**D25:`revealedRow = null` 在这里必须无条件写。** 这与 §18 D24 的"按行 id 过滤"是**两条不同的路**,
不许把过滤器抄过来:

| 路径 | 谁发起 | 处置 | 理由 |
|---|---|---|---|
| `onRevealedChange(null)` | **组件**上报(被挤回静置位的那一行也推 null) | **必须按行 id 过滤**(D24) | 无条件写会把刚开的下一行一起抹掉 |
| `suppressReveal` 那只 Effect(写票原形 `LaunchedEffect(scrolling)`) | **调用点**自己发起的整屏收回 | **无条件写 null** | 滚动开始时任何一行都不该还开着;加了 id 过滤就出现"滚之前开的是另一行 → 清不掉" |

**预览宿主(`SwipeRemovePreviewContent`,§8.7)的处置**:三件**不接**,并把"与 Screen 同构"这句话
收窄成它真正的范围。现网预览壳那只 `enabled = true` 本来就写着"预览恒非多选才看得到手势"——
它是给人看静态形状的壳,不是交付路径;§8.7 交付的同构指的是**写回按 id 过滤**那两处
(`onRevealedChange` 的三路 `when`),不含 ⑦-r5 的滚动门。给预览补一只 `rememberLazyListState()`
只为让它"看起来同构",是本票没有要求的事,所以这里改注释、不改代码。

### 19.4 测试追加(§10 表的续行)——**交付读数**

- **T19**(`:core:chatui` `ChatListRowTest.clicksEnabledDrivesBothPointerCallbacksInBothDirections`)
  **已交付**。`mutableStateOf(false)` 起手档:`performTouchInput { click() }` 与 `longClick()` 两条计数
  **都为 0**;翻 `true` 后单击计数 = 1(反向锁,防"形参根本没接上"这种空门)。
  红证走 §10.4 的"先红于编译"——`No parameter with name 'clicksEnabled' found.`,加形参后
  `tests="10" skipped="0" failures="0" errors="0"`。只锁计数,理由见 §19.2 那句"未实测"。
- **T20**(原写:"滚动进行中一次横向拖拽 → 行不进揭示位且正文点击计数 0")——**未交付,实测确认本环境无可测脸**:
  `performTouchInput` 的整块就是**一条指针流**,同一次调用里做不到"纵向正在滚 + 横向再拖";而分成两笔
  (滚 → 抬指 → 再划)时,第二笔落下的那一刻 `isScrollInProgress` 已经回假(M-7 的帧节奏),
  断言写在假窗口上只能恒绿或恒红,红的原因是手势而不是契约。**不**为此放宽组件、**不**写空转的 latch
  (§17.3 那条"门闩是空转的机器"的教训)。这只门的覆盖因此是**两半**,不是零:
  ① `enabled = false` 那一半的行为锁在**组件级**已有——§17.4 T10
  `disabledRevealKeepsTheBodyClickable`(实测片段"an enabled=false reveal must not report a direction");
  ② 调用点把 `enabled` 与 `clicksEnabled` 接到滚动态那两行,由 **G17** 的字面门兜。
  交付面**不许**把 T20 记成"通过"。
- **T21**(`ConversationListScreenTest.scrollingWhileARowIsOpenClosesThatRowBeforeTheCellCanBeTapped`)
  **已交付**,是三只门里唯一直接读到 `isScrollInProgress` 的硬锁。形状:12 行 → 前提① `swipeUp()` 之前
  row8 连组合都没有(`assertDoesNotExist`,M-9:初始只装得下 row0..row4)、之后 `assertIsDisplayed`;
  开到揭示位断 `bodyLeft = -MessagingSwipe.revealLimit`;再做**四跳**向下的纵向拖拽(M-7:一跳观察不到窗口);
  前提②断 `bodyTop` **变大**且这一行仍在屏里(M-9:fling 距离按分步数 +218 / +330dp 变,故**不写死数值**);
  正面锁断 `bodyLeft = 0.dp`;反面读数沿用 §18 双行锁那张脸(同一列那一下现在归正文,`archives` 仍 0)。
  **本条推翻了写票时给 T21 指定的断言路**——原文写"断言只走两条合法路:像素采样或 `revealed` 上报的 `null`,
  **不许**用 `getBoundsInRoot()`"。按 M-8 实测:合法路是**未裁剪**那只(`getUnclippedBoundsInRoot()`),
  原句禁的其实是裁剪那只,而它只在**归档侧**那一档失效(开与关都读 `left = 0`)。这条更正是本票自己的失实,
  不是实现方的偏离。
  **变异检验(§10.4)**:把 `val suppressReveal = state.selectionMode || scrolling` 改回
  `state.selectionMode`(这一改同时摘掉两只门:收回 Effect 与由它派生的 `swipeable`)→
  `21 tests completed, 1 failed`,红的正是收回那条:
  `滚动必须已把开着的那一行收回 expected:<0.0.dp> but was:<-96.0.dp>`。
  **其余 20 条一字不动**——这同时是 T20 那句"零覆盖"的实测形式:全套对"滚动中禁侧滑"没有第二张脸。
- **不得改坏**:T6–T12、T16–T18 与 §18.4 的两条互斥回归锁原样保留(复跑读数见 §19.5 G18)。

### 19.5 门禁追加 + 白名单追加

> 编号更正:写票时这里写的是 **G13 / G14 / W11**,三个号**都已被前面的回合占用**
> (G13–G16 见 §11 表,W11–W14 见 §12 表)。本轮实际交付用的是 **G17 / G18 / W15**。

- **G17**(新增,命令不接管道,两条**分两次**独立跑,各贴退出码):
  `git grep --untracked -F "isScrollInProgress" -- "*.kt"` → **命中 ≥ 1**(M-3 的反向门);
  `git grep --untracked -F "clicksEnabled = !scrolling" -- feature/conversationlist/src/main` → **≥ 1**。
- **G18**:复跑三条(`./gradlew --stop` 之后**分三次**执行,不并列):
  `./gradlew :core:chatui:testDebugUnitTest`、`./gradlew :feature:conversationlist:testDebugUnitTest`、
  `./gradlew :app:assembleDebug`。
- 白名单加 **W15**:*滚动期间的行点击不再打开会话*(连带滚动一开始就让位的行当场收回)。
  这是用户可见行为变更,超出这三件的即为超纲。W14 的"同屏至多一行开着"在本回合多一个来源:
  清空 `revealedRow` 的触发条件从"进多选态"扩成"进多选态 **或** 列表在滚"(D25)。

**G17 / G18 交付读数(2026-10-23,`./gradlew --stop` 之后分三次跑,命令都不接管道)**:

| 门 | 命令 | 读数 |
|---|---|---|
| G17a | `git grep --untracked -F "isScrollInProgress" -- "*.kt"` | RC=**0**,命中 2 处(Screen 的那只派生值 + T21 的 KDoc) |
| G17b | `git grep --untracked -F "clicksEnabled = !scrolling" -- feature/conversationlist/src/main` | RC=**0**,命中 1 处 |
| G18-1 | `./gradlew :core:chatui:testDebugUnitTest --offline` | RC=**0**,8 个类合计 **73** 条,`failures="0" errors="0"`(其中 `ChatListRowTest` `tests="10"`) |
| G18-2 | `./gradlew :feature:conversationlist:testDebugUnitTest --offline` | RC=**0**,5 个类合计 **45** 条,`failures="0" errors="0"`(其中 `ConversationListScreenTest` `tests="21"`) |
| G18-3 | `./gradlew :app:assembleDebug --offline` | RC=**0** |
| G16 | 一次性探针删净 | 本轮两只探针 `ScratchScrollProbeTest.kt` / `ScratchBoundsProbeTest.kt` 跑完即删,`git status --porcelain -- feature/conversationlist/src/test` 只剩既有的 `ConversationListScreenTest.kt` 一处 M |

### 19.6 与 ⑧ 的接口(预防第二次手术)

⑧(拖拽快速多选,用户裁"**都不改 grid,自研拖拽**")的"拖拽期间不吃点击"与本票第③件是**同一只形参**:
⑧ 必须复用 `ChatListRow.clicksEnabled`,**不**另开第二套吞点击的真相。本票因此先落,⑧ 在其上接线。

### 19.7 净室

本票**零新增依赖**(§13.1 的门在本轮继续成立):drag-select 探针的全部产物已回退,
`gradle/libs.versions.toml` 与 `core/chatui/build.gradle.kts` 对 `HEAD` 的 diff 为空。



