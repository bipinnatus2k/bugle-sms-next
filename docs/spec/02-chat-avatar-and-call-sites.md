# 02 — 头像原语 `ChatAvatar` 与 6 个调用点迁移

一句话任务：在 `:core:chatui` 新建**尺寸由令牌强制传入**的头像原语 `ChatAvatar`，
把现存 6 个头像调用点全部迁过去，然后删除 `:core:components` 里的 `ContactAvatar`
（含 `HollowTextAvatar` / `AvatarPreview`），并顺带清掉因此变成死依赖的 Coil 声明。

流程：本文件是**唯一任务来源**。发现规格与实际代码矛盾 → 停下来报告，不得自行改数值、
不得自行改规格。验收以第 10 节门禁为准。ADR `docs/adr/0005-clean-room-chat-ui-port.md`
的净室禁令全程生效。

**本票不提交。** 用户 2026-10-21 已裁定"先不提交，直接写规格 ②"——交付物是工作树，
不是 commit。

---

## 1. 目标 / 非目标

**目标**

1.1 `ChatAvatar(name, photoUri, size, modifier)`：照片走 Coil 圆形裁剪；无照片 / 加载中 /
加载失败回退到"首字母镂空圆盘"或"通用人像字形"两选一。

1.2 **根除"内部硬编码尺寸覆盖调用方请求"这一缺陷**：尺寸只能经 `size: Dp` 参数进入，
且该参数**无默认值**——每个调用点必须显式给一个 `MessagingAvatarSize.*` 令牌。

1.3 迁移 6 个调用点（第 7 节逐条列出），每处按语义选档：会话列表行 `list`、名单类行
`picker`、收件人 chip `chip`。

1.4 `:core:designsystem` 追加一档 `MessagingAvatarSize.chip = 18.dp`（1.3 的 chip 档此前
不在令牌面，见第 6 节），并把头像块的 provenance 注释改成迁移后的真实证据行。

1.5 退役 `:core:components` 的头像三件套，使 `:core:components` 只剩 `ListItem.kt`。

1.6 把因此变成死依赖的构建声明删干净（第 8 节）。

**非目标**（第 12 节展开）：`AvatarStack` / 群聊真实合成头像（规格 ②b）、气泡旁头像（③）、
参与者详情页 96dp（⑥）、列表行结构与侧滑（⑦）、chip 本体样式（⑤）、Glance widget 头像。

---

## 2. 前置：① 已生效的契约（本票不得违背）

2.1 `:core:chatui` 模块已存在且**当前 main 源集为空**（硬证据是 ① 审计时
`:core:chatui:compileDebugKotlin NO-SOURCE`）。本票是该模块第一个真实生产代码票。

2.2 令牌面已由 ① 建立：`:core:designsystem` 的
`MessagingSpacing / MessagingCorner / MessagingShapes / MessagingAvatarSize / MessagingSwipe`
（文件 `core/designsystem/src/main/kotlin/dev/bipinnatus/messaging/core/designsystem/Dimens.kt`）。
头像必须用 `MessagingShapes.avatar`（= `CircleShape`）与 `MessagingAvatarSize.*`。

2.3 `:core:chatui/build.gradle.kts` 现在只有 `api(project(":core:designsystem"))` +
`testImplementation(libs.junit4)`。Android 配置（compileSdk 37 / minSdk 26 / Java 17 /
lint / Robolectric `testOptions`）全部来自 `messaging.android.library` convention，
Compose 基线（BOM platform + ui / foundation / material3 / activity-compose）全部来自
`messaging.compose`——**两者都不许在本票的 build 文件里重复声明**。

2.4 投机依赖禁令（① 裁决 R8）：一条依赖只能因为它在本票被真实使用才加。本票真实使用的
外部依赖恰好两条（第 8 节），多一条都算超纲。

2.5 冻结版本表（`AGENTS.md`）不可动。本票**不新增版本号**：新增的 catalog 别名是
BOM-managed 无版本条目（8.2）。

---

## 3. 既有事实（证据表，全部为 2026-10-21 实测）

| 事实 | 证据 |
|---|---|
| 待退役组件的公开入口 `fun ContactAvatar(name: String?, photoUri: String?, modifier: Modifier = Modifier)`，**没有尺寸参数** | `core/components/src/main/java/dev/bipinnatus/messaging/core/components/ContactAvatar.kt:59-63` |
| 照片分支用 `SubcomposeAsyncImage`，`ContentScale.Crop` + `clip(CircleShape)`，loading/error 两槽都渲染首字母兜底 | 同文件 `:64-75` |
| "纯号码或无名"判定 = 正则直试**未 trim** 的 `name`；命中则渲染 `Icons.Default.AccountCircle`、tint = `colorScheme.primary`，尺寸**硬编码 28dp** | 同文件 `:83`、`:85-90` |
| 否则渲染镂空首字母：`name.trim().take(1).uppercase()`，直径**硬编码 37dp**，字号 = 直径 × **0.7** | 同文件 `:93-99` |
| 镂空实现 = `Canvas` + `graphicsLayer(CompositingStrategy.Offscreen)` + `drawCircle` + `rememberTextMeasurer().measure` + `clipPath{ drawText(blendMode = BlendMode.Clear) }` | 同文件 `:105-168`（`fun HollowTextAvatar`） |
| 文件尾 `@Preview fun AvatarPreview()` 里硬编码一条**远程图片 URL**（预览期会抓网） | 同文件 `:170-190`（URL 在 `:176`） |
| 6 个调用点，请求尺寸分别是 18/40/44/44/40/40dp | 第 7 节迁移表逐条给行号 |
| 组件自身是本仓自研，不是外部移植物 | `git log --follow`：`07d0f7c1 feat(core): 新增 :core:components 模块承接共享 Compose 组件`、`7cab8945 fix(...)...头像补圆形裁切` |
| `:core:components` 除头像外只剩一个组件 `ListItem`，且只被会话列表页一处使用 | `core/components/src/main/java/dev/bipinnatus/messaging/core/components/ListItem.kt`、`feature/conversationlist/.../ConversationListScreen.kt:637` |
| `Icons.Filled.AccountCircle` 在 `:core:chatui` 编译面上**取不到**：material3 1.4.0 不再传递 `material-icons-core` | 实测 `./gradlew -q :core:chatui:dependencies --configuration debugCompileClasspath \| grep -c material-icons` → `0`；对照 `:core:components`（显式声明 extended）同一命令可见 `material-icons-core:1.7.8 (c)` 约束行 |
| `coil3.compose` 已把 `io.coil-kt.coil3:coil:3.6.3` 作为传递依赖带入，本票不需要再声明 `libs.coil3` | 实测 `./gradlew -q :core:designsystem:dependencies --configuration debugCompileClasspath`：`io.coil-kt.coil3:coil-compose:3.6.3` 子树内含 `io.coil-kt.coil3:coil:3.6.3` |
| `:core:designsystem` 声明了 `libs.coil3` + `libs.coil3.compose`，但源集零引用（`Color/Dimens/Theme/Type.kt` 四个文件无 coil） | `grep -rn "coil" core/designsystem/src` → 零命中；声明在 `core/designsystem/build.gradle.kts:20-21`，注释写着"S2.1 联系人头像"——头像不住这里 |
| `coil3-gif` / `coil3-video` 全仓零源码引用，只在 `:core:components` 声明 | `grep -rn "coil3.gif\|coil3.video" --include=*.kt --include=*.kts app core feature` → 仅 `core/components/build.gradle.kts:50-51` |
| 群聊 `icon` 是 Coil 解析不了的 legacy tile URI，头像恒落首字母兜底（本票**保持**该现状） | `core/data/.../BugleDatabase.kt:126`、`core/data/.../sync/SyncConversationOrchestrator.kt:1688-1690`；处置归 ②b |

---

## 4. 设计决定（含被裁掉的方案）

**D1 组件住 `:core:chatui`，名字 `ChatAvatar`。**
① 裁决 R3 已定"聊天原语进 chatui、非聊天进 components"。头像属聊天语义原语，
即使 chip 头像、已拦截列表头像这两个调用点不长在聊天界面上，也一并跟组件走，
避免同一视觉件出现两个出处。`docs/spec/README.md` 里 ②b 才做 `AvatarStack`。

**D2 `size: Dp` 必填、无默认值。**
默认值就是下一个"调用方忘了传、内部值悄悄生效"的坑。宁可让 6 个调用点各写一次令牌。

**D3 保留镂空首字母观感（不改成"实底圆盘 + 不透明文字"）。**
理由：镂空让字形是**负空间**，与 `AccountCircle` 填充字形里的人像负空间是同一套视觉语言，
两条兜底分支这才成套。代价：镂空文字对 TalkBack 不可读、也不可被文本测试断言——
所以第 9 节把兜底**分支判定**抽成纯函数 `initialsOf` 单测，Compose 面只断言度量。
被裁方案：实底 + `Text`（文字色只能猜背景色，在列表行的 ripple/selection 态会穿帮）。

**D4 兜底字形只用 core 集那一个 `AccountCircle`，故新增 `material-icons-core` 别名。**
被裁方案：在 ② 就拉 `material-icons-extended`——那是 ⑦ 的票（列表行图标），
本票一个图标都不需要 extended 集，拉进来就是投机依赖。
第 3 节已给出"core 取不到"的实测证据。

**D5 尺寸档归属按语义，不按现存值。**
44dp 两处（会话列表行 + 会话选择页）→ `list`；40dp 三处（选人 / 已拦截 / 参与者）→ `picker`；
18dp 一处 → `chip`（新档）。
`picker` 这个名字现在覆盖三类行，语义已宽于字面；**本票不改名**（改名要同时动
① 的 `Dimens.kt`、契约测试与文档三处，收益只有好听）。留给下一张真正触碰
`MessagingAvatarSize` 命名的票（⑥ 或 ⑦）统一裁决，届时同步 KDoc。

**D6 收紧一处 legacy 不一致：先 `trim()` 再判定是否纯号码。**
legacy 用未 trim 的 `name` 试正则（`:83`），却用 `name.trim()` 取首字母（`:95`）——
于是 `" 13900003000 "` 这种带空格号码显示成了首字母 "1" 而不是人像。本票统一成
"先 trim 再判定"。这是一处**有意的**行为变更，列在第 11 节白名单里。

**D7 本票不新增 `@Preview`。**
`AvatarPreview` 随文件删除，不留替代。加 Preview 要把 `ui-tooling` 拖进 chatui 的
依赖面，违反 2.4。第 9 节的 Robolectric 度量测试比 Preview 更硬。

**D8 照片分支不加"URI 合法性预检"。**
群聊 tile URI 的加载失败 + error 槽兜底 = 本票交付时的现网行为，本票原样保留；
真正的修法在 ②b（**解析** `icon` 里已有的 `messaging://avatar/g?p=…` 串并把成员叠成
`AvatarStack`——写侧不动，理由见 ②b §0.2 否掉的三条路）。

---

## 5. 组件契约（逐参数、逐分支）

新文件：`core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatAvatar.kt`
package：`dev.bipinnatus.messaging.core.chatui`

```kotlin
@Composable
fun ChatAvatar(
    name: String?,
    photoUri: String?,
    size: Dp,
    modifier: Modifier = Modifier,
)
```

5.1 参数语义

- `name`：联系人显示名或号码。**可为 null**；用于兜底分支选择与首字母。
- `photoUri`：头像 URI 字符串（`content://` 本地缩略图；也接受 legacy 群聊 tile URI，
  解析失败即落兜底）。null = 无照片。
- `size`：直径。**必填**，取值必须是 `MessagingAvatarSize.*` 之一。组件内部对
  `modifier.size(size)`，三种渲染分支都必须正好是 `size`×`size`。
- `modifier`：**不得携带尺寸**。调用方给 padding / testTag / clickable 都行，
  给 `size(...)` 属于违约（第 7 节的迁移会把原有 `Modifier.size(...)` 全部改成 `size =`）。

5.2 渲染分支表（自上而下取第一条命中）

| # | 条件 | 渲染 | 必须满足的度量 |
|---|---|---|---|
| B1 | `photoUri != null` | `SubcomposeAsyncImage(model = photoUri, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier.size(size).clip(MessagingShapes.avatar), loading = { AvatarFallback(name, size) }, error = { AvatarFallback(name, size) })` | 外框恒等于 `size`（不论落在哪个槽） |
| B2 | `photoUri == null` 且 `initialsOf(name) != null` | `InitialsDisc(initial = ..., size = size, modifier = modifier)` | `size` |
| B3 | `photoUri == null` 且 `initialsOf(name) == null` | `Icon(imageVector = Icons.Default.AccountCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = modifier.size(size))` | `size` |

- 圆形只能有一个出处：**禁止**再写 `Modifier.clip(CircleShape)`，一律
  `clip(MessagingShapes.avatar)`（2.2）。
- 三条分支 `contentDescription` 一律 `null`（装饰性）。**理由**：6 个调用点里头像旁边
  就是姓名文本，给字形/首字母再加语义标签会让 TalkBack 重复朗读同一信息（`us` 决策，
  与 legacy `:67`、`:88` 一致）。

5.3 兜底分支选择（纯函数，必须 `internal` 以便单测）

```kotlin
internal fun initialsOf(name: String?): String?
```

契约（顺序判定）：

1. `name == null` → `null`
2. `val trimmed = name.trim()`；`trimmed.isEmpty()` → `null`
3. `trimmed` 匹配正则 `^[+]?[0-9][0-9 \t]*$` → `null`（纯号码：人像字形）
4. 否则 → `trimmed.take(1).uppercase()`

- 正则与 legacy 等价但**写成 ASCII 字符类**，语义：可选前导 `+`、首位数字、其后
  数字或空格/制表符。provenance = `current-code`（判定条件源自
  `ContactAvatar.kt:83`，D6 的 trim 收紧是本票的改动）。
- 用 Kotlin 的 `String.uppercase()`（与 locale 无关），**禁止** `uppercase(Locale)` —
  土耳其语 I 之类的问题正是靠 locale-invariant 版本规避的。
- 首字母只取**一个**码点（`take(1)`，与 legacy `:95` 一致）。代理对（emoji 开头）
  截半不在本票处理范围。

5.4 镂空首字母圆盘 `InitialsDisc`（`private`，与 `ChatAvatar` 同文件）

逐条实现约束（数值全部标 provenance，本票新增数值只有 `LETTER_RATIO` 沿用 legacy）：

- `private const val LETTER_RATIO = 0.7f` — provenance = `current-code`
  （legacy `ContactAvatar.kt:98` 的 `fontSizeRatio = 0.7f`）。
- `Canvas(modifier = modifier.size(size).graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen))`
  —— 离屏合成是 `BlendMode.Clear` 只作用于本 Canvas 的前提，**不可省**。
- `radius = sizePx / 2f`，`center = Offset(radius, radius)`，
  `drawCircle(color = MaterialTheme.colorScheme.primary, radius = radius, center = center)`。
- 字号：`with(LocalDensity.current) { (size * LETTER_RATIO).toSp() }`；
  文本样式 = `MaterialTheme.typography.bodyMedium.copy(fontSize = ...)`，`maxLines = 1`，
  经 `rememberTextMeasurer().measure(...)` 得实际尺寸后
  `topLeft = Offset(center.x - measured.size.width / 2f, center.y - measured.size.height / 2f)`。
- 擦字：`clipPath(圆路径) { drawText(textLayoutResult = ..., topLeft = ..., blendMode = BlendMode.Clear) }`。
- 圆盘直径 = `size`，**不得**再有任何内部直径常量。这正是本票存在的理由。

> 以上手法在语义上等价于 legacy `:105-168` 的实现；那段代码是本仓
> `07d0f7c1` 自研（第 3 节证据），搬它不构成净室问题。但**不得**把 `HollowTextAvatar`
> 的公开签名（`backgroundColor` / `textStyle` / `fontSizeRatio` 三个可注入参数）带过来：
> 那三个参数今天只有一个调用形状，留着就是三个不会被改的旋钮。`InitialsDisc` 私有、
> 参数只有 `initial` / `size` / `modifier`。

5.5 文件内声明顺序：`ChatAvatar` → `AvatarFallback`（private，做 B2/B3 二选一）→
`InitialsDisc`（private）→ `initialsOf`（internal）→ `PHONE_ONLY`（private val，R14-3 补记）→
`LETTER_RATIO`（private const）。
每个 public 声明必须有 KDoc，KDoc 里**只写本工程事实**，不许出现外部仓库名
（净室门 10.5）。KDoc 必须写明 `size` 只接令牌、`modifier` 不得带尺寸。

---

## 6. 令牌追加（`Dimens.kt` 逐字改动）

6.1 在 `object MessagingAvatarSize` 内新增一档，并把该 object 的 KDoc 整体替换成
下面的文本（**必须替换**：旧 KDoc 引用 `ContactAvatar.kt:87,97`，该文件本票删除后
行号即悬空，留着就是 ① 的 C9 违约）：

```kotlin
/**
 * 头像尺寸档,由 `:core:chatui` 的 `ChatAvatar(size = ...)` 消费(规格 ②)。
 * `ChatAvatar` 的 size 参数无默认值:调用点必须显式选档,不写裸 `.dp` 字面量。
 *
 * 每条 provenance 都是迁移后**真实存在**的调用点行号。`bubble` / `info` 两档本票
 * 无调用点(③ ⑥ 才用),其数值来源记在该档自己的行上。
 */
object MessagingAvatarSize {
    /** 会话列表行。provenance = `current-code`(ConversationListScreen.kt:662、ConversationPickerScreen.kt:122)。 */
    val list: Dp = 44.dp

    /** 名单类行头像:选人页 / 已拦截列表 / 参与者行。provenance = `current-code`(ContactPickerScreen.kt:304、BlockedParticipantsScreen.kt:138、PeopleAndOptionsScreen.kt:308)。 */
    val picker: Dp = 40.dp

    /** 收件人 chip 内的 leading 头像(规格 ② 新增档)。provenance = `current-code`(ContactPickerScreen.kt:203)。 */
    val chip: Dp = 18.dp

    /** 会话屏气泡旁,规格 ③ 起用、当前无调用点。provenance = `us`(取代 legacy 头像内部硬编码的 28dp;③ 落地后微调)。 */
    val bubble: Dp = 28.dp

    /** 参与者详情页,规格 ⑥ 起用、当前无调用点。provenance = `us`,⑥ 的起点值,届时可能再调。 */
    val info: Dp = 96.dp
}
```

6.2 五档的值 44/40/18/28/96 **一个都不许多改或新改**；除 `chip` 外全是 ① 已审计过的值。
`chip = 18.dp` 的来源见 6.1 的 KDoc 行。

6.3 除 `MessagingAvatarSize` 外，`Dimens.kt` 其余四个 object 本票**零改动**。

---

## 7. 调用点迁移表（6 处，逐字）

统一手法：把 `ContactAvatar(...)`（含以 FQN 书写的三处）换成 `ChatAvatar(...)` 并
`import`；把 `modifier = Modifier.size(N.dp)` 换成 `size = MessagingAvatarSize.<档>`，
该处 `modifier` 若无其他内容就整个省略。每处迁移后要确认该文件已
`import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize`
（三个 feature 模块都已依赖 `:core:designsystem`，见 8.4）。

| # | 文件:行（现状） | 现状请求 | 数据入参 | 迁移后 |
|---|---|---|---|---|
| 1 | `feature/contactpicker/src/main/kotlin/dev/bipinnatus/messaging/feature/contactpicker/ContactPickerScreen.kt:200-205`（FQN 调用，尺寸在 `:203`） | 18dp | `chip.recipient.displayName` / `.photoUri` | `size = MessagingAvatarSize.chip` |
| 2 | `feature/contactpicker/.../ContactPickerScreen.kt:301-305`（尺寸在 `:304`） | 40dp | `entry.displayName` / `entry.photoUri` | `size = MessagingAvatarSize.picker` |
| 3 | `feature/conversationlist/.../ConversationPickerScreen.kt:119-123`（FQN，尺寸在 `:122`） | 44dp | `row.name` / `row.icon` | `size = MessagingAvatarSize.list` |
| 4 | `feature/conversationlist/.../ConversationListScreen.kt:659-663`（尺寸在 `:662`；顶部 `:98` 有 `import ...ContactAvatar`） | 44dp | `item.name` / `item.icon` | `size = MessagingAvatarSize.list` |
| 5 | `feature/conversationlist/.../BlockedParticipantsScreen.kt:135-139`（FQN，尺寸在 `:138`） | 40dp | `displayName` / `participant.profilePhotoUri` | `size = MessagingAvatarSize.picker` |
| 6 | `feature/conversation/.../PeopleAndOptionsScreen.kt:305-309`（FQN，尺寸在 `:308`） | 40dp | `displayName` / `participant.profilePhotoUri` | `size = MessagingAvatarSize.picker` |

7.1 第 4 处必须**同时**删掉 `ConversationListScreen.kt:98` 的
`import dev.bipinnatus.messaging.core.components.ContactAvatar` 并加
`import dev.bipinnatus.messaging.core.chatui.ChatAvatar`。

7.2 三处 KDoc 里点名 `ContactAvatar` 的注释必须改成描述**语义**而不是点名旧组件，
否则组件删除后文档即失真：
`ContactPickerScreen.kt:162`、`BlockedParticipantsScreen.kt:52`、
`GlanceConversationListWidget.kt:120`（后者是 widget 自有渲染面，只需去掉那句
"与列表屏 ContactAvatar 同语义"的跨面引用，代码不动——见 12.5）。

---

## 8. 依赖与删除（构建面）

8.1 `core/chatui/build.gradle.kts` 的 `dependencies` 改成：

```kotlin
dependencies {
    // Design tokens + theme (spec 01): every dp in this module resolves through
    // :core:designsystem's Messaging* token objects.
    api(project(":core:designsystem"))

    // Spec 02 — ChatAvatar's photo branch. `coil-compose` transitively supplies
    // `io.coil-kt.coil3:coil`, so a separate `libs.coil3` line would be dead weight.
    implementation(libs.coil3.compose)
    // Spec 02 — Icons.Default.AccountCircle only. The extended icon set is NOT
    // needed here (that glyph set is spec 07's territory).
    implementation(libs.androidx.compose.material.icons.core)

    // Robolectric + Compose measurement tests (spec 02 §9). junit4 already present.
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)
}
```

原文件里那段解释"为什么这里一条依赖都不加"的注释块（提到 coil3-compose 随 ② 来、
material-icons-extended 随 ⑦ 来）必须**改写**成与新状态相符：② 的依赖已到位，
剩下的 `:core:chiptextfield` 仍属 ⑤。**不得**留下与代码不符的注释（C9）。

8.2 `gradle/libs.versions.toml` 的 `[libraries]` 内、紧跟现有
`androidx-compose-material-icons-extended` 那一行（`:151`）之后插入：

```toml
# Chat UI 头像的通用回退字形只用 core 集(~50 个);extended 集留给规格 ⑦ 的列表行图标。
# BOM-managed, versionless — 不许在这里写死版本。
androidx-compose-material-icons-core = { group = "androidx.compose.material", name = "material-icons-core" }
```

除这一条外 toml 零改动；`[versions]` 段一字未动（第 10 节有核验命令）。

8.3 删除死依赖：

- `core/components/build.gradle.kts`：删 `implementation(libs.coil3.compose)`、
  `implementation(libs.coil3.gif)`、`implementation(libs.coil3.video)` 三行
  （头像走后本模块只剩 `ListItem.kt`，零 Coil 引用；gif/video 全仓零引用，见第 3 节）。
- `core/designsystem/build.gradle.kts`：删 `implementation(libs.coil3)`、
  `implementation(libs.coil3.compose)` 两行及其上面那行"S2.1 联系人头像"注释
  （本模块源集从来没用过 Coil）。
- `:core:components` 的 `minSdk = 24` 覆盖与那段被注释掉的 `compileSdk` 死代码
  **本票不动**（① 已裁定归 hygiene 票）。

8.4 feature 模块依赖：

- `feature/conversationlist/build.gradle.kts`：新增 `implementation(project(":core:chatui"))`；
  保留 `implementation(project(":core:components"))`（`ListItem` 仍在用，第 3 节证据）；
  把那行 `// S2.1 联系人头像组件(ContactAvatar)。` 注释改成描述"共享 Compose 组件
  (列表行 ListItem)"或删掉——不许留失真注释。
- `feature/contactpicker/build.gradle.kts`：新增 `implementation(project(":core:chatui"))`；
  **删** `implementation(project(":core:components"))`（本票后该模块零 `core.components` 引用）。
- `feature/conversation/build.gradle.kts`：新增 `implementation(project(":core:chatui"))`；
  **删** `implementation(project(":core:components"))`（同上；该模块的 Coil 声明
  `:28-29` 是气泡内图片附件在用，保留）。

8.5 删除文件：`core/components/src/main/java/dev/bipinnatus/messaging/core/components/ContactAvatar.kt`
整个文件（连带 `ContactAvatar` / `AvatarInitial` / `HollowTextAvatar` / `AvatarPreview`
四个声明）。删除前置条件：第 7 节 6 处全部迁完、7.2 三处注释改完，且 10.3 的检索零命中。

8.6 `AGENTS.md` 三处同步：

- 模块结构行 `:core:components` 的括号说明 `(ContactAvatar, etc.)` → `(ListItem, etc.)`；
  `:core:chatui` 行确认已含"头像"字样（① 写的是 `avatar/bubble/list/composer`，够）。
- "Adding a New Shared Component" 小节里把 `ContactAvatar.kt` 当"Existing example"
  的那段 + "Known defect" 注记 → 改成 `ChatAvatar`(`:core:chatui`) 为示例，
  并删掉"已知缺陷"叙述（缺陷已修，留着即失真）。
- Common Gotchas #7（令牌那一条）追加一句：头像尺寸走 `MessagingAvatarSize`，
  `ChatAvatar` 的 `size` 参数无默认值。

---

## 9. 测试规格

9.1 改 `core/chatui/src/test/kotlin/dev/bipinnatus/messaging/core/chatui/DesignTokenContractTest.kt`
（① 建立）：头像那一个 `@Test` 追加 `assertEquals(18.dp, MessagingAvatarSize.chip)`，
方法内的注释从"四档"改"五档"。**只加这一条断言**，其余四个 object 的断言零改动。

9.2 新增 `core/chatui/src/test/kotlin/dev/bipinnatus/messaging/core/chatui/ChatAvatarSizeTest.kt`
（Robolectric + Compose 度量测试，这是本票的**主证据**：证明 1.2 的缺陷真被根除了）：

```kotlin
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatAvatarSizeTest {
    @get:Rule val compose = createComposeRule()
    // compose.setContent { ChatAvatar(..., size = <档>, modifier = Modifier.testTag("avatar")) }
    // compose.onNodeWithTag("avatar")
    //     .assertWidthIsEqualTo(<档>)
    //     .assertHeightIsEqualTo(<档>)
}
```

断言 API 已核实（本仓解析到 `androidx.compose.ui:ui-test-android:1.12.1`，
其 `BoundsAssertions.kt` 提供 `fun SemanticsNodeInteraction.assertWidthIsEqualTo(Dp)`、
`assertHeightIsEqualTo(Dp)`、`getBoundsInRoot(): DpRect`，内部自行按 `node.layoutInfo.density`
换算，容差由 `Dp.assertIsEqualTo(..., tolerance = Dp(.5f))` 给）。
**禁止**自己手写 px 换算、也**禁止**用 `compose.density`（`ComposeTestRule` 上没有这个成员，
只有新版 `ComposeUiTest` 接口才有）——写错就是编译失败，别指望编译器替你猜。

用例（每个都是一条独立 `@Test`，断言的都是**度量**，不是像素/颜色）：

| 用例 | 入参 | 期望 | 打的分支 |
|---|---|---|---|
| `listTierIsHonouredForInitials` | `name = "Ada Lovelace"`, `photoUri = null`, `size = list` | 44dp | B2 |
| `pickerTierIsHonouredForInitials` | 同上，`size = picker` | 40dp | B2 |
| `chipTierIsHonouredForInitials` | 同上，`size = chip` | 18dp | B2 |
| `numberNameKeepsRequestedSize` | `name = "+86 139 6000 3000"`, `photoUri = null`, `size = list` | 44dp | B3（legacy 会缩成 28dp） |
| `nullNameKeepsRequestedSize` | `name = null`, `photoUri = null`, `size = list` | 44dp | B3 |
| `photoBranchKeepsRequestedSizeEvenWhenLoadCannotResolve` | `photoUri = "content://unresolvable/avatar.png"`, `size = picker` | 40dp | B1→兜底 |

最后一条的说明：Robolectric 下 Coil 解析不了该 URI，落在 loading 还是 error 槽
**不确定**，所以只断言外框度量、不断言渲染了哪一种。不要把这条改成断言槽位。

若某个用例在 Robolectric 下抛 `CompositingStrategy` / `drawText` 相关异常，
**停下来报告**，不要为了让测试变绿而放松断言或改成 `assertIsDisplayed()` 之类的弱断言。

9.3 新增 `core/chatui/src/test/kotlin/dev/bipinnatus/messaging/core/chatui/InitialsRuleTest.kt`
（纯 JVM，不起 Robolectric）覆盖 5.3 的契约，至少这些用例：

| 输入 | 期望 |
|---|---|
| `null` | `null` |
| `""`、`"   "` | `null` |
| `"13900003000"` | `null` |
| `"+86 139 6000 3000"` | `null` |
| `" 13900003000 "` | `null`（D6 的 trim 收紧，legacy 返回 "1"） |
| `"ada lovelace"` | `"A"` |
| `"Ada"` | `"A"` |
| `"李雷"` | `"李"` |
| `"+ 13900003000"`（+ 后带空格） | `null` |

9.4 三个 feature 模块的既有测试面（`ConversationListScreenTest`、
`ContactPickerScreenTest`、`PeopleAndOptionsScreenSmokeTest` 等）**必须一字不改**。
若它们因签名变化而失败，说明 5.1 的契约被实现歪了——停下来报告。

---

## 10. 验收门禁（命令逐字执行；**不要用管道接 tail/head**，管道会吞掉退出码）

10.1 本票新增/修改的测试：

```bash
./gradlew :core:chatui:testDebugUnitTest
./gradlew :core:designsystem:assembleDebug :core:chatui:assembleDebug :core:components:assembleDebug
```

10.2 被触碰的三个 feature 模块测试 + 全量装配：

```bash
./gradlew :feature:conversationlist:testDebugUnitTest :feature:contactpicker:testDebugUnitTest :feature:conversation:testDebugUnitTest
./gradlew assembleDebug
```

（Windows 文件锁导致失败时先 `./gradlew --stop` 再重跑。）

10.3 头像退役门 —— 代码面零命中（期望退出码 1）：

```bash
git grep -n "ContactAvatar\|HollowTextAvatar\|AvatarPreview" -- app core feature build-logic
```

10.4 无裸尺寸门 —— `:core:chatui` 的 main 源集里不许出现任何 `.dp` 字面量（期望退出码 1）：

```bash
git grep -nE "[0-9]+\.dp" -- core/chatui/src/main
```

10.5 净室门 —— 期望退出码 1（命令面 = 代码与构建面；`docs/**` 不在范围内，
且**不得**为了过门去脱敏文档）：

```bash
git grep -n "io\.getstream\|getstream" -- app core feature build-logic gradle *.kts *.pro
```

10.6 版本号零改动门 —— 期望**零输出**（本票只新增一条无版本 alias）：

```bash
diff <(git show HEAD:gradle/libs.versions.toml | grep -oE '^[a-zA-Z0-9_-]+ *= *"[^"]*"') \
     <(grep -oE '^[a-zA-Z0-9_-]+ *= *"[^"]*"' gradle/libs.versions.toml)
```

10.7 改动面白名单 —— `git diff --name-only` + `git status --short`（未跟踪文件逐条判定）
里，属于本票的只允许：

```
core/chatui/build.gradle.kts
core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/ChatAvatar.kt
core/chatui/src/test/kotlin/dev/bipinnatus/messaging/core/chatui/DesignTokenContractTest.kt
core/chatui/src/test/kotlin/dev/bipinnatus/messaging/core/chatui/ChatAvatarSizeTest.kt
core/chatui/src/test/kotlin/dev/bipinnatus/messaging/core/chatui/InitialsRuleTest.kt
core/designsystem/src/main/kotlin/dev/bipinnatus/messaging/core/designsystem/Dimens.kt
core/designsystem/build.gradle.kts
core/components/src/main/java/dev/bipinnatus/messaging/core/components/ContactAvatar.kt   (删除)
core/components/build.gradle.kts
gradle/libs.versions.toml
feature/conversationlist/build.gradle.kts
feature/conversationlist/src/main/kotlin/dev/bipinnatus/messaging/feature/conversationlist/ConversationListScreen.kt
feature/conversationlist/src/main/kotlin/dev/bipinnatus/messaging/feature/conversationlist/ConversationPickerScreen.kt
feature/conversationlist/src/main/kotlin/dev/bipinnatus/messaging/feature/conversationlist/BlockedParticipantsScreen.kt
feature/contactpicker/build.gradle.kts
feature/contactpicker/src/main/kotlin/dev/bipinnatus/messaging/feature/contactpicker/ContactPickerScreen.kt
feature/conversation/build.gradle.kts
feature/conversation/src/main/kotlin/dev/bipinnatus/messaging/feature/conversation/PeopleAndOptionsScreen.kt
feature/widgets/src/main/kotlin/dev/bipinnatus/messaging/feature/widgets/GlanceConversationListWidget.kt   (仅注释,见 7.2)
AGENTS.md
docs/spec/README.md
docs/spec/02-chat-avatar-and-call-sites.md
```

`settings.gradle.kts`、`build-logic/**`、`app/**` 任何其他文件、
`docs/adr/**`、`docs/spec/01-*.md` 出现在本票 diff 里 = 超纲，回退。

10.8 工作区先于本票存在的脏改动不属于本票：`.idea/*`、
`core/mms-protocol/.../MmsConfigKeys.kt`、`feature/conversation/.../MessageActions.kt`、
`proguard.flags`、`.zcode/`、`app-dependencies.txt`。不得替用户回退、改写或提交它们，
只在报告里如实列出"这些 diff 行不是我动的"。

10.9 交付报告必须包含：逐条门禁命令与**原始退出码**；改动文件全清单；
`ChatAvatarSizeTest` / `InitialsRuleTest` 的用例数与通过数（从
`core/chatui/build/test-results/testDebugUnitTest/*.xml` 的
`tests= / failures= / errors=` 属性读，不要凭印象写）；以及所有与规格不符之处的原样描述。

---

## 11. 预期视觉变更（给审计方 C 的白名单）

① 是"零视觉变更"票，本票**不是**——修尺寸缺陷必然改观感。以下是**应当**发生的变化，
超出这个清单的视觉差异都算实现偏差：

1. 命名联系人的头像从"恒 37dp 镂空圆"变成各调用点请求的 44/40/18dp（字母按
   `LETTER_RATIO` 同比放大/缩小，圆盘与字的**比例不变**）。
2. 纯号码/无名联系人从"恒 28dp 人像字形"变成请求档（列表行里明显变大）。
3. 收件人 chip 的 leading 头像从 37/28dp 缩到 18dp。chip 高度 32dp 左右，
   此前头像是**溢出 chip 边界**的，迁移后收在内部。
4. 带首尾空格的纯号码名从"显示首字母"变成"显示人像字形"（D6）。
5. `AvatarPreview` 预览件消失（D7，不影响运行期）。
6. 群聊头像视觉**不变**（仍是首字母兜底，D8）。

C 审计补充项：

- C9：`ChatAvatar.kt` 与 `Dimens.kt` 的每条 KDoc 证据行是否真打开对得上；
  尤其 `Dimens.kt` 里**不许**残留指向已删除 `ContactAvatar.kt` 的行号。
- `ChatAvatar` 的 `size` 是否真的无默认值；6 个调用点是否真的没有 `Modifier.size(`。
- chatui 的 build 文件里是否重复声明了 convention 已经给的东西（2.3）。
- 是否引入了 `material-icons-extended` / `coil3`（core）/ `:core:chiptextfield`
  等本票不该出现的依赖（D4、8.1）。
- 是否动过 feature 测试文件（9.4）。

---

## 12. 明确不做

| 事项 | 归属 |
|---|---|
| `AvatarStack`（多参与者堆叠）与会话列表行的参与者投影——落地路线是**解析** `icon` 里已有的 `messaging://avatar/g?p=…` 串，写侧与 DAO 都不动（本行原列的"替换写入面 / 按 conversationId 批量取参与者的 DAO 查询"两条都在 ②b §0.2 被否） | 规格 ②b（用户 2026-10-21 裁定拆分，紧排在 ⑦ 前） |
| 气泡旁头像（`MessagingAvatarSize.bubble` 的首个调用点） | 规格 ③ |
| 参与者详情页 96dp 头像（`info` 档首个调用点） | 规格 ⑥ |
| chip 本体样式 / chiptextfield | 规格 ⑤ |
| 列表行结构与 reveal-in-place 侧滑、`ListItem` 去留 | 规格 ⑦ |
| Glance widget 的 36dp 头像（Glance 渲染面用不了 Compose 组件，`Color(0xFFD7E3F9)` 自有配色） | widgets 票 |
| `:core:components` 的 `minSdk = 24` 覆盖 | hygiene 票 |
| 把 `MessagingAvatarSize.picker` 改名为更准确的 `row` | 下一张触碰该命名面目的票（D5） |
| `:core:components` / `:core:designsystem` 里 `material-icons-extended` 是否过宽 | hygiene 票 |

## 13. 实现回合后的裁决回写（设计方 2026-10-21，审计以本节为准）

实现方 B 交出第一版后就 7 项冲突停下来报告。逐条裁决如下——**其中 4 项是本规格的缺陷**，
B 的判断都成立；B 未擅自改数值、未擅自改契约，这个处理路径就是 ADR 0005 要求的。

| # | B 报出的冲突 | 设计方裁决 |
|---|---|---|
| R13-1 | §5.3 写的正则 `^[+]?[0-9][0-9 \t]*$` 与同节 §9.3 的用例 `"+ 13900003000" → null` 自相矛盾；该式也不等价于 legacy。 | **B 正确，规格写错**。采纳 B 实现的 `^[+]?[ \t]*[0-9][0-9 \t]*$`（只在 `+` 之后允许空白）。§5.3 的文本已由本次回写更正，见下方"§5.3 更正"。 |
| R13-2 | §5.3/5.4 要求 KDoc 引 `ContactAvatar.kt:83`/`:98`，而同票 §8.5 要删该文件 → 证据行必然悬空；且字面组件名会撞 §10.3 的门。 | **B 正确，规格自相矛盾**（同 ① 的 9.4 S3 同一类错）。采纳 B 的写法：provenance 改引**退役事实 + 首见 commit `07d0f7c1`**，不写行号、不写组件名。规则升级见 R13-3。 |
| R13-3 | §6.1 KDoc 承诺"迁移后真实存在的调用点行号"，但迁移本身在每个被改文件里插入 1–2 行 import，导致 **6 条头像证据里 4 条漂移**；设计方自查进一步发现 ① 遗留的 `MessagingSpacing` / `MessagingSwipe` 证据同样漂了 6 条（`ConversationListScreen.kt:630→631`、`:107→108`、`ContactPickerScreen.kt:125→127`、`:290→292`、`PeopleAndOptionsScreen.kt:254→256`、`BlockedParticipantsScreen.kt:131→132`）。 | **行号式 provenance 作废，改为"可检索锚"**。理由：行号会因任何一次无关编辑漂移，而 C9 要的是"打开就对得上"；把易腐的引用留在代码里，等于给每张后续票埋一次返工。B 已核出的**数值一个没错**，错的只是坐标。**必须按下方"§6.1 二次更正"整块替换 `Dimens.kt` 的四处 KDoc**（只动注释，不动任何一个 `val`）。同步规则已写进 `docs/spec/README.md` 与 `AGENTS.md` gotcha #7。 |
| R13-4 | §10.3 的退役门必然失败：`:core:data` 两处**注释**仍点名旧组件（`BugleDatabase.kt:126`、`SyncConversationOrchestrator.kt:1688-1689`），而 §10.7 白名单不含 `core/data`。 | **改门禁，不改原则**：组件退役后那些注释就是在指一个不存在的类，属该修的失真。把这两个文件加进白名单，**限定"仅注释"**（代码一字不动）。§10.3 维持零命中要求，见下方"§10.7 白名单增补"。 |
| R13-5 | §9.1 要求把注释从"四档"改"五档"，但 `DesignTokenContractTest` 里**没有**那段注释；方法名却写着 `... is 44 40 28 96`。 | 规格措辞错误，B 未擅自改名是对的。**现在要求改名**：方法名是契约的一部分，留 `44 40 28 96` 就是对第五档的失真。见"§9.1 更正"。 |
| R13-6 | §5.4 的字面写法不可编译：`DrawScope` 不是 composable 作用域，`MaterialTheme.colorScheme` / `typography` 必须在 `Canvas` **外**先读成 val。 | B 正确，实现方式照他写的保留（`ChatAvatar.kt:109-111` 的那行注释就是这个原因）。§5.4 补一句见"§5.4 更正"。 |
| R13-7 | 迁移后若干 `layout.size` / `ui.unit.dp` import 失去使用者，B 一并删除。 | **接受**。这是 §5.1"调用点不再写 `Modifier.size(...)`"的必然结果，留着就是 unused-import 警告。 |
| R13-8 | §10.2 三个 feature 测试模块里唯一失败：`ConversationListScreenTest.longClickTogglesSelection`（`ConversationListScreenTest.kt:211`，`expected:<1> but was:<null>`）。B 用 `git worktree` 在 HEAD 复跑同一类得 10 tests / 1 failed。 | **判定为不属于本票**，但把证据链补全如下，供 C 复核：① 本票对该文件的 diff 设计方本人逐行读过，只换头像一处（`git diff` 仅两个 hunk：import 与 `leadingContent`）；② 失败断言的是**长按→`onToggleSelection`**这条手势链，而同文件 `:191` 的"多选态点击翻选"断言**通过**——即点击链完好、长按链没把回调送到；③ 该模块的滑动手势在 `db7d097c`（"改回 SwipeToDismissBox + SwipeAction"）刚换过实现，长按与滑动手势的抢占是该票的作用面。B 的 HEAD 复跑与设计方的代码归因一致。**本票不改测试**（§9.4）。已另立 hygiene 项。 |

### §5.3 更正（覆盖第 5.3 节第 3 步）

纯号码判定正则取：

```kotlin
private val PHONE_ONLY = Regex("^[+]?[ \\t]*[0-9][0-9 \\t]*$")
```

即：可选前导 `+`，`+` 之后允许空白，首位必须是数字，其后允许数字或空格/制表符。
§9.3 的用例表**一字不改**，全部成立。

### §5.4 更正（追加一句）

> `Canvas` 的 lambda 是 `DrawScope` 而非 composable 作用域：`MaterialTheme.colorScheme.primary`
> 与 `MaterialTheme.typography.bodyMedium` 必须在进入 `Canvas` 之前读成局部 val，再把它们带进
> 绘制块。按本规格第一版那种"在 Canvas 里直接取主题色"的字面写法编不过。

### §9.1 更正（覆盖 §9.1 全文）

`DesignTokenContractTest` 的头像测试：

- 追加 `assertEquals(18.dp, MessagingAvatarSize.chip)`（B 第一版已做，保留）。
- **测试方法名里的档位清单改成 `44 40 18 28 96`**（或语义等价的"avatar tiers"命名），
  使名字与五档一致。除方法名与这一条断言外，该文件零改动。

### §6.1 二次更正：`Dimens.kt` 的 KDoc 改"可检索锚"（只动注释）

**约定**（写进 `Dimens.kt` 顶部，作为后续所有令牌票的规则）：
provenance 的证据写成**可 grep 的片段 + 文件名**，不写行号；需要"某时刻的行号快照"时，
快照留在本规格的迁移表里（那种文档是时间切片，本来就允许过期），代码注释里不留。
核验方式：`git grep -nF "<锚片段>" -- <文件路径>` 命中数 > 0 即成立。

下面四段是**逐字替换文本**。每段替换其对应的既有 KDoc；所有 `val` 声明与数值一字不动。
锚片段全部由设计方 2026-10-21 实跑 `git grep -F` 核验过存在（括号里是当时的命中数，
仅作说明用，不是断言对象）。

**(a) 文件顶部 + `MessagingSpacing` 的 KDoc**（替换现 `:9-21`）：

```kotlin
/**
 * 聊天 UI 尺寸令牌(规格 ①)。
 *
 * provenance 的证据用**可检索锚**(字面量片段 + 文件),不用行号——行号会因任何一次无关
 * 编辑而漂移(规格 ② 迁移头像时一次漂了 12 条),而 KDoc 的契约是"打开就对得上"。
 * 核验:`git grep -nF "<锚片段>" -- <文件>` 命中数 > 0。数值快照本身留在
 * `docs/spec/01-*.md` / `02-*.md` 的迁移表里,那是时间切片,过期了不去动代码。
 */

/**
 * 间距刻度。全部 provenance = `current-code`:除 `none` 外的五档是 feature 模块现存
 * 字面量的并集里真正在用的档。
 *  4dp  = ConversationScreen.kt 的 `spacedBy(4.dp)`
 *  8dp  = ConversationScreen.kt 的 `PaddingValues(8.dp)` 与 `padding(8.dp)`
 *  12dp = ConversationScreen.kt 的 `RoundedCornerShape(12.dp)`,
 *         ContactPickerScreen.kt 的 `padding(start = 12.dp)`(头像到文案)
 *  16dp = ContactPickerScreen.kt / PeopleAndOptionsScreen.kt /
 *         BlockedParticipantsScreen.kt / MediaPickerPanel.kt 的 `horizontal = 16.dp`,
 *         SettingsScreens.kt 的 `padding(start = 16.dp, top = 16.dp`
 *  24dp = ConversationListScreen.kt 侧滑背景层的 `horizontal = 24.dp`
 *
 * 新增档位前先看这里能不能复用;能复用就不要开新档。
 */
```

**(b) `MessagingCorner` 三条 `current-code` 档的 KDoc**（`bubble` / `attachment` / `thumbnail`
三条逐字替换；`bubbleClustered` 与 `chip` 两条是 `us` / `structure:stream`，不动）：

```kotlin
    /** 气泡主体。provenance = `current-code`(ConversationScreen.kt 的 `RoundedCornerShape(12.dp)`)。 */
    val bubble: Dp = 12.dp
```
```kotlin
    /** 气泡内附件缩略图。provenance = `current-code`(ConversationScreen.kt 图片附件的 `clip(RoundedCornerShape(8.dp))`)。 */
    val attachment: Dp = 8.dp
```
```kotlin
    /** 更小的行内缩略图。provenance = `current-code`(ConversationScreen.kt 的 `clip(RoundedCornerShape(6.dp))`)。 */
    val thumbnail: Dp = 6.dp
```

**(c) `MessagingAvatarSize` 整块**（覆盖第 6.1 节第一版文本——那一版仍在承诺行号）：

```kotlin
/**
 * 头像尺寸档,由 `:core:chatui` 的 `ChatAvatar(size = ...)` 消费(规格 ②)。
 * `ChatAvatar` 的 size 参数无默认值:调用点必须显式选档,不写裸 `.dp` 字面量。
 *
 * 证据锚 = 令牌使用点本身:`git grep -n "MessagingAvatarSize.<档>" -- feature`。
 * 各档**数值**是迁移前调用点本意请求的尺寸(迁移前的行号快照见 `docs/spec/02-*.md` 第 7 节)。
 */
object MessagingAvatarSize {
    /** 会话列表行 + 会话选择页行(锚命中 2 处)。provenance = `current-code`(44dp 请求值)。 */
    val list: Dp = 44.dp

    /** 名单类行:选人页 / 已拦截列表 / 参与者行(锚命中 3 处)。provenance = `current-code`(40dp 请求值)。 */
    val picker: Dp = 40.dp

    /** 收件人 chip 内的 leading 头像(规格 ② 新增档;锚命中 1 处)。provenance = `current-code`(18dp 请求值)。 */
    val chip: Dp = 18.dp

    /** 会话屏气泡旁,规格 ③ 起用、当前零调用点。provenance = `us`(取代退役头像内部硬编码的 28dp;③ 落地后微调)。 */
    val bubble: Dp = 28.dp

    /** 参与者详情页,规格 ⑥ 起用、当前零调用点。provenance = `us`,⑥ 的起点值,届时可能再调。 */
    val info: Dp = 96.dp
}
```

> 注意 `bubble` 那条**不要**写出旧组件名:§10.3 的退役门按组件名全仓检索,注释也算命中。

**(d) `MessagingSwipe` 整块**（逐字替换）：

```kotlin
/**
 * 列表行侧滑(reveal-in-place)几何。结构属于规格 ⑦:行内容平移、背景动作层从边缘揭示。
 */
object MessagingSwipe {
    /**
     * 触发阈值。provenance = `current-code` + `m3-default`:
     * 现存 `private val SwipeThreshold = 56.dp`(ConversationListScreen.kt)是死常量,
     * 实际生效的是 m3 默认 positionalThreshold,其值同为 56dp——即观感不变,
     * 但阈值从此由我们掌控。(m3 那个 56dp 属仓库外默认值,见 ① 的裁决 R12。)
     */
    val threshold: Dp = 56.dp

    /** 动作图标与行边缘的内缩。provenance = `current-code`(ConversationListScreen.kt 的 `horizontal = 24.dp`)。 */
    val backgroundPadding: Dp = 24.dp

    /** 动作图标边长。provenance = `m3-default`(Icon 默认 24dp)。 */
    val iconSize: Dp = 24.dp
}
```

### §10.7 白名单增补

在原有白名单上追加两行，**限定仅注释**：

```
core/data/src/main/kotlin/dev/bipinnatus/messaging/core/data/BugleDatabase.kt          (仅注释)
core/data/src/main/kotlin/dev/bipinnatus/messaging/core/data/sync/SyncConversationOrchestrator.kt  (仅注释)
```

改法：把那三处点名旧组件的措辞改成描述**语义**（"现代渲染面（Coil）"），不点名已退役的类，
也不引入新组件名。代码一字不动——本票不碰数据面逻辑。

### 第二遍要跑的门

第一遍已通过的（10.4、10.5、10.6、10.1 全量、`assembleDebug`）不必重跑全部，但
**改过 `Dimens.kt` 与 `core/data` 注释、改过契约测试方法名之后**必须重跑：

```bash
./gradlew :core:chatui:testDebugUnitTest
./gradlew assembleDebug
git grep -n "ContactAvatar\|HollowTextAvatar\|AvatarPreview" -- app core feature build-logic
git grep -nE "[0-9]+\.dp" -- core/chatui/src/main
```

前三条的期望分别是 exit 0 / exit 0 / **exit 1（零命中）** / **exit 1（零命中）**。
另外新增一条 `Dimens.kt` 锚门（R13-3 的成果必须可核验）：

```bash
git grep -nE "\.kt:[0-9]+" -- core/designsystem/src/main/kotlin/dev/bipinnatus/messaging/core/designsystem/Dimens.kt
```

期望 **exit 1**——`Dimens.kt` 里不该再有任何"文件名:行号"式引用残留。

**第二遍新浮出的门禁缺陷（必须回写到所有后续规格）**：`git grep` 默认只搜**已跟踪**文件，
而本流程的交付物全程未提交——`core/chatui/**`、`Dimens.kt` 都是未跟踪文件，所以 §10.3 /
§10.4 / §10.5 这类 `git grep` 门**对新建模块是空跑**（B 在第二遍自己发现并补跑
`--untracked` 变体）。规则：凡"必须零命中"的门，一律加 `--untracked`，且**同一命令再加一遍
`--no-index` 变体**做交叉核验。设计方 2026-10-21 已用 `--untracked` 亲自复跑四条门，全部
exit 1（零命中），① 的"净室门"结论仍成立，但 ① §7.3 / §9.3 里那条命令的写法要按此更正。

| R13-9 | §10.3 / §10.4 / §10.5 的 `git grep` 门在未提交工作树下对新建文件空跑。 | 命令一律补 `--untracked`。后续 ②b③⑤⑦ 的零命中门照此写；已写进 `docs/spec/README.md` 的门禁约定。 |

## 14. 审计回合后的收口（设计方 2026-10-21）

C 判 **有条件接受**：代码面无阻塞项，变异测试证实度量断言非空洞（把 `Icon` 分支改回硬编码
28dp 后 `ChatAvatarSizeTest` 6/2 变红，报 `Actual width is 28.0.dp, expected 44.0.dp`，
即"旧缺陷签名"能被自己的测试抓住），KDoc 逐锚核验全部成立、白名单外改动为无。
下列条件逐条处置；**其中 5 条是本规格的缺陷，不是实现的过错**。

| # | C 报出的项 | 处置 |
|---|---|---|
| R14-1 | §10.7 / §10.8 没登记"① 自己的未提交产物"（`settings.gradle.kts`、`docs/adr/0005`、`docs/spec/01-*.md`、被删的 `core/components/src/{test,androidTest}/io/getstream/**`、toml 与 designsystem build 头的注释纠偏、AGENTS.md 混改），照字面执行时 ② 必然被判超纲。 | **本规格缺陷**。白名单的判定对象是"**本票新增**的 diff"，① 那批未提交交付物属 ① §7.4 已授权的基线，不进 ② 的账。已在 §10.7 补一句排除条款。 |
| R14-2 | R13-9 建议的 `--no-index` 交叉变体会命中 `**/build/**` 里的陈旧 dex/class，退役名门必然非零。 | **本规格缺陷**。`--untracked` 尊重 `.gitignore`、`--no-index` 不尊重。规则更正为：零命中门以 `--untracked` 为准；确需 `--no-index` 时必须加 `-- ':!:**/build/**'` 排除产物。`docs/spec/README.md` 的门禁约定同步改写。 |
| R14-3 | §5.5 的声明顺序清单漏了 `PHONE_ONLY`。 | **本规格缺陷**，清单补为：`ChatAvatar` → `AvatarFallback` → `InitialsDisc` → `initialsOf` → `PHONE_ONLY` → `LETTER_RATIO`。实现的顺序正确，不改代码。 |
| R14-4 | (a) 段没说文件级 KDoc 该放哪，实现把它悬在 `package` 之上，不挂接任何声明。 | **本规格缺陷（措辞不全），但实现位置可接受**：`package` 之前的 `/** */` 是 Kotlin/Dokka 认可的文件级文档，本块内容正是"整个文件的 provenance 约定"，挂哪个 object 都不对。决定：**保留现状**，规格写明位置。 |
| R14-5 | R13-5 要求"除方法名与该断言外零改动"，但 `DesignTokenContractTest` 从未提交过，没有基线可比。 | **确认无法核验**，标 `未核实`。根因是"先不提交"与"用 git 基线做审计"的冲突，不是实现问题。后续票若要这类核验，先由用户决定是否提交基线。 |
| R14-6 | §8.3 删掉 `coil3.gif` / `coil3-video` 声明后，catalog 里这两条 alias 全仓零消费者。 | 不在本票处理（本票只删声明、不动 catalog 值）。已另立 hygiene 项。 |
| R14-7 | `MessagingAvatarSize.bubble` 的 KDoc 只提被取代的 28dp，没提同样被取代的 37dp 首字母分支。 | **本规格 §6.1 文本的缺陷**（替换文本就是这么写的）。已由设计方直接补正 `Dimens.kt` 该条 KDoc（**纯注释**，`val bubble: Dp = 28.dp` 一字未动），并复跑 §13 的四条门 + `:core:chatui:testDebugUnitTest`，结果见本节末。 |

> R14-7 是本次流程里唯一一次设计方直接改代码文件。范围限定在一条 KDoc、且改的是注释，
> 之所以不返工给 B：B 的职责是"按规格实现"，而这条文本本身是规格写漏的，让 B 补就是
> 让 B 猜规格。改动后设计方本人复跑门禁，C 的下一轮审计按 §14 末的命令清单复核即可。

设计方复跑（2026-10-21，R14-7 之后，全部 `--untracked`）：

```
退役名门 / chatui 裸 .dp 门 / Dimens 行号锚门 / 净室门 → 四条均 exit 1（零命中）
```

### §10.7 补充条款（R14-1）

白名单的判定对象是**本票新增的 diff**。下列文件在工作树里的改动属规格 ① 的未提交交付物，
不计入本票超纲判定：`settings.gradle.kts`、`docs/adr/0005-clean-room-chat-ui-port.md`、
`docs/spec/01-*.md`、被删除的 `core/components/src/{test,androidTest}/io/getstream/**`、
`gradle/libs.versions.toml` 与 `core/designsystem/build.gradle.kts` 的**版本注释纠偏部分**
（② 在同一 toml 里新增的 alias 另计，属 §10.7 白名单）、`AGENTS.md` 的 ① 段改动（② 的
§8.6 三处另计）。判定方法：逐文件确认每一处改动要么能指到 ① §7.4 / §4.6 / §4.8，
要么能指到本票 §10.7 的某一行。

---

## Inspiration (clean-room)

本票未使用任何被参考实现的源码、类名、函数名、常量名、资源名、字符串字面量、注释或包名。
从外部实现借鉴的只有"头像这一件东西该承担哪些行为"这一层结论：照片按圆形裁剪、
无照片时以联系人首字母兜底、号码类联系人用通用人像字形。这三条结论都可以从公开产品行为
观察得到，不含任何实现表达。

本票所有数值都有可打开核验的出处：44/40/18dp 全部来自本工程现存调用点（第 3、7 节给行号），
`LETTER_RATIO = 0.7f` 来自本仓自研的 `ContactAvatar.kt:98`（`git log --follow` 可追溯到
`07d0f7c1`，非外部移植物），镂空手法与判定条件同源本仓代码。唯一的新决策是
`bubble` / `info` 两档 `us` 数值（沿用 ① 已审计的 28/96）。
