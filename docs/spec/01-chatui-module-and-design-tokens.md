# 规格 ① `:core:chatui` 模块骨架 + 设计令牌单点

> 读者：实现代理 B（干净上下文，未参与设计讨论）。本文件是**唯一**任务来源；
> 不要向任何人询问设计意图，意图都在本文里。看不懂的地方**停下来报告**，不要猜。
>
> 净室门禁（违反即整体作废，见 `docs/adr/0005-clean-room-chat-ui-port.md`）：
> 1. 不得读取、复制、改写任何其他 Stream Chat 仓库的源码、资源、字符串、类名、包名；
>    本工程不得新增对 Stream 的任何 Gradle 依赖。
> 2. 本规格中出现的"参照 Stream 的 X 结构"只描述**交互行为骨架**，数值一律由我们自己定，
>    并在令牌表里标注来源。**禁止**出现 `io.getstream.*` 包名、`Stream*` 前缀类名。
> 3. 本任务交付物里不得新增任何 `getstream` 字样（收尾核验会 `git grep` 卡这条）。
>
> 提交约定：commit message 用中文、沿用仓库现有风格（见 `git log`，如
> `feat(chatui): ...` / `chore(deps): ...`）。**不要 push，不要建分支，不要加 --no-verify。**

---

## 1. 目标

1.1 新建 Android library 模块 `:core:chatui`，作为聊天语义 UI 原语（头像、气泡、
列表行、侧滑、composer）的落点。本规格**只建骨架**，不放业务组件——组件由规格 ②③⑤⑦ 填入。

1.2 在 `:core:designsystem` 建立**尺寸/圆角令牌单点**，后续所有聊天 UI 组件的 `dp`
字面量必须来自这里。每个令牌带 **Metrics Provenance**（数值来源标注），便于日后判断
改动该动谁：

| provenance | 含义 |
|---|---|
| `current-code` | 从现有代码逐字抽出，**不改变观感** |
| `legacy-bugle` | 来自迁移前 Bugle 界面的还原目标（结构照搬、数值可换） |
| `m3-default` | Material 3 组件的出厂默认值 |
| `us` | 本轮新决策，允许后续视觉微调 |
| `structure:stream` | 仅借鉴交互结构，数值是我们自己的 |

1.3 文档纠偏（本规格顺带做完，属于零风险改动）：
- `AGENTS.md` 的 "Frozen Versions" 表与 Module Structure 已与仓库实际不符，改成实际值；
- `gradle/libs.versions.toml` 里多处注释仍在论证**已被推翻的旧天花板**（例如注释说
  kotlin 锁 2.1.21、BOM 锁 2026.06.01、coil 锁 3.1.0，而实际值早已抬高）。注释错会
  误导下一次版本决策，必须逐条改成与实际值一致。**只改注释，绝对不改任何版本号数值。**
- 删除 `:core:components` 里两个 Android Studio 模板占位测试，它们的包名是
  `io.getstream.chat.android.compose`，是净室交付面的污点，且内容毫无价值（断言 2+2=4、
  断言一个早已不存在的 packageName）。

---

## 2. 非目标（做了算超纲）

2.1 **不做任何视觉变更。** 本规格引入的令牌在交付时**零消费点**（除测试）。
既有屏幕的观感必须与本规格开始前逐像素一致。

2.2 不改任何 `feature/*` 模块的代码，不迁移任何现存 `dp` 字面量。
迁移发生在各组件被重写的时候（②③⑤⑦）。

2.3 不把令牌接进 `MaterialTheme.shapes` / `MaterialTheme.typography`。
全局换 shapes 会连带改掉现网所有 m3 组件的圆角，属于视觉变更，本规格禁止。

2.4 **不新增** `:core:components`、`:core:chiptextfield` 依赖。
- 前者计划在各调用点迁完后退役，提前依赖是反向操作；
- 后者的首个消费者是规格 ⑤（composer），届时再加。
  （注：这一条与早期讨论稿"① 依赖 designsystem/components/chiptextfield/paging"不同，
  按本文件执行——依赖按首个消费者落地，不做投机依赖。）

2.5 不碰 `.idea/` 目录。它有 11 个文件已被 tracked（与 `.gitignore:4` 的 `.idea/` 矛盾），
是否 `git rm --cached` 由用户决定，不在本规格范围。

2.6 不动 `libs.versions.toml` 的数值、不 bump 任何依赖、不动 `build-logic/` 里的 convention 插件。

2.7 本规格不引入 Paparazzi（可选工具，留待后续按视觉验证需要再议）。

---

## 3. 现状证据（已核实，照此实现；不要重复调研）

| 事实 | 证据位置 |
|---|---|
| 模块清单没有 `:core:chatui` | `settings.gradle.kts:23-49` |
| library 模块的 Android 配置**唯一**声明点：compileSdk 37 / compileSdkMinor 0 / minSdk 26 / Java 17 / lint abortOnError=false / Robolectric testOptions | `build-logic/convention/src/main/kotlin/messaging.android.library.gradle.kts:21-55` |
| compose convention 已提供 BOM platform + ui/foundation/material3/activity-compose | `build-logic/convention/src/main/kotlin/messaging.compose.gradle.kts:42-48` |
| 库模块 build 文件的标准形态（只声明 namespace + 额外依赖） | `core/designsystem/build.gradle.kts`（无 manifest，无 Android 配置重复声明） |
| 现有设计令牌文件只有 Color/Type/Theme，**没有任何尺寸令牌** | `core/designsystem/src/main/kotlin/dev/bipinnatus/messaging/core/designsystem/{Color,Type,Theme}.kt` |
| 排版仍是 M3 出厂值 `Typography()` | `Type.kt:9` |
| 待删除的 Stream 包名占位测试（tracked） | `core/components/src/test/java/io/getstream/chat/android/compose/ExampleUnitTest.kt:1`、`core/components/src/androidTest/java/io/getstream/chat/android/compose/ExampleInstrumentedTest.kt:1,22` |
| 全仓 `getstream` 字样只出现在上述两文件 + 未 tracked 的 `.idea/workspace.xml` | `git grep -n io.getstream` |
| 抽尺寸的来源：会话列表头像 44dp | `feature/conversationlist/.../ConversationListScreen.kt:662` |
| 抽尺寸来源：侧滑背景横向 padding 24dp、阈值常量 56dp（**死常量**，实际用 m3 默认 positionalThreshold） | 同文件 `:630`、`:107` |
| 抽尺寸来源：未读点 8dp / 徽标 10dp / 图标 18dp | 同文件 `:717`、`:710`、`:702` |
| 抽尺寸来源：选人页行头像 40dp、行纵向 padding 10dp、行左 padding 16dp | `feature/contactpicker/.../ContactPickerScreen.kt:304`、`:298` |
| 抽尺寸来源：气泡圆角 12dp、附件缩略图 8dp、小缩略图 6dp、气泡内 padding 8dp、气泡最大宽 200dp/高 240dp | `feature/conversation/.../ConversationScreen.kt:742`、`:781`、`:796`、`:761`、`:780` |
| 现有头像组件**没有尺寸参数**，内部对号码名硬编码 28dp、对文字名硬编码 37dp，故调用方给的 size 被覆盖 | `core/components/src/main/java/dev/bipinnatus/messaging/core/components/ContactAvatar.kt:59,87,97` |
| 版本实际值（注释与值不符，注释滞后） | `libs.versions.toml:17(agp 9.4.1),26(kotlin 2.4.20),31(ksp 2.3.12),38(hilt 2.60.1),43(hiltNav 1.4.0),52(BOM 2026.09.00),68(lifecycle 2.11.0),72(coil3 3.6.3),81(navigation3 1.2.0),93(androidxCore 1.19.1)` |

---

## 4. 契约（逐字实现，签名不得改动）

### 4.1 `settings.gradle.kts`

在 `include(":core:components")`（现第 49 行）**之后**追加，注释风格对齐上下文：

```kotlin
// Clean-room chat UI primitives (spec 01): avatar / bubble / list row / swipe / composer.
// Tokens live in :core:designsystem; this module holds the components that consume them.
include(":core:chatui")
```

### 4.2 `core/chatui/build.gradle.kts`（新建，完整内容）

```kotlin
// :core:chatui — clean-room chat UI primitives (spec 01 skeleton).
//
// Android configuration (compileSdk 37 / minSdk 26 / Java 17 / lint / Robolectric)
// comes ONLY from the messaging.android.library convention; Compose baseline
// (BOM platform + ui / foundation / material3 / activity-compose) comes ONLY from
// messaging.compose. Do not repeat either here — see phase-0b V1 / T2.4.
//
// Dependency policy: add a project/external dependency only when its first real
// consumer lands in this module (spec 02 avatar, spec 03 bubble, spec 05 composer,
// spec 07 list row + swipe). No :feature:* dependency — feature modules are the
// consumers here.
plugins {
    id("messaging.android.library")
    id("messaging.compose")
}

android {
    namespace = "dev.bipinnatus.messaging.core.chatui"
}

dependencies {
    // Design tokens + theme (spec 01): every dp in this module resolves through
    // :core:designsystem's Messaging* token objects. `api` so that consumers of
    // :core:chatui get the theme and tokens transitively.
    api(project(":core:designsystem"))

    // No further dependencies here on purpose. This skeleton has an empty main
    // source set, so anything added now would be a speculative dependency —
    // coil3-compose arrives with spec 02 (avatar photo loading), material-icons-extended
    // with spec 07 (list-row glyphs), :core:chiptextfield with spec 05 (composer).
    // See docs/spec/README.md.
    testImplementation(libs.junit4)
}
```

> 说明：`api(project(":core:designsystem"))` 用 `api` 是刻意的——feature 模块经
> `:core:chatui` 拿主题与令牌，不该逐个重复声明。若 hygiene 审计要求收严为
> `implementation`，那属于规格外的既有约定冲突，按现状 `api` 实现并在交付报告里指出。
>
> **裁决 R8（C 审计回合后追加）**：本节初稿曾在依赖面写过 `coil3.compose` 与
> `material-icons-extended`，与 2.4 的"不做投机依赖"自相矛盾（本规格 main 源集为空，
> 二者零消费者）。已按 2.4 的原则删除，改由 ②/⑦ 各自引入。`api(:core:designsystem)`
> 保留，因为它在本规格内就有真实消费者（`DesignTokenContractTest` 读的就是它）。

### 4.3 令牌文件 `core/designsystem/src/main/kotlin/dev/bipinnatus/messaging/core/designsystem/Dimens.kt`（新建）

```kotlin
package dev.bipinnatus.messaging.core.designsystem

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 间距刻度。全部 provenance = `current-code`:
 * 除 `none` 外的五档是 feature 模块现存字面量的并集里真正在用的档
 * (4dp = ConversationScreen.kt:243/664/832/887/920, Arrangement.spacedBy(4.dp);
 *  8dp = ConversationScreen.kt:242/761/886/918, 列表行内边距;
 *  12dp = ConversationScreen.kt:742/752(圆角)与 ContactPickerScreen.kt:306(头像到文案);
 *  16dp = ContactPickerScreen.kt:125/136/290/298(页边距与行左内缩),
 *         PeopleAndOptionsScreen.kt:254/270/301, SettingsScreens.kt:142,
 *         BlockedParticipantsScreen.kt:131, MediaPickerPanel.kt:264/371;
 *  24dp = ConversationListScreen.kt:630(侧滑背景内缩))。
 *
 * 新增档位前先看这里能不能复用;能复用就不要开新档。
 */
object MessagingSpacing {
    val none: Dp = 0.dp
    val xs: Dp = 4.dp
    val s: Dp = 8.dp
    val m: Dp = 12.dp
    val l: Dp = 16.dp
    val xl: Dp = 24.dp
}

/**
 * 圆角半径(Dp 形态,供需要非对称圆角的调用点自行组装 Shape,
 * 如气泡聚簇的"内侧小圆角/外侧大圆角")。
 */
object MessagingCorner {
    /** 气泡主体。provenance = `current-code`(ConversationScreen.kt:742/752 的 12.dp)。 */
    val bubble: Dp = 12.dp

    /**
     * 聚簇内部相邻气泡的圆角。provenance = `us`(聚簇分组是规格 ③ 的新行为,
     * 数值 4dp 取"明显小于主体、又不贴成直角"的档;③ 落地后允许视觉微调)。
     */
    val bubbleClustered: Dp = 4.dp

    /** 气泡内附件缩略图。provenance = `current-code`(ConversationScreen.kt:781)。 */
    val attachment: Dp = 8.dp

    /** 更小的行内缩略图。provenance = `current-code`(ConversationScreen.kt:796)。 */
    val thumbnail: Dp = 6.dp

    /**
     * 收件人/附件 chip。provenance = `structure:stream`(chip 高度 32dp 的
     * 全圆角观感来自被参考实现的交互结构,32/2=16 这个数是按我们的 chip 高度推的)。
     */
    val chip: Dp = 16.dp
}

/** 由 [MessagingCorner] 组装的现成 Shape。不要在调用点重新手写 RoundedCornerShape。 */
object MessagingShapes {
    val bubble: Shape = RoundedCornerShape(MessagingCorner.bubble)
    val bubbleClustered: Shape = RoundedCornerShape(MessagingCorner.bubbleClustered)
    val attachment: Shape = RoundedCornerShape(MessagingCorner.attachment)
    val thumbnail: Shape = RoundedCornerShape(MessagingCorner.thumbnail)
    val chip: Shape = RoundedCornerShape(MessagingCorner.chip)
    val avatar: Shape = CircleShape
}

/**
 * 头像尺寸档。数值取各调用点**本意想要**的尺寸,而非现存生效值——
 * 现有头像组件没有尺寸参数,内部把 44/40dp 的请求覆盖成了 28/37dp
 * (ContactAvatar.kt:87,97),这正是规格 ② 要重做它的原因。
 */
object MessagingAvatarSize {
    /** 会话列表行。provenance = `current-code`(ConversationListScreen.kt:662 请求的 44.dp)。 */
    val list: Dp = 44.dp

    /** 选人页行。provenance = `current-code`(ContactPickerScreen.kt:304 的 40.dp)。 */
    val picker: Dp = 40.dp

    /** 会话屏气泡旁。provenance = `us`(取代现存被硬编码的 28dp;③ 落地后微调)。 */
    val bubble: Dp = 28.dp

    /** 参与者详情页。provenance = `us`,规格 ⑥ 的起点值,届时可能再调。 */
    val info: Dp = 96.dp
}

/**
 * 列表行侧滑(reveal-in-place)几何。结构属于规格 ⑦:行内容平移、背景动作层从边缘揭示。
 */
object MessagingSwipe {
    /**
     * 触发阈值。provenance = `current-code` + `m3-default`:
     * 现存 `SwipeThreshold = 56.dp`(ConversationListScreen.kt:107)是死常量,
     * 实际生效的是 m3 默认 positionalThreshold,其值同为 56dp——即观感不变,
     * 但阈值从此由我们掌控。
     */
    val threshold: Dp = 56.dp

    /** 动作图标与行边缘的内缩。provenance = `current-code`(ConversationListScreen.kt:630)。 */
    val backgroundPadding: Dp = 24.dp

    /** 动作图标边长。provenance = `m3-default`(Icon 默认 24dp)。 */
    val iconSize: Dp = 24.dp
}
```

> 上面 KDoc 的** provenance 标注与实际数值必须一致**（审计规则 C9：文档与代码一致性）。
> 若你发现某条 `current-code` 证据行的值与所写数值不符，**不要自行改数值**，停下来在
> 交付报告里指出——那说明证据表错了，需要设计方裁决。

### 4.4 ADR `docs/adr/0005-clean-room-chat-ui-port.md`（新建）

Markdown，结构对齐既有 ADR（先 `cat docs/adr/0004-multi-activity-compose.md` 学格式）。
必须包含：
- **Status / Context / Decision / Consequences** 四段。
- Context：目标仓库 `stream-chat-android-develop` 的 `LICENSE` 是专有源码许可，含
  §2(b) 派生作品限制、§3(c)(d) 禁止分发源码或修改、§4 禁止与开源耦合、§6 禁止将衍生
  信息用于竞品；据此判定**不可取用源码**，只可取用"读代码后用自己的话重述的交互结构结论"。
- Decision：净室流程 = 设计方（A）写规格 → 无上下文实现方（B）按规格实现 → 审计方（C）
  对照规格验收并执行 KDoc 一致性审计；出处记录方式 = commit message 注明"参照 X 交互
  结构自行实现（净室）" + 每份规格尾部 `## Inspiration (clean-room)` 段落只描述行为。
- 明确禁令：不得复制源文件、类名/函数名/常量名、资源名、字符串字面量、注释、包名；
  不得引入对方 Gradle 坐标；不得 vendoring/subtree。
- Consequences：后续视觉细节需自行微调（两套设计语言不同，允许参照 M3/shadcn 规范）；
  代价是不能直接比对源码，回归靠规格里的可测数值。

### 4.5 规格索引 `docs/spec/README.md`（新建）

表格列出本轮 8 份规格与状态（`未开始 / 进行中 / 已实现待审计 / 已审计`），本文件状态填
`已实现待审计`，其余 `未开始`：
① 模块骨架 + 设计令牌（本文件）／② 头像 + AvatarStack／⑦ 会话列表行 + 侧滑 + 列表长按浮层／
③ 气泡操作浮层 + 手势矩阵／⑤ 底部输入区（composer + 附件面板三态 + chips + SIM 选择器）／
④a 通讯录镜像缓存 + A-Z 区段／④b A-Z 索引条／⑥ PeopleAndOptionsScreen。
执行顺序就是这里的排列顺序。每份规格链接 `01-chatui-module-and-design-tokens.md` 这种文件名，
尚未写出的先留空链接占位（写文件名，不创建文件）。

### 4.6 删除占位测试（净室卫生）

删除这两个文件（**整个文件**，不是改包名——内容是 AS 模板垃圾，且 instrumented 那个
断言的 packageName 早已不成立）：
- `core/components/src/test/java/io/getstream/chat/android/compose/ExampleUnitTest.kt`
- `core/components/src/androidTest/java/io/getstream/chat/android/compose/ExampleInstrumentedTest.kt`

删完确认这两个空目录随文件消失（`src/test/java/io/...`、`src/androidTest/java/io/...`
下不应再有任何文件）；若目录残留，用 `git rm` 的等价清理确保 git 状态里不含空目录。

### 4.7 `AGENTS.md` 纠偏

- **Frozen Versions 表**：改成实际值 —— AGP 9.4.1、Gradle wrapper **9.7.1**
  （本条初稿误写 8.13，由实现代理 B 实核 `gradle/wrapper/gradle-wrapper.properties:4` 与
  `./gradlew --version` 纠正）、Kotlin 2.4.20、
  KSP 2.3.12、Hilt 2.60.1、compileSdk 37（+ compileSdkMinor 0，见 convention）、
  Compose BOM 2026.09.00、Lifecycle 2.11.0、androidx.core 1.19.1、coil3 3.6.3、
  paging 3.5.3、navigation3 1.2.0。表下加一句：数值权威来源是 `gradle/libs.versions.toml`
  与 `build-logic/convention/src/main/kotlin/messaging.android.library.gradle.kts`，
  本表只是摘要，两者不一致时**以代码为准**。
- **Module Structure**：在 core 分组加 `:core:chatui  # Clean-room chat UI primitives (avatar/bubble/list/composer)`。
- **Common Gotchas**：追加一条 —— 聊天 UI 的 `dp`/圆角一律走 `:core:designsystem` 的
  `MessagingSpacing / MessagingCorner / MessagingShapes / MessagingAvatarSize / MessagingSwipe`，
  禁止在 `feature/*` 新写裸字面量；每个令牌带 provenance 标注，微调前先确认来源。
- **Common Gotchas 第 2/4 条按现状改写**（裁决 R2，见第 9 节）：原第 2 条"版本被
  AGP/Gradle/Kotlin 兼容性天花板锁死"与原第 4 条"KSP 必须与 Kotlin 逐版本配对
  2.1.21-2.0.2"都已被现状推翻（wrapper 实为 **9.7.1**、ksp 实为独立版本线 **2.3.12**）。
  改成：第 2 条 = 不得随意 bump，且**不要从陈旧注释里读出并不存在的天花板**；
  第 4 条 = KSP 现为独立版本线，不与 Kotlin 逐版本配对，配对关系以 catalog 为准。
- **Module Structure**：在 core 分组加 `:core:chatui  # Clean-room chat UI primitives (avatar/bubble/list/composer)`。
- **"Adding a New Shared Component"小节改写**（裁决 R3）：原小节指示"新共享组件进
  `:core:components`"，与本规格新建 `:core:chatui` 直接冲突。改为：聊天 UI 原语进
  `:core:chatui`，非聊天共享 UI 仍进 `:core:components`；并给 `ContactAvatar.kt` 的
  example 条目补一句**已知缺陷**（无尺寸参数、内部硬编码 28/37dp 覆盖调用方请求），
  注明"不要新增调用点，规格 ② 替换它"。
- **Relevant Docs** 补两条：`docs/spec/README.md`（规格索引与状态）、
  `docs/adr/0005-clean-room-chat-ui-port.md`（净室裁决）。
- 只改这些，不重写 AGENTS.md 其余内容。

### 4.8 `gradle/libs.versions.toml` 注释纠偏

逐个把下列 ref 上方**与实际值矛盾的注释**改写成符合现状的说明（保持原有排版密度，
不要新增/删除条目，**不要改数值**）：
`kotlin`（注释论证 2.1.21 天花板，值已是 2.4.20）、`ksp`（注释说 2.1.21-2.0.2，值 2.3.12）、
`hilt`（注释论证 2.58，值 2.60.1）、`composeBom`（注释论证 2026.06.01，值 2026.09.00）、
`lifecycle`（注释论证 2.10.0，值 2.11.0）、`coil3`（注释说锁 3.1.0，值 3.6.3）、
`navigation3`（注释说锁 1.1.7，值 1.2.0）、`androidxCore`（1.19.1，注释里"1.18 天花板"的
表述需按现状调整）、`okhttp-jvm` 与 `hiltNavigationCompose` 注释中"compileSdk 冻结在 36"
的表述（实际 compileSdk 37）。文件顶部 `Version policy` 段同样把"AGP/Gradle 冻结 8.13.2"
"androidx.core 1.18"两条改对。
追加两处（裁决 R2）：`kotlin-serialization` 行内注释里"需与 Kotlin 2.1.21 兼容"（值 1.7.3，
现配 Kotlin 2.4.20）；`core/designsystem/build.gradle.kts` 头注释里的"compileSdk 36"（实际 37，
convention 声明）。两处同样是**只改注释**。
**改完后数值必须零改动**，核验方法见 7.4（按列切 value 段做逐字节比对，不用 `^+#` 行首过滤
——`coil3` / `kotlin-serialization` 的注释是值行的**行内尾注释**，任何改写都会留下一行
非 `#` 开头的 `+` 行，那种写法在这种行上必然误报）。

---

## 5. 交互与视觉规格

本规格无 UI 行为，无视觉变更。唯一"规格"就是第 4 节的数值表与 provenance。
（数值本身如何被消费，见 ②③⑤⑦。）

---

## 6. 数据与状态流

无。`:core:chatui` 本规格内 main source set 为空（无生产代码），不含任何运行期数据流、
不含 Room/Hilt/网络。这一点是刻意的：骨架先编译通过，组件后填。

---

## 7. 验收测试

### 7.1 新增测试 `core/chatui/src/test/kotlin/dev/bipinnatus/messaging/core/chatui/DesignTokenContractTest.kt`

JVM 单测（不起 Robolectric）。作用：把令牌数值钉成契约，防止后续规格顺手改值而不改文档。
逐条断言（示例形态，`assertEquals(expected.dp, actual)`）：

- `MessagingSpacing` 六档 = 0/4/8/12/16/24
- `MessagingCorner` 五档 = 12/4/8/6/16
- `MessagingAvatarSize` 四档 = 44/40/28/96
- `MessagingSwipe` 三档 = 56/24/24
- `MessagingShapes.bubble` 等 Shape 组装自对应 radius（断言与 `RoundedCornerShape(MessagingCorner.bubble)` 相等）

> 若纯 JVM 单测里 `androidx.compose.ui.unit.Dp` 出现 classpath 问题，退一步用
> `@RunWith(RobolectricTestRunner::class)`（convention 已开 `isIncludeAndroidResources`），
> 并在报告里注明原因。不要为了绕过而把断言改成字符串比较。

### 7.2 构建门（命令逐字执行，退出码必须为 0；**不要用管道接 tail/head**，管道会吞掉退出码）

```bash
./gradlew :core:chatui:testDebugUnitTest
./gradlew :core:designsystem:assembleDebug :core:chatui:assembleDebug
./gradlew assembleDebug
```

（Windows 下若文件锁导致失败，先 `./gradlew --stop` 再重跑。）

### 7.3 净室门

```bash
git grep -n --untracked "io\.getstream\|getstream" -- app core feature build-logic gradle *.kts *.pro
```

必须**零命中**（退出码 1）。`--untracked` 不可省：本流程交付物全程不提交，`core/chatui/**`
与 `Dimens.kt` 都是未跟踪文件，缺这个旗标时门对新建模块**空跑**（规格 ② 第 13 节 R13-9）。

范围裁决（R4）：门禁的作用面是**代码与构建面**——被交付的 APK 里不能带厂商标识符。
`docs/**` **不在**门禁范围内，且不得为了过门禁而脱敏文档：本规格第 3 节与 4.6 必须逐字
写出待删文件的路径，ADR 0005 的 Context 必须可追溯到具体上游仓库，否则法律结论失去依据。
（实现代理一度在 ADR 的禁令条目里引用了该 grep 命令字面量、自造了一处污点，已改；
这类"把门禁命令原文抄进文档"的写法请后续规格规避。）

### 7.4 零视觉变更门（本规格最硬的约束）

```bash
git diff --name-only
git status --short          # 未跟踪的新文件也要逐条判定
```

允许出现的文件只有：
- `settings.gradle.kts`
- `core/chatui/**`（新建）
- `core/designsystem/src/main/kotlin/dev/bipinnatus/messaging/core/designsystem/Dimens.kt`（新建）
- `core/designsystem/build.gradle.kts`（**仅头注释**，R2 追加）
- `docs/adr/0005-clean-room-chat-ui-port.md`、`docs/spec/README.md`、
  `docs/spec/01-chatui-module-and-design-tokens.md`
- `AGENTS.md`
- `gradle/libs.versions.toml`（**仅注释**）
- 被删除的 `core/components/src/{test,androidTest}/java/io/getstream/**`

任何 `feature/**`、`app/**`、`build-logic/**` 出现在 diff 里 = 超纲，回退。

**工作区先于本任务存在的脏改动不属于本规格**（本仓开工时 `git status` 已有
`.idea/*`、`core/mms-protocol/.../MmsConfigKeys.kt`、`feature/conversation/.../MessageActions.kt`、
`proguard.flags` 等改动，且 `git` 配置了 content filter 使工作树洁净性无法在会话开始时采集）。
实现方**不得**替用户回退或提交这些改动，只需在报告里如实列出哪些 diff 行不属于自己。

数值零改动核验（替代原先的 `^+#` 行首过滤代理指标）：

```bash
diff <(git show HEAD:gradle/libs.versions.toml | grep -oE '^[a-zA-Z0-9_-]+ *= *"[^"]*"') \
     <(grep -oE '^[a-zA-Z0-9_-]+ *= *"[^"]*"' gradle/libs.versions.toml)
```

必须**零输出**（所有 `key = "value"` 赋值逐字节全等）。

### 7.5 审计方（C）额外检查项

- C9：`Dimens.kt` 每条 provenance 标注的证据行号与值是否真的对得上（自己打开证据行看）。
- `:core:chatui` 的 build 文件里**没有**重复声明 compileSdk/minSdk/Java/lint/testOptions。
- 没有新增对 `:core:components` / `:core:chiptextfield` / 任何 `:feature:*` 的依赖。
- ADR 0005 未出现任何 Stream 源码片段、类名或资源名。

---

## 8. 未尽事项 / TODO（本规格明确不做，后续规格接手）

| 事项 | 归属 |
|---|---|
| `ChatAvatar` 新组件 + **6 个**头像调用点迁移 + 退役 `ContactAvatar`（尺寸档 `chip = 18dp` 由 ② 追加） | 规格 ②（`02-chat-avatar-and-call-sites.md`） |
| `AvatarStack` 与列表行参与者投影（**解析** `conversations.icon` 里已有的 `messaging://avatar/g?p=…` 协议串，写侧不动；见 ②b §0.2 否掉的三条路） | 规格 ②b（用户 2026-10-21 裁定从 ② 拆出，紧排在 ⑦ 前） |
| 气泡令牌（meta 行间距、聚簇内边距、最大宽 200dp 归令牌） | 规格 ③ |
| composer / 附件面板三态 / SIM 覆盖层 / chip 样式令牌 | 规格 ⑤ |
| A-Z 索引条尺寸 | 规格 ④b |
| 参与者详情页尺寸 | 规格 ⑥ |
| `MessagingSpacing` 收敛 feature 内现存裸字面量 | 随 ②③⑤⑦ 各自触碰时顺带 |
| `:core:components` 的 `build.gradle.kts` 里 `minSdk = 24` 覆盖（违反 convention 单点声明，且与 26 冲突）+ 那段被注释掉的 `compileSdk` 死代码 | 留给 hygiene 票，本规格不动（改了会动到既有模块配置面） |
| `.idea/` tracked 与 `.gitignore` 矛盾 | 用户裁决 |
| `:core:chatui` 是否需要 `api` → `implementation` 的收严 | C 审计后由设计方裁决 |

---

## 9. 实现回合后的裁决记录（设计方 2026-10-21 定稿，审计以本节为准）

实现代理 B 交付后就 5 项冲突做出裁决，均已回写进上面的契约与门禁：

| # | 冲突 | 裁决 |
|---|---|---|
| R1 | 4.3 里 `16dp` 的一条 provenance 证据 `ConversationScreen.kt:254` 是**规格写错**（该行实为 `return@items`，且全文件零个 `16.dp`）。 | 规格与代码证据行改为真实的 16dp 调用点（ContactPickerScreen / PeopleAndOptionsScreen / SettingsScreens / BlockedParticipantsScreen / MediaPickerPanel）。数值 16.dp 不变。同时把 `MessagingSpacing` KDoc 的"这四个档位"改成"除 `none` 外的五档"（原文与六个 `val` 自相矛盾）。 |
| R2 | 4.7 枚举的 "Gradle wrapper 8.13" 与实际不符（wrapper 实为 **9.7.1**，`./gradlew --version` 内嵌 Kotlin 2.4.0）；连带使 toml 里"Gradle 8.13 内嵌 Kotlin 2.0.21 天花板"整条论证、AGENTS gotcha #2/#4 失效。 | 以实际值为权威；AGENTS.md 表与 gotcha 改写、toml 注释按此重写。**本条同时推翻了会话中"Gradle 8.13 属用户冻结"的旧前提**——冻结面应收敛到 AGP/KSP/Hilt/compileSdk 等仍有约束力的条目。 |
| R3 | 4.7 之后 AGENTS.md 仍留一节"新共享组件进 `:core:components`"，与新建 `:core:chatui` 冲突。 | 授权改写该小节（聊天原语进 chatui、非聊天进 components、给 `ContactAvatar` 标已知缺陷）。属于 4.7"只改这些"的必要扩面。 |
| C | 4.8 要求改写 `coil3` 的行内注释，与 7.4 原本的 `^+#` 代理指标互斥（改行内注释必然留下一行非 `#` 的 `+`）。 | 采纳 B 的实现（只改注释、数值字节不动），把 7.4 的核验换成**按列切 value 段的逐字节 diff**。代理指标作废。 |
| D | 7.3 净室门一旦把 `docs/spec/01-*.md` 提交就会命中其自身文字。 | 门禁范围收到代码与构建面（`app core feature build-logic gradle *.kts *.pro`）；`docs/**` 明确豁免，**不为过门禁而脱敏文档**。 |
| G | ADR 0005 的 Context 写了上游仓库名以保留法律可追溯性，而 7.5 说 ADR"未出现任何 Stream …名"。 | 保留仓库名。7.5 的从严对象是**源码片段、类名、资源名、包名**，不是被拒copy的上游标识；删掉它反而让许可证结论失去出处。 |

### 9.1 本回合浮出的两条既有事实（影响后续规格，不属本规格修复面）

1. **`:feature:conversation` 已有 `PeopleAndOptionsScreen.kt`（339 行）+ `PeopleAndOptionsViewModel.kt`（130 行）。**
   规格 ⑥ 的前提由"新建该页"更正为"按净室设计重写既有页"。
2. **`ConversationScreen.kt:546-547` 的既有 KDoc（源自 commit `99f9c85d`，S7a.5 P-B）写着**
   消息操作曾经用过 ModalBottomSheet，因为"与系统长按复制冲突、且无法支持多选"而被否掉，
   改成长按直接进多选态 + 多选顶栏。
   **用户 2026-10-21 裁定：这与本轮设计不构成冲突，规格 ③ 不需要为它做兼容论证。**
   理由：那条裁决的作用面是**会话页**（当前该页根本没有 bottomsheet），本轮用
   ModalBottomSheet 的是**会话列表页**，两个页面不构成同一处的推翻关系；旧实现真正的问题
   是"sheet 被当成万能入口、点什么都弹"，而不是 sheet 这种形态本身。
   因此后续规格按本轮裁定直接执行：
   - **③ 会话页**：长按气泡 → 自带 `SelectionContainer` 的操作浮层（浮层内文本可按住自由
     复制，内含多选入口）；tap 行为维持现状；多选态下"禁用 `SelectionContainer`、tap 归
     toggle"的既有约束保留。
   - **⑦ 列表页**：长按行 → ModalBottomSheet，首项"多选"接入既有多选流程。

### 9.2 审计回合后的裁决（C 报出的规格侧缺陷，2026-10-21）

| # | C 报出的缺陷 | 裁决 |
|---|---|---|
| R8 | §2.4 的"不做投机依赖"与 §4.2 要求逐字实现的 `coil3.compose` + `material-icons-extended` 矛盾（main 源集为空 → 零消费者）。 | **改契约、不改原则**：两个依赖从 §4.2 与交付文件里删除，由 ②/⑦ 各自引入（见 4.2 的 R8 说明）。`api(:core:designsystem)` 保留——它在本规格内已有真实消费者（契约测试）。 |
| R9 | §7.1 的 `assertEquals(RoundedCornerShape(MessagingCorner.bubble), MessagingShapes.bubble)` 是**恒真式**：令牌值 12dp 时，与手写 `RoundedCornerShape(12.dp)` 无法区分，所以"Shapes 必须组装自 Corner、不得重写死字面量"这条 §7.5 要求测不出来。 | **接受现状并记录为已知测试盲区**，不返工。后续规格禁止再写这类"两侧表达式必然相等"的断言；需要证明"组装自令牌"时，改用对 `Shape` 求 `createOutline(size, density)` 后比较 metrics，或让两侧数值刻意不同才成立的断言。该不变量本轮由人读代码保证（C 已读，PASS）。 |
| R10 | §4.8 点名要改 `androidxCore` 的"1.18 天花板"表述，但该 ref 的行内注释在 HEAD 就已与现状一致，无可改内容。 | 该子项标记为**已由文件顶部 Version-policy 段覆盖**（`:10-11` 已改对）。后续审计不得据此判漏做。 |
| R11 | `docs/adr/0005` 缺 `## 考虑过的替代方案`（0003/0004 都有），§4.4 只要求四段故未判 FAIL。 | 补齐该节：直接依赖 / vendoring / 只读文档不读源码 三条否决理由，外加一条**诚实记录**——"是否存在宽松许可且行为覆盖度匹配的替代实现"本轮**未穷尽评估**，后续若引入外部参照必须先过同一道许可门。 |
| R12 | `MessagingSwipe.threshold` 与 `iconSize` 的 `m3-default` 值（positionalThreshold 56dp、Icon 24dp）在仓库内无源码可核。 | 记录为**外部默认值**：实现方 B 通过反编译 `material3-android:1.4.0` 的 `SwipeToDismissBoxDefaults`（lambda 体内 `bipush 56` → `Dp.constructor-impl`）验证过 56dp 一说；审计方 C 未独立复现，故按"仓库内无法核实、但标注为 `m3-default` 而非伪造代码引用"处理，不视为幻觉证据。若后续要把它变成可复核事实，应在 ⑦ 落地时用运行时断言取代注释。 |

### 9.3 交付门复跑结果（设计方本人执行，非转述实现方）

```
git grep -n "io\.getstream\|getstream" -- app core feature build-logic gradle '*.kts' '*.pro'  → 退出码 1（零命中）
toml value diff（7.4）→ 退出码 0（零输出，44 条 value 全等）
./gradlew :core:chatui:testDebugUnitTest :core:designsystem:assembleDebug → BUILD SUCCESSFUL（exit 0）
./gradlew assembleDebug → BUILD SUCCESSFUL（exit 0）
```

另记三条事实：
- **上面那条净室门的写法有缺陷**（规格 ② 第 13 节 R13-9 发现）：`git grep` 不搜未跟踪文件，
  而 `:core:chatui` 与本规格新建的 `Dimens.kt` 当时都还没提交，所以那条命令对**新建文件是空跑**。
  结论本身没被推翻——设计方 2026-10-21 用 `git grep -n --untracked` 亲自复跑，仍然零命中
  （exit 1）。7.3 的命令已就地补上 `--untracked`。
- `feature/conversation/.../MessageActions.kt:44` 那行先于本任务存在的改动，经 C 定位为
  一行**未使用 import** `java.nio.charset.CharsetDecoder`（全文件仅此一处引用）；
  不属于本规格，留给用户处置。
- `:core:chatui` 的 `src/main` 目录**本就不存在**（规格 §6 要求 main 源集为空，硬证据是
  `:core:chatui:compileDebugKotlin NO-SOURCE`）。实现方的改动清单把这条写成"新增 src/main"
  属于列表措辞粗糙，不构成虚报。

### 9.4 写规格 ② 时对本规格的四处修订（设计方 2026-10-21，不返工 ① 的已审计实现）

| # | 浮出的事实 | 对本规格的影响 |
|---|---|---|
| S1 | 头像调用点是 **6 处**不是 §8 原写的 5 处：`ConversationPickerScreen.kt:119-123`（44dp）此前未被登记。 | §8 表行已改。`02-*.md` 第 7 节按 6 处逐条给行号。 |
| S2 | §7.1 写的"`MessagingAvatarSize` 四档 = 44/40/28/96"在 ① 的验收时点成立，但 18dp 的 chip 头像档此前不在令牌面。 | ① 的实现与契约测试**不返工**；`chip = 18.dp` 由 ② 追加，契约测试同步为五档（`02-*.md` 第 6、9.1 节）。后续审计以"① 四档 + ② 加一档"为真值，不按四档判 ② 漏做。 |
| S3 | §4.3 头像块 KDoc 的证据行引用 `ContactAvatar.kt:87,97`，而 ② 会**删除该文件** → 行号悬空，直接撞 C9。 | ② 的 §6.1 给出整块 KDoc 的替换文本（改引迁移后的真实调用点行号）。这是 ① 的 KDoc 被 ① 自己 §8 表里那句"数值改动必须同步更新 provenance"预告过的必然后果，记录在此以免被读成"② 擅自改 ① 的文件"。 |
| S4 | `Icons.Filled.AccountCircle`（core 集字形）在 `:core:chatui` 的编译面**取不到**：material3 1.4.0 不再传递 `androidx.compose.material:material-icons-core`。实测 `./gradlew -q :core:chatui:dependencies --configuration debugCompileClasspath \| grep -c material-icons` → `0`。 | ① 的 R8"依赖留给各自票"因此被验证为**正确**而非遗漏：② 必须自带一条 `material-icons-core`（BOM-managed 无版本 alias），⑦ 仍自带 `material-icons-extended`。① 的 chatui build 文件不缺东西。 |

---

## Inspiration (clean-room)

本规格未使用任何被参考实现的源码或标识符。被借鉴的仅限一条工程实践：把重复出现的
静态尺寸集中成带来源标注的令牌对象，使后续视觉微调有一个单点。数值来源见第 4.3 节
每条 provenance（`current-code` 抽自本工程既有代码，`m3-default` 取 Material 3 组件
出厂默认，`us` 为本工程自定决策，`structure:stream` 表示"该数由我们自己的组件尺寸推得，
仅交互结构参照外部实现的公开行为描述"）。
