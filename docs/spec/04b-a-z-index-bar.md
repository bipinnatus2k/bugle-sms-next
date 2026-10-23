# 规格 ④b:A-Z 侧边索引条

> 状态:**规格就绪,待实现**。写票日期 2026-10-22。工具链实值同 ⑤/④a 头部
> (foundation 1.12.1 / material3 1.4.0 / ui 1.12.1,来自 ⑦/③ 的实测)。
>
> **前置**:④a 必须先落地——本票消费它的 `contactLetterAnchors()` 与字母节渲染。
> 但本票**同时给出两条对 ④a 的修正**(§6),那两条**在实现 ④a 时就要按修正版执行**,
> 不是"等 ④b 再回头改";所以 §6 是本票里唯一会被 ④a 的实现者先读到的部分。
>
> **探针状态**:本票写票期**未立一次性探针**。§3 的每条锚都是 `git grep` 实测;标
> **`[待探针]`** 的条目 B 落地前先量(§10.5),读数写回表里,探针文件交付时删。
> 八条里 **PT-6 是硬前提**(失败就停下报告,不许自行换手势形状)。

---

## 0. 本票为什么存在,以及它**不是**什么

**是什么**:在选人页列表右缘放一条 A–Z(含 `#`)字母条,点/拖一个字母就把列表跳到该字母节的
首行。组件(`ChatIndexBar`)进 `:core:chatui`,"字母 → 第几个 item"的算术留在 `:feature:contactpicker`。

**本票不是**:

- **不是快滚条的另一种画法**。今天右缘那条是**比例 thumb**(`adapter = rememberIndexScrollbarAdapter(listState),`,
  §3 E1)。本票**把它换掉**,不是"再加一条"(D11;共存登记 R-2)。
- **不是 ④a 的分节逻辑**。字母怎么分桶、anchors 从哪来,全在 ④a;本票只**消费**。
- **不是会话页的滚动条**。`:feature:conversation` 那份 `VerticalScrollbar`(反向 thumb,§3 E5)
  一字不动——它是**消息流**的几何问题(反向布局),与字母索引无关。
- **不是 sticky 节头**、不是"滚到哪儿当前字母高亮"、不是搜索跳转输入框(§13.2)。
- **不是新建选人页**:屏/VM/chips/建会话语义都不动。

---

## 1. 目标 / 非目标

**目标**

- **G-A** `:core:chatui` 新增 `ChatIndexBar` + `ChatIndexLetter`,**零新增依赖**(D1)。
- **G-B** 单一指针面:整条一个手势通道,同时支持**轻点**与**跨字母连续拖**(D3/D4)。
- **G-C** 选人页消费之:字母集与跳落点由两个**纯函数**算出(`contactIndexLetters` /
  `contactListIndexTargets`),各自有 Robolectric-free 单测(§6.3)。
- **G-D** 兑现 ④a 的 D8:anchors 是数据,算术在消费方——本票就是那个消费方。
- **G-E** 移除 `IndexScrollbarAdapter` + `IndexScrollbarAdapterTest`,并把它锁的两条不变量
  (**跳落点精确**、**越界钳位**)接到本票的 T1/T7 上,不留"覆盖率凭空掉一格"的账(§7.2)。
- **G-F** 本票触碰到的裸 dp 收进 `MessagingIndexBar`,并进 `DesignTokenContractTest` 的取值锁
  (照 ②/③/⑦ 的同一分工:**关系式锁不住取值**)。

**非目标**

- 不改 `:feature:conversation` 的 fastscroll 面,不删 catalog 的两条 `fastscroller-*` alias(D11 的另一半)。
- 不做拖拽时浮起的字母 preview 气泡(R-1)。
- 不做"字母格大小 ∝ 该节行数"的加权排布(R-5)。
- 不动 `state.frequent` 的取数与顺序(④a D12)。
- 不加依赖、不动 catalog、不动 schema。

---

## 2. 前置契约(照 ⑤ §2 的 P1–P14 全表,此处只列本票特有的)

| # | 契约 | 出处 |
|---|---|---|
| Q1 | 聊天 UI 原语**只有一个家** = `:core:chatui`;字母条不是 contactpicker 的私产 | `docs/spec/README.md`「`:core:components` 已由 ⑦ §9 整模块删除……聊天 UI 原语此后只有一个家」 |
| Q2 | **不在可点的表面上叠第二个指针输入**;一个表面一个手势通道 | AGENTS.md 常见坑 9 + `ChatListRow.kt` 的「**指针栈只有一层**」 |
| Q3 | 覆盖层与被覆盖者的命中区**必须**讲清楚谁claim哪一片;本票的形状是"条 claim 它自己的窄列,列表 claim 其余" | ⑦ §3.15(兄弟层命中区不相交的例外条件) |
| Q4 | "语义里有 `OnClick`"与"点得动"是**两件事**,前者过不代表后者过 | ⑦ §3.14;`assertHasClickAction()` 读的是 semantics 不是分发 |
| Q5 | 手势测试**打满宽节点**这件事在本票反过来用:索引条本身就是窄节点,所以断言一律用**坐标**(`down(Offset)` + `moveTo`),不许用 `swipeLeft()`/`swipeRight()`(行程 = 节点宽 80%,连一格都跨不过) | ⑦ §3.6-2 + `ChatSwipeToRevealTest.kt` 的 `moveTo(position = Offset(center.x - …))` |
| Q6 | chatui 的每一个 dp 走 `:core:designsystem` 令牌;typography 档不算 dp | ① P1 + AGENTS.md 常见坑 7 |
| Q7 | Room 跑在**框架 SQLite** 上,设备 SQLite 版本不可假设 minSdk 以上 | §3 E9 |
| Q8 | 门禁写法全套照 README「门禁写法约定」+ ⑤ P11:零命中门 `--untracked`、"或"用多个 `-e`、pathspec 只圈本票交付面、验证命令不接管道、每条门要先证明能红 | README |
| Q9 | feature 测试面**不允许任何既有失败**(⑦ 起) | README 门禁写法约定最后一条 |

---

## 3. 证据表(写票时实测;每条给核验命令)

| # | 断言 | 锚(逐字)与宿主 | 核验命令 |
|---|---|---|---|
| E1 | 选人页右缘今天是**比例 thumb 快滚条**,挂在 `CenterEnd` | `adapter = rememberIndexScrollbarAdapter(listState),` / `style = defaultMaterialScrollbarStyle(),` / `.align(Alignment.CenterEnd)`(`ContactPickerScreen.kt` 的 `ContactList`) | `git grep -n --untracked -F "adapter = rememberIndexScrollbarAdapter(listState)," -- feature/contactpicker/src/main` |
| E2 | 该适配器把进度轴定义在**行号空间**,跳转就是 `scrollToItem` | `listState.scrollToItem(scrollOffset.roundToInt().coerceIn(0, total - 1))` | `git grep -n --untracked -F "listState.scrollToItem(scrollOffset.roundToInt().coerceIn(0, total - 1))" -- feature/contactpicker/src/main` |
| E3 | 库默认适配器在**变高行 + 分节头**下会漂(本票不换回它的第一理由) | `IndexScrollbarAdapter.kt` KDoc 里那段"可见行平均高度 × 总行数"估算说明 | `git grep -n --untracked -F "contentSize——选人页有矮分节标题" -- feature/contactpicker/src/main` |
| E4 | fastscroller 有**两个**消费者,本票只能摘掉其中一个 | `implementation(libs.fastscroller.core)` 命中 `feature/contactpicker/build.gradle.kts` 与 `feature/conversation/build.gradle.kts` 两处 | `git grep -n --untracked -F "implementation(libs.fastscroller.core)" -- feature` |
| E5 | 会话页那份 thumb **不属本票** | `adapter = rememberReverseScrollbarAdapter(listState),`(`ConversationScreen.kt`) | `git grep -n --untracked -F "adapter = rememberReverseScrollbarAdapter(listState)," -- feature/conversation/src/main` |
| E6 | 本仓**没有** A–Z 字母条的任何 machinery(contactpicker 生产面 `letter`/`section` 只命中现有两节的 `SectionHeader`) | `item { SectionHeader(stringResource(R.string.frequent_contacts)) }` / `item { SectionHeader(stringResource(R.string.all_contacts)) }` | `git grep -n --untracked -i -e "letter" -e "section" -- feature/contactpicker/src/main` |
| E7 | 逐字母 `clickable` + 父层 drag 的**双指针面形状**在本仓是被明令的形状;单面写法有生产先例 | `val dragModifier = Modifier.draggable(`(mediapicker)/ `detectTapGestures(`(photoviewer)/ `pointerInput(value) {`(vendored chiptextfield) | `git grep -n --untracked -e "Modifier.draggable(" -e "detectTapGestures(" -e "pointerInput(value) {" -- core feature` |
| E8 | `:core:chatui` 现有依赖只有 designsystem(api)+ coil3.compose + icons-core,**足够画字母条** | `api(project(":core:designsystem"))` / `implementation(libs.coil3.compose)`(chatui build 文件) | `git grep -n --untracked -e "api(project(\":core:designsystem\"))" -e "implementation(libs.coil3.compose)" -- core/chatui/build.gradle.kts` |
| E9 | Room 的连接是**框架 SQLite**(没有 bundled driver) | `LegacyDatabaseBridge.kt` KDoc 的可 grep 片段(第 148 行那半句,原文换行、别整句 `-F`):`Room 的 [SupportSQLiteDatabase] 实现类是 sqlite-framework 的`;**全仓** `BundledSQLiteDriver` 零命中(宽 pathspec 实测 EXIT=1) | `git grep -n --untracked -F "Room 的 [SupportSQLiteDatabase] 实现类是 sqlite-framework 的" -- core/data/src/main` + `git grep -n --untracked -i "BundledSQLiteDriver" -- app core feature build-logic gradle src res assets '*.kts'; echo "EXIT=$?"` |
| E10 | `'A'..'Z'` 这个字面量本仓**当前零命中**(字母表是本票的新单点) | 宽 pathspec 实测 **EXIT=1**(含仓库根 `src/`:那棵树经 `app/build.gradle.kts` 的 `srcDirs("../src")` 编进 `:app`,窄写法等于空跑) | `git grep -n --untracked -F "'A'..'Z'" -- app core feature build-logic gradle src res assets; echo "EXIT=$?"` |
| E11 | 选人屏**零 testTag**(④a E12 的同一事实,本票要加索引条的 tag) | 实测 `git grep -n --untracked -e "testTag" -- feature/contactpicker/src` → **EXIT=1** | 同左 |
| E12 | `IndexScrollbarAdapterTest` 锁的只有**一条**方法:跳落点互逆 + 越界钳到尾部 | `fun offsetTracksIndex_scrollToIsInverse()`;host 是"120 行 × `height(60.dp)` 的 `LazyColumn`" | `git grep -n --untracked -F "fun offsetTracksIndex_scrollToIsInverse()" -- feature/contactpicker/src/test` |
| E13 | 既有 smoke 断言的是 `Frequent contacts` 与"滚到 Bob",**不**断 `All contacts` 那个节头 → ④a W2 与本票都不与它冲突 | `composeRule.onNodeWithText("Frequent contacts").assertExists()` / `performScrollToNode(androidx.compose.ui.test.hasText("Bob"))` | `git grep -n --untracked -F "onNodeWithText(\"Frequent contacts\").assertExists()" -- feature/contactpicker/src/test` |

**`[待探针]` 八条**(§10.5 的读数表逐条填;探针文件交付时删)

- **PT-1** `PointerInputScope` 上有没有 `size`(`IntSize`,配合它实现的 `Density`)。
  探针问题:在 chatui 的 `Modifier.pointerInput { … }` 块里写一行 `val h = size.height`,
  读编译器输出。**退路**(已定,不必再议):`Modifier.onSizeChanged { }` 把 `IntSize` 记进
  `remember`,pointerInput 读那个状态。
- **PT-2** 27 格 `weight(1f)` 均分后,**格边界归谁**:`size.height` 不能被 27 整除时余数落在
  哪几格。探针问题:宿主给 471px 高的条,逐格打印 `[i*h, (i+1)*h)` 与实际 `onGloballyPositioned`
  的 y 区间对比。**契约只声明格中心**(I-3),边界读数登记进 §12 W6。
- **PT-3** 索引条与 `LazyColumn` 同 `Box` 时,条的 pointerInput **有没有抢走列表滚动**:
  在列表节点(`hasScrollAction()`)做 `swipeUp()` → `firstVisibleItemIndex` 必须增大。
  量不到就登记为结构性风险并**停下报告**(这是 D7 那槽位的唯一证伪面)。
- **PT-4** 每字母的 `Modifier.semantics { onClick(label = …) { … } }` 在本工具链**能否编**、
  是否给每格产生一个 `SemanticsActions.OnClick` 节点、`performSemanticsAction` 是否送达。
  注意 Q4:语义送达**不算**"点得动"的证。不可编 → 整条一个 `contentDescription`,逐字母激活面
  缺席登记 R-6 + 真机 a11y 复核。
- **PT-5** `MaterialTheme.typography.labelSmall` 在 material3 1.4.0 存在(编译探针)。
  **退路已定**:用 `bodySmall`(锚:`style = MaterialTheme.typography.bodySmall`,
  `ContactPickerScreen.kt` 的号码行),并把观感差记进 §12。
- **PT-6** **硬前提**:`androidx.compose.foundation.gestures.awaitEachGesture` +
  `androidx.compose.ui.input.pointer.awaitPointerEvent` + `PointerEventType.Release` 可编可跑。
  本仓生产源集对这三个名字**零先例**(E7 只证了 `draggable` / `detectTapGestures` / `pointerInput`)。
  量不到 → **停下来报告**,不要自行改成"逐格 clickable"(那是 Q2 明令的形状)。
- **PT-7** `scrollToItem(index)` 跳到**未装载(placeholder)区**是否可达:Robolectric +
  真分页源(`PagingTestHelpers` 的手法),跳 index=300 而该页未 load。达不成 → 记"真机复核",
  不记通过(依据 E2 的现网 KDoc 声明 + ④a 保留的 `jumpThreshold` 语义)。
- **PT-8** `ContactPickerUiState` 加 `letterAnchors` 后,搜索态下 anchors 恒空、
  索引条**不组合**(D9)在 smoke 里可读:`onNodeWithTag("index_bar_root").assertDoesNotExist()`。

---

## 4. 决定

| # | 决定 | 理由 / 否掉的路 |
|---|---|---|
| D1 | 组件落 `core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatIndexBar.kt` | Q1。否掉:放 contactpicker——那会让"列表行原语 + 侧滑 + 索引条"分两家,⑦ §9 刚把原语收成一个家 |
| D2 | 形状 = `ChatIndexBar(letters: List<ChatIndexLetter>, onLetterPick: (String) -> Unit, modifier)`;`data class ChatIndexLetter(val label: String, val enabled: Boolean)` | 字母集与可用性是**调用方的数据**,不是组件的知识。否掉:`ChatIndexBar(anchors: List<ContactLetterAnchor>, listState: LazyListState)`——那会把 paging/列表几何 knowledge 焊进 chatui,与 ④a D8(④a 自己不算 `+节数`)的分工正相反 |
| D3 | **单一指针面**:整条一个 `pointerInput`,字母由按下/移动的 y 算术得出;格上**不挂** `clickable` | Q2/E7。否掉:每格 `clickable` + 父层 drag——两层在同一区域claim同一批 down 事件,正是 ⑦ §3.1 那个"长按被吞"的形状;而且跨格连续拖本来就要求一个连续通道 |
| D4 | 手势通道:按下即发该格字母;`Move` 期间**字母变化才发**;抬起不发额外回调 | 连续选择是字母条的定义性 affordance。**不需要 touch slop 判断**:同一格内的抖动被"变化才发"这条吸收(I-4),而 slop 判断在本工具链还要额外读 `LocalViewConfiguration`(⑦-b 的坑)——不做无谓依赖 |
| D5 | 字母集恒为 27 项:`('A'..'Z')` 升序 + `#` 末位;无 anchors 的项 `enabled=false` | 否掉"只画有内容的字母":④a 的 PT-1 若把中文全归 `#`,条就只剩一格(观感崩),而且**格宽随数据变** → 几何不可测。固定 27 让 I-3 只依赖高度。E10 说明这个字面量在本仓是新单点,由 G8 钉住 |
| D6 | 禁用格:换色不换几何,按下**不回调**、不参与 I-4 的去重状态 | D5 的代价要显式:27 格里可能有 20 格是死的。用色 = `primary`(可用)vs `onSurfaceVariant`(禁用),**不引入 alpha 令牌**(门禁 G6 因此能查裸 `.copy(alpha=`) |
| D7 | 落点 = `ContactList` 那个 `Box` 里 `VerticalScrollbar` **原来那一槽**(`.align(Alignment.CenterEnd)` + 满高,§3 E1) | 同位替换,不新增容器 → 列表宽/内缩零变化(§12 W1 只讲反馈形态变化,不讲几何) |
| D8 | chatui **不做任何 item 算术**;`letter → itemIndex` 由 contactpicker 的纯函数给 | Q1 + D2。chatui 不知道 frequent 节有几个 item,也不该知道 |
| D9 | 搜索态索引条**不组合**(不是 `enabled=false`) | ④a D10 已裁定搜索态无 anchors;画一条全死的 27 格是把"无数据"伪装成"不可用" |
| D10 | frequent 节**不参与**索引(没有 `F` 格);点 `A` = 第一个字母节首行 = anchors 第一项 | ④a 把 frequent 留在列表顶部且不分节(D14/G-F),索引条若给它一格就得知道它的 item 数——那是 chatui 不该知道的事(D8) |
| D11 | **删除** `VerticalScrollbar` 调用点、`IndexScrollbarAdapter.kt`、`IndexScrollbarAdapterTest.kt`,并从 `feature/contactpicker/build.gradle.kts` 删两行 `fastscroller-*`;**catalog 两条 alias 与 `:feature:conversation` 的两行依赖一字不动** | E3(thumb 在分节 + 变高行下会漂,而字母条的跳落点是 `scrollToItem` 精确计数,天然继承 E2 的"行号空间"结论)。共存是两件同级 affordance 挤 28dp 宽,不是设计(登记 R-2) |
| D12 | 调用点执行跳转:`rememberCoroutineScope().launch { listState.scrollToItem(target) }`;条不持 `listState` | D2/D8。`scrollToItem` 是 suspend,且钳位由 `coerceIn` 在纯函数里做(T1 锁),不在协程里做 |
| D13 | `onLetterPick` 在**同一次按下内**对同一字母最多发一次;新的一次按下重新计 | I-4。否掉"回调去重交给调用方":调用方 launch 的跳转是异步的,异步去重会引入"最后一个字母没跳成"的竞态 |
| D14 | 点当前已在的字母**照发回调**(不判"有没有变化") | 无状态判断 = 可测;幂等由 `scrollToItem` 自己保证 |

---

## 5. `ChatIndexBar` 逐字契约

```kotlin
/**
 * 索引条的一格(规格 ④b D2)。`label` 恒为单字符;`enabled=false` 只降色、不换几何(D6)。
 */
data class ChatIndexLetter(val label: String, val enabled: Boolean)

/**
 * A-Z 侧边索引条(规格 ④b)。
 *
 * **单一指针面**(Q2/D3):整条只有一个 pointerInput,字母由按下/移动位置的 y 算术得出,
 * 格上不挂 clickable。本组件**不知道任何列表**——它只发"用户要 M",
 * `M → 第几个 item` 的算术在调用点(D8),跳转由调用点执行(D12)。
 *
 * @param letters 自上而下的格,顺序即显示顺序(调用点给 27 项,§4 D5)。
 * @param onLetterPick 按下时发一次;拖拽期间**字母变化才发**(D4/D13);禁用格不发(D6)。
 */
@Composable
fun ChatIndexBar(
    letters: List<ChatIndexLetter>,
    onLetterPick: (String) -> Unit,
    modifier: Modifier = Modifier,
)
```

实现形状(规格只定形状,不代 B 写代码):

- 外层 `Box(Modifier.testTag("index_bar_root").width(MessagingIndexBar.width)
  .padding(vertical = MessagingIndexBar.verticalPadding))`;
  **pointerInput 挂在内层 `Column` 上**,不挂外层——padding 归 Box、track 归 Column,
  这样 `size.height / letters.size` 的算术与格的真实铺满面积同源(I-2)。
- `Column(Modifier.fillMaxWidth().pointerInput(letters) { awaitEachGesture { … } })`,
  每格 `Text(text = label, …, modifier = Modifier.fillMaxWidth().weight(1f))`。
  这里的 `weight` 是**真 `ColumnScope`**,读得到(与 ⑦ §3.11 那条"m3 `ListItem` 槽位里的
  `weight` 永远不被读"不冲突——那条的前提是宿主不是 `Row`/`Column`)。
- 格内文字排版:`textAlign = TextAlign.Center`、`style = MaterialTheme.typography.labelSmall`(PT-5)、
  颜色 = `if (enabled) colorScheme.primary else colorScheme.onSurfaceVariant`(D6)。
- 手势:`awaitPointerEvent()` 收 `Down` → `cellIndexAt(position.y)` → `emit`;
  收 `Move` → 算字母,与上一次不同才 `emit`;`Up`/`Cancel` → 结束本轮。
  字母表为空(`letters.isEmpty()`)时**不挂 pointerInput 分支**(I-1)。

**不变式**

- **I-1** `letters` 为空 → 条**不吞任何触摸**(不组合手势层)。这是"搜索态不画条"(D9)之外
  的第二道保险:调用点漏判时列表仍可滚。
- **I-2** 命中区 = Column 的铺满面积;`verticalPadding` 那两条带**不属于** track,
  按在 padding 上等价于按在**最近端**的格(算术要 `coerceIn(0, size − 1)`)。
- **I-3** 只有**格中心**必须落对该字母;边界归属由 PT-2 量出并登记,契约**不**承诺边界。
  测试一律取格中心(Q5/§10)。
- **I-4** 同一次按下内,同一字母的回调**至多一次**(D13)。
- **I-5** 禁用字母零回调(D6),且禁用字母**不写**去重状态(否则"拖过一格死格再拖回来"会漏发)。

---

## 6. 对 ④a 的两条修正(实现 ④a 时以本节为准)+ 落点算术

④a 与 ④b 是同一次设计里拆开的两张票,写 ④b 时暴露出 ④a 的两条不自洽。两条都**不新增 schema
改动**,只改实现口径,所以在此修正并同步在 ④a 的 §4b 留指针。

### M1:anchors 不能用聚合算,必须**与分页源同一条 ORDER BY**

- ④a D9 写"决定走 SQL 聚合(`substr(sort_key_primary,1,1)` + `GROUP BY`)"。**作废**。
- 理由三条:①`contactIndex` 的语义是"该节第一个联系人在**分页序列**里的序号",而分页序列由
  ④a §5 的四级 `ORDER BY sort_key_primary ASC, display_name ASC, contact_id ASC, phone_number ASC`
  定义;聚合出来的顺序与它**不同源**,索引就会指错行(且错得安静——每格都能跳,只是常跳偏半格)。
  ②要同序就得用窗口函数(`ROW_NUMBER() OVER (ORDER BY …)`),而本仓 Room 跑在**框架 SQLite**
  上(E9:没有 bundled driver),minSdk 26 的设备 SQLite 不保证有窗口函数(那是 3.25 才有的),
  这是一条会在旧机上运行期才炸的赌注。③Kotlin 侧扫**两列短字符串投影**不等于 ④a D11 禁止的
  "全 `ContactEntry` 驻留"——驻留的成本是对象图,不是 `contact_id/phone_number/sort_key_primary/display_name`
  四列。
- **修正后的口径**:`letterAnchors()` 走"按 §5 那条**逐字相同**的 `ORDER BY` 取四列有序投影 →
  Kotlin 侧一次线性扫,首见某字母时记当前序号"。缓存到同步代次(与 `synced_at_ms` 同一代)。
- 锁:不变式 **I-6**(下节)+ 测试 T8(同序性)+ 门禁 G7(禁窗口函数)。

### M2:字母节头**不是一个 item**;节头判定读 anchors,不读上一行

- ④a D8 说"④b 自己做 `contactIndex + 前面的节数`",而 ④a §7 的分节规则写的是
  "当前行的 `letterSectionOf` 结果与上一行不同 → 先画 `SectionHeader(letter)`"。两句合起来**不自洽**:
  ①若节头是**独立 `item {}`**,那"前面的节数"随**装载情况**变——placeholder 行(④a §7 明确画成
  60dp 空盒)没有节头,于是"未装载区段的节数"是未知的,`contactIndex + 节数` 在跳一个未装载字母时
  **必然算错**;②若节头画在**行内**(行 composable 里 `Column { header?; row }`),item 数恒等于
  联系人数,算术与装载无关。
- **修正后的口径 = 行内画节头**(④a §7 的那句按行内理解),并且节头判定**不读上一行**、
  改读 anchors:该行是某字母节的首行 **当且仅当** `anchors` 里有 `contactIndex == 该行序号` 的那一项。
  ④a 的 `shouldShowSectionHeader(prev, cur)` 因此换成 `isSectionStart(rowIndex: Int, anchors: List<ContactLetterAnchor>): Boolean`
  (纯函数、`Set<Int>` 预算一次),④a T2 同步换成它的真值表。
- 顺带修掉一个 ④a 原形状的缺陷:读上一行时,装载边界处"上一个 entry 是 null"会让**同一字母
  重复画两次节头**;读 anchors 不会(anchors 每字母一项)。
- 结果:④b 的算术塌成一条,且**不需要节数**:

  ```kotlin
  /**
   * 字母 → LazyColumn 的 item 序号(规格 ④b §6,纯函数、可单测)。
   *
   * leading = frequent 非空时"1 个节头 item + frequent.size 个 item"(④a 保持现网形状,
   * `item { SectionHeader(stringResource(R.string.frequent_contacts)) }` 仍是独立 item),
   * 否则 0。字母节头**不是 item**(M2),所以不参与加法。
   */
  internal fun contactListIndexTargets(
      anchors: List<ContactLetterAnchor>,
      frequentCount: Int,
  ): Map<String, Int>
  ```

  `#` 的 label 就是 `"#"`(④a D6 的返回值同一字面量);`anchors` 为空 → 空 map(D9 的组合判据)。
  越界钳位在这里做:`coerceIn(0, max(0, leading + 最后一个 anchor 之后))` 由调用点用
  `itemCount` 收口(D12:钳位在纯函数,不在协程)。

- **索引字母集**同源:

  ```kotlin
  /** 固定 27 格(D5):A–Z 升序 + `#` 末位;`enabled` = anchors 是否含该字母。 */
  internal fun contactIndexLetters(anchors: List<ContactLetterAnchor>): List<ChatIndexLetter>
  ```

- **不变式 I-6**:对任意镜像状态,`contactLetterAnchors()[k].contactIndex` 指向的那一行,
  其 `letterSectionOf(...)` 恰等于该 anchor 的 `letter`,且它是该字母在分页序列里的**第一个**联系人。
  (T8 就是这条的读数。)

### VM 面

`ContactPickerUiState` 增 `val letterAnchors: List<ContactLetterAnchor> = emptyList()`;
收集条件与 `contactRows` 的 query 分流一致(④a §7 不动分流条件),搜索态置空(D9/PT-8)。

---

## 7. 调用点改造(`feature/contactpicker`)

### 7.1 换槽位

`ContactList` 的 `Box` 里,把 E1 那一整段 `VerticalScrollbar(…)` 换成:

```kotlin
if (!searching) {
    val targets = contactListIndexTargets(state.letterAnchors, state.frequent.size)
    ChatIndexBar(
        letters = contactIndexLetters(state.letterAnchors),
        onLetterPick = { letter ->
            targets[letter]?.let { index -> scope.launch { listState.scrollToItem(index) } }
        },
        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
    )
}
```

(`scope` = `rememberCoroutineScope()`,D12。`frequentCount` 用 `state.frequent.size`,
因为 frequent 走非分页的 `items(state.frequent, …)`。)

### 7.2 删除清单(每条都写"不变量接到哪儿",别让人以为覆盖率掉了)

| 删除 | 承接 |
|---|---|
| `ContactPickerScreen.kt` 的两条 `import io.github.oikvpqya.…` | 由 `ChatIndexBar` 的 import 取代 |
| `VerticalScrollbar(…)` 整段(含 `style = defaultMaterialScrollbarStyle(),`) | §7.1 |
| `IndexScrollbarAdapter.kt`(类 + `rememberIndexScrollbarAdapter`) | E2 的"跳落点 = `scrollToItem` 精确计数"由 §6 的纯函数 + T1 承接;"越界钳位"由 T1 的钳位断言承接 |
| `IndexScrollbarAdapterTest.kt`(E12:它只有 `offsetTracksIndex_scrollToIsInverse()` 一条方法) | T1(算术)+ T7(真 `scrollToItem` 落点)+ 宿主形状照它那个"120 行 × `height(60.dp)`"的 `LazyColumn`(它就是 T7 的 host) |
| `feature/contactpicker/build.gradle.kts` 两行 `fastscroller-*` | 无(字母条只用手里的 foundation) |

**不许删**:`gradle/libs.versions.toml` 的 `fastscroller-core` / `fastscroller-material3` 两条 alias,
与 `feature/conversation/build.gradle.kts` 的两行(E4/E5/G3 的锁)。

### 7.3 其余

- frequent 节头那两行**保持现状**(它是独立 item,M2 的 `leading` 因此含它)。
- 现有 key 形态 `"all-${it.contactId}-${it.destination}"` / `"freq-…"` / `"search-…"` 一字不改。
- 新增 testTag:`index_bar_root`(chatui 内部)+ 调用点不加(格不是节点,D3)。

---

## 8. 令牌追加(`Dimens.kt`,只加不改数值)

```kotlin
/**
 * A-Z 侧边索引条几何(规格 ④b)。条只做两件事:多宽、上下留白;
 * **格高不在这里**——它是 `(满高 − 2×verticalPadding) / letters.size` 的结果,
 * 写成令牌就会和实际铺满面积脱钩(I-2)。
 *
 * 使用锚 = `git grep -n "MessagingIndexBar\." -- core/chatui`。
 */
object MessagingIndexBar {
    /**
     * 条宽。provenance = `us`:单字符 `labelSmall` 字形约 12–14dp + 左右呼吸,
     * 比 `MessagingSwipe.iconSize = 24.dp` 略宽,因为它是**逐字符命中**而不是图标。
     * 落地后允许视觉微调(D5 的 27 格几何不随它变)。
     */
    val width: Dp = 28.dp

    /** 上下留白。provenance = `us`(8dp = `MessagingSpacing.s`,让首末格不贴屏幕边)。 */
    val verticalPadding: Dp = MessagingSpacing.s
}
```

- **进 `DesignTokenContractTest`**:补一条 `index bar scale is 28 8`,两档取值逐字钉死
  (分工照 ⑦-r4 C-22:**关系式锁不住取值**)。

---

## 9. 交付文件清单

**新增**:`core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatIndexBar.kt`
(含 `ChatIndexLetter`)、`feature/contactpicker/src/main/kotlin/dev/bipinnatus/messaging/feature/contactpicker/ContactIndexTargets.kt`
(`contactIndexLetters` + `contactListIndexTargets`)、测试 `ChatIndexBarTest`、
`ContactIndexTargetsTest`。

**修改**:`ContactPickerScreen.kt`(§7.1)、`ContactPickerViewModel.kt`(§6 末:UiState 加
`letterAnchors` + 收集)、`feature/contactpicker/build.gradle.kts`(删两行)、
`Dimens.kt`(§8)、`DesignTokenContractTest.kt`(§8)。

**删除**:`IndexScrollbarAdapter.kt`、`IndexScrollbarAdapterTest.kt`(§7.2)。

**新增依赖:无**。**依赖减少**:`:feature:contactpicker` 少两个 artifact。

---

## 10. 测试规格(T1–T12)

- **T1** `contactListIndexTargets` 真值表(纯函数,无 Robolectric):
  `anchors=[A@0,B@7,#@13]`、`frequentCount=3` → `{A=4, B=11, #=17}`(`leading = 1+3`);
  `frequentCount=0` → `{A=0, …}`;**M2 的锁**:`leading` 里**没有**"字母节数"这一项;
  `anchors=[]` → `emptyMap()`;`contactIndex` 越界 → 钳到非负(D12)。
- **T2** `contactIndexLetters`:长度恒 27、顺序 A…Z 然后 `#`(D5)、`enabled` 与 anchors 一致;
  anchors 含 `#` 时 `#` 仍**在末位**(不是按字母序排到前面)。
- **T3** chatui 宿主:点**格中心**——首格 `A`、第 13 格 `M`、末格 `#` → `onLetterPick` 各收到
  正确 label(Q5:用 `down(Offset(x=中心, y=格中心))` + `up()`,不用 `performClick()`,
  因为条的语义节点是整条、`performClick()` 只会打中心)。
- **T4** 拖拽:从 `A` 格中心 `down` → `moveTo` 到 `#` 格中心 → `up` →
  收到的序列**首元素 = A、末元素 = #、逐项单调不重复**(I-4);再断"序列长度 == 途经的**可用**格数"
  (禁用格被跳过:D6/I-5,把 `B`、`C` 设成 disabled 时序列恰好少两项)。
- **T5** 禁用格:唯一 disabled 的那一格中心按下 → 回调列表**为空**。
- **T6** 空字母集:`ChatIndexBar(letters = emptyList(), …)` 时宿主的 `LazyColumn`
  仍可 `swipeUp()` 滚动(I-1 的锁——不挂手势层)。
- **T7** 真跳转:contactpicker 宿主(照 E12 的 host 形状)点 `M` → `listState.firstVisibleItemIndex
  == targets["M"]`;并把 `scrollToItem` 打到 placeholder 区(PT-7)——量不到就登记"真机复核"。
- **T8** **I-6 同序性**(④a M1 的锁):造 ≥200 行镜像,逐字母核对
  `anchors[letter].contactIndex` 指向的行的 `letterSectionOf(...) == letter`,
  且该字母的前一条序号行属于**别的**字母。全库单字母 / 全 `#` 两种退化输入各跑一次。
- **T9** 搜索态不组合(PT-8):`query` 非空 → `index_bar_root` `assertDoesNotExist()`;
  `anchors` 非空但搜索态 → map 空、VM 置空。
- **T10** 令牌取值:§8 的 `index bar scale is 28 8` 两条 `assertEquals`。
- **T11** 既有三测试(`ContactPickerScreenSmokeTest` / `ContactPickerViewModelTest` /
  `AddParticipantsPickerTest`)**断言一条不许放宽**(E13 说明 smoke 只断 `Frequent contacts`
  与"滚到 Bob",本票不动这两处前提);只允许补 fake 的 `ContactEntry`/`letterAnchors` 默认值。
  交付报告单列这三个文件的 diff。
- **T12** 变异检验(C 专用,不入交付):把 I-4 的去重去掉 → T4 必须红;
  把 `coerceIn` 去掉 → T3 末格外溢必须红;把 D5 的 `#` 插到 `A` 前面 → T2 必须红。逐条贴前后读数。

### 10.5 探针读数表(交付时填,探针删)

八行(PT-1…PT-8),每行"探针文件 / 命令 / 读数 / 结论(采用主案还是已定退路)"。
探针建议两个文件就够:`core/chatui/…/ProbeIndexBarGestureTest.kt`(PT-1/2/4/5/6)与
`feature/contactpicker/…/ProbeIndexJumpTest.kt`(PT-3/7/8);复跑命令
`./gradlew :core:chatui:testDebugUnitTest --offline --tests "*Probe*"`(**单独跑,不与 `assembleDebug` 串一条命令**)。
PT-3 与 PT-6 按预期转红时**停下报告**,其余按已定退路执行。

**本票不可证的面**(交付报告写"真机复核",不写通过):
拖拽跨 27 格的**手感**(Robolectric 没有惯性/无真实多指)、
PT-7 的未装载跳转、TalkBack 逐字母朗读(PT-4 语义面只到"可达"为止)、
28dp 条宽在真机上的可点性。

---

## 11. 门禁(逐条贴命令与退出码;不接管道)

- **G1** 选人页不再碰 fastscroller:`git grep -n --untracked -i "oikvpqya" -- feature/contactpicker; echo "EXIT=$?"` → **exit 1**(D11)。
- **G2** 会话页那份 thumb **仍在位**:`git grep -n --untracked -F "adapter = rememberReverseScrollbarAdapter(listState)," -- feature/conversation/src/main` → **exit 0**(E5;本票若顺手删了它就是越界)。
- **G3** catalog 两条 alias 未被删:`git grep -n --untracked -e "fastscroller-core = { group =" -e "fastscroller-material3 = { group =" -- gradle/libs.versions.toml` → **两条都命中**(exit 0,命中行数 = 2)。
- **G4** `:core:chatui` 零新增依赖:`git diff --exit-code HEAD -- core/chatui/build.gradle.kts` → **exit 0**(基线 = ④b 开工前 HEAD,交付报告写出该 sha)。
- **G5** 单一指针面:`git grep -n --untracked -e "clickable" -e "selectable" -- core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatIndexBar.kt; echo "EXIT=$?"` → **exit 1**(D3/Q2)。
- **G6** 裸 dp 零 + 不引入 alpha 令牌之外的调色:`git grep -n --untracked -E "\b[0-9]+\.dp" -- core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatIndexBar.kt feature/contactpicker/src/main; echo "EXIT=$?"` → **exit 1**(Q6;`copy(alpha =` 另查一次,同样 exit 1,D6)。
- **G7** 窗口函数不进 anchors 实现(M1 的锁):`git grep -n --untracked -i -e "ROW_NUMBER" -e "OVER (" -- core/data/src/main; echo "EXIT=$?"` → **exit 1**(E9)。
- **G8** 字母表单点:`git grep -n --untracked -F "'A'..'Z'" -- app core feature build-logic gradle src res assets` → 命中文件集合**恰好 = {`core/chatui/…/ChatIndexBar.kt`, `core/domain/…/ContactSection.kt`}**(D5/E10;第二处是 ④a D6 的 `in 'A'..'Z'`,合法同源。pathspec 含仓库根 `src/`——见 README「门禁写法约定」)。
- **G9** 删除物真的没了:`git grep -n --untracked -e "IndexScrollbarAdapter" -e "VerticalScrollbar" -- feature/contactpicker; echo "EXIT=$?"` → **exit 1**。
- **G10** 净室:`git grep -n --untracked -i "getstream" -- app core feature build-logic gradle src res assets '*.kts' '*.pro'` → **exit 1**。**永不 `-- .`**;pathspec 必须含仓库根 `src/` `res/` `assets/`(它们经 `app/build.gradle.kts` 的 `srcDirs("../src")` 编进 `:app`,窄写法等于空跑;见 README「门禁写法约定」)。

真跑分两条(**不许串一条命令**,README 约定):
`./gradlew :core:chatui:testDebugUnitTest --offline` 与
`./gradlew :feature:contactpicker:testDebugUnitTest --offline`,再单独 `./gradlew assembleDebug`。
三条各贴退出码;feature 面**不允许任何既有失败**(Q9)。

---

## 12. 预期行为/视觉变更白名单

| # | 变更 | 依据 |
|---|---|---|
| W1 | 选人页右缘从"比例 thumb(能看到我在全列表的百分比)"换成"字母条(只给跳向)"。**位置反馈变弱是本票换来的代价** | D11 |
| W2 | 字母条的可用格数常少于 27(取决于通讯录覆盖的字母);禁用格看得见但点不动 | D5/D6 |
| W3 | frequent 节右侧无字母可点(D10);搜索态右侧**空**(D9) | D9/D10 |
| W4 | 非 ASCII 首字符的联系人全在 `#` 一格(④a W5 的下游):中文通讯录上 A–Z 可能**整排禁用**,`#` 承载全部 | D5,④a PT-1 |
| W5 | `IndexScrollbarAdapterTest` 消失,账面测试文件 −1;其不变量按 §7.2 的表接到 T1/T7 | D11 |
| W6 | 格边界归属(非整除余数落在哪几格)由 PT-2 量出,契约只承诺格中心;Robolectric 的条高不代表真机 | I-3/PT-2 |
| W7 | typography 档若 PT-5 退回 `bodySmall`,字母会比预想大一档(观感微调项) | PT-5/D6 |

---

## 13. 明确不做 + 后续登记

### 13.1 依赖面:**净减少**

`:feature:contactpicker` 去掉 `fastscroller-core` + `fastscroller-material3` 两行;
`:core:chatui` build 文件零改动(G4)。`gradle/libs.versions.toml` 不动(还有消费者,E4)。

### 13.2 登记

- **R-1** 拖拽时浮起的字母 preview 气泡(中心显示当前命中字母)不做——它需要一条
  "preview 何时消失"的定时器语义,而本票的回调契约(D4/D13)里没有状态位。要做是独立裁决。
- **R-2** thumb 快滚条与字母条**共存**:W1 的代价若产品不接受,再来一票;形状是"条靠右、thumb 靠左一格",不是叠在同一命中区(Q3)。
- **R-3** 拼音排序 / Collator(ICU):④a R-6 同一笔,W4 是它的下游。
- **R-4** sticky 节头(滚动时当前字母的节头钉在顶部):④a R-6 同一族。
- **R-5** "格大小 ∝ 该节行数"的加权排布:现恒等分(D5 的稳定性优先)。
- **R-6** 逐字母的无障碍激活面:PT-4 不可编时缺席,需要真机 TalkBack 复核;`#` 的朗读("井号")
  是否合适属同一笔。
- **R-7** 会话页(⑦ 的 `ChatListRow` 所在屏)不加字母条——它不是名单。
- **R-8** `:feature:conversationlist` 的会话列表**不**接字母索引(会话不按联系人排序)。

---

## 14. Inspiration (clean-room)

本票借鉴的是**交互结构**:名单右缘一条 A–Z 字母轨,轻点或连续拖动即跳到该字母首节。
实现全部走本仓已解析的 `foundation` 1.12.1 公开 API(`pointerInput` / `Column` + `weight` /
`SemanticsActions`)与 `:core:designsystem` 自己的令牌;27 格的字母集、禁用换色不换几何、
"条不算 item 序号"的算术分工(§6 M2)都是**本仓自己的决定**(provenance `us`),
数值来自本仓既有的 `MessagingSpacing.s` 与字母条宽度推演,不读任何上游常量。
被删除的第三方快滚条(`io.github.oikvpqya.compose.fastscroller`,Maven Central 公开构件)
与 `ContactsContract` 的列名同属**仓库外的既有事实**,不是上游实现的知识。
未复制、未移植、未改名引用上游 Stream Chat Android 的任何源码、类名、函数名、资源名、
字符串字面量或包名。
