# 规格 ⑤：底部输入区（composer + 附件面板三态 + chips + SIM 选择器）

> 状态:**规格就绪，待实现**。写票日期 2026-10-22，工具链 = Kotlin 2.4.20 / AGP 9.4.1 /
> Gradle wrapper 9.7.1 / compileSdk 37 / Compose BOM 2026.09.00 → 解析实值
> **foundation 1.12.1 / material3 1.4.0 / ui 1.12.1**(⑦ §3.5 与 ③ §3 已测，本票复用)。
> 写票人 = 设计方 A。实现方 B 照本票逐字执行;发现规格与代码矛盾**停下来报告,不要自行改数值**
> (`docs/adr/0005` 的流程约束)。
>
> **探针状态(与 ③⑦ 不同,必须先读这一句)**:本票写票期**没有立一次性探针**。§3 的每条
> `current-code` 锚都是 `git grep` 实测(命令附在旁边,谁都能复核),但凡是标
> **`[待探针]`** 的条目只是**推定**,它断言的是 Compose/foundation 的 API 形状而不是本仓现状。
> B 落地时**先照 §11.5 的一次性探针把 `[待探针]` 变成实测,再写交付面**;探针文件交付时删除,
> 实测读数写回本票 §11.5 的表里。把 `[待探针]` 当"已证"照抄,是 ⑦ §17.10 C-6 那一类无锚断言。

---

## 0. 本票为什么存在，以及它**不是**什么

**是什么**:会话页底部那一块(输入框 + 附件入口 + 待发附件 chips + 用哪张卡发送 + 附件面板的
开合)一次做完。四件事。

1. **composer 成为原语**。今天它是 `ConversationScreen.kt` 里的 `private fun ComposeBar(`,
   外部不可复用、不可单测、每一档尺寸都是裸字面量(`.padding(8.dp)` + `.spacedBy(4.dp)`),
   而且三条中文文案硬编码在代码里(`placeholder = { Text(disabledHint ?: "输入消息") },`)。
   本票把它上提成 `:core:chatui` 的 `ChatComposerBar`,把 `MessagingCorner.chip` /
   `MessagingShapes.chip` 从**零生产消费者**变成有调用点(§3 E1)。
2. **附件面板三态真正落到会话页**。`MediaPickerExpansion` 的 `HALF,` / `FULL,` / `CLOSED,`
   三档**在面板模块里已经存在**,而会话页与面板的接缝却是一个布尔
   (`var showMediaPicker by …rememberSaveable {`),面板一开就把 chips 与输入区**整块替掉**
   (§3 E5)。所以今天"三态"只活在面板内部,用户在会话页上看到的仍是两态。
3. **待发附件 chips 拿到真实形状**。今天它是 `Surface(shape = RoundedCornerShape(8.dp), …)` 里
   塞一个 `attachment.contentType.substringBefore('/')` 的文本——它不是 chip,是带 MIME 前缀的
   标签。设计思想要的是 chips 行在**三态下常驻**(§4 D4)。
4. **"用哪张卡发送"挪到输入区**。`SimSelectorRow` 今天画在 `Column` **最顶部**、消息流之前
   (§3 E7),离发送动作有两个屏幕区间的距离。本票把它变成 composer 上的一个账号位
   (account slot) + 覆盖层。**可见性规则一个字不改**(§12 W6)。

**本票不是**:

- **不是收件人 chip 输入框**。那是 `:core:chiptextfield` 在 `ContactPickerScreen.kt` 里已经装好的
  `private fun RecipientChipField(`,属 ④a 的页面。README「工具链冻结面已收窄」那节里
  **"⑤ 引入 `:core:chiptextfield`" 这条预置作废**(§3 E13 的实测 + §14 R-1)。本票是
  **零新增依赖票**。
- **不是相机/录音/文档三个页签的内部改造**。`:feature:mediapicker` 本票只动两件事:面板几何
  令牌化(§8.2)与三态接缝的对外契约(§7)。tab 内容、权限门、`const val MAX_ATTACHMENTS: Int = 10`
  的配额语义**全不动**(§2 P13)。
- **不是发送链路的改造**。`ConversationViewModel` 的 `fun send()`、`subId = _selectedSubId.value ?: -1,`、
  `RoomMessageRepository` 的 `requestedSubId = message.subId,`、`SyncConversationOrchestrator` 的
  `private fun resolveSelfForSend(` 一条都不动。本票只改**什么时候允许按发送**(§4 D12)。
- **不是导航形态改造**。会话页仍是 document-task Activity(ADR-0004),`mediaPickerPanel` 仍是
  slot 注入(hygiene T2.2)。
- **不是"给 composer 加语音/贴纸入口"**。上游那样的多入口图标排布不在本轮 9 张票的任何一张里。

---

## 1. 目标 / 非目标

**目标**

- **G-A** composer 上提成 `:core:chatui` 的 `ChatComposerBar` + `ChatChipRow` 两个原语,
  图标一律由调用方以 `ImageVector` 传入(P7),chatui 零新增依赖(§13.1)。
- **G-B** 会话页与面板的接缝从布尔换成**三态**,状态归会话页所有(§7)。
- **G-C** 待发附件 chips 在三态下**常驻**,并升级为真正的 chip(圆角走 `MessagingShapes.chip`,
  这是该令牌的第一个生产调用点)。
- **G-D** 发送按钮的 enabled 条件补上"有附件就该能发"——今天的形状下纯附件消息发不出去
  (§3 E3 + E4,这是**本票要修的现网缺陷**,不是新行为)。
- **G-E** SIM 选择从列表顶挪进 composer 的 account slot + 覆盖层;覆盖层形态用 ③ 实测可用的
  `DropdownMenu`(§3 E10)。可见性规则、"自动"语义、`null`→`-1` 的下行语义全不变。
- **G-F** composer 区所有裸 dp 收进 `:core:designsystem` 新对象 `MessagingComposer` /
  `MessagingAttachmentPanel`(§8),原值快照进本票 §3。
- **G-J** composer 区五处硬编码中文串收进资源并同批出 `values-zh-rCN`(§9.3)。
- **G-H** 给 composer 区**第一批** testTag 与测试(今天这一块的测试全靠文案定位,§3 E11)。

**非目标**

- 不动 `draftText` / `userEdited` / `persistDraft()` / `observeDraft` 的任何草稿语义。
- 不动 `sendAllowed` 的判定来源(仍只有"非默认短信应用"这一维)。
- 不改面板 tab 的可见门(`hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)` 那条)。
- 不做 IME 与面板叠放的**自动化断言**:Robolectric 侧键盘不可证,交付报告写"真机复核"(§11.6)。
- 不加依赖、不 bump 版本、不动 catalog(§13.1)。
- 不碰 `src/com/android/messaging/**`、`GlanceConversationListWidget`、`proguard.flags`。

---

## 2. 前置：①②②b⑦③ 已建立、本票不得违反的契约

| # | 契约 | 出处 |
|---|---|---|
| P1 | 聊天 UI 每个 dp 经 `:core:designsystem` 令牌;`feature/*` 不写**新的**裸字面量 | AGENTS.md 常见坑 7、① §4.3/§8 |
| P2 | provenance 证据 = 可 grep 的字面片段 + 文件名,**绝不写行号**;KDoc 每条断言打开必须对得上(C9) | ② §13 R13-3 |
| P3 | `:core:chatui` 只 `api(:core:designsystem)`,不依赖 `:core:domain`;域形状→原语形状由调用点映射 | ① R8、②b D4 |
| P4 | 图标由调用方以 `ImageVector` 传入,chatui 不 import 图标集 | ⑦ D5/P7 |
| P5 | m3 1.4.0 的 `DropdownMenu` **没有任何锚定 API**;位置只由组合位置决定 → 本票**不写位置契约、不写位置断言** | ③ §3.4、③ D4 |
| P6 | 点浮层外部**不发** `onDismissRequest`,而且这一半边测不到 → 浮层开关的归属要按"滚回来会不会自己重开"来裁,不指望外点关 | ③ §3.3-b1、③ D5 |
| P7 | **feature → feature 依赖禁令**。`:feature:conversation` 不得 import `:feature:mediapicker` 的任何类型,连 `MediaPickerExpansion` 这个枚举名都不行 → 本票的三态枚举必须会话页自己有一套 | hygiene T2.2、AGENTS.md 常见坑 1 |
| P8 | 一条 Compose 测试方法**只调一次 `setContent`**,多状态用 `mutableStateOf` 驱动 + `waitForIdle()` | ②b R15-10 |
| P9 | `assertTextEquals` 无 `includeSubtree` → 带 tag 的容器断言两步走 | ②b R15-9 |
| P10 | 长按/点击类手势一律 `performTouchInput`,**别用** `performSemanticsAction` 证明手势可达 | ③ §3.2、⑦ §3.14 |
| P11 | 门禁写法:`--untracked`;断言**语法形态**不断言词面;pathspec 只圈交付面;净室门永不 `-- .`;命令不接 `tail`/`head`;`test` 与 `assembleDebug` 分两条跑 | README「门禁写法约定」 |
| P12 | **触发时刻/位置是产品级契约**,与"长什么样"分两行写,交付前单独向用户确认一次 | ⑦-r3 README 追加(2026-10-22) |
| P13 | `:feature:mediapicker` 的选择配额语义(10 件 / 1 视频 / 去重四态)已由 `MediaSelectionTest` 与 `MediaPickerPanelTest` 锁死,本票改动**不得**让那批测试改名或放宽 | ③ 之前的 U4 票 |
| P14 | 净室:不使用上游 Stream 的源码/类名/函数名/资源名/字符串字面量/包名/Gradle 坐标 | `docs/adr/0005` |

---

## 3. 证据表（写票时实测;每条给核验命令）

> 行号是 2026-10-22 的时间切片,允许漂移;核验一律用片段。

| # | 断言 | 锚(逐字)与宿主 | 核验命令 |
|---|---|---|---|
| E1 | `MessagingCorner.chip` / `MessagingShapes.chip **在生产源集零消费者** | `Dimens.kt` 的 `val chip: Shape = RoundedCornerShape(MessagingCorner.chip)` 与 `core/chatui` 的 `DesignTokenContractTest.kt` 两条 `assertEquals` 是**仅有**的三处命中(声明 + 两条锁),即**生产面 0**(宽 pathspec 实测,含仓库根 `src/`:见 README「门禁写法约定」) | `git grep -n --untracked -e "MessagingShapes.chip" -e "MessagingCorner.chip" -- app core feature build-logic gradle src res assets` |
| E2 | composer 今天的三件子节点与全部裸值 | `ConversationScreen.kt` 的 `private fun ComposeBar(`;体内 `.imePadding()`、`.padding(8.dp)`、`Arrangement.spacedBy(4.dp)`、`maxLines = 4,` | `git grep -n --untracked -F "private fun ComposeBar(" -- feature/conversation/src/main` |
| E3 | 发送按钮的 enabled **只看文本** | `ConversationScreen.kt` 的 `IconButton(onClick = onSend, enabled = enabled && text.isNotBlank())` | 同上,换片段 `-F "text.isNotBlank()"` |
| E4 | VM 的 send **允许**纯附件(空文本 + 空附件才 return)→ E3 是缺陷而非设计 | `ConversationViewModel.kt` 的 `if (text.isEmpty() && attachments.isEmpty()) return` | `git grep -n --untracked -F "if (text.isEmpty() && attachments.isEmpty()) return" -- feature/conversation/src/main` |
| E5 | 会话页与面板的接缝是一个布尔,面板开 = chips+composer 整块消失 | `var showMediaPicker by androidx.compose.runtime.saveable.rememberSaveable {` 与其后的 `if (showMediaPicker) {` … `} else {` 分支(两分支里才有 `AttachmentChipsRow(`) | `git grep -n --untracked -F "var showMediaPicker by" -- feature/conversation/src/main` |
| E6 | 面板内部**已有三态**,且 `CLOSED` 已经驱动 `onDismiss` | `PanelExpansion.kt` 的 `CLOSED,` 与 `MediaPickerPanel.kt` 的 `MediaPickerExpansion.CLOSED -> onDismiss()` | `git grep -n --untracked -F "MediaPickerExpansion.CLOSED -> onDismiss()" -- feature/mediapicker/src/main` |
| E7 | SIM 行画在 `Column` **顶部**、消息流 `Box` 之前;可见门与文案 | `ConversationScreen.kt` 的 `if (selfSubs.size >= 2) {` 紧跟 `SimSelectorRow(`;行内 `label = { Text("自动") },` 与 `Text(sub.displayName ?: "SIM ${index + 1}")` | `git grep -n --untracked -F "if (selfSubs.size >= 2) {" -- feature/conversation/src/main` |
| E8 | 待发 chips 今天不是 chip:MIME 前缀文本 + 8dp 圆角 + 裸 6dp 内边距 | `Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {` 与 `attachment.contentType.substringBefore('/')` 与 `Icon(Icons.Default.Close, contentDescription = "移除附件")` | `git grep -n --untracked -F "substringBefore('/')" -- feature/conversation/src/main` |
| E9 | 面板几何四档是 mediapicker 的**私有常量**,注释自陈抄 legacy dimens | `private val HALF_CONTENT_HEIGHT: androidx.compose.ui.unit.Dp = 215.dp`、`private val TAB_STRIP_HEIGHT = 48.dp`、`private val HANDLE_HEIGHT = 16.dp`、`private val CONFIRM_BAR_HEIGHT = 48.dp` | `git grep -n --untracked -F "private val CONFIRM_BAR_HEIGHT = 48.dp" -- feature/mediapicker/src/main` |
| E10 | `DropdownMenu` 的项 findable 且 `performClick()` 送达;裸 `Popup` 点不动 | ③ §3.3 探针读数(b3/g4/h2/h8 绿、b1 红) | 见 `03-*.md` §15.1,本票复用结论、不重测 |
| E11 | composer / SIM 行 / 附件 chips **零 testTag**;现存两条覆盖全靠文案 | `ConversationScreen.kt` 的 composer 区无任何 `testTag`;`ConversationScreenSmokeTest.kt` 的 `onNodeWithText("输入消息")` 与 `onNodeWithText("自动")` | `git grep -n --untracked -F "onNodeWithText(\"输入消息\")" -- feature/conversation/src/test` |
| E12 | 横屏时面板被强制全屏,会话页对此**不知情** | `val effectiveExpansion = if (isLandscape) MediaPickerExpansion.FULL else expansion` | `git grep -n --untracked -F "if (isLandscape) MediaPickerExpansion.FULL" -- feature/mediapicker/src/main` |
| E13 | `:core:chiptextfield` 的唯一消费者是选人页,会话页零命中 | `ContactPickerScreen.kt` 的 `import com.dokar.chiptextfield.m3.ChipTextField`;`feature/conversation/src/main` 零命中 | `git grep -n --untracked -e "chiptextfield" -- feature/conversation/src/main; echo "EXIT=$?"`(期望 EXIT=1) |
| E14 | IME 侧的唯一既有事实:Activity 已是 `adjustResize`,composer 自己又挂 `.imePadding()` | `AndroidManifest.xml` 的 `android:windowSoftInputMode="stateHidden|adjustResize"` | `git grep -n --untracked -F "stateHidden|adjustResize" -- AndroidManifest.xml` |

**`[待探针]` 三条(B 必须先量,再写交付面)**

- **PT-1**:`OutlinedTextField` 在 chatui 里是否够用(不需要 `BasicTextField` 的手写 decorationBox)。
  探针问题:`ChatComposerBar` 用 `OutlinedTextField(maxLines = …, modifier = Modifier.weight(1f))`
  能否在 `Row` 里既撑满又不吃掉两侧 IconButton 的最小宽。**证伪形状**:把 `weight(1f)` 去掉会怎样。
- **PT-2**:`DropdownMenu` 挂在 composer 的 `Row` 作用域里(而不是 Lazy 行里)是否同样 findable +
  可点。③ 只证过**气泡自己的 Box** 里那一种宿主(E10)。
- **PT-3**:`ChatChipRow` 用 `LazyRow` 还是 `Row + horizontalScroll`。本票 D6 选了后者,
  前提是"chips 数 ≤ `MAX_ATTACHMENTS` = 10 时不需要回收";探针问题:10 条 chip 在窄屏(411dp 宽)
  下是否溢出可滚且**不吃掉 composer 的高度**。

三条探针的读数写进 §11.5 的表,交付时删探针文件。

---

## 4. 决定

| # | 决定 | 理由 / 否掉的路 |
|---|---|---|
| D1 | composer 上提成 `:core:chatui` 的 **`ChatComposerBar`**(新文件 `ChatComposerBar.kt`) | 原语只有一个家(README ⑦ 回合:「聊天 UI 原语此后只有一个家」)。留在 feature 里 = 裸 dp 与硬编码串永远收不掉 |
| D2 | 待发附件 chips 上提成同文件的 **`ChatChipRow`** + 数据形状 `ChatChipSpec` | ① §8 把「chip 样式令牌」判给本票;E1 证明 `MessagingShapes.chip` 在等第一个调用点 |
| D3 | 三态**枚举由会话页自己定义**:`enum class ComposerPanelExpansion { COLLAPSED, HALF, FULL }`(放 `:feature:conversation`),`:app` 侧的 slot 实现做 `HALF/FULL` ↔ `MediaPickerExpansion.HALF/FULL` 映射 | P7 禁令。否掉的路:①把 `MediaPickerExpansion` 搬进 `:core:domain`(那会把一个纯 UI 枚举塞进领域层);②让会话页直接依赖 mediapicker(违禁) |
| D4 | **chips 行三态常驻**:`ChatChipRow` 画在 composer 之前,与面板开合无关 | E5 的形状下,面板开着就看不见已选附件——用户无法在选图时撤掉已选的。这是本票要修的语义(§12 W2) |
| D5 | `showMediaPicker: Boolean` **退役**,换成 `expansion: ComposerPanelExpansion`;`onAttach` 的语义 = `COLLAPSED → HALF` | E5/E6:布尔只能表达两态,而面板已经能到三态 |
| D6 | `SimSelectorRow` 退役,换成 composer 左端的 **account slot**:单卡(含零卡)时**整个 slot 不组合**;多卡时画一个可点的账号位,点开 = `DropdownMenu` 覆盖层,项 = 「自动」+ 每张卡一行 | E7 的位置离发送动作太远,选完卡要抬头确认自己选的哪张。P5:不承诺位置。P6:不指望外点关 |
| D7 | 覆盖层的**开关状态挂在会话页**(不是 composer 内部 `remember`) | ③ D5 的同一条推理反过来用:composer 不在 `LazyColumn` 里,不存在"滚回来自己重开"的隐患,而"选完卡之后输入框重建会不会关掉"必须是确定的——挂在页面级就确定 |
| D8 | **可见性规则一字不改**:`selfSubs.size >= 2` 才出现、`selectedSubId == null` 即"自动"、下行仍是 `subId = _selectedSubId.value ?: -1,` | ③ 对 SIM 区段用的是同一条纪律(规则不动,只令牌化 + 上锁)。改判定就是改产品语义 |
| D9 | 发送 enabled = `enabled && (text.isNotBlank() || hasAttachments)`(新增布尔形参 `hasAttachments: Boolean`) | E3 + E4:VM 允许纯附件发送而按钮禁它,今天**发不出去**。这是缺陷 |
| D10 | `maxLines` 的 4 进 `MessagingComposer.maxLines: Int`(数值不变) | P1 管的是 dp/sp,但 `maxLines = 4,` 同样是" composer 的真相",放在同一个令牌对象里比散在组件里好核 |
| D11 | 面板四档几何(`215` / `48` / `16` / `48`)进 `MessagingAttachmentPanel`,mediapicker 的私有常量改成读令牌 | E9。`// ---- legacy dimen 等价(res/values/dimens.xml) ---` 那句注释保留(它是对的),但数值真相只留一处 |
| D12 | chip 的 leading 走 `leadingImageUri: String?`:有缩略图就是图,没有就**不画** leading(不画 MIME 文本徽标) | 上游的观感是附件 chip 带缩略图;`substringBefore('/')` 那种文本标签是占位。今天 `ChatAvatar` 已在用 `SubcomposeAsyncImage`(coil3 依赖已在位)→ 零新增依赖 |
| D13 | `disabledHint` 的语义保留,但形参改名 `placeholder: String`,由调用方**总是**传一个非空串(禁用时传禁发提示,否则传资源里的"输入消息") | `placeholder = { Text(disabledHint ?: "输入消息") },` 把"默认文案"焊在了组件里;原语不该持有文案(P14 同族的卫生:组件不持字符串) |
| D14 | `.imePadding()` 从 composer **上移到**会话页那个容纳 composer+面板的容器上 | E14:Activity 已 `adjustResize`,键盘由窗口 resize 承担;组件再挂一次 imePadding 在面板打开时会不会叠加,属 PT 级未知(§11.6),先按"一处挂"写,真机复核 |

---

## 5. `ChatComposerBar` 契约（新文件 `core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatComposerBar.kt`）

### 5.1 签名（逐字实现这个）

```kotlin
/** 账号位的数据形状:会话页给什么就画什么,chatui 不解释 subId。 */
data class ChatComposerAccount(
    val label: String,
    val onClick: () -> Unit,
)

@Composable
fun ChatComposerBar(
    text: String,
    onTextChange: (String) -> Unit,
    onSend: () -> Unit,
    onAttach: () -> Unit,
    enabled: Boolean,          // §16-6(用户 2026-10-23 追加裁定):禁发态输入框保持禁用
    sendEnabled: Boolean,
    placeholder: String,
    attachLabel: String,       // §16-1:附件入口的朗读文案(原块漏了它,§9.3 要求资源串)
    sendLabel: String,         // §16-1:发送键的朗读文案
    attachIcon: ImageVector,
    sendIcon: ImageVector,
    modifier: Modifier = Modifier,
    account: ChatComposerAccount? = null,
)
```

**声明顺序就是上面这个顺序**(标注的三枚是落地期按 §16 补的):`account` 在最后且**有默认值**
(不画账号位是合法形状),`enabled` / `sendEnabled` / `placeholder` / `attachLabel` / `sendLabel` /
两个 icon **一律无默认值**——有默认就等于允许调用点不假思索(D9/D13 的锁在签名上)。

### 5.2 实现体约束

- 外壳 = `Row`,`.fillMaxWidth()` + 水平/垂直内边距走 `MessagingComposer.horizontalPadding` /
  `MessagingComposer.verticalPadding`,间隙走 `MessagingComposer.gap`,
  `verticalAlignment = Alignment.Bottom`。
- 输入框 = `OutlinedTextField`,`modifier = Modifier.weight(1f)`、`maxLines = MessagingComposer.maxLines`、
  `placeholder = { Text(placeholder) }`、`enabled = enabled`。
  ~~**组件内不出现 `enabled` 形参**(D13)~~ → **用户 2026-10-23 追加裁定推翻**:不收它会让输入框
  从"灰掉不可编辑"变成"可编辑",而 §12 白名单没有列这条;裁定 = 保持今天的禁用观感,形参回来且
  无默认值(§16 第 6 条)。禁用态的提示仍由调用点经 `placeholder` 表达(D13 的文案半边不变)。
- 发送按钮 enabled = **形参 `sendEnabled` 原样传下去**,组件内**不得**再 `&& text.isNotBlank()`
  (那是 D9 要消掉的第二处真相)。
- `account != null` 时在**最左**画账号位:`TextButton` 形态、文案 = `account.label`、
  `onClick = account.onClick`,标签最大宽 = `MessagingComposer.accountLabelMaxWidth`。
- testTag(逐字):`chat_compose_bar` / `chat_compose_input` / `chat_compose_attach` /
  `chat_compose_send` / `chat_compose_account`。tag 挂在自己的节点上,**不挂**在带 `weight` 的节点上。
- 组件内**零 `dp` / `sp` 字面量**(门 G1),**零中文字符串字面量**(门 G3),
  **不 import 任何 `androidx.compose.material.icons.*`**(门 G4,照 P4)。

### 5.3 不变式

- **I-1** 组件不持有文案与图标:两者全部来自形参。新增需求若需要第三个图标,改签名,不改内部。
- **I-2** `sendEnabled` 是发送可达性的**唯一**输入。任何"还要看文本"的逻辑都属于调用点(D9)。
- **I-3** `account == null` 时账号位节点**不存在**(`assertDoesNotExist` 可断言),不是"存在但隐藏"。

---

## 6. `ChatChipRow` 契约（同文件）

```kotlin
data class ChatChipSpec(
    val id: String,
    val label: String,
    val leadingImageUri: String? = null,
)

@Composable
fun ChatChipRow(
    chips: List<ChatChipSpec>,
    onRemove: (String) -> Unit,
    closeIcon: ImageVector,
    removeLabel: String,      // §16-2:原块漏了它,正文/T11 都要求
    modifier: Modifier = Modifier,
)
```

- `chips.isEmpty()` → **整行不组合**(今天的语义 `if (attachments.isNotEmpty()) {` 保留在**调用点**
  还是**组件内**?决定:组件内也 `if (chips.isEmpty()) return`,两处都幂等,这样调用点少一个分支)。
- 单颗 chip = `Surface(shape = MessagingShapes.chip, color = MaterialTheme.colorScheme.surfaceVariant)`
  (`E1` 说这个 Shape 今天零消费者,这里就是它的第一次);高度 = `MessagingChip.height`(§8.3)。
- leading:`leadingImageUri != null` → 边长 `MessagingChip.leadingSize` 的圆形 Coil 图
  (`SubcomposeAsyncImage`,失败/加载中画空白占位,**不画**首字母——chip 不是头像,D12);
  为 null → 不画 leading。
- trailing:IconButton,`contentDescription` 由调用方经 `removeLabel: String` 形参传入
  (**不写死中文**,门 G3),`onClick = { onRemove(chip.id) }`。
- 排列 = `Row + Modifier.horizontalScroll(rememberScrollState())`(D6/PT-3;
  不用 `LazyRow`,理由:回收在 ≤10 条上没有收益,而 `LazyRow` 在测试根里的可见区语义会让
  `onNodeWithText` 命不中屏外 chip)。
- testTag:`chat_chip_row` / `chat_chip_${spec.id}`。**id 用 uri** 时注意 tag 里会出现 `/` 与 `:`——
  这不是问题(tag 是任意串),但断言方必须用同一个 `chat_chip_$uri` 拼,别去 sanitize。

---

## 7. 三态接缝：会话页拥有状态，`:app` 做枚举映射

### 7.1 新类型（`:feature:conversation`，新文件 `ComposerPanelExpansion.kt`）

```kotlin
/** 会话页底部三态。名字与 mediapicker 的那套**无关**(P7),映射在 :app。 */
enum class ComposerPanelExpansion { COLLAPSED, HALF, FULL }
```

### 7.2 slot 契约扩容（`feature/conversation/.../MediaPickerPanelSlot.kt`）

现有形态是 5 参的 `typealias MediaPickerPanelSlot = @Composable (…)`。本票加**两个**形参:

```kotlin
typealias MediaPickerPanelSlot = @Composable (
    selected: List<MediaPick>,
    onSelect: (MediaPick) -> Unit,
    onUnselect: (uri: String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    expansion: ComposerPanelExpansion,
    onExpansionChange: (ComposerPanelExpansion) -> Unit,
) -> Unit
```

- `onDismiss` 保留,语义 = "收起"(即 `expansion → COLLAPSED`),会话页侧实现
  `{ expansion = ComposerPanelExpansion.COLLAPSED }`;`onConfirm` 同样收到 COLLAPSED。
- `onExpansionChange` 是面板把手/惯性手势的**上行**通道:`:app` 侧把
  `MediaPickerExpansion.HALF/FULL/CLOSED` 映射成 `HALF/FULL/COLLAPSED` 再转传。
- `expansion` 是**下行**:COLLAPSED 时 `:app` 侧根本不调用 `MediaPickerPanel`
  (今天的 `if (showMediaPicker) {` 换成 `if (expansion != COLLAPSED) {`,位置在会话页,
  不在 `:app`——`:app` 只在被调用时画面板)。
- 会话页新增一个纯函数把上行事件收成状态(便于单测):

```kotlin
/** 面板上行的收档规则。横屏恒 FULL 是**面板内部**的事(E12),这里不复制那条。 */
internal fun reducePanelExpansion(
    current: ComposerPanelExpansion,
    reported: ComposerPanelExpansion,
): ComposerPanelExpansion = reported
```

`reducePanelExpansion` 现在**就是**直通。它存在唯一的理由:D11 之后横屏强制 FULL 这类
"面板知道而会话页不知道"的规则可能上移,那时只改这个函数,会话页的测试面不用重写。
**别把它写成带 `if` 的聪明版本**(现在没有那条知识)。

### 7.3 `:app` 侧

`ConversationAccess.kt` 的 `private val mediaPickerPanelSlot: MediaPickerPanelSlot =` 体内:
把 7 参转成面板的调用,`expansion` 用 `when` 映射到 `MediaPickerExpansion`,
`onExpansionChange` 从面板内部的 `expansion` 状态桥过来(面板今天把它藏在
`var expansion by rememberSaveable { mutableStateOf(MediaPickerExpansion.HALF) }` 内部,
**本票要把这个状态外提**成面板的形参对——见 §7.4)。

### 7.4 `:feature:mediapicker` 侧（本票在 mediapicker 的唯一改动）

`MediaPickerPanel` 的签名加两个形参并把内部状态外提:`expansion: MediaPickerExpansion` +
`onExpansionChange: (MediaPickerExpansion) -> Unit`,内部 `rememberSaveable` 退役
(`effectiveExpansion` 与 `animateDpAsState(targetHeight, label = "mediapicker-height")` 的算法不变,
只是**输入源**从本地状态变成形参)。

**为什么非改不可**:三态若归会话页,面板就不能自己揣着状态;否则"谁决定当前档"有两处真相,
D5 就白做。这一步会动到 `MediaPickerPanelTest` / `PanelExpansionTest`(P13)——
本票允许**为它们补传新的两个实参**(夹具里加一个 `mutableStateOf(HALF)` 驱动),
**不允许**改任何既有断言的期望值。交付报告把这两条测试的 diff 单独列出。

---

## 8. 令牌追加（`:core:designsystem` `Dimens.kt`，只加 `val`，不改任何已有数值）

### 8.1 `MessagingComposer`（逐字）

```kotlin
/**
 * 底部输入区几何(规格 ⑤)。方向、内边距、chip 尺寸都从这里取,
 * 不在 chatui 或 feature 里写裸 dp。
 *
 * 每个**数值来源就是本票删掉的那条字面量**,provenance = `current-code`,
 * 证据锚 = 令牌使用点(`git grep -n "MessagingComposer.<名>"`);
 * 原始字面量与宿主文件记在本票 §3 的 E2/E7/E8 行里(时间切片,允许过期)。
 */
object MessagingComposer {
    /** 输入区左右内缩。原 ConversationScreen.kt 的 `padding(8.dp)`。 */
    val horizontalPadding: Dp = MessagingSpacing.s

    /** 输入区上下内缩。同上,与 horizontalPadding 同源。 */
    val verticalPadding: Dp = MessagingSpacing.s

    /** 输入区内三件子节点的间隙。原 `Arrangement.spacedBy(4.dp)`。 */
    val gap: Dp = MessagingSpacing.xs

    /** 输入框最大行数。原 `maxLines = 4,`。provenance = `current-code`,类型是 Int 不是 Dp。 */
    const val maxLines: Int = 4

    /** 账号位标签最大宽。provenance = `us`(取代"整行 FilterChip 一路顶开")。 */
    val accountLabelMaxWidth: Dp = 96.dp
}
```

### 8.2 `MessagingAttachmentPanel`（逐字）

```kotlin
/**
 * 附件面板几何(规格 ⑤ 从 `:feature:mediapicker` 的私有常量收上来,D11)。
 * provenance 全部 `current-code`:数值 = 迁移前 mediapicker 私有常量的值,
 * 原锚即那四行 `private val …` 声明(本票 §3 E9)。
 */
object MessagingAttachmentPanel {
    /** 半屏态内容区高。原 `private val HALF_CONTENT_HEIGHT: … = 215.dp`。 */
    val halfContentHeight: Dp = 215.dp

    /** 页签条高。原 `private val TAB_STRIP_HEIGHT = 48.dp`。 */
    val tabStripHeight: Dp = 48.dp

    /** 把手高。原 `private val HANDLE_HEIGHT = 16.dp`。 */
    val handleHeight: Dp = 16.dp

    /** 确认条高。原 `private val CONFIRM_BAR_HEIGHT = 48.dp`;`selected` 为空时那一档仍是 0dp,由调用点表达。 */
    val confirmBarHeight: Dp = 48.dp

    /** 上滑进全屏 / 下滑收起的速度阈值,**Float dp**(不是 Dp:它进的是 velocity 比较)。 */
    const val flingThresholdDp: Float = 150f
    const val bigFlingThresholdDp: Float = 1000f
}
```

`HALF_CONTENT_HEIGHT + TAB_STRIP_HEIGHT + HANDLE_HEIGHT + confirmBarHeight` 那条组装式
**留在 mediapicker**,令牌只给档,不给算式。

### 8.3 `MessagingChip`（逐字）

```kotlin
/**
 * 待发附件 chip 几何(规格 ⑤)。`MessagingShapes.chip` 的第一个调用点在 `ChatChipRow`。
 */
object MessagingChip {
    /** chip 高。provenance = `structure:stream`(观感来自被参考实现的交互结构,数值由本仓按 32dp 档定)。 */
    val height: Dp = 32.dp

    /** 内边距。原 `AttachmentChipsRow` 里的 `Modifier.padding(6.dp)`(本票 §3 E8)。 */
    val innerPadding: Dp = 6.dp

    /** leading 缩略图边长。provenance = `us`(= height 减两倍 innerPadding 的整数档)。 */
    val leadingSize: Dp = 20.dp
}
```

**不开 `MessagingSpacing` 新档**:`innerPadding = 6.dp` 是 chip 的私有几何,不是通用间距刻度。
同 ③ 用 `MessagingBubble` 而非往 `MessagingSpacing` 里塞 200/240 的同一手法。

**三个新对象都要进 `DesignTokenContractTest`**(②/③/⑦ 每张新令牌票的同一分工:**关系式锁不住取值**,
见 ⑦-r4 C-22)。补三条,方法名带取值清单:
`composer geometry scale is 8 8 4 4 96` / `attachment panel scale is 215 48 16 48` /
`chip scale is 32 6 20`;两个 `Float` 门限各加一条 `assertEquals(150f, …, 0f)` /
`assertEquals(1000f, …, 0f)`(手法照现网 `bubble geometry scale is 078 200 240 2 2 56`
里 `maxWidthFraction` 那一条)。

### 8.4 必须同步改写的 provenance 锚（C9 面）

- `MessagingCorner.chip` 的 KDoc 现写着「chip 高度 32dp 的**观感来自被参考实现**…」——本票落地后
  必须补一句「第一个调用点 = `ChatChipRow.kt` 的 `MessagingShapes.chip`」并给使用锚。
- `MessagingSpacing` 的 `8dp` 行现在指向 `ComposeBar 的 padding(8.dp)`;`ComposeBar` 退役后
  那一行**变成死锚**。改写方向 = 改成令牌使用点(`git grep -n "MessagingComposer.verticalPadding"`)。
- `MessagingSpacing` 的 `4dp` 行同理(`Arrangement.spacedBy(4.dp)` 在 composer/SIM 行里退役两处,
  但消息流里还有一处活的)。**逐条打开核对,不要照抄本票的措辞**。

---

## 9. 调用点改造（`feature/conversation/.../ConversationScreen.kt`）

### 9.1 底部结构（改后逐字形状）

```kotlin
// Column 的底部,替换今天 `if (showMediaPicker) { … } else { … }` 的整块:
ChatChipRow(
    chips = attachments.map { ChatChipSpec(id = it.uri, label = attachmentChipLabel(it.contentType), leadingImageUri = it.uri) },
    onRemove = viewModel::removeAttachment,
    closeIcon = Icons.Default.Close,
    removeLabel = attachmentRemoveLabel,
)
if (expansion != ComposerPanelExpansion.COLLAPSED) {
    mediaPickerPanel(
        selected = attachments.map { MediaPick(it.uri, it.contentType) },
        onSelect = { pick -> viewModel.addAttachment(pick.uri, pick.contentType) },
        onUnselect = viewModel::removeAttachment,
        onConfirm = { expansion = ComposerPanelExpansion.COLLAPSED },
        onDismiss = { expansion = ComposerPanelExpansion.COLLAPSED },
        expansion = expansion,
        onExpansionChange = { reported -> expansion = reducePanelExpansion(expansion, reported) },
    )
}
ChatComposerBar(
    text = draftText,
    onTextChange = viewModel::onDraftTextChange,
    onSend = viewModel::send,
    onAttach = { expansion = ComposerPanelExpansion.HALF },
    sendEnabled = sendAllowed && (draftText.isNotBlank() || attachments.isNotEmpty()),
    placeholder = if (sendAllowed) stringResource(R.string.conversation_compose_placeholder)
                  else stringResource(R.string.conversation_send_disabled_not_default),
    attachIcon = Icons.Default.Add,
    sendIcon = Icons.AutoMirrored.Filled.Send,
    account = if (selfSubs.size >= 2) {
        ChatComposerAccount(
            label = selectedAccountLabel(selectedSubId, selfSubs),
            onClick = { accountMenuOpen = !accountMenuOpen },
        )
    } else {
        null
    },
)
```

- `attachmentChipLabel` / `selectedAccountLabel`:两个 `internal` 纯函数放会话页文件内(可脱离
  Compose 单测;`ChatAvatar.initialsOf` 的同一手法)。
  `selectedAccountLabel` 的取值规则 = D8:`null` → 资源里的「自动」;否则 `displayName ?: ` 资源里的
  「SIM %d」格式串。**序号语义不变**(今天的 `index + 1` 是列表内序号,不是 subId——
  纯函数必须维持"列表内序号",别顺手改成 subId,那是 §12 W7 之外的行为变更)。
- 今天 `Column` 顶部那一块 `if (selfSubs.size >= 2) { SimSelectorRow(…) }` **整块删除**。
- `private fun ComposeBar(` / `private fun AttachmentChipsRow(` / `private fun SimSelectorRow(`
  三个 private 全退役(§10 的删除清单)。
- `.imePadding()` 按 D14 从组件里挪到容纳 chips/面板/composer 的那个容器上,**只挂一处**。

### 9.2 账号覆盖层

```kotlin
// 挂在 ChatComposerBar 的同一个 Box 作用域里(D7:开关是会话页的 `var accountMenuOpen by remember { mutableStateOf(false) }`)
DropdownMenu(expanded = accountMenuOpen, onDismissRequest = { accountMenuOpen = false }) {
    DropdownMenuItem(text = { Text(autoLabel) }, onClick = { onSelect(null); accountMenuOpen = false })
    selfSubs.forEach { sub -> DropdownMenuItem(text = { Text(sub.displayName ?: fallback(sub)) }, onClick = { onSelect(sub.subId); accountMenuOpen = false }) }
}
```

P5:**本票不写任何位置契约**。P6:外点不发 dismiss,所以每条 item 的 onClick **自己**负责
`accountMenuOpen = false`(这是 D7 把状态放页面级的第二个理由:关不掉时下一次点账号位仍能收)。

### 9.3 资源串（`feature/conversation/src/main/res/values/strings.xml` + `values-zh-rCN/strings.xml`）

新增四条(命名照现网 `conversation_*` 前缀,§3 抽样:`name="conversation_action_call"`):

| name | values/ (en) | values-zh-rCN/ |
|---|---|---|
| `conversation_compose_placeholder` | `Type a message` | `输入消息` |
| `conversation_compose_attach` | `Add attachment` | `添加附件` |
| `conversation_compose_send` | `Send` | `发送` |
| `conversation_compose_remove_attachment` | `Remove attachment` | `移除附件` |
| `conversation_compose_account_auto` | `Auto` | `自动` |

`"SIM ${index + 1}"` 走 `<string name="conversation_compose_account_slot">SIM %1$d</string>`
(中文侧同一格式串,不译 "SIM")。
四条既有串(`conversation_send_disabled_not_default` 等)**不动**。

⚠️ **本票的注释规矩(照 ②b R15-15)**:交付面的 KDoc/注释里提到这些文案时**不带引号**。
门 G3 查的是带引号形态,一句「不再有 "发送" 字面量」会把 G3 变成先天红。

---

## 10. 交付文件清单

**新增**
- `core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatComposerBar.kt`
  (含 `ChatComposerAccount`)
- 同文件 `ChatChipRow` + `ChatChipSpec`(与 composer 同一文件,理由:两者只有共同消费者)
- `feature/conversation/src/main/kotlin/dev/bipinnatus/messaging/feature/conversation/ComposerPanelExpansion.kt`
- 测试:`core/chatui/src/test/…/ChatComposerBarTest.kt`、`ChatChipRowTest.kt`、
  `feature/conversation/src/test/…/ConversationComposerPanelTest.kt`

**修改**
- `core/designsystem/src/main/kotlin/dev/bipinnatus/messaging/core/designsystem/Dimens.kt`(§8:三个新对象 + §8.4 的锚改写)
- `feature/conversation/src/main/kotlin/…/ConversationScreen.kt`(§9)
- `feature/conversation/src/main/kotlin/…/MediaPickerPanelSlot.kt`(§7.2)
- `feature/mediapicker/src/main/kotlin/…/MediaPickerPanel.kt` + `PanelExpansion.kt`(§7.4 + §8.2 的常量退役)
- `app/src/main/kotlin/com/android/messaging/ui/ConversationAccess.kt`(§7.3 映射 + 7 参调用点两处)
- `feature/conversation/src/main/res/values/strings.xml` + `values-zh-rCN/strings.xml`(§9.3)
- `feature/conversation/src/test/…/ConversationScreenSmokeTest.kt`、`MediaPickerPanelTest.kt`、
  `PanelExpansionTest.kt`、`ConversationMediaPanelTest.kt`(补传形参;断言只允许**改名/改定位方式**,
  不允许放宽期望)

**删除**:三个 private Composable(`ComposeBar` / `AttachmentChipsRow` / `SimSelectorRow`)。
**整模块零删除。**`core/chatui/build.gradle.kts` 与 `gradle/libs.versions.toml` **一个字不动**(G5)。

---

## 11. 测试规格

### 11.1 `:core:chatui` 新增 `ChatComposerBarTest`（Robolectric + `createComposeRule` + 类上 `@Config(sdk = [34])`）

- T1 度量:整栏 `assertHeightIsEqualTo` 走令牌档;输入框宽度 > 0(`assertWidthIsGreaterThan`)。
- T2 `sendEnabled = false` → `onNodeWithTag("chat_compose_send").assertIsNotEnabled()`;
  `true` + 空文本 → **仍 enabled**(锁 D9:组件不再自己看文本)。
- T3 `text` 回传:`onNodeWithTag("chat_compose_input").performTextInput("hi")` → 记录到的值 == "hi"。
- T4 `account = null` → `chat_compose_account` **assertDoesNotExist**(锁 I-3)。
- T5 `account != null` → 存在且 `performClick()` 送达 onClick(P10:用真点击,不用语义动作)。
- T6 placeholder:`assertExists` 的是**文本节点**而非 tag 容器(P9 两步走)。
- T7 零依赖面:同一方法内不第二次 `setContent`(P8)。

### 11.2 `:core:chatui` 新增 `ChatChipRowTest`

- T8 空列表 → 整行不存在;1 条 → 存在且 tag = `chat_chip_<id>`。
- T9 移除回调带 id(两颗 chip 点第二颗 → 收到第二颗的 id,证明没串位)。
- T10 `leadingImageUri = null` → leading 节点不存在(D12);非 null 时**不断言像素**
  (Coil 在 Robolectric 下不产真图,只断"节点存在")。
- T11 `removeLabel` 形参真的透到 `contentDescription`(用 `onNodeWithContentDescription(自定义串)`)
  → 锁"组件不持文案"。

### 11.3 纯函数（无 Compose）

- T12 `selectedAccountLabel(null, subs)` → 「自动」资源;`selectedAccountLabel(5, subs)` → 该卡名;
  无名 → `SIM 2` 形态且序号是**列表内序号**(锁 §9.1 的那条警告)。
- T13 `attachmentChipLabel("image/png")` 等的取值表由 B 在落地时按资源串定,
  **必须**与今天 `substringBefore('/')` 的可观察差别写清楚(§12 W3)。
- T14 `reducePanelExpansion` 的直通语义:任意 (current, reported) → reported(锁 §7.2,
  并且**证明它没有偷偷长知识**——若 B 写出了带 `if` 的版本,这条测试必须红)。

### 11.5 一次性探针（交付时删除，读数写回本节）

| 探针 | 问题 | 读数 |
|---|---|---|
| `ProbeComposerWeightTest.kt` | PT-1 | **绿(够用)**。有 `weight(1f)`:`rowW=304dp / attachW=40dp / inputW=208dp(inputH=68dp)/ sendW=40dp`,`send.right=308 < row.right=312` → 零溢出。证伪形状:去掉 `weight(1f)` → `inputW=256dp`(固有宽)、`send.left=send.right=312` → **尾按钮被挤成 0 宽**。结论:不需要 `BasicTextField` 手写 decorationBox,也不需要把 `enabled` 留在签名上 |
| `ProbeComposerMenuHostTest.kt` | PT-2 | **绿(可移植)**。菜单挂 composer 的 `Row` 作用域(`Box { TextButton + DropdownMenu }` 与 `OutlinedTextField(weight=1f)`/尾 `TextButton` 同排):`foundByText=1 / foundByTag=1 / performClick` 后 `clicks=1`,`autoStillThere=0`(item 自己的 onClick 关掉了菜单)。备选宿主(菜单是整条 `Row` 的兄弟、挂在 composer 的 `Box` 里)同样 `found=1 / clicks=1`。结论:③ E10 的结论可移植到 composer 宿主,**不退回裸 `Popup`** |
| `ProbeChipRowOverflowTest.kt` | PT-3 | **绿(`Row + horizontalScroll` 成立)**。411dp 视口、10 条真实形状 chip(20dp 圆形 leading + 文本 + trailing `IconButton`,`Modifier.height(32.dp)` 收紧):`chipRowH=32.0dp`(== 目标 chip 高)/ `composerH=68.0dp` **不变**(不吃 composer 高度)/ 单条宽 66dp → 内容 660dp **溢出可滚** / `chipsFound=10`(**屏外 chip 仍 findable**)。附带读数:`IconButton` 的 48dp 最小触摸目标被 `Modifier.height(32.dp)` 的紧约束压到 32dp,chip 高因此守得住 |

**三条读数的后果**:PT-1 不改签名(§5.2 的"组件内不出现 `enabled` 形参"保留);PT-2 用 `DropdownMenu`(§9.2 不变);
PT-3 按 D6 用 `Row + horizontalScroll`(§6 不变)。

**探针不预设结论。**PT-2 若红(菜单在这个宿主里点不动),停下来报告,不要改成裸 `Popup`
——③ §3.3-b1 已量过裸 Popup 更差。

### 11.6 不可证面（交付报告必须显式写"真机复核"，不得记为通过）

- IME 弹出与三态叠放的**实际**互斥行为(Robolectric 无软键盘;E14 只给了 manifest 事实)。
- 横屏强制 FULL(E12)与"chips 行常驻"(D4)同时生效时的可视区是否够用。
- 覆盖层位置(P5)。

---

## 12. 预期行为/视觉变更白名单（超出即超纲）

| # | 变更 | 依据 |
|---|---|---|
| W1 | composer 从 feature 私有函数变成 `:core:chatui` 原语;三个 private Composable 消失 | D1/D2/§10 |
| W2 | **面板开着时待发附件 chips 仍可见可移除**(今天会整块消失) | D4,E5 |
| W3 | 附件 chip 从"MIME 前缀文本标签"变成带缩略图的 chip(文本档可能为空) | D12,E8 |
| W4 | **空文本 + 有附件时发送按钮可点**,纯附件消息发得出去了 | D9,E3+E4 |
| W5 | SIM 选择从列表顶挪到 composer 左端,形态从 FilterChip 行变成账号位 + 覆盖层 | D6,E7 |
| W6 | SIM 的**可见性规则与下行语义不变**:仍 `>= 2` 才出现、"自动"仍等价于 `null`→`-1` | D8 |
| W7 | 面板的展开态从"面板内部私藏"变成"会话页持有"(观感不变,状态所有权变) | D5/D3 |
| W8 | 三处文案改为资源串,中文观感不变;英文侧是新覆盖(此前硬编码中文,无 en 回退) | §9.3 |

---

## 13. 明确不做 + 后续登记

### 13.1 依赖面：本票**零新增依赖**

- `:core:chatui`:`OutlinedTextField`/`Surface`/`DropdownMenu`/`DropdownMenuItem`(material3 已在位)、
  `horizontalScroll`/`rememberScrollState`/`weight`/`Modifier.imePadding`(foundation/layout 已在位)、
  `SubcomposeAsyncImage`(② 已引入 `coil3.compose`)全部在手。
- 图标仍由调用方给(P4),所以**不**碰 `material-icons-*`。
- `gradle/libs.versions.toml` 与两处 `build.gradle.kts` 零改动。

### 13.2 登记（本票不做，各自需要用户裁或独立票）

- **R-1** README 的「投机依赖禁令」条目里 **"⑤ 引入 `:core:chiptextfield`" 作废**(E13 实测:
  会话页不需要它)。请把这行改成本票的零依赖结论,并在 ④a 落地时把 chiptextfield 的令牌收敛
  登记到 ④a 名下。
- **R-2** **两处 chip 真相**:`:core:chiptextfield`(vendor 包名 `com.dokar.chiptextfield`)的 chip
  渲染 vs 本票的 `ChatChipRow`。合并是一次组件级重写,不属任何一张现票。要不要合、以及
  vendor 模块的包名是否算净室面(它不是上游 Stream,是第三个库),需要用户裁。
- **R-3** 长按发送键的 legacy 语义(残串仍在 `res/values/strings.xml`:
  `<string name="send_button_long_click_description_with_sim_selector">`)不迁移。宿主
  `src/com/android/messaging/ui` 目录已不存在(⑦ 前的清理)。删残串属 res 卫生票。
- **R-4** `ChatChipSpec` 的缩略图走的是**原图 uri**,不是缩略图。真正的缩略图取数(尺寸档位、
  `ContentResolver` 采样)属 photoviewer/mediapicker 那一族,本票不做。
- **R-5** 覆盖层若将来需要第三个真实形状(③ R-4 留的尾巴),再抽公共组件。本票**不抽**。
- **R-6** composer 的多行增高(今天 `maxLines = 4` 内自动增高,超过即滚)不改;上游那种
  "单行起步、随内容长高"的形状需要 `BasicTextField` 手写 decorationBox,属独立裁决。
- **R-7** `createComposeRule` 已弃用(ui-test 1.12.1)属独立 hygiene 票(③ §13.2 R-7 同一笔)。
- **R-8**(落地浮出)`conversation_send_disabled_not_default` 在 `values-zh-rCN` 缺译文,是门 G9
  先天红的**唯一**原因(§16 第 5 条;legacy `res/values-zh-rCN` 也缺 `requires_default_sms_app_to_send`)。
  补译文属产品取词 + res 卫生票(R-3 同一族),不在本票。
- **R-9**(落地浮出)两处规格留白待收敛:① chip 的 trailing IconButton 尺寸档(现借
  `MessagingChip.leadingSize`);② 非图片附件在 §9.1 的调用形状下会画一个空白 20dp 圆形 leading
  (D12 的"没有就不画"没有触发面)。两处都属观感收敛,不属本票。

---

## 14. 门禁（交付报告须逐条贴命令与退出码；命令不接管道）

> 全部 `--untracked`;pathspec 只圈本票交付面(P11)。每条下面写清"它能杀什么"。

- **G1** composer 交付面零裸 dp:`git grep -n --untracked -E "\b[0-9]+\.dp" -- core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatComposerBar.kt` → **exit 1**。
  杀"在组件里手写尺寸"。`MessagingComposer.maxLines` 是 `const val …: Int`,不受此门管。
- **G2** 会话页底部区零裸 dp:把 pathspec 收到 `ConversationScreen.kt`,旧形状
  (`.padding(8.dp)` / `RoundedCornerShape(8.dp)` / `.padding(6.dp)`)→ **必须**从命中变零命中
  (两方向都跑,照 README「每条门写完之后要证明它能红」)。
- **G3** 五个文案的带引号形态零命中:`git grep -n --untracked -e '"输入消息"' -e '"添加附件"' -e '"发送"' -e '"移除附件"' -e '"自动"' -- feature/conversation/src/main core/chatui/src/main` → **exit 1**。
  杀"组件持文案"。**副作用已知**:`"发送"` 会在别处注释带引号时误红 → 票面已立 §9.3 的"不带引号"规矩。
- **G4** chatui 不 import 图标集:`git grep -n --untracked -e "import androidx.compose.material.icons" -- core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatComposerBar.kt` → **exit 1**(杀 P4 违约)。
- **G5** 零新增依赖:`git diff --quiet -- core/chatui/build.gradle.kts gradle/libs.versions.toml` → **exit 0**。
- **G6** feature→feature 禁令:`git grep -n --untracked -e "import dev.bipinnatus.messaging.feature.mediapicker" -- feature/conversation/src/main` → **exit 1**(杀 P7 违约)。
- **G7** 面板几何单处真相:`git grep -n --untracked -e "215.dp" -e "CONFIRM_BAR_HEIGHT" -- feature/mediapicker/src/main` → **exit 1**(值只在 `Dimens.kt` 活着一份)。
- **G8** chiptextfield 不进会话页:`git grep -n --untracked -e "chiptextfield" -- feature/conversation/src/main` → **exit 1**(锁 R-1)。
- **G9** 资源串对称:`diff <(git grep -ho 'name="[a-z_]*"' -- feature/conversation/src/main/res/values/strings.xml | sort) <(… -- …/values-zh-rCN/strings.xml | sort)` → **exit 0**。
  两侧 name 集合必须相等(本票新增 5+1 条,两边同批)。
- **G10** 净室:`git grep -n --untracked -i "getstream" -- app core feature build-logic gradle src res assets '*.kts' '*.pro'` → **exit 1**。**永不 `-- .`**(README 同条);pathspec 必须含仓库根 `src/` `res/` `assets/`——那三棵树经 `app/build.gradle.kts` 的 `srcDirs("../src")` 编进 `:app`,窄写法的零命中是空跑。
- **G11** 三态接缝真的外提:`git grep -n --untracked -F "var showMediaPicker" -- feature/conversation/src/main; echo "EXIT=$?"` → **exit 1**(杀 D5 未落地)。

真跑门(分两次跑,分别贴退出码):
`./gradlew :core:chatui:testDebugUnitTest :feature:conversation:testDebugUnitTest :feature:mediapicker:testDebugUnitTest`
然后 `./gradlew assembleDebug`。**feature 测试面不允许任何既有失败**(README ⑦ 起作废了
`longClickTogglesSelection` 那条例外)。

---

## 15. Inspiration (clean-room)

本票借鉴的是**交互结构**:输入区是一条常驻的栏(账号位 / 输入框 / 附件 / 发送),待发附件以带
缩略图的 chip 排在它上面并在任何面板状态下都可见,附件面板是同一块底部的**第二档高度**而非
替代品,选卡动作贴着发送动作发生。实现全部走本仓已解析的 `material3` 1.4.0 公开 API
(`OutlinedTextField` / `Surface` / `DropdownMenu` / `DropdownMenuItem`)与 `foundation` 1.12.1 的
`horizontalScroll` / `weight` / `Modifier.imePadding`;chip 的 32dp 档、96dp 账号标签上限、
6dp/20dp 内部几何都由本仓令牌算术与本票 §3 的实测锚推出来。
未复制、未移植、未改名引用上游 Stream Chat Android 的任何源码、类名、函数名、资源名、
字符串字面量或包名。

---

## 16. 落地纪要（2026-10-23，实现方 B；按 §0 的"发现矛盾停下来报告"纪律就地记明，改动均已落地）

五处规格侧与本仓实现面不符,一律按**最小改动**落地并在下面留痕(与 ③ 交付回合"规格侧失实
就地翻案并留在本票"同一做法)。探针读数见 §11.5。

1. **§5.1 的签名缺两个文案形参**。签名块没给附件/发送两枚图标的朗读文案,但 I-1 说"组件不
   持有文案与图标"、§9.3 又把 `conversation_compose_attach` / `conversation_compose_send`
   列为本票要落的资源串,⑦ 的 `ChatSwipeAction(icon, contentDescription)` 也是"图标与朗读
   文案一起由调用方给"。落地:在 `placeholder` 之后插 `attachLabel: String` / `sendLabel: String`
   (一律无默认值);其余顺序照 §5.1 一字不动。
2. **§6 的签名缺 `removeLabel`**。代码块只有 4 个形参,而同一节的正文写着"`contentDescription`
   由调用方经 `removeLabel: String` 形参传入(不写死中文)",§9.1 的调用点与 T11 都要求它。
   落地:`chips, onRemove, closeIcon, removeLabel, modifier`。
3. **D11/§8.2 需要一个新的 project 依赖**。实测 `:feature:mediapicker` 此前**不依赖**
   `:core:designsystem`(`feature/mediapicker/build.gradle.kts` 的 `dependencies` 里没有任何
   `project(...)`)。要让面板读 `MessagingAttachmentPanel`(门 G7 要求 mediapicker 零 `215.dp`
   / 零 `CONFIRM_BAR_HEIGHT`),只能加 `implementation(project(":core:designsystem"))`——
   feature→core 合法(feature→feature 才禁),catalog 与 `core/chatui/build.gradle.kts` 仍零改动
   (§13.1 的"两处 build.gradle.kts"因此读作 §10 点名的那两处;G5 exit 0,已复跑)。
4. **§11.1 T1 假定的 API 不存在**。ui-test 1.12.1 **没有** `assertWidthIsGreaterThan`(实测
   `Unresolved reference`)。落地:宽度改用 `getUnclippedBoundsInRoot()` 比较;顺带把
   "整栏高 = 输入框高 + 2 × `MessagingComposer.verticalPadding`"这条令牌关系式钉住——它要求
   `chat_compose_bar` 的 testTag 落在 `padding` **之前**(落在之后量到的是内缩后的高:实测
   68dp;挪到之前即输入框高 + 16dp = 84dp)。
5. **§14 G9 先天红**。`conversation_send_disabled_not_default` 在 `values-zh-rCN` 里**本来就没有**
   (本票开工前同一条 diff 即 exit 1,不是本次引入;legacy `res/values-zh-rCN` 同样缺
   `requires_default_sms_app_to_send`)。本票新增的 6 条两边同批(scoped 版 exit 0)。译文内容
   属产品取词,未自行编造,登记为 res 卫生票 R-8。
6. **§5.2 的"组件内不出现 `enabled` 形参"被用户裁定推翻(2026-10-23)**。不收 `enabled` 会让
   输入框从"非默认短信应用时灰掉不可编辑"变成"可编辑、只有发送键禁用"——§12 白名单(W1–W8)
   没有这一条。用户裁定**保持今天的禁用观感**:`enabled: Boolean`(无默认值)回到签名,调用点传
   `sendAllowed`;新增 T2b 锁住"`enabled = false` → 输入框不可编辑"。§5.2 原文已就地划线。
7. **§5.2 的 tag 规则与 `weight` 规则互相打死,按 T3 的需求取后者**。原文说"tag … **不挂**在带
   `weight` 的节点上",同一节又把 `Modifier.weight(1f)` 定在 `OutlinedTextField` 身上,而 T3 要求
   `onNodeWithTag("chat_compose_input").performTextInput(…)`。落地:`chat_compose_input` 只能落在
   那枚输入框(即重量节点);`chat_compose_bar` 落在不带 weight 的外壳 `Row`。另:bar 的 testTag
   必须排在 `.padding(...)` **之前**,否则量到的是内缩后的高(见第 4 条)。
8. **§9.1 的 `selectedAccountLabel(selectedSubId, selfSubs)` 署名扩成 4 参**。§11.3 把 T12 归在
   "纯函数(无 Compose)",而纯函数调不到 `stringResource`;落地改成
   `selectedAccountLabel(selectedSubId, subscriptions, autoLabel, slotLabel: (Int) -> String)`,
   T12 因此断言的是**规则**而不是资源串本身——「自动」这条资源改由会话页冒烟测试
   (`onNodeWithText("Auto")`)覆盖。T13 的取值表同理:图片 → 空串、非图片 → MIME 子类型。
9. **§10/§7.4 的测试清单有两处失准**(不影响交付):① `PanelExpansionTest` **不需要改**——它只调
   纯函数 `resolveFlingExpansion`,与展开档的存放位置无关;`PanelExpansion.kt` 本身也一字未动。
   ② §10 只列了 `MediaPickerPanelTest`,而 7 参 typealias 也强制改了
   `ConversationBubbleGestureTest`(一个空面板夹具)。另有两处落地期的小补充已在代码里:
   `ChatChipRow` 的 label 为空时**不组合** Text(§9.1 允许文本档为空),chip 内部间隙复用
   `MessagingComposer.gap`(不新开档,该令牌 KDoc 已同步写明 chips 也用这一档)。
10. **§9.1 的调用形状**最后一行**编译不过**:代码块写的是具名实参,但
    `MediaPickerPanelSlot` 是**函数类型** `typealias`,Kotlin 禁止对函数类型调用具名实参(实测
    `Named arguments are prohibited for function types`)。落地按**位置**传,语义与 §9.1 一致;
    `onUnselect` 仍用方法引用(§9.1 的写法保留)。

两处"规格留白"(不是矛盾,是票面没写,现记明选择):

- **chip 的 trailing 尺寸**:§6/§8.3 没给 trailing IconButton 的尺寸档,而 G1 禁止
  `ChatComposerBar.kt` 出现任何 `N.dp`。取 `MessagingChip.leadingSize`(20dp,chip 私有几何令牌;
  PT-3 实测 chip 高仍守在 32dp,因为行高的紧约束会把 IconButton 的最小触摸目标压下来)。
- **非图片附件的 leading**:§9.1 的逐字形状对**所有**附件都传 `leadingImageUri = it.uri`,所以
  PDF/音频 chip 会画一个空白 20dp 圆形占位(D12 的"没有就不画 leading"在调用点没有触发面)。
  真正的缩略图取数已在 R-4 登记。

**落地读数**:`:core:chatui` 全绿(新增 `ChatComposerBarTest` 8 条 / `ChatChipRowTest` 5 条 /
`DesignTokenContractTest` +3 条),`:feature:conversation` 全绿(新增 `ConversationComposerPanelTest`
5 条),`:feature:mediapicker` 全绿(夹具补两个实参,既有断言零放宽),`:app` 全绿
(`ConversationMediaPanelTest` 4 条里 3 条改定位方式 + 增 1 条 W2 断言)。G1–G11 逐条复跑,
其中 9 条 `--untracked` 零命中门已按 README「每条门写完之后要证明它能红」用临时 `.txt` 双向验过
(临时件已删)。

### 16.1 追加（2026-10-23，预览回合）

两个原语后来补了 8 条 `@Preview`(`core/chatui/src/main/kotlin/…/ChatComposerPreviews.kt`:
四种输入区态 + 三种 chips 态 + 会话页底部组合态)。两条后果记在这里:

- `core/chatui/build.gradle.kts` 加了 `debugImplementation(ui-tooling)` +
  `implementation(ui-tooling-preview)`(照 `:feature:conversationlist` 的先例)。
  ⇒ **G5(零新增依赖)从此对该模块 exit 1**。这不是 §16-3 被推翻:§16-3 记的是 ⑤ 交付那一刻
  (交付笔 `359fea20`)的状态,那一刻 G5 确实 exit 0;预览是**后续**请求,其固有代价就是注解
  artifact 要进编译类路径。
- 预览**不与组件同文件**(那边 conversationlist 的先例是同文件尾):G1/G3/G4 的 pathspec 恰好
  只圈 `ChatComposerBar.kt`,而预览要 import 图标并写样例文案,同文件会把这三道门先天打红。
  预览落地后 G1/G3/G4 复跑仍 **exit 1**。
- 预览里 Coil 拿不到 `ContentResolver`,带 `leadingImageUri` 的 chip 画的是那个 20dp 空白占位
  (D12 的加载/失败分支),不是渲染错误。
