# 规格 ③：气泡操作浮层 + 手势矩阵 + SIM 区段

> 状态:**已交付(2026-10-22/23 两轮:③-a…③-f;规格笔 `1aef6e69`,实现笔 `14af939f`,文档笔 `6c7eed67`)**。
> **③-r2 追加票见 §16**(2026-10-23 写票:整行命中 / 选中底色分侧 / 浮层重做 / 自绘选择菜单 provider;
> 它**部分翻案** §4 的 D9 与 D15,并改写 §5.2/§6.2 的逐字代码——冲突以 §16 为准)。
> 写票日期 2026-10-22，工具链 = Kotlin 2.4.20 / AGP 9.4.1 /
> Gradle wrapper 9.7.1 / compileSdk 37 / Compose BOM 2026.09.00，解析出的实际构件
> **foundation 1.12.1 / material3 1.4.0 / ui 1.12.1**(⑦ §3.5 已测，本票复用该结论)。
> 写票期立了 **7 个一次性探针、24 条测试、4 条按预期转红**(清单与原文见 §15.1),
> 本票每一条 API 断言都指着这些实测结果,不指着文档。
> 交付侧的失实清理已就地写回本票:P5/§5.2/§10.5 的"`selected = selected` 自赋值能编译"已翻案、
> §8.5 的 `getOrNull` 与 §8.2 缺的 `showsMeta` import 是**编译实测不过**、§7.2 两处锚点计数已按
> `git grep -c` 更正、G3/G7 的 pathspec 按 README「只圈交付面」收窄(§13.2 R-8)、
> §10.4 T16 的形状按变异检验重写、§10.5「删掉「多选」项」一行低报 4 条已按实测更正。
> 写票人 = 设计方 A。实现方 B 照本票逐字执行;发现规格与代码矛盾 **停下来报告,不要自行改数值**
> (`docs/adr/0005` 的流程约束)。

---

## 0. 本票为什么存在，以及它**不是**什么

**是什么**:会话页气泡的三件事,一次做完。

1. **气泡操作浮层**。用户 2026-10-21 已裁(①§9.1):长按气泡 → **自带 `SelectionContainer`
   的操作浮层**(浮层内文本可按住自由复制,内含多选入口);tap 行为维持现状;多选态下
   "禁用 `SelectionContainer`、tap 归 toggle" 的既有约束保留。
2. **手势矩阵**。今天气泡上的手势是**半通的**:文本区被 `SelectionContainer` 占住,长按归
   文字选择;附件位自己带 `clickable`,长按被它当成一次点击吞掉(§3.5 实测)。"长按气泡"
   这句话在今天没有一条路径能兑现。本票把 (区域 × 手势 × 是否多选) 收成一张真值表(§8.1),
   每个格子有唯一归口。
3. **SIM 区段**。气泡下方那行"时间 + 卡号"是消息**从哪张卡收发**的可见区段。它的判定
   (多卡才显示、入向说"发至 X"、空名不显、聚簇时整段抑制)活在现网,而它的测试数是 **0**
   (`git grep -n --untracked -E "simName|showMeta|clustersWithNewer" -- feature/conversation/src/test`
   零命中)。本票把它收口成单一真相(§8.5)并第一次给它上锁。

**本票不是**:

- **不是 ⑦(列表页)**。两处不共用浮层组件:⑦ 的列表长按是 **Screen 级 `ModalBottomSheet`**
  (一个实例服务全列表,内容不来自被长按行的组合),本票是 **行内 `DropdownMenu`**(内容 =
  本条正文,状态行局部)。⑦ §13.2 R-4 明写"不要现在抽公共组件,等 ③ 落地看第二个真实形状
  再说"——本票照办:**不抽**。
- **不是顶栏动作集的重写**。`MessageSelectionTopBar` 的分享/转发/保存/详情/重发/下载
  七个动作**一个都不动**,唯一真相仍在那里(§13.2 R-1)。本票浮层只放**两条**动作(§8.4)。
  **u8(2026-11-22)推翻:浮层五条 + 多选批量复制/转发,见 §17。**
- **不是 composer**。`SimSelectorRow`("自动" + 订阅 chip 那行)、`ComposeBar`、附件面板
  全属 ⑤(①§8:"composer / 附件面板三态 / SIM 覆盖层 / chip 样式令牌 | 规格 ⑤")。
  本票**不碰**它们,连里面的裸 dp 与硬编码中文都不收口——那是 ⑤ 的交付面。
- **不是"给气泡旁加头像"**。`MessagingAvatarSize.bubble = 28dp` 自 ② 起零调用点,① 的
  KDoc 写着"③ 起用"。**本票不用它**:气泡旁画不画头像、群聊里画谁,是产品裁,登记 §13.2 R-2。
- **不改 SIM/meta 的可见性规则**。规则一个字不动,本票只做令牌化 + 单一真相 + 测试(§12 W6)。

---

## 1. 目标 / 非目标

**目标**

- **G-A** 长按气泡任意一处(正文、内边距、状态行、meta 区段)**都**弹出操作浮层。
  兑现方式是摘掉气泡正文的 `SelectionContainer`(§3.1 实测:不摘就永远到不了指针栈)。
- **G-B** 浮层用实测可用的形态:`DropdownMenu` 挂在气泡自己的 `Box` 作用域里,
  正文作为它的**直接子组合**包在 `SelectionContainer` 里(§3.3、§3.9)。
- **G-C** 手势矩阵收成一张表(§8.1):附件位不再把长按吞成点击(实测会吞,§3.5);
  多选态下所有单击一律归翻选(今天点缩略图会跑出选择模式去开大图,§3.10-4)。
- **G-D** 聚簇几何落地,`MessagingCorner.bubbleClustered = 4dp` 拿到**第一个调用点**:
  同簇气泡靠邻居那一侧的**尾角**收成 4dp,并由像素断言锁死(§3.8)。
- **G-E** 文本气泡拿到宽度上限(今天完全没有):`widthIn(max = 窗口宽 × 令牌比例)`,
  实测该写法截得精确(§3.7)。附件位 200×240 保留数值、换成令牌。
- **G-F** 选中态补语义(`semantics { selected }`,今天零)+ 描边改走 `Surface(border = …)`,
  消掉第二处手写 12dp 圆角真相(§3.8、D9)。
- **G-H** SIM/meta 区段的判定收成 `ChatBubbleCluster` 的派生属性(§8.5),并补 T19–T21 三条测试。
- **G-I** 把 ① 遗留、且**会被本票打死**的 provenance 锚点改到活的调用点(C9,§7.2)。
- **G-J** 浮层触碰到的那几条硬编码中文串收进资源并同批出 zh-rCN(§8.3)。

**非目标**

- 不动 `ConversationViewModel` / `pagedRows` / `selectedIds` 的任何数据语义,不加新回调形参
  (浮层的两条动作都用现成的 `onToggleSelection` 与 `copyMessageText`)。
- 不动 `LazyColumn` 的 `contentPadding` / `verticalArrangement` / `reverseLayout`(§13.2 R-3)。
- 不做浮层**位置**断言:m3 1.4.0 的 `DropdownMenu` 没有锚定 API(§3.4 编译原文)。
- 不加依赖、不 bump 版本(§13.1)。
- 不碰 `src/com/android/messaging/**`、`MessageActions.kt`、`NotificationImages.kt`、
  `feature/widgets/**`、`proguard.flags`。

---

## 2. 前置：①②②b⑦ 已建立、本票不得违反的契约

| # | 契约 | 出处 |
|---|---|---|
| P1 | 聊天 UI 的每个 dp 都经 `:core:designsystem` 令牌解析;`feature/*` 里不写**新的**裸字面量,现存字面量"随各自触碰时顺带"收敛 | AGENTS.md 常见坑 7、① §4.3/§8 |
| P2 | provenance 证据 = **可 grep 的字面片段 + 文件名**,绝不写行号;KDoc 每条 provenance 断言打开必须对得上(C9) | ② §13 R13-3 |
| P3 | `:core:chatui` 只 `api(:core:designsystem)`,**不依赖 `:core:domain`**;域形状→原语形状由调用点映射 | ① 裁决 R8、②b D4 |
| P4 | 一个可点节点上**不许叠第二个指针输入**:`combinedClickable(...).selectable(...)` 会吃掉长按 | ⑦ §3.1、AGENTS.md 常见坑 9 |
| P5 | 选中态对外用 `Modifier.semantics { this.selected = … }` 表达。`this.` 是**编译要求**:与形参同名时省掉它,赋值目标绑到形参,报 `'val' cannot be reassigned`(§10.5 变异 A 实测);`assertIs*Selected` 两半边杀的是"写死" | ⑦ §5.2、README(两处的"自赋值能编译"已由本票翻案) |
| P6 | m3 1.4.0 的填充类画法:走组件自己的 `color`/`containerColor` 槽,不走 `Modifier.background` | AGENTS.md 常见坑 8、⑦ §3.8 |
| P7 | 图标由调用方以 `ImageVector` 传入,chatui 不 import 图标集 → chatui 零新增依赖 | ⑦ D5/§13.1 |
| P8 | 门禁写法:零命中门 `--untracked`;断言**语法形态**不断言词面;pathspec 只圈交付面;净室门永不 `-- .`;命令不接 `tail`/`head`;`test` 与 `assembleDebug` 不写在同一条命令 | `docs/spec/README.md` "门禁写法约定" |
| P9 | 一条 Compose 测试方法**只调一次 `setContent`**,多状态用 `mutableStateOf` 驱动 + `waitForIdle()` | ②b R15-10 |
| P10 | 净室:不使用上游 Stream 的源码/类名/函数名/资源名/字符串字面量/包名/Gradle 坐标 | `docs/adr/0005` |

---

## 3. 证据表（写票时实测；每条都给了核验命令）

> 行号是 2026-10-22 的**时间切片**,允许漂移;核验用片段。探针交付时已删(§10.6),
> 要复核任何一条,照 §15 的形状重写一次性探针。

### 3.1 气泡上的长按归谁：`SelectionContainer` 在场与否是唯一的分界线

```bash
./gradlew :core:chatui:testDebugUnitTest --offline --tests "*ProbeBubbleLongPress*"
```

被测温床:`Column(testTag + combinedClickable(onClick/onLongClick)) { Spacer(24dp); Text("hello") }`,
`selectable` 参数决定 `Text` 外面套不套 `SelectionContainer`。

| # | 组合 | 手势 | 结果 | 原文 |
|---|---|---|---|---|
| a1 | **无** `SelectionContainer` | `onNodeWithText("hello").performTouchInput { longClick() }` | **绿** | `assertEquals(listOf("long"), fired)` 通过 |
| a2 | 有 | 同上(长按文本) | **红** | `NullPointerException: Cannot invoke "android.view.Surface.destroy()" because "this.mSurface" is null` |
| a3 | 有 | `performSemanticsAction(SemanticsActions.OnLongClick)` | **绿(但无效)** | `PROBE-A3 fired=[long]` |
| a4 | 有 | 长按气泡节点 `(4f, 4f)`(`SelectionContainer` **外**的条带) | **绿** | `PROBE-A4 fired=[long]` |
| a5 | 有 | 长按气泡节点**中心**(落点在文本上) | **红** | 与 a2 同一条 NPE |

`tests="5" failures="2"`。**三条结论**:

1. 只要 `SelectionContainer` 包着气泡正文,**长按文本区就不归气泡的指针栈**(a2/a5 抢不走
   也不报错还好,它是直接**把 Robolectric 打死**——平台 magnifier 的 `Surface` 为 null)。
2. a4 说明"长按内边距/非文本区"今天是通的——现网那句 KDoc(`ConversationScreen.kt`
   "两手势不打架")描述的正是 a4,它**不是假话,但它覆盖不到用户真正会按的地方**。
3. 要让"长按气泡 = 弹浮层"这句真话成立,只有一条路:**摘掉气泡正文的 `SelectionContainer`**
   (a1 绿)。自由复制不能没有容器,所以它整体**搬进浮层**(D1)。

### 3.2 语义动作会绕过真实手势：现网 7 条长按测试**没在测手势**

`feature/conversation/src/test/.../ConversationScreenSmokeTest.kt` 里所有长按都写成
`performSemanticsAction(SemanticsActions.OnLongClick)`(grep `performSemanticsAction` 命中 3 处、
被 7 条测试方法使用)。a3 实测:这条 API **无论有没有 `SelectionContainer` 都能送达**
`combinedClickable`。也就是说它绕开了 §3.1 里那个真正决定成败的抢事件关系——
**a1/a2 换成长按语义动作就都绿,这七条测试对本票改动的区分度是 0**。

→ **D2**:本票交付面内,长按一律写真实触摸(`performTouchInput { longClick() }`),
`performSemanticsAction(OnLongClick)` 在 `ConversationScreenSmokeTest` 里**清零**(门 G5)。
`performClick()` 不在禁令内:⑦ 与 §3.3 实测浮层项 `performClick` 可点。

### 3.3 浮层形态选型：`DropdownMenu` 可点,裸 `Popup` 不可点

```bash
./gradlew :core:chatui:testDebugUnitTest --offline --tests "*ProbeBubbleOverlayForms*" --tests "*ProbeDropdownMenuAnchor*"
```

| # | 形态 | 断言 | 结果 | 原文 |
|---|---|---|---|---|
| b1 | 裸 `Popup` 内 `clickable` 项 | 触摸长按开 → `performClick` | **红** | `java.lang.AssertionError: expected:<[long, copy]> but was:<[long]>` |
| b2 | 裸 `Popup` 内 `SelectionContainer` 正文 | `assertExists` | 绿 | — |
| b3 | `DropdownMenu` + `DropdownMenuItem` | 长按开 → `performClick` | 绿 | — |
| b6 | 裸 `Popup` 项 | `performSemanticsAction(OnClick)` | 送达 | `PROBE-B6 fired=[copy]` |
| b4/b5 | 节点外 `performClick`(两种形态) | 是否触发 `onDismissRequest` | **不触发** | `PROBE-B4 fired=[tap]`、`PROBE-B5 fired=[tap]` |
| g4 | `DropdownMenu` 嵌在气泡自己的 `Box` 里 | 长按开 → 点项 → 关 | 绿 | `PROBE-G4 fired=[long, copy]` |

**结论**:裸 `Popup` 的内容在合成测试里**读得到、点不动**(只有语义动作够得着)——
把浮层写成 `Popup` 等于把它的测试面写成 0。`DropdownMenu` 两种打法都可点,嵌在行内也成(g4)。
b4/b5 另有一条:**`performClick` 打在节点外不会触发 `onDismissRequest`** →
本票**不写**"点外部关闭"的测试(写了必红),见 §10.2 末注。

### 3.4 m3 1.4.0 的 `DropdownMenu` API 面（编译实测,不是查文档）

| 断言 | 编译器原文 |
|---|---|
| **没有** `anchor` 形参 | `No parameter with name 'anchor' found.` |
| **没有** `DropdownMenuAnchor` 组合函数 | `Unresolved reference 'DropdownMenuAnchor'.` |
| **没有** `Modifier.dropdownMenuAnchor` | `Unresolved reference 'dropdownMenuAnchor'.` |
| 这些形参**存在且可用** | `modifier`、`offset: DpOffset`、`properties: PopupProperties`、`shape`、`containerColor`、`tonalElevation`、`shadowElevation`、`onDismissRequest`(g3 编译 EXIT=0) |
| 它**不是** experimental API | 探针文件只有 `@OptIn(ExperimentalFoundationApi::class)`,没有 `ExperimentalMaterial3Api`,仍编译通过 |

**结论**:本工具链下**没有**任何锚定 API。定位 = 组合位置(挂在气泡的 `Box` 里)+ 可选 `offset`。
所以本票**不做浮层位置断言、不写位置不变式**;谁想要"贴着气泡右上角"这种契约,得先换 UI 库版本。

### 3.5 附件子节点会把长按吞成它自己的点击；显式转传就通

```bash
./gradlew :core:chatui:testDebugUnitTest --offline --tests "*ProbeBubbleGeometry*" --tests "*ProbeBubbleDeliveryShapeTest*h1*"
```

| # | 形状 | 结果 | 原文 |
|---|---|---|---|
| g2 | 气泡内一个**普通 `clickable`** 子节点,对它长按 | 子节点把它当成**自己的 onClick** 放了,外层 `onLongClick` **从未**触发 | `PROBE-G2 longOnAttachment fired=[attachment-tap]` |
| g2 | 气泡内边距区(节点外)长按 | 什么都不发 | `PROBE-G2 longOnBubblePad fired=[]`(落点 `Offset(70f, 4f)`,节点宽 60px) |
| h1 | 子节点改成 `combinedClickable(onClick, onLongClick = 打开浮层)`,对它长按 → 点浮层项 | **绿** | `PROBE-H1 fired=[attachment-long, select]` |

**结论**:"长按缩略图弹浮层"不会自己成立——附件槽必须**显式**把长按转传(D6)。
g2 第二条同时记下一条手势纪律:**触摸落点必须在节点内**,写测试时别按出界(⑦ 也踩过同类)。

### 3.6 浮层本体：LazyColumn 行内 + 直接子组合 `SelectionContainer` 都可测

| # | 形状 | 结果 | 原文 |
|---|---|---|---|
| h2 | `DropdownMenu` 挂在 `LazyColumn` 行内的气泡 `Box`;正文包在 `DropdownMenuItem` 里 | 绿 | `PROBE-H2 fired=[long, select]` |
| h8 | 同上,但正文是 `DropdownMenu` 的**直接子组合**(不裹 item) | 绿 | `PROBE-H8 fired=[long, copy]`,且 `onNodeWithText("quoted body").assertExists()` 通过 |
| h9 | 浮层开着时,对浮层内 `SelectionContainer` 正文做**触摸长按**(自由复制的真实手势) | **红** | 与 a2 同一条 magnifier NPE(`Surface.destroy`) |
| h10 | 浮层开着时,对 `fillMaxSize` 外层节点下半部做一次真实 `down+up`(节点外触摸) | **不触发** dismiss | `PROBE-H10 fired=[]` |

**结论**:正文作直接子组合可测、且不抢同级项的点击(D15)。**自由复制这条手势在 Robolectric
不可证**(h9),本票只断言"正文在浮层里读得到",把它的手感留给真机(§12 W2 记账)。
h10 是"D5:浮层状态行局部"的实证依据之一——连真实触摸都测不到 dismiss 回调,
把状态外提到 Screen 就会留下"行回收后浮层自己再弹开"这种**测不出也兜不住**的状态。

### 3.7 最大宽实测：截断精确,但短文本不可断

```bash
./gradlew :core:chatui:testDebugUnitTest --offline --tests "*ProbeBubbleGeometryTest*g1*"
```

温床:`Box(fillMaxWidth) { Box(align(CenterEnd), testTag, widthIn(max = cap)) { Text(...) } }`,
`cap = LocalConfiguration.current.screenWidthDp.dp * 0.78f`。

```
PROBE-G1 capPx=249.59999
PROBE-G1 shortPx=2.0 longPx=250.0
```

- 超长文本(`"x".repeat(4000)`)停在**恰好** cap:差 0.4px(断言容差 ±1.5px 通过)。
- 短文本 "hi" 量到 **2.0px**——Robolectric 的文本度量是退化的。
  → 只能断**上限这一边**:"短气泡不撑满"这类断言在本工具链**先天无意义**,不写(§10.1 T6)。
- 度量 API:`ui-test 1.12.1 **没有** assertWidthIsAtMost`(编译不通过),
  宽度从 `fetchSemanticsNode().boundsInRoot.width` 取(**属性**,不是函数)。

### 3.8 选中描边两条画法都画得出，但只有一条留得住单一真相

```bash
./gradlew :core:chatui:testDebugUnitTest --offline --tests "*ProbeBubbleDeliveryShape*"
```

温床:`Surface(color = 0xFFEAEAEA, shape = RoundedCornerShape(12.dp))`,左缘中线采样
(`x0`/`x1`),中心采样(`mid`)对照。

| # | 画法 | 实测 |
|---|---|---|
| h6 | 现网画法:`Modifier.border(2.dp, Color.Blue, RoundedCornerShape(12.dp))` 挂在 `Surface` 的 modifier 链上 | `PROBE-H6 x0=ff0000ff x1=ff0000ff mid=ffeaeaea` |
| h7 | `Surface(border = BorderStroke(2.dp, Color.Blue), shape = …)` | `PROBE-H7 x0=ff0000ff x1=ff0000ff mid=ffeaeaea` |

**两条都画得出来,像素同值**——这跟 ⑦ §3.8 的 `Modifier.background` 情形**相反**(那条被
`Surface` 的不透明 container 整层盖掉)。所以选择理由不是"能不能画",而是**真相份数**:
h6 必须再手写一个 `RoundedCornerShape(12.dp)`,而本票之后气泡本体的角会随聚簇变成
**非对称**(D7),描角与体角就成了两个会各自漂移的真相(h6 现网正是这个形状:
`shape = RoundedCornerShape(12.dp)` 出现 2 次,一次给本体、一次给描边)。
h7 只交出一个 `BorderStroke`,描边形状由 `Surface` 自己的 `shape` 决定。**取 h7**。

**聚簇角能不能用像素区分?能**:

| # | 温床 | 实测(角内 2dp 采样点) |
|---|---|---|
| h3 | 160×48dp 的 `Surface(color = Red)`,同一节点先 `RoundedCornerShape(12.dp)` 后 `bottomEnd = 4.dp` | `PROBE-H3 wide=fffafafa tight=ffff0000` |

即 12dp 角时该点落在圆**外**(读到身后 `0xffafafa`),4dp 角时落在圆**内**(读到红)。
算术:`(12-d)·√2 > 12` 与 `(4-d)·√2 ≤ 4` 在 `d = 2dp` 同时成立(窗口 d ∈ [1.17, 3.51))。
→ T5 用 `(w-2, h-2)` 采样断聚簇角真的收紧了,且它**不是**恒真式(① 裁决 R9 禁的那类)。

### 3.9 浮层状态该活在哪一行:h10 + 回收语义

`onDismissRequest` 在两种"外部动作"下都不触发(b4/b5 语义点击、h10 真实触摸),
而行被 `LazyColumn` 回收时组合直接离开,更不会回调。于是:

- 状态**外提**到 Screen(⑦ 的 sheet 形状)→ 行滚出去再滚回来,`expanded` 仍为 true,
  浮层**自己再弹开**,而这条路径在本工具链里测不到(h10 已证 dismiss 侧不可观测)。
- 状态**行局部** `remember { mutableStateOf(false) }` → 行离开组合,浮层与状态同灭。

⑦ 用 Screen 级是有道理的(它的 sheet 内容不来自被长按行的组合,而是 id 入参,且 snackbar
本就是屏幕级);本票的浮层内容**就是本行正文**,所以行局部更贴。两条都写进 §10 供 C 对照。

### 3.10 现网既有事实（本票要动的东西，全是锚点不是行号）

`feature/conversation/src/main/kotlin/.../ConversationScreen.kt`:

1. 气泡正文的双分支:`if (selectionMode) { Text(…) } else { SelectionContainer { Text(…) } }`,
   带那句 KDoc"S7a.5 P-B:长按进选择模式/选择态点击翻选…两手势不打架"。
2. 指针栈在 `Surface` **内部**的 `Column` 上:`.combinedClickable(onClick = { if (selectionMode) onToggleSelection() }, onLongClick = onToggleSelection)`。
3. 选中态画法:`.border(width = 2.dp, color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(12.dp))`,
   而本体 `shape = RoundedCornerShape(12.dp)` 在同一个 `Surface` 上另写一遍(§3.8)。
4. 附件槽:`AsyncImage(… .clickable { onOpenAttachment(attachment.uri, attachment.contentType) })`
   与非图片附件 `Text(… .clickable { … })`——两处都**不看 `selectionMode`**,
   所以多选态下点缩略图会**跑出选择模式去开大图**(现网行为,本票按 §8.1 改掉)。
5. 图片附件上限是裸的 `.sizeIn(maxWidth = 200.dp, maxHeight = 240.dp)`;**文本气泡零上限**。
6. meta 区段由形参 `showMeta: Boolean` 驱动,调用点算 `showMeta = !clustersWithNewer(…)`,
   SIM 名由 `simSubscriptionName(message, multiSim = selfSubs.size >= 2, selfParticipants)` 解析
   —— 这套判定**本票不动**(D12),只换驱动形状。
7. `Modifier.testTag("message_bubble")` 存在但**全仓零测试消费者**
   (`git grep -n --untracked "message_bubble" -- feature app` 只命中声明那一行)。
8. 顶栏 KDoc 那句 `BottomSheet 长按菜单与系统长按复制冲突且无法支持多选`(源自 `99f9c85d`)。
   ①§9.1 已裁:它**不约束** ③。但本票落地后它是**假话**(浮层回来了),必须改写(§8.7)。
9. 硬编码中文串,全在本票触碰的气泡面里:`"发送失败"`、`"发送中…"`、`"图片附件"`、
   `"附件:" + attachment.contentType`。(顶栏的 `"更多动作"`、`SimSelectorRow` 的 `"自动"`/
   `"SIM n"`、`ComposeBar` 的 `"输入消息"`、`AttachmentChipsRow` 的 `"移除附件"` **不在**本票面,归 ⑤/⑥。)
10. 未装载占位行 `Box(modifier = Modifier.fillMaxWidth().height(56.dp))` 在 ③ 重写的
    `items` lambda 内 → 顺带收敛(①§8"随各自触碰时顺带")。

---

## 4. 决定

| # | 决定 | 理由 / 被否的方案 |
|---|---|---|
| D1 | 气泡正文**不再**包 `SelectionContainer`;自由复制整体搬进浮层 | §3.1:a1 绿(摘掉后长按可达指针栈)、a2/a5 红(不摘就抢走手势**且打死 Robolectric**)。**否**:保留容器、只在多选态摘——那正是现网,而"长按气泡"在非多选态仍然按不到 |
| D2 | 本票交付面的长按一律**真实触摸**手势;`performSemanticsAction(OnLongClick)` 清零 | §3.2:语义动作绕过抢事件关系,对 ③ 的改动**零区分度**。**否**:沿用旧写法——测试全绿而真机手势根本没变 |
| D3 | 浮层 = `DropdownMenu`(挂在气泡自己的 `Box` 作用域),不用裸 `Popup` | §3.3:b1 红(裸 Popup 项触摸点不动)对 b3/g4/h8 绿。**否**:`Popup` 加 `performSemanticsAction(OnClick)` 凑测试(b6 能送达)——那是把测试写成绕开用户手势,D2 同源的反例 |
| D4 | **不做**浮层位置断言/位置契约 | §3.4:m3 1.4.0 无 `anchor`、无 `DropdownMenuAnchor`、无 `Modifier.dropdownMenuAnchor`(三条编译原文)。定位能力不在我们手里 |
| D5 | 浮层的 `expanded` 状态**行局部**(`remember`),不外提到 Screen | §3.9:外提会留下"行回收→滚回来自己再弹开"且 `onDismissRequest` 在测试面不可观测(h10 `fired=[]`)。**否**:⑦ 的 Screen 级形状——那里 sheet 内容是 id 入参,不是本行组合 |
| D6 | 附件槽**显式转传长按**(`combinedClickable(onClick = onAttachmentTap, onLongClick = onBubbleLongPress)`),且多选态下附件单击改翻选 | §3.5:g2 实测普通 `clickable` 把长按吞成自己的 onClick;h1 实测转传即通。§3.10-4 是现网缺陷(多选态点缩略图跑出选择模式),①§9.1 那句"tap 归 toggle"就是它的正解 |
| D7 | 聚簇用 `ChatBubbleCluster` 枚举(4 档)承载,`tightTop/tightBottom/showsMeta` 全部**由它派生** | §3.10-6:今天 meta 抑制由 `showMeta` 形参单独驱动,圆角单独写死 12dp。收成一个枚举后,"与更新一条同簇"只有一处真相(meta 抑制 = `!showsMeta` = 下缘收紧)。**否**:两个 bool 形参——把"哪条边收紧"的算术散到调用点 |
| D8 | 尾角收成 `MessagingCorner.bubbleClustered`(4dp),**只收尾侧**(出向 = End 侧,入向 = Start 侧),其余角保持 12dp | ① 给该令牌的定位就是"内侧小圆角/外侧大圆角",且 `MessagingCorner` 的 KDoc 明写"供需要非对称圆角的调用点自行组装 Shape"。像素可证(§3.8 h3)。**否**:四角一起收——那与"气泡主体圆角 12dp"的档失去区分,也和方向对齐无关 |
| D9 | 选中态走 `Surface(border = BorderStroke(MessagingBubble.selectionStroke, colorScheme.primary))`,**不用** `Modifier.border`;并补 `Modifier.semantics { this.selected = selected }` | §3.8:两条画法像素同值(h6/h7 `x1=ff0000ff`),但 h6 要再手写一次圆角 → 两真相。今天气泡**没有任何** selected 语义(P5 要求的形状它缺)。描边**不加底色**:气泡 container 已是 `primaryContainer`/`surfaceVariant`,而入向 container 恰是 ⑦ 的选中色 `surfaceVariant`,同色不可辨(⑦ D11 那条"两个语义不该同色"在此更硬) |
| D10 | 浮层动作 = **「多选」+「复制」两条**;其余单条动作唯一真相仍在顶栏 | ①§9.1 只要求"内含多选入口",自由复制已由正文容器满足。把顶栏七项抄进浮层 = 两套可见性真相要各自维护。**否**:抄整套。**u8(2026-11-22 用户裁定)推翻:浮层扩为五条,见 §17.1** |
| D11 | 复制项可见性复用 `Message.canCopyToClipboard()`,复制动作复用 `copyMessageText(...)` | 两者都活在 `:feature:conversation`(`MessageActions.kt` **只读不改**)。顶栏与浮层同判据 = 一处真相 |
| D12 | SIM/meta 区段的**可见性与文案规则一个字不改**(多卡才显、入向 `conversation_incoming_sim_name`、空名不显、聚簇整段抑制) | §3.10-6:这套判定有 legacy 锚点(旧 `ConversationMessageView` 的 `sim_name`/`message_status` 行),且今天**零测试**。本票给它上锁(T19–T21),不在同一票里既改规则又补锁 |
| D13 | 文本气泡最大宽 = `widthIn(max = LocalConfiguration.current.screenWidthDp.dp * MessagingBubble.maxWidthFraction)`,`maxWidthFraction = 0.78f`(`us`) | §3.7:该写法截断精确(249.6/250.0)。今天文本气泡**无上限**,长文本一路顶到行两端,D7/D8 的尾角在这种形状下读不出聚簇。**否**:固定 200dp 上限(平板上荒谬)、`fillMaxWidth(0.78f)`(那是**强制**宽度,短气泡会被撑开) |
| D14 | 浮层正文作 `DropdownMenu` 的**直接子组合**(不裹 `DropdownMenuItem`) | §3.6:h8 实测可命中且同级项照点。裹成 item 会给它一个多余的点击语义与涟漪(读作"可点的正文"),直接子组合才是"能选的文本" |
| D15 | chatui **零新增依赖**;浮层不放图标 | `DropdownMenu`/`SelectionContainer`/`BorderStroke` 全在已在位的 material3/foundation 基线里(§3.4/§3.6 探针未加任何依赖即编译)。P7 的同一形状 |
| D16 | 本票只资源串化气泡面那 4 条中文串(`conversation_message_failed` / `_pending` / `conversation_attachment_image` / `conversation_attachment_label`) | §3.10-9:它们在本票逐字重写的行里,不收口就是"顺手留下硬编码"。en 环境下这 4 条从中文变英文——**修 bug,不是回归**,记 §12 W5 |

---

## 5. `ChatBubble` 契约（`:core:chatui`，新建 `ChatBubble.kt`）

### 5.1 签名（逐字）

```kotlin
@Composable
fun ChatBubble(
    outgoing: Boolean,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
    selected: Boolean = false,
    cluster: ChatBubbleCluster = ChatBubbleCluster.Isolated,
    content: @Composable ColumnScope.() -> Unit,
)
```

- `modifier` 挂在**气泡本体 `Surface` 的链上**,不是行容器:行容器的满宽由组件持有
  (§5.2)。于是调用点 `modifier = Modifier.testTag("message_bubble")` 落到的就是气泡本身,
  §3.10-7 那条零消费者的 tag 从此有测试消费者(T4/T5/T6/T7 全打它)。
- `outgoing` 是**唯一的方向真相**:对齐侧、container 色、尾角在哪一侧,全由它派生(不变式 I-2)。
- `onClick` 有默认值 `{}`:非多选态下单击本就没动作(①§9.1"tap 行为维持现状"),
  调用点不必每条都传;`onLongClick` **无**默认值——浮层是本票存在的理由,不给就编译不过。
- `content` 是 `ColumnScope`:调用点要在里面写 `Modifier.align(Alignment.End)` 摆 meta 行
  (现网就是这么写的),所以不给 `ColumnScope` 就接不上。
- **不给** `shape`、`color`、`maxWidth` 形参:三个都由 `outgoing`/`cluster` + 令牌推导。
  调用点重新交一份就是第二真相。

### 5.2 实现体（逐字）

```kotlin
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatBubble(
    outgoing: Boolean,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
    selected: Boolean = false,
    cluster: ChatBubbleCluster = ChatBubbleCluster.Isolated,
    content: @Composable ColumnScope.() -> Unit,
) {
    val inner = MessagingCorner.bubbleClustered
    val body = MessagingCorner.bubble
    val shape = RoundedCornerShape(
        topStart = if (cluster.tightTop && !outgoing) inner else body,
        topEnd = if (cluster.tightTop && outgoing) inner else body,
        bottomStart = if (cluster.tightBottom && !outgoing) inner else body,
        bottomEnd = if (cluster.tightBottom && outgoing) inner else body,
    )
    val cap = LocalConfiguration.current.screenWidthDp.dp * MessagingBubble.maxWidthFraction
    Box(modifier = Modifier.fillMaxWidth()) {
        Surface(
            modifier = modifier
                .align(if (outgoing) Alignment.CenterEnd else Alignment.CenterStart)
                .widthIn(max = cap)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .semantics { this.selected = selected },
            shape = shape,
            color = if (outgoing) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
            border = if (selected) {
                BorderStroke(MessagingBubble.selectionStroke, MaterialTheme.colorScheme.primary)
            } else {
                null
            },
        ) {
            Column(modifier = Modifier.padding(MessagingSpacing.s), content = content)
        }
    }
}
```

- **`Column` 里没有 `verticalArrangement`**:现网气泡的子项靠各自的 `padding(bottom = …)`
  拉开(§8.2),给 Column 加 `spacedBy` 会把每条间隙再算一遍 = 视觉变更。保持"无 arrangement"。
- `semantics { this.selected = selected }` 的 **`this.` 不能省**,但失败方式不是"静默同义反复":
  与形参同名时,赋值左边的简单名按词法作用域绑到那个 `val` 形参(优先级高于隐式接收者
  `SemanticsPropertyReceiver` 的扩展属性),编译器直接报 `'val' cannot be reassigned`
  (§10.5 变异 A 实测)。**本票与 P5 早先那句"自赋值能编译,只能由 T3 的 false 半边杀"失实,就地翻案**
  ——那个变异不存在。T3 两半边照旧要: true 半边杀"漏挂 semantics / 恒 false",false 半边杀"恒 true"。
- 上面这些**逐字块不含 import 清单**,而 `this.selected = …` 用的 `selected` 是
  `androidx.compose.ui.semantics.selected` **扩展属性**,必须单独 import——
  `git grep -n --untracked "^import androidx\.compose\.ui\.semantics\." -- core/chatui/src/main`
  交付态每个挂 semantics 的文件都带 `semantics` + `selected` 两行(`ChatListRow.kt`/`ChatBubble.kt`)。
  同理 `cluster.showsMeta` 要 `import dev.bipinnatus.messaging.core.chatui.showsMeta`(§8.2,
  该条**实测编译不过**:`Unresolved reference 'showsMeta' on receiver of type 'ChatBubbleCluster'`)。
- 描边**只走 `border =` 形参**,所以 `ChatBubble.kt` 里不该出现 `import androidx.compose.foundation.border`
  (门 G3)。
- `combinedClickable` **不带 role**:现网气泡就没带(`Role.Button` 是 ⑦ 那条列表行的形状),
  本票不改 a11y 角色,只补 `selected`。
- `widthIn` 只作**上限**,父约束更窄时父约束赢(分屏/折叠下不会溢出)。
  分母是 `screenWidthDp`(配置窗口宽,整数 dp,不含装饰条),不是父节点实测宽——D13 已记账。
- `LocalConfiguration` 不是 `android.*`,与本模块"零 Android 依赖"的旧锚点无关
  (`git grep -n --untracked "^import android\." -- core/chatui/src/main` 交付时仍须零命中)。

### 5.3 不变式

- **I-1**:气泡上一个且只有一个 `pointerInput` 来源(`combinedClickable`)。正文没有
  `SelectionContainer`,附件槽的指针栈属于**子节点**(§3.5 实测它们会抢事件,这是
  D6 显式转传的原因,不是"叠在同一节点上的第二个选择器")。
- **I-2**:`outgoing` 单向驱动三处——对齐侧、container 色、尾角侧;不许出现第二处方向判断。
- **I-3**:`cluster` 单向驱动两处——`tightTop`/`tightBottom`(角),而 `showsMeta` 与
  `tightBottom` 是同一个派生(D7)。meta 抑制规则**不**另存一份。
- **I-4**:`selected` 单向驱动两处——语义 `selected` 与描边存在性;两处只能同源(P5 的形状)。
- **I-5**:`Isolated` 档的几何**等于**现网(四角 12dp、无描边时同色)——非聚簇气泡不许有像素变化(§12 W6)。

---

## 6. `ChatBubbleCluster` 与浮层契约（同文件族）

### 6.1 `ChatBubbleCluster`（放 `ChatBubble.kt`，逐字）

```kotlin
/**
 * 气泡在它所属聚簇里的位置。视觉轴按现网 `LazyColumn(reverseLayout = true)` 的落位定义:
 * index 越大越靠**上**,所以"更旧一条"在上方、"更新一条"在下方。
 */
enum class ChatBubbleCluster {
    /** 不与任何邻居同簇:四角全圆,meta 区段照常显示。 */
    Isolated,

    /** 同簇最上(最旧)的一条:下缘收紧。 */
    Top,

    /** 同簇中间一条:上下都收紧。 */
    Middle,

    /** 同簇最下(最新)的一条:上缘收紧。 */
    Bottom,
}

/** 上缘是否收紧。只有本模块的角组装读它,故 internal。 */
internal val ChatBubbleCluster.tightTop: Boolean get() = this == Middle || this == Bottom

/** 下缘是否收紧(= 与更新一条同簇)。 */
val ChatBubbleCluster.tightBottom: Boolean get() = this == Middle || this == Top

/**
 * 是否显示 meta 区段(时间 + SIM 卡号)。聚簇抑制的唯一真相:
 * 与更新一条同簇(下缘收紧)时整段不显示——旧 ConversationMessageView 的抑制语义。
 */
val ChatBubbleCluster.showsMeta: Boolean get() = !tightBottom
```

### 6.2 `ChatBubbleActionOverlay`（新建 `ChatBubbleActionOverlay.kt`，逐字）

```kotlin
/** 浮层里的一条动作。label 由调用点从资源串取:chatui 不持有任何字符串资源。 */
@Immutable
data class ChatBubbleAction(val label: String, val onClick: () -> Unit)

/**
 * 长按气泡后的操作浮层(规格 ③ D3/D14/D15)。
 *
 * 正文 = 被长按那条消息的文字,包在 [SelectionContainer] 里给系统自由复制;
 * 它是 [DropdownMenu] 的**直接子组合**,不裹成菜单项(D14)。
 * 挂在气泡自己的 Box 作用域里,expanded 状态**行局部**(D3/D5)。
 */
@Composable
fun ChatBubbleActionOverlay(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    actions: List<ChatBubbleAction>,
    modifier: Modifier = Modifier,
    body: String? = null,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
    ) {
        if (!body.isNullOrEmpty()) {
            SelectionContainer {
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(
                        horizontal = MessagingSpacing.s,
                        vertical = MessagingSpacing.xs,
                    ),
                )
            }
        }
        actions.forEach { action ->
            DropdownMenuItem(text = { Text(text = action.label) }, onClick = action.onClick)
        }
    }
}
```

- `DropdownMenu` 的实参**全用具名**:§3.4 只证明了这些形参存在,没证明它们的位置顺序;
  位置写法在下一个 minor 版本就可能散架。
- **不写 `offset`**:§3.4 说 `offset: DpOffset` 存在,但它能做的我们都不需要,而"贴着气泡"
  这件事没有 API 可保证(D4)。
- **不写 `SelectionContainer` 的 `enabled` 形参**:该版本没有(现网那句 KDoc 已经记过这条:
  "该版本无 enabled 参数")。多选态的关闭由调用点的 `expanded = overlayOpen && !selectionMode`
  承担(浮层整体不出现),正文容器本身不需要开关。
- `body: String? = null`:附件型消息无正文时浮层只剩动作项(T11 锁这条)。

### 6.3 不变式

- **I-6**:浮层不持有任何字符串字面量、任何图标引用(D15/P7;`ChatBubbleAction.label` 是入参)。
- **I-7**:`actions` 的顺序由调用点决定,组件不排序不插默认项——"首项是多选"这条契约写在 §8.4 的调用点。

---

## 7. 令牌追加与 provenance 改写（`:core:designsystem` `Dimens.kt`）

### 7.1 新增 `MessagingBubble`（逐字）

```kotlin
/**
 * 气泡几何(规格 ③)。方向、聚簇、宽度、描边都从这里取,
 * 不在 chatui 或 feature 里写裸 dp。
 *
 * 本对象里每个**数值来源就是本票删掉的那条字面量**的令牌,provenance 一律
 * `current-code`,证据锚 = 令牌使用点(`git grep -n "MessagingBubble.<名>"`),
 * 原始字面量与它当时的宿主文件记在 `docs/spec/03-*.md` §3.10 的切片表里。
 */
object MessagingBubble {
    /**
     * 文本气泡最大宽 = 窗口宽的比例。provenance = `us`(取代"长文本一路顶满行":
     * 0.78 留出让出对齐侧与 ② 头像档的呼吸位;③ 落地后允许视觉微调)。
     */
    const val maxWidthFraction: Float = 0.78f

    /** 图片附件位最大宽。provenance = `current-code`(原 ConversationScreen.kt 的 200.dp)。 */
    val attachmentMaxWidth: Dp = 200.dp

    /** 图片附件位最大高。provenance = `current-code`(原 ConversationScreen.kt 的 240.dp)。 */
    val attachmentMaxHeight: Dp = 240.dp

    /** 选中描边宽度。provenance = `current-code`(原 `border(width = 2.dp, …)`)。 */
    val selectionStroke: Dp = 2.dp

    /** 非图片附件行的下缘间隙。provenance = `current-code`(原 `padding(bottom = 2.dp)`)。 */
    val attachmentLabelGap: Dp = 2.dp

    /** 分页未装载占位行高。provenance = `current-code`(原 `Box(…height(56.dp))`)。 */
    val placeholderRowHeight: Dp = 56.dp
}
```

**不开新间距档**:气泡内边距(8dp)、meta 行内间距(4dp)、图片附件下缘(4dp)全部复用
`MessagingSpacing.s` / `MessagingSpacing.xs`——① 的规矩是"新增档位前先看这里能不能复用"
(`Dimens.kt` `MessagingSpacing` KDoc)。圆角复用已在位的 `MessagingCorner.bubble` /
`bubbleClustered` / `attachment` / `thumbnail`(D8 让 `bubbleClustered` 第一次有调用点)。

### 7.2 必须同步改写的 provenance 锚点（本票会打死它们）

§3.10 核验过:以下锚点在 ③ 落地后**在生产面零命中**(只剩 `Dimens.kt` 里自己的那句话)。
不改写就是 C9 违规(② §13 R13-3 的同一条:锚点必须"打开就对得上")。

| 令牌 | 现在的锚点(会被打死) | 改成 |
|---|---|---|
| `MessagingCorner.bubble` | ConversationScreen.kt 的 `RoundedCornerShape(12.dp)` | 证据锚 = 令牌使用点:`ChatBubble.kt` 读 `MessagingCorner.bubble`;原字面量由 ③ 收口 |
| `MessagingCorner.attachment` | ConversationScreen.kt 图片附件的 `clip(RoundedCornerShape(8.dp))` | 证据锚 = 令牌使用点:`ConversationScreen.kt` 的 `clip(MessagingShapes.attachment)`(交付态命中 1 个调用点)。**本行早先写的"`AttachmentChipsRow` 的 `shape = MessagingShapes.attachment`"失实**:那一处今天仍是 `RoundedCornerShape(8.dp)`,归 ⑤(§13.2 R-8) |
| `MessagingCorner.thumbnail` | ConversationScreen.kt 的 `clip(RoundedCornerShape(6.dp))` | 证据锚 = `clip(MessagingShapes.thumbnail)` 使用点 |
| `MessagingSpacing.m`(12dp) | 第一半"ConversationScreen.kt 的 `RoundedCornerShape(12.dp)`" | 删掉那一半,只留 `ContactPickerScreen.kt` 的 `padding(start = 12.dp)`(该锚已核验存活) |
| `MessagingSpacing.s`(8dp) | 两半都指向 ConversationScreen.kt:一个气泡 `padding(8.dp)`、一个 `PaddingValues(8.dp)` | 气泡那一半移进 `ChatBubble.kt`(改述为令牌使用点);`PaddingValues(8.dp)` 与 `ComposeBar` 的 `padding(8.dp)` 两半**都还活着**,不动 |
| `MessagingSpacing.xs`(4dp) | `spacedBy(4.dp)` | **本行早先"仍命中 3 处(SimSelectorRow / AttachmentChipsRow / ComposeBar)"失实**:写票时 `ConversationScreen.kt` 里是 **5 处**(`git grep -c -F "spacedBy(4.dp)" HEAD -- <file>` = 5,多一个 LazyColumn 的 `verticalArrangement` 和气泡 meta 行),③ 把 meta 行那一处令牌化成 `spacedBy(MessagingSpacing.xs)`,交付态剩 **4 处**(LazyColumn / SimSelectorRow / AttachmentChipsRow / ComposeBar)。锚仍然活着 → **不动**的结论不变 |

核验命令(C 用):每条 `git grep -n --untracked -F "<新锚>" -- core feature` 命中 ≥ 1。

---

## 8. 调用点改造（`feature/conversation/.../ConversationScreen.kt`）

### 8.1 手势矩阵真值表（逐字实现这个,别自由发挥）

| 区域 | 手势 | 非多选态 | 多选态 |
|---|---|---|---|
| 气泡正文/内边距/状态行/meta 区段 | 单击 | **无动作**(①§9.1"tap 维持现状") | `onToggleSelection()` |
| 同上 | 长按 | **打开浮层**(G-A) | `onToggleSelection()`(现状保留) |
| 图片附件缩略图 | 单击 | `onOpenAttachment(uri, contentType)` | `onToggleSelection()`(改:D6) |
| 图片附件缩略图 | 长按 | 打开浮层(转传,D6) | `onToggleSelection()` |
| 非图片附件行(标签) | 单击 / 长按 | 同上两行 | 同上两行 |
| 浮层正文 | 触摸长按 | 系统自由复制(**本工具链不可测**,§3.6 h9) | 浮层不出现,无此格 |
| 浮层动作项 | 单击 | 执行该动作并关闭浮层 | 不适用 |
| 日期分隔行 / 快滚条 / 顶栏 / SIM 选择行 | — | 不在 ③ 手势面(§0) | 不在 ③ 手势面 |

三个归口函数是这张表的全部实现,写一次、别在格子里就地发挥:

```kotlin
val onBubbleTap: () -> Unit = { if (selectionMode) onToggleSelection() }
val onBubbleLongPress: () -> Unit = { if (selectionMode) onToggleSelection() else overlayOpen = true }
fun onAttachmentTap(uri: String, contentType: String) {
    if (selectionMode) onToggleSelection() else onOpenAttachment(uri, contentType)
}
```

### 8.2 `MessageBubble` → `MessageBubbleRow`（private，形状逐字）

`showMeta: Boolean` 形参**删掉**,换成 `cluster: ChatBubbleCluster`(门 G4)。函数改名理由:
它现在拥有浮层装配与两槽手势,不再只是"一个气泡"。

```kotlin
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubbleRow(
    message: Message,
    onOpenAttachment: (uri: String, contentType: String) -> Unit,
    simName: String?,
    cluster: ChatBubbleCluster,
    selected: Boolean,
    selectionMode: Boolean,
    onToggleSelection: () -> Unit,
) {
    var overlayOpen by remember { mutableStateOf(false) }        // D5:行局部
    val context = LocalContext.current
    val onBubbleTap: () -> Unit = { if (selectionMode) onToggleSelection() }
    val onBubbleLongPress: () -> Unit = {
        if (selectionMode) onToggleSelection() else overlayOpen = true
    }

    fun onAttachmentTap(uri: String, contentType: String) {
        if (selectionMode) onToggleSelection() else onOpenAttachment(uri, contentType)
    }

    ChatBubble(
        outgoing = message.state.isOutgoing,
        onLongClick = onBubbleLongPress,
        onClick = onBubbleTap,
        modifier = Modifier.testTag("message_bubble"),
        selected = selected,
        cluster = cluster,
    ) {
        message.attachments
            .filter { it.contentType.startsWith("image/") }
            .forEach { attachment ->
                AsyncImage(
                    model = attachment.uri,
                    contentDescription = stringResource(R.string.conversation_attachment_image),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .padding(bottom = MessagingSpacing.xs)
                        .sizeIn(
                            maxWidth = MessagingBubble.attachmentMaxWidth,
                            maxHeight = MessagingBubble.attachmentMaxHeight,
                        )
                        .clip(MessagingShapes.attachment)
                        .combinedClickable(
                            onClick = { onAttachmentTap(attachment.uri, attachment.contentType) },
                            onLongClick = onBubbleLongPress,
                        ),
                )
            }
        message.attachments
            .filter { !it.contentType.startsWith("image/") }
            .forEach { attachment ->
                Text(
                    text = stringResource(
                        R.string.conversation_attachment_label,
                        attachment.contentType,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(bottom = MessagingBubble.attachmentLabelGap)
                        .clip(MessagingShapes.thumbnail)
                        .combinedClickable(
                            onClick = { onAttachmentTap(attachment.uri, attachment.contentType) },
                            onLongClick = onBubbleLongPress,
                        ),
                )
            }
        Text(text = message.text ?: "", style = MaterialTheme.typography.bodyMedium)
        if (message.state.isFailed) {
            Text(
                text = stringResource(R.string.conversation_message_failed),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelSmall,
            )
        } else if (message.state.isPending) {
            Text(
                text = stringResource(R.string.conversation_message_pending),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.End),
            )
        }
        if (cluster.showsMeta) {                                  // D7:唯一真相
            Row(
                modifier = Modifier.align(Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MessagingSpacing.xs),
            ) {
                if (simName != null) {
                    Text(
                        text = if (message.state.isIncoming) {
                            stringResource(R.string.conversation_incoming_sim_name, simName)
                        } else {
                            simName
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = messageTimeString(context, message.receivedTimestamp, System.currentTimeMillis()),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    val selectAction = ChatBubbleAction(
        label = stringResource(R.string.message_action_select),
        onClick = { overlayOpen = false; onToggleSelection() },
    )
    val actions = if (message.canCopyToClipboard()) {
        listOf(
            selectAction,
            ChatBubbleAction(
                label = stringResource(R.string.message_action_copy_text),
                onClick = {
                    overlayOpen = false
                    copyMessageText(context, message.text.orEmpty())
                },
            ),
        )
    } else {
        listOf(selectAction)
    }
    ChatBubbleActionOverlay(
        expanded = overlayOpen && !selectionMode,
        onDismissRequest = { overlayOpen = false },
        actions = actions,
        body = message.text,
    )
}
```

- `actions` **不能**写成 `buildList { add(ChatBubbleAction(label = stringResource(…), …)) }`:
  `stringResource` 是 `@Composable`,非 composable 的 `buildList` lambda 里调不到(编译错)。
  上面这个 `if/else listOf` 形状是**为可编译性**写的,不是风格。
- 「多选」在**首项**(与 ⑦ D7 的 sheet 首项同一约定),复制在其后。
- `cluster.showsMeta` 是 `ChatBubble.kt` 里的**扩展 val**,所以调用点必须单独
  `import dev.bipinnatus.messaging.core.chatui.showsMeta` —— 本票的 import 清单漏了它,交付时
  编译不过。编译器原文:`Unresolved reference 'showsMeta' on receiver of type 'ChatBubbleCluster'`。
  同批 import 还要带 `androidx.compose.ui.semantics.selected`(§5.2 的 `semantics { … }` 用它)。
- `message.text ?: ""` 保留:附件型消息今天也会画一个空 `Text`,改成不画是**视觉变更**,
  不在本票(§12 没有这条,写了就算超纲)。
- 浮层与气泡**同级**(同在 `MessageBubbleRow` 的组合里)——§3.6 h2/h8 实测的形状。
- `simSubscriptionName` / `messageTimeString` / `clustersWithNewer` 的**判定**都保持;
  后者被 `clusterOf` 取代(§8.5)。

### 8.3 资源串（`feature/conversation/src/main/res/values/strings.xml` + `values-zh-rCN`）

| key | en | zh-rCN | 用途 |
|---|---|---|---|
| `message_action_select` | `Select` | `多选` | 浮层首项(与 ⑦ `conversation_list_action_select` 同义不同页,各页各 key;§13.2 R-4) |
| `conversation_message_failed` | `Send failed` | `发送失败` | 状态行(D16) |
| `conversation_message_pending` | `Sending…` | `发送中…` | 状态行(D16) |
| `conversation_attachment_image` | `Image attachment` | `图片附件` | `AsyncImage` 的 `contentDescription`(D16) |
| `conversation_attachment_label` | `Attachment: %1$s` | `附件:%1$s` | 非图片附件行(D16)。zh 值**保持现网字面**`附件:%1$s`,en 从中文改成英文是修 bug |

- 复用既有 key:`message_action_copy_text`(en `Copy text` / zh `复制文字`)、
  `conversation_incoming_sim_name`。
- en 串**不含撇号**(⑦ §8.3 同一条:`cannot` 而非 `can\'t`),省一次 XML 转义。
- `values-zh-rCN/strings.xml` 里本票新增的 5 个 key 必须**同批**出现,否则中文环境回落 en
  (门 G7)。

### 8.4 浮层的装配位置（D3/D5/D10）

见 §8.2 末尾:`ChatBubbleActionOverlay` 由 `MessageBubbleRow` 自己挂,`overlayOpen` 由它自己
`remember`。**不**在 `ConversationScreen` 顶层加 `var actionMessage by remember …` 之类的
状态(那是 ⑦ 的形状,本票否掉,理由 §3.9)。浮层动作只有两条(D10),
所以 `ChatBubbleAction` 的列表是**就地构造**的,不需要一个 `List` 形参穿过 Screen。

### 8.5 聚簇与 SIM 区段的单一真相（G-H/D7/D12）

`clustersWithNewer(current, newer)` 换成对称判定 + 位置推导(同文件 private,判定内容逐字照旧):

```kotlin
/** 两条消息是否同簇(旧 ConversationMessageData.canClusterWithMessage 的判定面,内容零改动)。 */
private fun sameCluster(a: Message?, b: Message?): Boolean =
    a != null && b != null &&
        a.senderParticipantId == b.senderParticipantId &&
        a.state.isIncoming == b.state.isIncoming &&
        a.selfId == b.selfId &&
        kotlin.math.abs(a.receivedTimestamp - b.receivedTimestamp) <= CLUSTER_WINDOW_MILLIS

/**
 * 由两侧邻居窥视推出聚簇位置。视觉轴:reverseLayout 下 index 越大越靠上,
 * 故 [older] = index + 1(上方),[newer] = index - 1(下方);任一侧取到 null
 * (流首、占位未装载、日期分隔行)即不同簇。
 */
private fun clusterOf(older: Message?, current: Message, newer: Message?): ChatBubbleCluster {
    val above = sameCluster(older, current)
    val below = sameCluster(current, newer)
    return when {
        above && below -> ChatBubbleCluster.Middle
        above -> ChatBubbleCluster.Bottom
        below -> ChatBubbleCluster.Top
        else -> ChatBubbleCluster.Isolated
    }
}
```

`items` lambda 里的调用形状(替换今天那段 `showMeta = !clustersWithNewer(…)`):

```kotlin
val older = (if (index + 1 < rows.itemCount) rows[index + 1] else null)
    as? ConversationRow.MessageRow
val newer = (if (index > 0) rows[index - 1] else null)
    as? ConversationRow.MessageRow
…
cluster = clusterOf(older?.message, row.message, newer?.message),
```

- **本票原文这里写的是 `rows.getOrNull(index + 1)` —— 不存在,交付时编译不过**。编译器原文:
  `Unresolved reference 'getOrNull' on receiver of type 'LazyPagingItems<ConversationRow>'`(×2,
  两侧各一次)。`LazyPagingItems` 的取用面是 `get(index)` / `itemCount` / `peek(index)`,
  没有 `List` 那套 `getOrNull`;上面的**外层越界守卫**就是它的替代。
- `rows[-1]` 会不会越界:`LazyPagingItems.get(index)` 对**上越界**返回 null,但**负 index** 不在它的
  契约承诺里,所以 `index > 0` 必须在外面挡住(`index - 1` 在 index=0 时是 -1)。别写裸的 `rows[index - 1]`。
- 取到的是 `ConversationRow`,所以 `as? ConversationRow.MessageRow` 之后才是 `?.message`;
  分隔行取到 null = 不同簇,这条正是 T21 的锁(§10.4)。
- meta 抑制规则由 `cluster.showsMeta` 表达(§8.2)——`simSubscriptionName` 的判定
  (`multiSim = selfSubs.size >= 2`、空名不显)**一个都不改**(D12)。

### 8.6 KDoc 改写清单（C9 面，三条都在本票交付面）

| 位置(锚点片段) | 现文 | 改成 |
|---|---|---|
| `ConversationScreen` 里选择模式那段:`长按消息进**选择模式**` | 长按 = 直接进多选 | 长按气泡 = 弹操作浮层,浮层首项「多选」进多选(①§9.1 契约) |
| `MessageSelectionTopBar` 头:`BottomSheet 长按菜单与系统长按复制冲突且无法支持多选` | 说浮层被否掉了 | 说清两件事:顶栏仍是**多动作唯一真相**;长按浮层回来了,而"与系统复制冲突"这条由**浮层自带 `SelectionContainer`** 化解(①§9.1 的用户裁决 + 本票 §3.1) |
| 气泡内那句 `两手势不打架` | 描述"文本区归文字选择、附件行/内边距归翻选"的旧分工 | 改写 §8.1 矩阵:正文不再有选择容器,手势由 `onBubbleTap`/`onBubbleLongPress`/`onAttachmentTap` 三个归口承担 |

门 G6 断这三条旧片段零命中。**不要**为了过门把新说明写成含同一字面片段的句子——旧句陈述的是
已作废的裁决,留着它才是问题。

---

## 9. 交付文件清单

**新增(3 个,全在 `:core:chatui`)**
- `core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatBubble.kt`
  (`ChatBubble` + `ChatBubbleCluster` + 三个派生属性)
- `…/ChatBubbleActionOverlay.kt`(`ChatBubbleAction` + `ChatBubbleActionOverlay`)
- 测试:`core/chatui/src/test/kotlin/…/ChatBubbleTest.kt`、`…/ChatBubbleActionOverlayTest.kt`

**改动**
- `core/designsystem/src/main/kotlin/…/Dimens.kt`:追加 `MessagingBubble`(§7.1)+ 改写 5 条 provenance 锚(§7.2)
- `feature/conversation/src/main/kotlin/…/ConversationScreen.kt`:§8 全部
- `feature/conversation/src/main/res/values/strings.xml` + `values-zh-rCN/strings.xml`:§8.3 五条
- `feature/conversation/src/test/kotlin/…/ConversationScreenSmokeTest.kt`:§10.3
- `core/chatui/src/test/kotlin/…/DesignTokenContractTest.kt`:追加 `MessagingBubble` 六值契约测试。
  **本清单早先漏了这一条**:令牌一旦进契约测试就属交付面,漏记会让"改了哪个文件为什么"对不上(§9 是 C 的核对单)。
- `core/chatui/src/test/kotlin/…/ChatListRowTest.kt`:只改 T4 的 KDoc(P5 翻案:
  `this.` 是编译要求而非防同义反复),**断言一个字没动**。
- `docs/spec/README.md`:③ 状态行 + "写后续规格前必须知道的既有事实(③ 回合浮出)"一节
- `AGENTS.md`:Testing Quirks / Common Gotchas 各补本票浮出的条(§10.5)

**明确不碰**
- `MessageActions.kt`(只读它的 `canCopyToClipboard()` / `copyMessageText`)、`ConversationViewModel.kt`、
  `ConversationRows.kt`、`MediaPickerPanelSlot.kt`、`PeopleAndOptionsScreen.kt`、
  `SimSelectorRow` / `ComposeBar` / `AttachmentChipsRow` 的布局与串(⑤)、`:feature:conversationlist`(⑦)、
  两个 `build.gradle.kts`(零新增依赖,§13.1)。

---

## 10. 测试规格

### 10.1 `:core:chatui` 新增 `ChatBubbleTest`（Robolectric + `createComposeRule` + `@GraphicsMode(NATIVE)`）

| # | 断言 | 为什么必须存在 / 写法 |
|---|---|---|
| T1 | 真实触摸长按气泡 → `onLongClick` 恰好 1 次 | G-A 的正面锁。**必须**用 `performTouchInput { longClick() }`(D2),`import androidx.compose.ui.test.longClick` 要显式写 |
| T2 | 单击 → `onClick` 1 次且 `onLongClick` 0 次 | 收口"点击看着还行"的假象(⑦ T3 同法) |
| T3 | `selected = true` → `assertIsSelected()`;`selected = false` → `assertIsNotSelected()` | 两半边各杀一种"写死"(true 半边杀"漏挂 semantics / 恒 false",false 半边杀"恒 true"),只测一边等于没测(P5)。**原写"杀 `selected = selected` 自赋值"失实**——省 `this.` 编译不过,见 §5.2 翻案 |
| T4 | 入向气泡 `selected = true` 时左缘 `x = 1` 像素 = `colorScheme.primary`,`false` 时 = `colorScheme.surfaceVariant` | 锁 D9 的描边 + I-4 同源。类要 `@GraphicsMode(NATIVE)`;`captureToImage().asAndroidBitmap().getPixel(…)`(**不是** `toBitmap()`);色值从被测 composition 里取进变量(⑦ §15.4 手法) |
| T5 | 出向 + `cluster = Top` 时 `(w-2, h-2)` = `primaryContainer`;同一节点换 `Isolated` 后该点 **≠** `primaryContainer` | 锁 D7/D8(`bubbleClustered` 首用)。算术见 §3.8;`cluster` 用 `mutableStateOf` 驱动,一次 `setContent`(P9)。**不许**写成"两侧表达式恒等"的断言(① R9) |
| T6 | 超长正文气泡 `fetchSemanticsNode().boundsInRoot.width` == `screenWidthDp × MessagingBubble.maxWidthFraction`(±1.5px) | 锁 D13。**只断上限这一边**:短文本在 Robolectric 量到 2.0px,任何"短气泡不撑满"的断言先天无意义(§3.7) |
| T7 | 出向气泡右缘 x == 行右缘;入向气泡左缘 x == 行左缘(`boundsInRoot`) | 锁 I-2 的方向对齐(今天没有这条锁) |
| T8 | `Isolated/Top/Middle/Bottom` 四档的 `tightBottom`/`showsMeta` 真值表 + `MessagingCorner.bubbleClustered < MessagingCorner.bubble` | 锁 D7 派生与令牌关系。纯值断言,复用 `DesignTokenContractTest` 手法。**顺带钉死**:只有 `Isolated` 与 `Bottom` 显示 meta(= 今天"与更新一条同簇则隐藏"的同一句话) |

### 10.2 `:core:chatui` 新增 `ChatBubbleActionOverlayTest`

| # | 断言 | 写法 |
|---|---|---|
| T9 | `expanded = false` → 动作项不存在;`true` → 存在 | `expanded` 用 `mutableStateOf` 驱动,一次 `setContent`(P9) |
| T10 | 展开后:正文节点 `assertExists()` **且**动作项 `performClick()` 送达回调 | 照 §3.6 h8 的形状(直接子组合 + 同级项)。顺序:`waitForIdle()` → 断正文 → 点项 |
| T11 | `body = null` 与 `body = ""` → 正文节点不存在,动作项仍在 | 锁 §6.2 的 `isNullOrEmpty()` 分支(附件型消息) |
| T12 | 浮层挂在 `LazyColumn` 行内的气泡 Box 里:触摸长按气泡 → 项可命中可点 → 回调 1 次 | 照 §3.6 h2 形状(G-B 的可行性锁) |

- **不写**"点外部关闭"的测试:§3.3 b4/b5(语义点击)与 §3.6 h10(真实触摸)实测都不触发
  `onDismissRequest`。写了必红,而且红了也不说明产品坏了。
- **不写**"长按浮层正文出现选择柄"的测试:h9 实测该手势在本工具链打死 Robolectric。

### 10.3 `feature/conversation` 既有测试的改动（7 条方法的长按换形状）

`ConversationScreenSmokeTest`:`longPressHello()` 这个 private helper 与另两处内联
`performSemanticsAction(SemanticsActions.OnLongClick)` **全部改成真实触摸 + 点「多选」项**:

```kotlin
/** ③ 的形状:真实长按气泡 → 浮层 → 点「多选」进选择模式。 */
private fun longPressThenSelect(text: String) {
    composeRule.onNodeWithText(text).performTouchInput { longClick() }
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Select").performClick()   // Robolectric 默认 en;zh 值见 §8.3
}
```

覆盖这 7 条:`longPress_entersSelection_tapToggles_andCloseExits`、
`selection_multiSelect_hidesSingleActions_deleteDelegatesMulti`、`selection_copyIcon_writesClipboard`、
`selection_failedOutgoing_showsResendInOverflow_delegates`、
`selection_manualDownloadMms_showsDownloadInOverflow_delegates`、
`detailsDialog_viaSelectionOverflow_showsLegacyFields`、
`detailsDialog_simRowAppearsOnMultiSim_withSelfRecipientForIncoming`。

- 它们的**下游断言一个字不动**(进多选之后的世界没变),改的只是进门的方式。
- 挂屏继续走该文件的 `setContentScreen(repos)`(带 `NoRipple` 的宿主):
  Robolectric 4.17 软渲染下涟漪层重绘矢量会 NPE,那条既有记账不属本票、不去碰。
- 门 G5 断该测试文件里 `performSemanticsAction(SemanticsActions.OnLongClick)` 零命中。

### 10.4 `feature/conversation` 新增测试（新文件 `ConversationBubbleGestureTest.kt`，同 FakeRepos 夹具）

| # | 断言 | 锁 |
|---|---|---|
| T13 | 非多选态真实长按气泡 → `"Copy text"` 与 `"Select"` 两项存在,**且 `"1 selected"` 不存在** | W1(G-A 的产品可见面:长按不再直接进多选) |
| T14 | 长按 + 点 `"Select"` → `"1 selected"` 出现 | G-A + D10 首项契约 |
| T15 | 长按 + 点 `"Copy text"` → clipboard 内容 == 正文,**且**两项随后不存在 | D10/D11 + 关闭语义(唯一可测的关闭路径) |
| T16 | **多选态下长按两条(两行浮层同开)→ 点其中一项进多选 → 两条 `"Select"`/`"Copy text"` 计数归 0,再长按第三条 → `"2 selected"`** | §8.1 多选半边(`expanded = overlayOpen && !selectionMode`)。**本节早先写的"多选态下长按另一条 → `"2 selected"` 且浮层两项不存在"测不出这一半**:那条形状里 `overlayOpen` 从未被置起,删掉 `&& !selectionMode` 后照样全绿(实测:四条浮层/多选变异合跑那一次,手势 9 条里只红 3 条,少的正是 T16;单独注入这一条才转红)。必须先让浮层**真的开在多选之外**,再验多选把它关掉。 |
| T17 | 非多选态长按非图片附件行 → 浮层出现 | D6(h1 形状;选非图片槽是因为它不依赖 Coil 装载) |
| T18 | 多选态下单击非图片附件行 → 计数 +1,**且** `onOpenAttachment` **不被调用** | W3(D6 的现网缺陷修法) |
| T19 | SIM/meta 真值表四格,单条 `setContent` + 状态驱动:①单卡 → 卡号不存在、时间存在;②多卡 + 入向 + 有名 → `"to 卡一"` 存在;③多卡 + 出向 + 有名 → `"卡一"` 存在且**不**含 `"to "`;④多卡 + 空订阅名 → 卡号不存在 | D12/G-H(今天**零覆盖**,§0.3)。**示例串撞名**:`卡一` 既是 `SelfSubscription` 的 chip 名又是 `Participant.subscriptionName` 的气泡卡号,同一 `setContent` 里 `onNodeWithText("卡一")` 会同时命中两处,第④格"卡号不存在"就失去判据。交付版把 chip 名改 `主卡/副卡`、气泡卡号改 `乙卡`,两个词面互不相干,四格判据各自唯一。 |
| T20 | 同簇两条(相邻、同发件人、同方向、同 selfId、**同一时间戳**)→ 上面那条的 meta 区段**整段不显示**,下面那条显示 | D7 的调用点半边(`clusterOf` 的 Top/Bottom 推导)。两条时间戳取同一个值,让"跨午夜的假阳性窗口"归零:Robolectric 4.17 的 `System.currentTimeMillis()` 是**真实墙钟**、不可钉(`mainClock.advanceTimeBy` / `ShadowSystemClock.advanceBy` 都不移动它,`ShadowSystemClock.setCurrentTimeMillis` 在 4.17 不存在)。方向性靠 `getBoundsInRoot` 的 y 轴,而它**必须**配 `useUnmergedTree = true`:merged semantics 会把正文与 meta 塌成同一个矩形(实测两条都返回 `DpRect(8,180,35,268)`),不取叶子则"meta 属于下面那条"永远为假。 |
| T21 | 被日期分隔行隔开的两条同发件人消息(Δ 正好 60 秒,仍在簇窗内)→ 两条都显示 meta(不同簇) | §8.5 的 null 侧(分隔行打断聚簇)。两条锚在**本地午夜两侧**,与运行时刻无关。两个既有事实要认:① 分隔行**成对出现**(`dateSeparatorBetween` 对最旧一组也补头部分隔),所以只能 `onAllNodesWithTag("conversation_date_separator").onFirst()`,写 `onNodeWithTag(…)` 会因"期望恰好 1 个"红;② 标签口径是整 24 小时(`numberOfDaysPassed`)而非日历日,午夜前 30 秒那条也写 `Today` → §13.2 R-9。 |

- T19/T20/T21 都打 `onNodeWithText(…)` 而不是 tag(气泡 tag 在 T4/T5 之后归 chatui 测试用)。
- 手势落点纪律见 §3.5-g2:**必须在节点内**;`width`/`height`/`center`/`toPx()` 在
  `performTouchInput { }` 里直接可用,`size` 属性**没有**(⑦ 踩过)。

### 10.5 变异检验（C 专用，非交付物）

| 变异 | 必须转红 |
|---|---|
| 把 `SelectionContainer` 加回气泡正文 | T1(长按不再送达,直接打死 Robolectric) |
| `semantics` 整条写死 `this.selected = false`(或漏挂 `semantics`) | T3 的 true 半边。**注**:早先列在这里的"`selected = selected` 自赋值"**不是可行变异**——省 `this.` 编译期即 `'val' cannot be reassigned`(§10.5 变异 A) |
| `semantics` 整条写死 `this.selected = true` | T3 的 false 半边 |
| 描边退回 `Modifier.border(…)` 并再手写一次 12dp 圆角 | 像素同值,**测不出** → 由门 G3 的 import 形态抓(诚实记账:这条不是测试能杀的) |
| `cluster = Top` 时角组装条件写反(`tightBottom` 用在 top 位) | T5 |
| `bubbleClustered` 换成 `bubble` 的值 | T5 |
| `showsMeta` 改成 `!tightTop` | T8 + T20 |
| 删掉 `widthIn(max = cap)` | T6 |
| 附件槽把 `combinedClickable` 退回 `clickable` | T17(回到 g2 那条实测行为) |
| `onAttachmentTap` 去掉 `selectionMode` 分支 | T18 |
| 浮层动作里删掉「多选」项 | **实测 12 红**:手势 5 条(T13/T14/T16/T17/T18)+ 既有冒烟 7 条(T15 靠复制项独立存活,绿)。本节早先写"T14 + 既有 7 条"**低报了 4 条**——凡是"长按 → 点某项"的形状都依赖首项存在,不止 T14(实测:两个类合跑 22 条,红 12) |
| 复制项 `onClick` 去掉 `overlayOpen = false` | T15(本表早先没有这行,交付时补测:手势 9 条里独红) |
| `expanded = overlayOpen` 去掉 `&& !selectionMode` | T16(**重写后的形状**才杀得住:先让浮层真开在多选之外)。四条合跑那一次它独绿,原因就是 §10.4 T16 那一行记的空档 |
| 长按气泡改回**直接** `onToggleSelection()`(不弹浮层) | 实测 13 红 = 手势 6 条(T13–T18 全红,T19/T20/T21 与浮层无关所以绿)+ 既有冒烟 7 条(实测:整模块 58 条,红 13)。本票存在的理由,双向都锁 |
| `older`/`newer` 窥视**越过**日期分隔行再看一格(`?: rows[index ± 2]`) | T21(本表早先没有这行,交付时补测:手势 9 条里独红,卡号计数 2 → 1)。**这条就是"按消息下标算邻居"的诱惑**:行模型下标与消息下标只在无分隔行时重合 |
| 长按改回 `performSemanticsAction(OnLongClick)` | 全绿而产品坏了 → 由门 G5 的语法形态抓(§3.2 已证测试面无区分度) |

### 10.6 一次性探针的处置（交付时**全部删除**）

写票期共 7 个探针、24 条测试(§15.1)。B 交付前须删净并复跑
`./gradlew :core:chatui:testDebugUnitTest --offline` = **BUILD SUCCESSFUL(exit 0)**;
门 G8(`class Probe[A-Z]` 零命中)是防回归门。§3 的实测结论**不可复跑**,
C 要复核任何一条,照 §15 的形状重写一次性探针即可。

**交付期另立 1 个探针,同样已删**:时钟探针(为验"能否把 `now` 钉到本地午夜")。结论:
Robolectric 4.17 里 `System.currentTimeMillis()` 是**真实墙钟**,`mainClock.advanceTimeBy(60_000)`
与 `ShadowSystemClock.advanceBy(…)` 都不移动它(实测漂移 Δ≈2ms / Δ=0),
而 `ShadowSystemClock.setCurrentTimeMillis` **不存在**(编译器原文
`Unresolved reference 'setCurrentTimeMillis'`;`javap` 只给 `currentTimeMillis` / `nanoTime` /
`setNanoTime` / `advanceBy` / `simulateDeepSleep` / `reset`)。于是 T20 改成"两条取同一时间戳"、
T21 改成"锚在午夜两侧",跨午夜的假阳性窗口在设计上归零,而不是靠时钟魔法。详见 §10.4 两行。

---

## 11. 门禁（交付报告须逐条贴命令与退出码；命令不接管道）

| # | 门 | 命令 |
|---|---|---|
| G1 | 气泡正文的 `SelectionContainer` 已摘,自由复制活在浮层里 | `git grep -n --untracked -E "^import androidx\.compose\.foundation\.text\.selection\.SelectionContainer" -- feature/conversation/src/main` → 零命中;<br>`git grep -n --untracked "SelectionContainer {" -- core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatBubbleActionOverlay.kt` → ≥ 1 |
| G2 | 指针栈唯一:选择器 API 不进 chatui(整包出局,所以不列具名成员) | `git grep -n --untracked -E "^import androidx\.compose\.foundation\.selection\." -- core/chatui/src/main` → 零命中 |
| G3 | 描边走 `Surface(border = )`,不挂 `Modifier.border` | `git grep -n --untracked -E "^import androidx\.compose\.foundation\.border" -- core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatBubble.kt core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatBubbleActionOverlay.kt feature/conversation/src/main` → 零命中;<br>`git grep -n --untracked "BorderStroke" -- core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatBubble.kt` → ≥ 1。<br>**pathspec 于 2026-10-22 收窄**:原写法扫整个 `core/chatui/src/main`,而 ②b 的 `AvatarStack.kt` 合法地用 `Modifier.border` 画头像**环**(宽度/形状都走 `MessagingAvatarStack.ringWidth` / `MessagingShapes.avatar`,与本票的气泡选中描边无关),于是门被上一票的交付面打死(实测原写法命中 1 行 = `AvatarStack.kt` 的 import)。按 README「pathspec 只圈交付面」改成点名两个文件,收窄后零命中。 |
| G4 | 聚簇与 meta 收成单一真相 | `git grep -n --untracked -E -e "showMeta" -e "clustersWithNewer" -- feature/conversation/src/main` → 零命中;<br>`git grep -n --untracked "cluster.showsMeta" -- feature/conversation/src/main` → ≥ 1。<br>**改名前先读这条**:两个断言不互相命中,只是因为新名 `showsMeta` 与旧名 `showMeta` 差一个 `s`(沙盒实测:含 `cluster.showsMeta` 的行不被 `-e "showMeta"` 命中)。把这个 `s` 抹平,零命中门就变成永远红。 |
| G5 | 长按全部走真实手势 | `git grep -n --untracked -E "performSemanticsAction\(\s*SemanticsActions\.OnLongClick" -- feature/conversation/src/test` → 零命中。`-E` 下 `\s` 在这套 git 里是活的(沙盒实测命中单行写法);但 grep 逐行匹配,格式化折成两行的调用它看不见——这条只是**提前抓抄错的人**,行为锁在测试面。 |
| G6 | 三条作废 KDoc 已改写(旧裁决的字面陈述不许留) | `git grep -n --untracked -E -e "长按消息进\*\*选择模式\*\*" -e "两手势不打架" -e "BottomSheet 长按菜单与系统长按复制冲突" -- feature/conversation/src/main` → 零命中 |
| G7 | 硬编码中文串与裸圆角/裸尺寸清零;新串同批带 zh-rCN | `git grep -n --untracked -E -e "发送失败" -e "发送中" -e "图片附件" -- feature/conversation/src/main/kotlin` → 零命中;<br>`git grep -n --untracked -E -e "RoundedCornerShape\(\s*200" -e "RoundedCornerShape\(\s*240" -- feature/conversation/src/main/kotlin/dev/bipinnatus/messaging/feature/conversation/ConversationScreen.kt` → 零命中;<br>`git grep -n --untracked -E -e "message_action_select" -e "conversation_message_failed" -e "conversation_message_pending" -e "conversation_attachment_image" -e "conversation_attachment_label" -- feature/conversation/src/main/res/values-zh-rCN` → **≥ 5**(五个 key 都要有中文,否则回落 en);<br>`git grep -n --untracked "message_action_select" -- feature/conversation/src/main/res/values` → ≥ 1。<br>**2026-10-22 交付时两处收窄,都记在 §13.2**:① 圆角半边按用户裁只抓 `200/240` 那一处形态(R-8,宽写法今天命中 1 行 = `AttachmentChipsRow` 的 `8.dp`,归 ⑤);② 中文串半边的 pathspec 必须落在 `src/main/kotlin`——写票时的 `src/main` 把 `res/values-zh-rCN/strings.xml` 一起扫进来,而那一支正是 §8.3 要求保留的中文译文,于是 G7 第一半与第四半(G7c 的 ≥5)**互相打死、门永红**(实测:宽 pathspec 命中 3 行,全在 zh-rCN)。收窄后第一半零命中。 |
| G8 | 探针已删(写票期 7 个,见 §15.1) | `git grep -n --untracked -E "class Probe[A-Z]" -- core feature` → 零命中 |
| G9 | 气泡本体不许叠第二个 `pointerInput` 选择器,且 `semantics` 走 `this.` 限定 | `git grep -n --untracked "this.selected = selected" -- core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatBubble.kt` → ≥ 1;<br>`git grep -n --untracked -E -e "\.selectable\(" -e "\.toggleable\(" -- core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatBubble.kt` → 零命中 |
| G10 | 浮层形态是 `DropdownMenu`,不是裸 `Popup`(§3.3 实测点不动) | `git grep -n --untracked -E "^import androidx\.compose\.ui\.window\.Popup" -- core/chatui/src/main` → 零命中;<br>`git grep -n --untracked "DropdownMenu(" -- core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatBubbleActionOverlay.kt` → ≥ 1 |
| G11 | 附件位真的**转传**了长按(D6 不是写在注释里的) | `git grep -n --untracked "onLongClick = onBubbleLongPress" -- feature/conversation/src/main/kotlin/dev/bipinnatus/messaging/feature/conversation/ConversationScreen.kt` → **≥ 3**(气泡 + 图片槽 + 非图片槽) |
| G12 | chatui 交付面零裸 dp、零 `android.*` import | `git grep -n --untracked -E "[0-9]+(\.[0-9]+)?\.dp" -- core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatBubble.kt core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatBubbleActionOverlay.kt` → 零命中;<br>`git grep -n --untracked -E "^import android\." -- core/chatui/src/main` → 零命中 |
| G13 | 净室 | `git grep -n --untracked -i "getstream" -- app core feature build-logic gradle src res assets '*.kts' '*.pro'` → 零命中(**pathspec 于 2026-10-22 加宽**:仓库根 `src/` `res/` `assets/` 经 `app/build.gradle.kts` 的 `srcDirs("../src")` 编进 `:app`,窄写法等于没搜;加宽后实测仍 exit 1。见 README「门禁写法约定」) |
| G14 | 真跑(**三条命令分三次执行**,退出码分别贴) | `./gradlew :core:chatui:testDebugUnitTest --offline`<br>`./gradlew :feature:conversation:testDebugUnitTest --offline`<br>`./gradlew :app:assembleDebug --offline` |

G14 措辞同 ⑦ G10:**不允许任何既有失败**。Windows 上跑前照 AGENTS.md 先 `./gradlew --stop`
(测试 APK 文件锁),再分别执行三条命令。

---

## 12. 预期行为/视觉变更白名单（超出即超纲）

| # | 变更 | 性质 |
|---|---|---|
| W1 | 长按气泡不再直接进多选,而是弹浮层,首项「多选」进多选 | **交互变更**(①§9.1 契约;T13/T14 锁) |
| W2 | 气泡正文不再可直接长按选中(自由复制整体搬进浮层内) | **行为变更**(D1;a1/a2/a5 实测分界)。浮层内的复制手感**本工具链不可证**(h9),交付报告须写"真机复核" |
| W3 | 多选态下点击附件缩略图 = 翻选(今天 = 跑出选择模式开大图) | **行为变更**(D6,修 §3.10-4 的现网缺陷;T18 锁) |
| W4 | 同簇气泡靠邻居一侧的尾角由 12dp 收成 4dp | **视觉变更**(D7/D8,T5 锁像素;`Isolated` 档像素不变 = I-5) |
| W5 | en 环境下状态行/附件行的 4 条文案从中文变英文 | **文案修复**(D16/§8.3)。zh-rCN 值逐字保持现网中文 |
| W6 | 未选中、非聚簇的气泡几何与颜色**不变**;`Isolated` 档四角仍 12dp | **不变**(I-5;T5 的 `Isolated` 半边就是钉这条,写错就红) |
| W7 | 选中气泡新增 `semantics selected`(读屏能念出"已选中"),描边画法换成 `Surface(border = )` | **a11y 变更 + 代码变更**;像素实测同值(h6/h7 完全一致),所以视觉上**不变**(D9) |
| W8 | 长文本气泡最大宽 = 窗口宽 78%(今天无上限) | **视觉变更**(D13,T6 锁上限;真机复核长文本换行) |

---

## 13. 明确不做 + 后续登记

### 13.1 依赖面：本票**零新增依赖**

- `:core:chatui`:`DropdownMenu`/`DropdownMenuItem`(material3)、`SelectionContainer`(foundation)、
  `BorderStroke`/`combinedClickable`/`semantics`(foundation/ui)、`LocalConfiguration`/`widthIn`(ui +
  foundation-layout)全部经 `messaging.compose` 基线在手——§3 的 7 个探针**没改过一行 build 文件**
  就编译并跑通了。
- `:feature:conversation`:`:core:chatui` 与 `:core:designsystem` 都已在位;
  本票不用 `material-icons-extended`(浮层无图标,D15/P7)。
- 目录(catalog)与版本表**一个字不动**。

### 13.2 登记（本票不做，各自需要用户裁或独立票）

- **R-1** 浮层与顶栏的**动作重叠**:今天浮层只有「多选」「复制」两条(D10)。
  若产品要把转发/详情/分享也放进浮层,那要先解决"两处可见性真相"的收敛方向(把动作集抽成
  一个 `List<MessageAction>` 由一处计算),那是独立的重构票。**u8(2026-11-22 用户裁定)已做:
  浮层扩为五条,可见性判定仍单点在 `Message` 扩展,见 §17.1。**
- **R-2** `MessagingAvatarSize.bubble = 28dp` **仍零调用点**。① 的 KDoc 说"③ 起用",
  本票**不用**它并在 §0 明写理由:气泡旁画不画头像、群聊画谁,是产品裁(需要用户拍),
  且入向/出向两侧的头像与 ②b 的 `avatarTilesOf` 投影要一起设计。**留下的尾巴**:
  `Dimens.kt` 那句"规格 ③ 起用"必须改成"③ 未消费,待产品裁"(门不抓,靠 C9 人工核)。
- **R-3** 簇内**间距收紧**(同簇气泡之间间隙小于簇间)本票**不做**:它要把 `LazyColumn` 的
  `verticalArrangement = spacedBy(4.dp)` 改成 0 + 每条自摊上缘间隙,连带日期分隔行与未装载
  占位行的几何一起动,和 ③ 的浮层/手势无耦合。只做了几何可证的**角**(W4)。
- **R-4** ⑦ 说"不要现在抽公共组件":本票照办——`ChatBubbleActionOverlay` 与 ⑦ 的
  `SheetItem`/`ModalBottomSheet` **形状不同、状态所有权不同**(§3.9),不合并。
  若将来出现第三个真实浮层形状(⑤ 的 SIM 覆盖层是候选),届时再抽。
- **R-5** 浮层**位置**与**超出屏幕**的行为无 API 可控(§3.4),也没有测试面(h10)。
  最上一条靠 `DropdownMenu` 自己的 popup 定位,真机若发现贴边气泡的浮层被推出可视区,
  那是换 material3 版本或自绘 Popup + 手工测量锚点(而裸 `Popup` 在本工具链点不动,§3.3 b1)
  的独立裁决。
- **R-6** 非多选态**单击气泡无动作**(①§9.1"tap 维持现状")。旧 Bugle 在这里是"打开详情/退键盘",
  本票不加——加它就是改产品语义。
- **R-7** `createComposeRule` 在 ui-test 1.12.1 **已弃用**(编译器原文指向
  `androidx.compose.ui.test.junit4.v2.createComposeRule`,并说明 v2 改用 `StandardTestDispatcher`)。
  本票全仓继续沿用 v1:换 v2 会波及既有全部 Compose 测试的时序假设,属独立 hygiene 票。
- **R-8** 门 **G7 的"裸圆角清零"半边按用户裁收窄**(2026-10-22)。交付态 `ConversationScreen.kt`
  仍剩 1 处 `RoundedCornerShape(8.dp)`,宿主是 `AttachmentChipsRow`——那是 ①§8 分给 ⑤ 的
  "chip 样式令牌"面,本票不碰。G7 那一行改成两个 `-e`,只抓本票真正收口的形态:
  `-e "RoundedCornerShape\(\s*200" -e "RoundedCornerShape\(\s*240"`(实测零命中,门绿);
  旧的宽写法 `-e "RoundedCornerShape\("` 现在命中 1 行(写票时 6 行,③ 打死 5 处)。
  **留给 ⑤**:把那一处换成 `MessagingShapes.attachment`,与本票的 `clip(MessagingShapes.attachment)` 同源。
- **R-9** 日期分隔行的**插入判定**用日历日(`ConversationRows` 的 `dayOf`),**标签文案**用整 24 小时
  (`MessageTimeFormat` 的 `numberOfDaysPassed`)。两口径不重合的直接后果:本地午夜前 30 秒与午夜后
  30 秒这两条之间**插了分隔行**,而两条标签都写 `Today`(T21 实测,已在该测试 KDoc 记账)。
  本票不修:改任何一侧都会动既有会话分页/文案语义,且"居中时间分组"的口径是产品裁。

---

## 14. Inspiration (clean-room)

本票借鉴的是**交互结构**:长按消息 → 一个贴着该消息的浮层,浮层里正文可读可自由复制、
下面排几条动作,其中一条通往多选。实现全部走本仓已解析的 `material3` 1.4.0 公开 API
(`DropdownMenu` / `DropdownMenuItem` / `Surface(border = BorderStroke(…))`)与
`foundation` 1.12.1 的 `combinedClickable` / `SelectionContainer` / `Modifier.semantics`,
聚簇角度、0.78 上限与 2dp 描边都由本仓令牌算术与 §3 的实测推出来;
未复制、未移植、未改名引用上游 Stream Chat Android 的任何源码、类名、函数名、资源名、
字符串字面量或包名。

---

## 15. 附录：写票期一次性探针的留存（交付时删除，实测形状留在本票）

### 15.1 探针清单（7 个文件、24 条、4 条按预期转红）

全部在 `core/chatui/src/test/kotlin/dev/bipinnatus/messaging/core/chatui/`。
复跑命令:`./gradlew :core:chatui:testDebugUnitTest --offline --tests "*Probe*"`
→ `24 tests completed, 4 failed`(exit ≠ 0;4 条红**就是结论**,不是待修)。

| 文件 | 目的 | 实测 |
|---|---|---|
| `ProbeBubbleLongPressTest.kt` | §3.1 的 a1–a5:SelectionContainer 在场与否 / 语义动作 / 内边距落点 | `tests="5" failures="2"`(a2、a5 打死在 magnifier NPE) |
| `ProbeBubbleOverlayFormsTest.kt` | §3.3 的 b1–b6:Popup vs DropdownMenu、点外 dismiss | `tests="6" failures="1"`(b1 红 = 裸 Popup 点不动) |
| `ProbeDropdownMenuApiTest.kt` | §3.4 具名形参是否存在 + 可选中正文 | `tests="1" failures="0"`,`PROBE-G3 dismissed=0` |
| `ProbeDropdownMenuAnchorTest.kt` | §3.3 g4:菜单嵌进气泡自己的 Box 的完整往返 | `tests="1" failures="0"`,`PROBE-G4 fired=[long, copy]` |
| `ProbeBubbleGeometryTest.kt` | §3.7 g1 宽度上限 + §3.5 g2 嵌套可点子节点归属 | `tests="2" failures="0"`,`PROBE-G1 capPx=249.59999 longPx=250.0 shortPx=2.0` |
| `ProbeBubbleDeliveryShapeTest.kt` | §3.5–§3.8 的 h1/h2/h3/h5/h6/h7(交付面形状 + 两种描边 + 聚簇角像素) | `tests="6" failures="0"`;`PROBE-H3 wide=fffafafa tight=ffff0000`、`PROBE-H6/H7 x0=ff0000ff x1=ff0000ff mid=ffeaeaea` |
| `ProbeBubbleOverlayBodyTest.kt` | §3.6 的 h8/h9/h10(直接子组合正文 / 浮层内长按 / 节点外真实触摸) | `tests="3" failures="1"`(h9 红 = magnifier NPE,同 a2) |

(另:`ProbeDropdownMenuAnchorModifierTest.kt` 立过又当场删了——它回答的是
"有没有 `Modifier.dropdownMenuAnchor`",答案是 `Unresolved reference`,不需要留存。)

### 15.2 已验证的手势形状（T1/T13–T18 照此写，别猜 API）

```kotlin
// 气泡没有 SelectionContainer 时,长按其纯文本子节点就送达外层 clickable(h5 实测 fired=[long])
compose.onNodeWithText("first").performTouchInput { longClick() }   // import androidx.compose.ui.test.longClick
compose.waitForIdle()
```

```kotlin
// 浮层完整往返:长按 → 项存在 → 点项 → 回调到位(h1/h2/h8 实测形状)
var open by remember { mutableStateOf(false) }      // 必须在 setContent 里 remember,或测试里提到外面
compose.setContent {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.testTag("row")) {
            Box(
                Modifier
                    .testTag("bubble")
                    .size(width = 120.dp, height = 40.dp)
                    .combinedClickable(onClick = { fired += "tap" },
                                       onLongClick = { fired += "long"; open = true }),
            ) { Text(text = "hello") }
            DropdownMenu(expanded = open, onDismissRequest = { fired += "dismiss" }) {
                SelectionContainer { Text(text = "quoted body") }     // 直接子组合,D14
                DropdownMenuItem(text = { Text("SelectAction") },
                                 onClick = { fired += "select"; open = false })
            }
        }
    }
}
compose.onNodeWithTag("bubble").performTouchInput { longClick() }
compose.waitForIdle()
compose.onNodeWithText("quoted body").assertExists()
compose.onNodeWithText("SelectAction").performClick()
```

### 15.3 已验证的像素形状（T4/T5 照此写）

```kotlin
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)          // 没有它 getPixel 拿不到真像素
class ChatBubbleTest {
    @Test fun tailCornerTightensInsideACluster() {
        val cluster = mutableStateOf(ChatBubbleCluster.Top)
        var container = Color.Unspecified
        compose.setContent {
            container = MaterialTheme.colorScheme.primaryContainer
            ChatBubble(outgoing = true, onLongClick = {}, cluster = cluster.value,
                       modifier = Modifier.testTag("bubble")) { Text(text = "x") }
        }
        compose.waitForIdle()
        fun tail(): Int {
            val bmp = compose.onNodeWithTag("bubble").captureToImage().asAndroidBitmap()
            return bmp.getPixel(bmp.width - 2, bmp.height - 2)     // 尾角内缩 2dp,算术见 §3.8
        }
        assertEquals(container.toArgb(), tail())                   // Top:bottomEnd = 4dp → 画得到
        cluster.value = ChatBubbleCluster.Isolated
        compose.waitForIdle()
        assertNotEquals(container.toArgb(), tail())                // Isolated:12dp → 画不到
    }
}
```

- `asAndroidBitmap()`(`androidx.compose.ui.graphics` 的顶层扩展)与 `toArgb()` **都要显式 import**,
  否则编译错 `Unresolved reference 'asAndroidBitmap' on receiver of type 'ImageBitmap'`。
  `toBitmap()` 在本工具链**不可用**(⑦ §3.8 同一条)。
- 采样点**不许打在文字上**;气泡四角天然是空白(内边距 8dp > 采样 2dp),所以角采样安全。

### 15.4 已验证的宽度形状（T6 照此写）

```kotlin
val capPx = with(compose.density) {                       // 或用 LocalConfiguration 的 dp 值,与组件同源
    (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp * 0.78f)
}
val node = compose.onNodeWithTag("message_bubble").fetchSemanticsNode()
assertTrue("bubble must stop at the cap: ${node.boundsInRoot.width} vs $cap",
    kotlin.math.abs(node.boundsInRoot.width - cap) <= 1.5f)
```

- `boundsInRoot` 是**属性**,写 `boundsInRoot()` 会得 `Cannot be invoked as a function`。
- ui-test 1.12.1 **没有** `assertWidthIsAtMost`。
- `assertEquals(msg, int, int, int)` 会绑到 **double 重载**而静默通过(②b/⑦ 踩过)——
  度量比较一律写 `assertTrue(msg, abs(a - b) <= tol)`。

### 15.5 写票期踩过的 API 坑（B 直接照此躲）

| 坑 | 原文 |
|---|---|
| `longClick()` 是顶层扩展 | 不 import → `Unresolved reference 'longClick'`(`import androidx.compose.ui.test.longClick`) |
| 触摸作用域没有 `click(Offset)` | `TouchInjectionScope` 里 `click` → `Unresolved reference 'click'`;节点外真实触摸写 `down(Offset(x, y))` + `up()` |
| `asAndroidBitmap` / `toArgb` 需显式 import | 见 §15.3 |
| `DropdownMenu` 无 `anchor` 形参 | `No parameter with name 'anchor' found.`(§3.4) |
| `mutableStateOf` 写在 `setContent` **里**且不 `remember` | 每次重组重建,写入永不生效(g4 曾因此假绿不成立) |
| `SelectionContainer` 无 `enabled` 形参 | 现网 KDoc 已记;多选态的关闭只能靠不渲染(§6.2) |
| `createComposeRule` 已弃用 | 编译器指向 `…ui.test.junit4.v2`;R-7,继续沿用 v1 |

---

## 16. ③-r2 追加裁定：整行命中 / 选中底色分侧 / 浮层重做 / 自绘选择菜单（2026-10-23 写票）

**本节是本票的增量规格，与 §4/§5.2/§6.2/§8.1/§8.2/§10/§11/§12 冲突时以本节为准。**
它推翻的是**裁决**（D9 的半句、D15 的后半句、D10 的项集），不是 §3 的实测事实；
§3 所有读数仍然成立，只是不再是"最终形状"的证据。本节自己的证据全部记在 §16.2–§16.6，
每条都是 2026-10-23 的一手读数（`--offline`，复跑命令见 §16.13）。

### 16.0 需求原文与逐条裁决

用户 2026-10-23 的原文（逐字）：

> conversation screen气泡浮层与stream这边的样式及实现相比差太多了,并且根本没有为selectioncontainer提供菜单选项。
> 选择态不仅要为气泡添加线框,还要改变选中的气泡底色,还有点击选择不能只点到气泡上才能选择,
> 而是点到气泡所在的那一行就算选中了气泡。

| 需求 | 用户裁决（原文选项） | 落点 |
|---|---|---|
| ① 整行命中："点到气泡所在的那一行就算选中" | **"与点气泡完全一致"**——同一手势层：长按弹浮层、多选态翻选；附件/图片子节点仍然优先 | D17 |
| ② 选中改底色 | **"primary / secondaryContainer 分侧"**：出向 container→`primary`、文字→`onPrimary`；入向→`secondaryContainer` | D18（翻案 D9 半句） |
| ③ 出向选中后描边与底色同色不可辨 | **"描边改 `onPrimary`"**（只改出向半边；入向仍 `primary`） | D18 |
| ④ 浮层样式与实现"差太多" | **重做实现**：卡片化（容器色/圆角/ elevation）+ 逐项图标 | D19/D20（翻案 D15 后半句） |
| ⑤ "根本没有为 `SelectionContainer` 提供菜单选项" | **"自绘 provider（推荐）"**——在实测纠正"flag 本来就开着、旧 `TextToolbar` 没有加项钩子"之后重新裁定 | D21/D22 |
| ⑤-b `appendTextContextMenuComponents` 的自定义 append 项 | **先不加** | D22 + 门 G21 |

### 16.1 追加裁定

| # | 决定 | 理由 / 被否的方案 |
|---|---|---|
| D17 | `combinedClickable` 从气泡 `Surface` **上提**到满宽 `Box`；`semantics { selected }` **留在** `Surface` | §16.2：上提后整行空白实测 `[row-tap]`/`[row-long]`（PT-B1），现网形状实测**无回调**（PT-B2 `[]`、PT-R2 `selectionCleared=false`）。**只搬手势、不搬 `selected`** 是实测决定的：`TestTag` 不会上收（PT-B9 `mergedCount=0`），而 `selected` 会上收（PT-B6 `row=true`），所以 `selected` 留在气泡节点上时**两棵树都有脸**。**否**：两处都上提——那会让 `onNodeWithTag(气泡, useUnmergedTree=true).assertIsSelected()` 消失，现网 T3 只剩行节点可打，而行没有 tag。**否**：再叠一个 `selectable`（gotcha 9：`combinedClickable(…).selectable(…)` 吞掉长按） |
| D18 | 选中态改**底色 + 文字色 + 描边色**三处，四分支显式映射，全部走 `MaterialTheme.colorScheme` 角色 | 翻案 D9 那句"描边不加底色"。D9 当时的理由是"入向 container 恰是 ⑦ 的选中色 `surfaceVariant`，同色不可辨"——这条**理由**成立，但结论错在只补描边：§16.3 实测现网选中`inside(h-5)=ffe7e0ec == surfaceVariant`，即**底色一格确实没动**，用户要的"改变选中的气泡底色"在今天零实现。四分支写法（`when`）而非 `if/else` 套 `contentColorFor`：后者是 m3 的**内部推导表**，本票没测过它给 `primary`/`secondaryContainer` 配什么文字色，写进逐字代码就是猜（PT-S2 只测了 11 只角色存在）。八只角色值实测：`secondaryContainer=ffe8def8`、`primary=ff6750a4`、`surfaceVariant=ffe7e0ec`（PT-B5） |
| D19 | 浮层卡片化：`containerColor = surfaceContainerHigh` + `shape = RoundedCornerShape(MessagingOverlay.cardCorner)` + `tonalElevation` / `shadowElevation` 走令牌 | §16.6：PT-S4 实测这组形参可编译、可渲染，且菜单内容节点的像素捕获**带上祖先卡片背景**（`card=ffece6f0`，三个采样点同值）⇒ 卡片样式有像素测试脸。**不写"这组数值是 m3 默认值"**：那是没测过的断言，数值来源是探针 + `us` 视觉裁定 |
| D20 | `ChatBubbleAction` 加 `icon: ImageVector` 形参，每项画 `leadingIcon` | 翻案 D15 后半句"浮层不放图标"。**类型选 `ImageVector` 而不是 `Icon`/`Painter`** 有两个实测理由：(a) `:core:chatui` 只有 `material-icons-core`（build 文件第 31 行注释自陈"extended 那套是 ⑦ 的地盘"），`Icons.Filled.ContentCopy` / `Icons.AutoMirrored.Filled.Forward` 在 chatui `Unresolved reference`，而 ⑦ 的 `ChatSwipeAction(icon = …)` 已经是同一个形状；(b) 框架项的 `leadingIcon` 是**Int drawable id** 且解不动（PT-T2），把 id 传进组件就是自找崩溃。图标由调用点传（`Icons.Filled.*` 来自 `:feature:conversation` 已声明的 extended 集，PT-F1 实测 7 只全解析）⇒ 零新增依赖 |
| D21 | 自绘 `ChatTextContextMenuState : TextContextMenuProvider`，经 `LocalTextContextMenuToolbarProvider` + `LocalTextContextMenuDropdownProvider` 两只 Local 注入，项集**就地渲染进浮层自己那一个 `DropdownMenu`** | §16.4：flag 默认就是 `true`（PT-D1），新路径**不再**调 `LocalTextToolbar`（PT-A4 `toolbarShows=0`），所以"给旧 `TextToolbar` 加项"这条路根本不存在（PT-D2：`TextToolbar` 只有 `showMenu`/`hide`/`status`，没有任何 append 钩子）。§16.5：自绘 provider 的渲染 + 派发 + "不关就留着、关了才收"三条都有程序化测试脸（PT-A6/PT-T1 绿）。**否**：再开第二个 popup 装选择菜单——两个窗口各自的"点外关闭"会互相顶掉，而 `onDismissRequest` 本来就不可测（§3.3 b4/b5、§3.6 h10） |
| D22 | **不**调 `Modifier.appendTextContextMenuComponents { item(…) }`（"先不加"）；自绘菜单**只画标签**，不画 `leadingIcon` | append 面实测可用（PT-A4 的 `components` 尾部确实多出 `TextContextMenuItem(key=ProbeKey, label="probe 多选")` 并自带一条 separator），但用户裁"先不加"→ 门 G21 抓零命中。`leadingIcon` 不画是实测：PT-T2 红，`Resources$NotFoundException: Resource ID #0x1010312`（stderr `Resource 01010312 is a complex map type.`），16843538/16843646 落在 framework **attr** 段，`painterResource` 解不动 ⇒ 画了就崩，门 G18 抓 `painterResource` 零命中 |
| D23 | `SelectionContainer` **仍**在浮层正文里（D1/D14 一个字不翻），provider 的作用面**只圈浮层正文**（`CompositionLocalProvider` 包 `SelectionContainer`，不包整个 `DropdownMenu`） | 用户 ① §9.1 的裁决（自由复制在浮层）没被本轮推翻，本轮推翻的是"浮层不给它菜单选项"。圈在正文而不是整层：动作项不需要可选文本，把 Local 撒大只会让"哪一段文本可选"变成第二个真相 |
| D24 | 整行命中的**产品测试面**用绝对坐标打（`onRoot().performTouchInput { down(Offset(…)); up() }`），不从 `getBoundsInRoot` 反推命中点 | §16.2 PT-R1/R2 实测：该打法在真实会话页可用（气泡 `DpRect(left=282…)`、root `…right=320`，打 6dp 处即行内空白），且**现网**打同一位置 `selectionCleared=false` ⇒ 需求①的红线有现网反证。**否**：`performClick()` 打行节点——行节点在合并树里没有 tag（D17），要打到空白侧只能靠坐标 |

### 16.2 实测：整行命中会把现网测试面改成什么样

`combinedClickable` 自带 `MergeDescendants`。把手势放到满宽 `Box` 上，气泡 `Surface`
就成了**合并祖先的后代**，于是 tag 查询、`selected`、像素捕获、宽度读数四件事必须重测。

| 读数 | 原文 | 结论 |
|---|---|---|
| PT-B1（手势已上提的形状，行空白处） | `empty-side tap -> [row-tap]` / `node-center longClick -> [row-long]` | 整行命中**画得出来** |
| PT-B2（**现网**形状，同一落点） | `current shape, empty side -> []` | 现网整行空白没有任何回调（需求①的红线） |
| PT-B3 | `child performClick -> [child-tap]` | 子节点（附件槽）仍优先，D6 的转传不受影响 |
| PT-B6 合并树 tag 查询 | `mergedTag=false`<br>`mergedTagWhy=java.lang.AssertionError: Failed: assertExists.`<br>`Reason: Expected exactly '1' node but could not find any node that satisfies: (TestTag = 'hoist_bubble')`<br>`However, the unmerged tree contains '1' node that matches. Are you missing \`useUnmergedNode = true\` in your finder?` | 子 tag 在合并树**查不到**；框架自己的提示词是 `useUnmergedNode`（拼写与形参 `useUnmergedTree` 不一致，照抄别改） |
| PT-B9（**交付形状**：父节点自己不带 tag） | `mergedCount=0 unmergedCount=1` | 不是"父值顶掉子值"——**`TestTag` 一律不上收**，父节点带不带 tag 都一样。现网所有 `onNodeWithTag(气泡)` 必加 `useUnmergedTree = true` |
| PT-B6 `selected` | `selected[merged=false unmerged=true row=true]` | `selected` **会**上收：读子节点要 unmerged，读行节点（父 tag）直接可读 ⇒ D17 让两棵树都有脸 |
| PT-B9 宽度 | `width[merged=crash:AssertionError unmerged=50.0 textQuery=320.0]` | 气泡宽度只有 unmerged 能读；而 `onNodeWithText(正文)` 在合并树读到的是**整行**（320.0 = `screenWidthDp`） |
| PT-B6/B9 像素捕获 | `bubblePxUnmerged=65x16 rowPx=320x16` / `capture[merged=crash:java.lang.IllegalArgumentException: Failed to capture a node to bitmap. unmerged=50x16]` | unmerged 捕获量到的仍是**气泡** ⇒ T4/T5 的 `h-2 / h-5 / w-2` 算术**不用改**，只加 `useUnmergedTree = true`；merged 查询的捕获**直接崩**（异常类型是 `IllegalArgumentException`，不是 `AssertionError`，两条都要按原文记账） |
| PT-B7 / PT-B9 手势送达 | `longClickViaUnmerged=[row-long]` / `longClickOnRowNode=[row-long]` / `longPressOnTextNode=[row-long]` | 打在**子节点中心**或**文本节点**的真实长按都送达上提后的父级手势层 ⇒ 现网 T1/T2/T13–T18 的手势写法不变，只有 tag 查询那 11 处要加 `useUnmergedTree`（§16.8.0） |
| PT-R1（真实会话页，绝对坐标） | `bubble=DpRect(left=282.0.dp, top=124.0.dp, right=312.0.dp, bottom=212.0.dp) root=DpRect(left=0.0.dp, top=0.0.dp, right=320.0.dp, bottom=470.0.dp)` / `tap inside bubble centre -> selectionCleared=true` | 打法可用（对照组：打进气泡中心必须有效） |
| PT-R2（**现网**） | `bubble left=282.0.dp tap at 6dp, centre y=168.0.dp` / `empty-side tap -> selectionCleared=false (现网期望 false)` | 需求①的红线在**产品面**也成立，不只是组件面 |
| PT-B10 空侧长按（2026-10-23 11:26Z 补测，`3 tests 1 failure`，唯一红的是 PT-B9 那条故意转红的 `mergedCount == 1`） | `empty-side longClick -> [row-long]` / `bubble-side longClick -> [row-long]` | **`longClick(Offset(x, centerY))` 这支带形参的写法能编译、能打中**（无参版只有节点中心，而节点中心落在气泡上，量不到空侧）。这一针补的是 §16.7.5 手势矩阵"整行空白 + 长按 → 打开浮层"那一格的测试脸：PT-B1 只证了空侧**单击**与节点中心**长按**，两者合起来推不出这一格。`width` 在注入块里可直接解析（第二针用它算右缘） |

一条 API 坑（编译器原文，§16.8 的测试写法受它约束）：`getBoundsInRoot()` 返回的是
`DpRect`，而 **`DpRect` 没有 `center`** ——
`Unresolved reference 'center' on receiver of type 'DpRect'.`（×4，px 版 `Rect` 才有）。
要中心点自己写 Dp 算术扩展（`left + (right - left) / 2f`）。

### 16.3 实测：选中底色与描边的可测面（现网反证）

PT-B5（**现网** `ChatBubble`，入向 + `selected = true`，NATIVE 图形模式）：

```
selected incoming: bottom2=ff6750a4 inside(h-5)=ffe7e0ec surfaceVariant=ffe7e0ec
secondaryContainer=ffe8def8 primary=ff6750a4 size=128x32
```

- `bottom2`（`(w/2, h-2)`）= `ff6750a4` = `primary` ⇒ 描边带确实画在底缘 2dp（= `MessagingBubble.selectionStroke`）。
- `inside(h-5)`（`(w/2, h-5)`）= `ffe7e0ec` = `surfaceVariant` = **未选中时同一个值** ⇒
  **现网选中态对底色一格都没动**。这就是需求②的实现缺口，也是 D18 的红线：改完之后同一个点必须读 `secondaryContainer`（`ffe8def8`）。
- 采样点算术 `(w/2, h-2)` / `(w/2, h-5)` 由这条实测固定，T22/T24 直接沿用（**不**沿用 `x = 1`：那一格是 T4 在 `ChatBubbleTest` 自己的气泡上量的，出向一侧的本票没量过，见 §16.8 的记账）。
- 同一只探针文件里的 **PT-B4**（`ScratchRowHitProbeTest.probeB4_…`，无 `println`，绿本身即读数；
  2026-10-23 11:24Z 复跑 `5 tests 0 failures`，`build/log-3r2-rerun-B.txt` BUILD SUCCESSFUL）证的是
  **写法面**：`Surface(color = if (selected) s.primary else s.primaryContainer, contentColor = if (selected) s.onPrimary else s.onPrimaryContainer)`
  编译通过、渲染生效，且同一个采样点在两档之间**读得出差别**（三条断言：未选中档、选中档、两档不等）。
  ⇒ T23 的出向四分支写法有脸，且 `primaryContainer ≠ primary` 不是推断。**采样点别照抄**：
  PT-B4 那只 `Surface` 没有 `border`，`(w/2, h-2)` 是容器内部；交付面选中态有 2dp 描边带，
  底色一律读 `(w/2, h-5)`（上面 PT-B5 固定的算术）。

### 16.4 实测：foundation 1.12.1 的系统选择菜单面

PT-D（`ScratchContextMenuDefaultProbeTest`，4 tests 0 failures）——"到底有没有 flag 可翻、
旧 `TextToolbar` 到底能不能加项"：

| 读数 | 原文 | 结论 |
|---|---|---|
| PT-D1 | `isNewContextMenuEnabled(default)=true isSmartSelectionEnabled=true` | **新菜单路径默认就是开的**，`BugleApplication` 里没有任何 flag 要翻（写票前那句"要先开 flag"是**失实**，就地作废） |
| PT-D2 | `TextToolbar methods=[access$showMenu$jd, getStatus, hide, showMenu, showMenu, showMenu$default, showMenu$default]` | 旧 `TextToolbar` 的公开面只有 `showMenu` / `hide` / `status`，**没有任何加项钩子** ⇒ 需求⑤不可能"在旧 toolbar 上挂项"，只能换 provider |
| PT-D3 | `toolbarCurrent=null dropdownCurrent=null textToolbarDefault=androidx.compose.ui.platform.AndroidTextToolbar` | 两只 Local **默认值就是 null**（框架走 internal 默认 provider），所以"自绘 provider"是唯一的公开入口 |
| PT-D4 | `TextToolbarStatus=[Shown, Hidden]` | 枚举只有两档，没有"菜单内容"可读 |

PT-A（`ScratchTextToolbarProbeTest`，7 tests **5 failures**；红的 5 条**全是长按手势路**）：

| 读数 | 原文 | 结论 |
|---|---|---|
| PT-A1 | `crash=java.lang.NullPointerException: Cannot invoke "android.view.Surface.isValid()" because "this.mSurface" is null shows=0 hides=0 status=Hidden copy=false selectAll=false paste=false cut=false rect=null` | 长按 `SelectionContainer` 这条手势路在 Robolectric **必炸**（magnifier 前科，gotcha 14） |
| PT-A2 | 同一 crash，`shows=0 status=Hidden` | 炸在 `DropdownMenu` 里也一样 |
| PT-A3（绿） | `fired=[ui-copy, ui-select-all] toolbarShows=1` | 把菜单项**程序化**渲染出来再点，派发面完整可读 ⇒ 自绘菜单有测试脸 |
| PT-A4 | `composed ok. providerShown=0 toolbarShows=0 components=0` → 长按后 `providerShown=1 toolbarShows=0 components=[TextContextMenuItem(key=java.lang.Object@…, label="Copy", leadingIcon=16843538), TextContextMenuItem(key=…, label="Select all", leadingIcon=16843646), androidx.compose.foundation.text.contextmenu.data.TextContextMenuSeparator@…, TextContextMenuItem(key=ProbeKey, label="probe 多选", leadingIcon=0)]` | 三件事一次证明：新路径**不再**调 `LocalTextToolbar`（`toolbarShows=0`）、provider 收得到项集、`appendTextContextMenuComponents` 的自定义项**确实并入**（末项 + 自带 separator）。`components` 非空 ⇒ `SelectionContainer(modifier = …)` 的 append 挂点位置正确 |
| PT-A5 / PT-A7 | `providerShown=1`（项集读数跨运行**不稳**，A5 曾读到空） | 只采信 `providerShown=1`：**项集不作为契约**（诚实记账，见 §16.12 R-16） |
| PT-C1（`ScratchNativeSelectionProbeTest`，1 test 1 failure） | `crash=java.lang.NullPointerException: Cannot invoke "android.view.Surface.destroy()" because "this.mSurface" is null shown=0 components=`，栈顶 `android.widget.Magnifier$InternalPopupWindow.destroy(Magnifier.java:1280)` | `@GraphicsMode(NATIVE)` **救不了**长按选中路 ⇒ "系统菜单真的显示"在本工具链**无测试脸**（登记 R-16，交付报告须写"真机复核"） |

### 16.5 实测：自绘 provider 的两块地基

| 读数 | 原文 | 契约 |
|---|---|---|
| PT-A6（绿） | `opens=1 fired=[copy, multi] stillOpenAfterNonClosingClick=true menuGoneAfterClose=true componentsAfterClose=null` | provider 形状三件事全证：项集的 `onClick` 收到 session 接收者后落地；**不 close 就绝不收起**；`session.close()` 让 `components` 归 null（`finally` 语义）。⇒ provider **不需要** `MutatorMutex`：框架侧 `TextContextMenuToolbarHandlerNode.show()` 自己带 `if (!isAttached \|\| textToolbarJob?.isActive == true) return` 串行化 |
| PT-T1（绿） | `opens=1 fired=[sys-copy, overlay-action] bodyStillFindable=true` | 选择菜单项与浮层动作项在**同一个 `DropdownMenu` 窗口内联共存**，正文节点仍可命中，两种点击都正确派发 ⇒ D21 的"就地渲染"成立，不必开第二个窗口 |
| PT-T2（红） | `android.content.res.Resources$NotFoundException: Resource ID #0x1010312`；stderr `Resource 01010312 is a complex map type.` | 框架项的 `leadingIcon`（16843538 / 16843646 = `0x1010312` / `0x101037e`）落在 framework **attr** 段，`painterResource` 解不动 ⇒ 自绘菜单**只画标签**（D22，门 G18） |
| PT-E（编译探针，`BUILD SUCCESSFUL`，exit 0） | 产物 `core/chatui/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes/dev/bipinnatus/messaging/core/chatui/ScratchChannelProbeKt.class` | `kotlinx.coroutines.channels.Channel` 在 `:core:chatui` 的 **main** 源集**编译可见**（经 Compose 基线传递，`testImplementation` 的传递面不等于它，所以单独测过）。⇒ provider 用 `Channel` 挂起直到 close，**零新增依赖**、不动 build 文件；探针 `.kt` 与其 `.class` 均已删 |

### 16.6 实测：浮层样式重做的可测面

| 读数 | 原文 | 契约 |
|---|---|---|
| PT-S1（绿） | `fired=[copy]` | `containerColor` / `tonalElevation` / `shadowElevation` / `shape` 四形参下动作项照点 |
| PT-S2（绿，11 只角色齐解） | `surfaceContainerHigh=Color(0.9254902, 0.9019608, 0.9411765, 1.0, sRGB IEC61966-2.1)`（另含 `primary` / `onPrimary` / `secondaryContainer` / `onSecondaryContainer` / `primaryContainer` / `onPrimaryContainer` / `surfaceVariant` / `onSurfaceVariant` / `surfaceContainer` / `outline`） | D18 的八只角色 + D19 的容器色**全部存在**（`onPrimaryContainer` / `onSecondaryContainer` 在内，所以四分支显式写法可编译） |
| PT-S3（绿） | `withIcon=DpRect(left=48.0.dp, top=22.0.dp, right=126.0.dp, bottom=42.0.dp) without=DpRect(left=12.0.dp, top=70.0.dp, right=111.0.dp, bottom=90.0.dp)` | **每项带图标有几何测试脸**：图标项标签左缘 48dp vs 无图标 12dp。两个必要条件：查询带 `useUnmergedTree = true`，且比较对象是**同菜单内的另一段文本**（图标本身 `contentDescription = null`，没有语义节点） |
| PT-S4（绿） | `card=ffece6f0 item(size=138x48 px=ffece6f0 ffece6f0 ffece6f0) blank(size=120x24 px=ffece6f0 ffece6f0 ffece6f0)` | **卡片色可被像素采样**：菜单本体没有 tag，捕获其**内容节点**时结果带上祖先卡片背景；且显式 `containerColor` 没被 tonal/shadow 改掉（`ffece6f0` == `surfaceContainerHigh.toArgb()`，与 PT-S2 的浮点值互证） ⇒ D19 有像素门 |
| PT-S5（绿，2026-10-23 09:54Z，`3 tests 0 failures`） | `painted=ffffffff containerRow1=ff6750a4` | `Surface` **有** `contentColor` 形参（编译 + 渲染实测；这是 §16.7.1 四分支写法唯一的未证 API，补测后才敢逐字）。同时读出第二组角色值：`onPrimary=ffffffff`、`primary=ff6750a4`（与 PT-B5 的 `primary` 同值互证） ⇒ 出向选中后描边（`onPrimary`=白）与底色（`primary`=紫）**必然可辨**，D18 的描边改色有像素测试脸。**但**这条只证形参存在与容器像素，**不**证文字像素：见 §16.12 R-17 |
| PT-S6（绿，2026-10-23 11:31Z，`4 tests 0 failures`） | `card=ffece6f0 menu(size=112x64 px=fff2f2f2 ffece6f0 fff5f5f5) itemMerged(size=112x48 px=ffe5e3e7 ffece6f0 ffeae8ec) itemUnmerged(size=49x20 px=ffece6f0 ff38353a ffece6f0)` | 三件事：① `DropdownMenu` **有** `modifier` 形参，且挂上的 tag 节点捕获到的是**卡片层**（中心 `ffece6f0` = `surfaceContainerHigh`；两枚角读 `fff2f2f2`/`fff5f5f5` 是圆角外的**阴影/背景**，不是卡片）⇒ 组件可以像 `AvatarStack` 那样自己发布 tag 常量，T27 有锚点；② 动作项节点（merged，112x48）中心同样读到卡片色；③ **文本叶子**（unmerged，49x20）中心是**字形** `ff38353a`，只有角上是卡片色 ⇒ 采样点选错就打到了字，这条决定了 T27 不打文本节点 |
| PT-S7a / PT-S7b（绿，2026-10-23 11:33Z，`6 tests 0 failures`） | `high=ffece6f0 plain=fff3edf7 highPixels(size=112x64 hits=6683) plainPixels(size=112x64 hits=0)` / `PT-S7b default highPixels(size=112x64 hits=0)` | D19 的**变异脸**定量了：显式 `containerColor = surfaceContainerHigh` 时整层 7168px 里有 **6683** 个精确等于该色的像素；退回 `DropdownMenu` 默认容器色时**一个也没有**（`0`）。两档角色色本身也可分：`surfaceContainerHigh=ffece6f0` vs `surfaceContainer=fff3edf7`（顺带补上 PT-S2 没转成 ARGB 的那只）。⇒ T27 的阈值取"命中数 ≥ 1000"，离 6683 与 0 两头都远，加正文项/五个动作项/图标都翻不了面 |

### 16.7 契约逐字改动

#### 16.7.1 `ChatBubble.kt`（`:core:chatui`，替换 §5.2 的实现体）

签名（§5.1）**一个字不改**。改动全在体内：`combinedClickable` 上提 + 四分支色映射 + 描边色分侧。

```kotlin
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatBubble(
    outgoing: Boolean,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
    selected: Boolean = false,
    cluster: ChatBubbleCluster = ChatBubbleCluster.Isolated,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val inner = MessagingCorner.bubbleClustered
    val body = MessagingCorner.bubble
    val shape = RoundedCornerShape(
        topStart = if (cluster.tightTop && !outgoing) inner else body,
        topEnd = if (cluster.tightTop && outgoing) inner else body,
        bottomStart = if (cluster.tightBottom && !outgoing) inner else body,
        bottomEnd = if (cluster.tightBottom && outgoing) inner else body,
    )
    val cap = LocalConfiguration.current.screenWidthDp.dp * MessagingBubble.maxWidthFraction
    // D17:手势住在**满宽容器**上 —— 整行都是命中区,不只是气泡那一块。
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        contentAlignment = if (outgoing) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Surface(
            modifier = modifier
                .widthIn(max = cap)
                .semantics { this.selected = selected },
            shape = shape,
            color = when {
                selected && outgoing -> colors.primary
                selected -> colors.secondaryContainer
                outgoing -> colors.primaryContainer
                else -> colors.surfaceVariant
            },
            contentColor = when {
                selected && outgoing -> colors.onPrimary
                selected -> colors.onSecondaryContainer
                outgoing -> colors.onPrimaryContainer
                else -> colors.onSurfaceVariant
            },
            border = if (selected) {
                BorderStroke(
                    MessagingBubble.selectionStroke,
                    if (outgoing) colors.onPrimary else colors.primary,
                )
            } else {
                null
            },
        ) {
            Column(modifier = Modifier.padding(MessagingSpacing.s), content = content)
        }
    }
}
```

逐条为什么这么写（每条都有 §16.2/§16.3/PT-S5 的读数背书，不是风格）：

- `.align(Alignment.CenterEnd)` 换成 `Box(contentAlignment = …)`：`align` 是 `BoxScope` 扩展，
  挂在调用点交进来的 `modifier` 链上；手势上提后 Surface 不再是布局的主动方，
  对齐由容器持有才是"方向单向驱动三处"（I-2）的同一种形状。
- **`semantics { selected }` 留在 Surface，不上提**：PT-B6 `selected[unmerged=true row=true]`
  证明留在子节点时**两棵树都有脸**（`selected` 会随合并上收到行节点，a11y 照样念得出），
  而上提到无 tag 的行节点会让 T3 失去唯一可查询的锚（行节点没有 tag，见 D17 的"否"）。
- `TestTag` **不**随合并上收（PT-B9 `mergedCount=0`）⇒ `modifier = Modifier.testTag("message_bubble")`
  仍然只属于气泡本体，但**所有查询必须带 `useUnmergedTree = true`**（§16.8.0 的 11 处）。
- 四个 `color` 分支 + 四个 `contentColor` 分支**都显式写**：`contentColor` 不写就是让 m3 的
  `contentColorFor` 内部推导表替我们决定，那张表本票**没测过**。八只角色存在性由 PT-S2 测过，
  `contentColor` 形参存在性由 PT-S5 测过。
- 描边色 `if (outgoing) onPrimary else primary`：入向 container 是 `secondaryContainer`（紫浅），
  `primary` 仍可辨；出向 container 改成 `primary` 后描边必须换 `onPrimary`（PT-S5：`ffffffff` vs
  `ff6750a4`）才不隐身 —— 这就是用户对③的裁决原文。
- I-1 仍然成立：**一个** `combinedClickable`，是**搬**上来不是叠上来（gotcha 9 的反例）。
  附件子节点的转传（D6/gotcha 10）一个字不改，PT-B3 `child performClick -> [child-tap]` 是它的现网证据。
- `widthIn(max = cap)` 保持在 Surface 上 ⇒ **上限仍是气泡的**，不是整行的（D13 不变）。

#### 16.7.2 `Dimens.kt` 追加 `MessagingOverlay`（`:core:designsystem`）

```kotlin
/**
 * 浮层卡片的几何(规格 ③-r2 D19/D20)。数值来源:③-r2 的样式探针 PT-S3/S4/S5 ——
 * 那组探针就是拿这四个数渲染并通过像素/几何读数的,所以 provenance 一律 `us`(视觉裁定),
 * **不许**说成"material3 默认值"(本票没测过 m3 的默认值)。
 */
object MessagingOverlay {
    /** 卡片圆角。provenance = `us`。 */
    val cardCorner: Dp = 14.dp

    /** 着色层高度。provenance = `us`(PT-S4 的渲染参数)。 */
    val tonalElevation: Dp = 3.dp

    /** 投影。provenance = `us`(PT-S4 的渲染参数)。 */
    val shadowElevation: Dp = 6.dp

    /** 动作项图标边长。provenance = `us`(PT-S3 用同一个数拿到 `left=48.0.dp`)。 */
    val iconSize: Dp = 18.dp
}
```

- **不开新间距/圆角档**：正文内边距仍走 `MessagingSpacing.s/xs`（§7.1 同一条规矩）。
- `cardCorner` 用 `RoundedCornerShape(Dp)` 重载（`ChatBubble.kt` 已在用的同一族构造）。

#### 16.7.3 新建 `ChatTextContextMenu.kt`（`:core:chatui`，D21 的全部实现）

```kotlin
package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.text.contextmenu.data.TextContextMenuComponent
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.channels.Channel

/**
 * `SelectionContainer` 的系统选择菜单的**自绘承载**(规格 ③-r2 D21/D23)。
 *
 * 存在理由(全是 §16.4 的实测):foundation 1.12.1 的新菜单路径默认就开着(PT-D1),
 * 选中正文后框架只经 `LocalTextContextMenu*Provider` 问"谁来画",两只 Local 的默认值是 null(PT-D3),
 * 而旧 `TextToolbar` 的公开面里**没有任何加项钩子**(PT-D2)。本仓要"给正文配一套菜单动作",
 * 唯一的公开入口就是实现 `TextContextMenuProvider`。
 *
 * 本类**只持有状态,不画任何东西**:项集由 [ChatBubbleActionOverlay] 就地渲染进浮层那**一个**
 * `DropdownMenu`(PT-T1 实测同窗口共存可行;再开一个 popup 会让两个窗口的点外关闭互相顶掉,
 * 而点外关闭本来就不可测,§3.3 b4/b5、§3.6 h10)。
 *
 * 不需要 `MutatorMutex`:框架侧的 show 请求已串行化(`TextContextMenuToolbarHandlerNode.show()`
 * 带 `textToolbarJob?.isActive == true` 的早退),挂起直到 close 就是它的互斥面。
 */
class ChatTextContextMenuState : TextContextMenuProvider {

    /** 当前项集;`null` = 菜单没开。合并语义下这是浮层唯一要读的真相。 */
    var components: List<TextContextMenuComponent>? by mutableStateOf(null)
        private set

    private val closed = Channel<Unit>()
    private var session: TextContextMenuSession? = null

    override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
        val localSession = object : TextContextMenuSession {
            override fun close() {
                closed.trySend(Unit)
            }
        }
        session = localSession
        components = dataProvider.data().components
        try {
            closed.receive()
        } finally {
            components = null
            session = null
        }
    }

    /** 派发一条系统项的 `onClick`。会话已经没了就吞掉(点已关的菜单)。 */
    fun invoke(item: TextContextMenuItem) {
        val localSession = session ?: return
        item.onClick(localSession)
    }

    /** 收起菜单。走的是 session.close() ⇒ 与框架侧关闭同一条路。 */
    fun dismiss() {
        session?.close()
    }
}
```

- `Channel<Unit>()` 是 **UNBUFFERED**(默认形参)，这是刻意的：`close()` 只可能在 `receive()`
  已挂起之后被 UI 线程调用（项要先渲染出来才点得到），而重复 `dismiss()` 的第二发 `trySend`
  没有接收者会直接丢弃，**不会**留下能让下一次 show 自动收起的过期令牌（PT-A6 就是这只形状测绿的）。
- `Channel` 的 main 源集可见性是**测过**的（PT-E 产物路径原文见 §16.5），所以本票**不动 build 文件**。
- `dismiss()`/`invoke()` 是浮层唯一的调用面；本类不持有 `Context`、不持有剪贴板、不持有字符串
  （`label` 来自框架项集，I-6 不破）。

#### 16.7.4 `ChatBubbleActionOverlay.kt`（替换 §6.2 的逐字代码）

```kotlin
/**
 * 浮层里的一条动作。label 由调用点从资源串取、icon 由调用点从图标集取:
 * chatui 不持有任何字符串资源(I-6),也**不持有图标引用**(③-r2 D20:本模块只有
 * material-icons-**core**,`Icons.Filled.ContentCopy` 在这里 `Unresolved reference`,
 * 所以形参收 `ImageVector`,由 `:feature:conversation` 的 extended 集喂 PT-F1 测过的那 5 只)。
 */
@Immutable
data class ChatBubbleAction(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit,
)

/**
 * 菜单本体那一层的 tag。**内部**常量,理由照 `AVATAR_STACK_LAYER_TAG` 的先例:
 * 卡片层是组件自己的结构,调用点命名不了;而 D19 的卡片样式只有像素脸(PT-S7a
 * 实测显式档 6683 个 `ffece6f0` vs 默认档 **0** 个),捕获必须先锚到节点。
 * tag 不进生产语义、不影响布局。
 */
internal const val CHAT_BUBBLE_OVERLAY_MENU_TAG = "chat_bubble_action_overlay"

@Composable
fun ChatBubbleActionOverlay(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    actions: List<ChatBubbleAction>,
    modifier: Modifier = Modifier,
    body: String? = null,
    contextMenu: ChatTextContextMenuState = remember { ChatTextContextMenuState() },
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier.testTag(CHAT_BUBBLE_OVERLAY_MENU_TAG),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = MessagingOverlay.tonalElevation,
        shadowElevation = MessagingOverlay.shadowElevation,
        shape = RoundedCornerShape(MessagingOverlay.cardCorner),
    ) {
        if (!body.isNullOrEmpty()) {
            // D23:provider 的作用面只圈正文,不撒满整层。
            CompositionLocalProvider(
                LocalTextContextMenuToolbarProvider provides contextMenu,
                LocalTextContextMenuDropdownProvider provides contextMenu,
            ) {
                SelectionContainer {
                    Text(
                        text = body,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(
                            horizontal = MessagingSpacing.s,
                            vertical = MessagingSpacing.xs,
                        ),
                    )
                }
            }
        }
        // 系统选择菜单项**就地**渲染在正文之下、动作项之上(PT-T1 同窗口共存)。
        // 只画标签:框架项的 leadingIcon 是 drawable id,解不动(PT-T2,门 G18)。
        contextMenu.components?.forEach { component ->
            when (component) {
                is TextContextMenuItem -> DropdownMenuItem(
                    text = { Text(text = component.label) },
                    onClick = { contextMenu.invoke(component) },
                )
                else -> HorizontalDivider()
            }
        }
        actions.forEach { action ->
            DropdownMenuItem(
                text = { Text(text = action.label) },
                onClick = action.onClick,
                leadingIcon = {
                    Icon(
                        imageVector = action.icon,
                        contentDescription = null,
                        modifier = Modifier.size(MessagingOverlay.iconSize),
                    )
                },
            )
        }
    }
}
```

- `contextMenu` 有**默认值** `remember { … }`：照 AGENTS 记过的 `SnackbarHostState` 先例
  （"组合内 remember 的宿主测试拿不到 ⇒ 用带默认值的形参外提"）。默认值是**行局部**的，
  与 D5 同一约定；调用点不传也不会共享状态。
- 项集渲染位置在**正文之后、动作项之前**：正文是被选中的东西，选择菜单紧贴它才读得通；
  动作项顺序仍由调用点决定（I-7 不变，首项=「多选」的契约在 §16.7.5）。
- `else -> HorizontalDivider()`：`TextContextMenuSeparator` 不是 item，画分隔线。
  这条 `when` 的 else 半边**不是**投机分支——PT-A4 实测项集里确实混着
  `androidx.compose.foundation.text.contextmenu.data.TextContextMenuSeparator@…`。
- 需要的 import 增量：`androidx.compose.foundation.shape.RoundedCornerShape`、
  `androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem`、
  `androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuDropdownProvider` /
  `…LocalTextContextMenuToolbarProvider`、`androidx.compose.material3.HorizontalDivider`、
  `androidx.compose.material3.Icon`、`androidx.compose.runtime.CompositionLocalProvider`、
  `androidx.compose.runtime.remember`、`androidx.compose.ui.graphics.vector.ImageVector`、
  `androidx.compose.ui.platform.testTag`、
  `dev.bipinnatus.messaging.core.designsystem.MessagingOverlay`。
  前四只的包路径不是记忆：它们是 §16.13 那几只探针里**编译通过**的 import 行原文。
- `DropdownMenu` 有 `modifier` 形参**且它落在卡片层**：PT-S6 实测
  `modifier = Modifier.testTag("s6_menu")` 编译通过，捕获该 tag 节点得
  `size=112x64`、中心像素 `ffece6f0` = `surfaceContainerHigh`。这是 T27 唯一的锚点，
  所以组件必须自己发布 tag 常量，而不是等调用点传（§6.2 的 `modifier` 语义不变，两者串联）。

#### 16.7.5 调用点 `MessageBubbleRow`（替换 §8.2 的签名尾部与 actions 段）

签名加三条**回调形参**（其余不动）：

```kotlin
private fun MessageBubbleRow(
    message: Message,
    onOpenAttachment: (uri: String, contentType: String) -> Unit,
    simName: String?,
    cluster: ChatBubbleCluster,
    selected: Boolean,
    selectionMode: Boolean,
    onToggleSelection: () -> Unit,
    onViewDetails: (Message) -> Unit,
    onDelete: (Message) -> Unit,
    onForward: (Message) -> Unit,
) {
```

actions 段整块替换（§8.2 的"两条"变五条，逐项带图标；`buildList` 仍然禁用，理由见 §8.2 原文）：

```kotlin
    val actions = mutableListOf(
        ChatBubbleAction(
            label = stringResource(R.string.message_action_select),
            icon = Icons.Filled.SelectAll,
            onClick = { overlayOpen = false; onToggleSelection() },
        ),
    )
    if (message.canCopyToClipboard()) {
        actions += ChatBubbleAction(
            label = stringResource(R.string.message_action_copy_text),
            icon = Icons.Filled.ContentCopy,
            onClick = {
                overlayOpen = false
                copyMessageText(context, message.text.orEmpty())
            },
        )
    }
    actions += ChatBubbleAction(
        label = stringResource(R.string.message_action_view_details),
        icon = Icons.Filled.Info,
        onClick = { overlayOpen = false; onViewDetails(message) },
    )
    if (message.canForwardMessage) {
        actions += ChatBubbleAction(
            label = stringResource(R.string.message_action_forward),
            icon = Icons.AutoMirrored.Filled.Forward,
            onClick = { overlayOpen = false; onForward(message) },
        )
    }
    actions += ChatBubbleAction(
        label = stringResource(R.string.message_action_delete_message),
        icon = Icons.Filled.DeleteOutline,
        onClick = { overlayOpen = false; onDelete(message) },
    )
```

`ConversationScreen` 的 `items` 调用点（锚 = `onToggleSelection = { toggleSelection(row.message.id) }`）
尾部加三条，**复用顶栏已有的同一批状态**：

```kotlin
                                    onViewDetails = { detailsMessage = it },
                                    onDelete = { deleteCandidates = setOf(it.id) },
                                    onForward = onForwardMessage,
```

- `deleteCandidates` 的类型是 `Set<String>?`（锚：`androidx.compose.runtime.mutableStateOf<Set<String>?>`），
  所以写 `setOf` 不是 `listOf`。
- **可见性没有第二真相**（这是 D10 当年"抄整套"被否的理由，本轮必须交代清楚）：
  `复制` = `message.canCopyToClipboard()`、`转发` = `message.canForwardMessage` 都是
  `MessageActions.kt` 里的**同一只判据**，与顶栏同源；`详情`/`删除` 在顶栏是无条件常驻
  （`MessageActions.kt` 头注"查看详情/删除消息(旧 details_menu/action_delete_message)常驻"），
  浮层这里同样无条件 —— 长按命中的就是**一条**消息，`single != null` 恒成立。
  本票**仍不碰** `MessageActions.kt`（门 G20 用 `git diff` 断它零改动）。
- 新增 import：`androidx.compose.material.icons.filled.SelectAll`、`androidx.compose.material.icons.filled.Info`、
  `androidx.compose.material.icons.automirrored.filled.Forward`（PT-F1 实测 7 只图标在
  `:feature:conversation` 全部解析；该模块已声明 `libs.androidx.compose.material.icons.extended`）。
  `Icons` / `filled.ContentCopy` / `filled.DeleteOutline` 三条 import 已在位。

**§8.1 手势矩阵的增补行**（原表其余格子不变；"区域"列多出一格）：

| 区域 | 手势 | 非多选态 | 多选态 |
|---|---|---|---|
| **整行空白（气泡左右两侧，D17 新增）** | 单击 | **无动作**（与气泡格同判据：`onClick` 在非多选态是空的） | `onToggleSelection()` |
| 同上 | 长按 | **打开浮层** | `onToggleSelection()` |

#### 16.7.6 KDoc / 既有文案的翻案清单（C9 面，逐条都是现网真实字面）

| 位置（锚 = 可 grep 片段） | 现文（作废） | 改成 |
|---|---|---|
| `ChatBubble.kt` 的 `@param selected` | `描边**不加底色**,因为入向 container 恰是会话列表的选中色,同色不可辨(D9)` | 选中改**底色 + 文字 + 描边**三处：出向 `primary`/`onPrimary`、入向 `secondaryContainer`；描边随侧别换色，否则出向描边隐身于底色（③-r2 D18，PT-B5 是"今天底色一格没动"的现网反证） |
| `ChatBubble.kt` 的 `@param modifier` | `挂在**气泡本体 Surface** 上,不是行容器——满宽由组件持有。所以调用点写 modifier = Modifier.testTag("message_bubble") 打到的就是气泡本身` | 补一句：手势住在满宽容器上（D17），所以该 tag 只存在于 **unmerged** 语义树，查询必须带 `useUnmergedTree = true`（PT-B9） |
| `ChatBubbleActionOverlay.kt` 的 `@param actions` 与文件头 | `浮层不放图标(D15)` 那一类陈述 | 逐项画 `leadingIcon`，图标由调用点交 `ImageVector`（D20）；本模块仍不引用任何具名图标（I-6 的表述跟着改） |
| `ChatBubbleActionOverlay.kt` 的 `@param expanded` KDoc | 「多选态的"浮层不出现"由调用点传 `overlayOpen && !selectionMode` 承担(§8.2)」 | 保留（该半边没翻），但要**删掉**那句"`该版本的 SelectionContainer 没有 enabled 形参,关不掉容器本身`"之外的过期暗示：现在正文的选择菜单由 `ChatTextContextMenuState` 承载（D21），容器仍不开关 |
| `ConversationScreen.kt` 的 `MessageBubbleRow` 头注 | `单击正文/内边距/状态行/meta:非多选态**无动作**` | 命中区扩到**整行**（D17）：气泡左右两侧空白同样单击/长按 |
| `docs/spec/README.md` ③ 状态行 | 「已交付」 | 追加「③-r2 整行命中 / 选中底色 / 浮层重做 / 自绘选择菜单（§16）」 |
| `AGENTS.md` Gotcha 8 / 12 / Testing Quirks | — | 补三条本轮浮出的实测：`TestTag` 不随合并上收而 `selected` 会；`DpRect` 没有 `center`；长按 `SelectionContainer` 在 NATIVE 图形模式下仍炸 magnifier（PT-C1 是新增证据，旧记的那条只说了软渲染） |




## 17. u8 追加裁定：浮层动作补全 + 多选批量复制/转发（2026-11-22 用户裁定）

本节是 u8 票（`docs/tickets/u8-message-action-completion.md`）对 ③ 的三处翻案登记；
细节以票据为准，这里只记**推翻了什么**。

### 17.1 D10 / §13.2 R-1 被推翻：浮层动作集从两条扩为五条

- 浮层动作 = **多选 / 复制文字 / 转发 / 查看详情 / 删除**（顺序即此；删除为
  `destructive` 观感）。转发与复制的可见性门控与顶栏**同源**
  （`canForwardMessage` / `canCopyToClipboard`，`MessageActions.kt` 不动），
  详情与删除常驻。R-1 里"两套可见性真相要各自维护"的顾虑以"可见性判定扩展
  全部落在 `Message` 扩展一处"化解——浮层与顶栏各自**引用**同一真相，不各自计算。
- 顶栏仍是**分享 / 保存附件 / 重发 / 下载**这四个单条动作的唯一真相（一字未动）；
  查看/删除/转发/复制在两处语义同源（浮层删除复用屏级确认框、详情复用
  `detailsMessage`、转发汇入 `onForwardMessages`）。
- 动作项构造仍受 ③ §8.2 的 buildList 限制（`stringResource` 是 @Composable）——
  五条以 `listOfNotNull` + 条件表达式写在组合体内文（u8 实测沿用）。

### 17.2 多选复制/转发批量生效（新能力，旧版无）

- 选择顶栏：复制对"任一可复制"生效（按时间正序拼接、无文本条目跳过）；转发对
  "整批均可转发"生效（合并为一份草稿，不静默丢弃不可转发条目——两条门控不对称
  的语义根源）。分享/详情/重发/下载保持旧版单条门控一字不改。
- 屏回调 `onForwardMessage: (Message) -> Unit` 泛化为
  `onForwardMessages: (List<Message>) -> Unit`；桥侧 `mergedForwardDraft(messages)`
  合并（单条 = 单元素列表，同一入口）。

### 17.3 转发断腿修复：draft_data extra 终于有了消费者

u8 探索发现（票面登记）：`UIIntentsImpl.getConversationActivityIntent` 把
`DraftMessage` 放进 ConversationActivity 的 intent extra，但该壳从不消费——
转发选完目标会话 composer 恒空白（③ 交付时转发链本身就没打通，s7a5 的
"intent 实发 = 真机复核项"条款实际拦住了它）。u8 修复：

- ConversationActivity 读回 extra（IntentCompat 形照 ForwardMessageActivity），
  两个装载分支（既有会话 / 新建会话就地切换）都下传；
- 绑定层投影为域种子 `ConversationDraftSeed`（:feature:conversation；:app 的
  `DraftMessage` 因 @Parcelize 不可下沉，见其 KDoc）经 assisted factory 注入
  VM——组合内 `hiltViewModel` 保持内联进目标组合参数（compose-rules
  ViewModelInjection 约定），**不走** 屏级函数播种（那是被规则打回的中间形态）；
- VM init 播种顶替 composer 全量并置 `userEdited` 挡 DB 草稿流覆盖；VM fresh
  实例播一次（配置变更 VM 存活不重播，进程死亡/CLEAR_TOP 重建由 intent 重读 +
  DB 草稿腿兜底）。"分享进会话"（sms_body 路径，同 extra）顺带复活。
