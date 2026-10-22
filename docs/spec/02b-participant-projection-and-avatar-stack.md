# 规格 ②b：列表行参与者投影 + `AvatarStack`

> 票面状态：**待实现**（A 写票 2026-10-22；实现方 B；审计方 C）。
> 前置：规格 ①（模块骨架 + 令牌）、规格 ②（`ChatAvatar` + 6 调用点迁移，已审计收口）。
> 排期：用户 2026-10-21 裁定从 ② 拆出，**紧排在 ⑦ 前**（⑦ 要接管这一行的交互状态机，
> 必须先把这一行的头像形态定下来）。
> 本票同样**不提交**：交付物是工作树，提交由用户另行裁决。

---

## 0. 本票为什么存在，以及它**不是**什么

0.1 本票要修的缺陷是具体的：**群聊会话行只有一个头像盘，显示的是会话名（"Alice, Bob, Carol"）
的首字母**，而不是参与者。根因在读取端：`ConversationListScreen.kt` 把 `icon` 列整串直接当
Coil 的 model 传下去，而群聊那一列是 `messaging://avatar/g?p=…` 协议串，Coil 无 provider 可解析
→ 必落 `ChatAvatar` 的兜底分支。

0.2 **本票不是"给会话列表加参与者读模型"**。写票前评估过三条路（记录在 §4 D1）：

| 路线 | 结论 |
|---|---|
| 逐行订阅 `observeConversationParticipantRows(conversationId)` | **否**：查询数 = 可见行数，且 `LazyColumn` 回收即重订阅；头像栈会后于行到达 |
| 按页内 conversationId 批量取参与者（`@Relation` / paging item-lookup） | **否**：比逐行订阅好，但仍需新查询 + 新映射 + DTO 扩字段 |
| 同步期把参与者投影成类型化列 | **否**：schema 迁移 + 全量回填 + 每个 participants 写入点都要重算（④a 会再翻一倍） |
| **解析 `icon` 列里已有的协议串** | **是**：成员集合**早已在这一个字符串里**，且已经透到 UI（§3 E1–E5） |

第三条与第一条被否的共同理由：它们在解决一个**不存在的数据缺口**。`icon` 列是
`conversation_list_view` 的直出列（无 JOIN），群聊行里它本身就是「≤4 位成员的头像 URI 列表」。

0.3 本票也**不引入 Coil 自定义 `Fetcher`**（§4 D2 给了否决理由，包括一条实测：全仓现在没有任何
自定义 ImageLoader 装配点）。

---

## 1. 目标 / 非目标

**目标**
1. `:core:domain` 新增头像协议解析面：`AvatarTile` + 纯函数 `avatarTilesOf(icon, fallbackName)`，
   把 `icon` 串解析成 1..N 位成员的 `(name, photoUri)`。**总数性**：输入任意字符串都不得抛，
   返回值恒非空（§5.3）。
2. `:core:chatui` 新增 `AvatarStack` 原语：叠层显示，**外框恒等于传入的 `size`**（不变式见 §6.2），
   每位成员仍由 `ChatAvatar` 渲染（不新写渲染器），超出 `maxLayers` 者以 `+N` 徽标表达。
3. `:core:designsystem` 追加 `MessagingAvatarStack` 令牌（§7）。
4. 会话行族 **2 个**调用点从 `ChatAvatar(photoUri = icon)` 改为 `AvatarStack`（§8）。
5. 三层测试：`:core:domain` 纯 JVM 解析表、`:core:chatui` Robolectric 几何不变式、
   `:core:data` **往返测试**（用真 `android.net.Uri.Builder` 造串喂解析器）。

**非目标**（§13 展开）
- 不改写侧（`SyncConversationOrchestrator.createAvatarUri` 发的信息是对的）。
- 不动通知面 / Glance 小部件 / `BugleNotifications.getThumbnailUri` 的群聊分支。
- 不改 schema、不加 DAO 查询、不给 `ConversationListItem` 加字段、不改任何 `build.gradle.kts`。
- 不做 ⑦ 的侧滑/多选（②b 交付后 ⑦ 才开工）。

---

## 2. ①② 已建立、本票不得违反的契约

| # | 契约 | 出处 |
|---|---|---|
| P1 | `:core:domain` 是**零 Android** 模块（`kotlin("jvm")`，main classpath 只有 coroutines + paging-common） | `core/domain/build.gradle.kts:3-12` |
| P2 | 依赖按需声明：只有出现**第一个真实消费者**才加 | `core/chatui/build.gradle.kts:8-11` 注释、① 裁决 R8 |
| P3 | 聊天 UI 的每一个 dp 都过 `:core:designsystem` 令牌；`feature/*` 与 `core/chatui` 内不得出现裸 `.dp` | AGENTS.md gotcha 7、① §7.3 门 |
| P4 | `ChatAvatar(size = …)` **无默认值**；调用点的 `modifier` **不得携带尺寸** | ② §5、`ChatAvatar.kt` KDoc |
| P5 | KDoc 里的 provenance 证据必须是**可 grep 锚**（字面片段 + 文件名），**不得是行号** | ② R13-3、`Dimens.kt` 文件头、AGENTS.md gotcha 7 |
| P6 | 净室：不得出现上游包名/类名/资源名/字符串字面量/Gradle 坐标，不得 vendoring | ADR 0005 |
| P7 | feature 只依赖 `:core:*`，禁止 feature→feature | hygiene T2.2 |

> **P6 的适用边界要说清**：`messaging://avatar/…` 这套协议**不是** Stream 的东西，是本仓
> 自己的 LineageOS/AOSP 血统产物，且**写侧在我们手里**（§3 E3 就是我们自己发的串）。
> 读它不构成净室问题；但**不得** `import com.android.messaging.util.AvatarUriUtil`——它在
> `:app`（根 `src/` 被 `app/build.gradle.kts:34,40` 编进 `:app`），`:core:*` 反向依赖是禁止的（P7 同源规则）。
> 解析必须**重写**在 `:core:domain`。

---

## 3. 证据表（写票时实测；每条都给了核验命令）

**E1 — `icon` 是视图的直出列，不经 JOIN**
```
"conversations.icon as icon, " +
```
`core/data/src/main/kotlin/dev/bipinnatus/messaging/core/data/db/LegacySchemaSql.kt`
核验：`git grep -nF "conversations.icon as icon" -- core/data`

**E2 — 视图实体与域模型都已承载它**
`ConversationListView.kt`：`@ColumnInfo(name = "icon") val icon: String? = null`
`ConversationListMapper.kt`：`icon = icon,                    // bind :80`
`ConversationListItem.kt`：`val icon: String? = null`
核验：`git grep -nF 'name = "icon"' -- core/data/src/main/kotlin/dev/bipinnatus/messaging/core/data/view`

**E3 — 写侧发的是**完整协议**，群聊成员逐个内嵌**
`SyncConversationOrchestrator.kt` 的 `createAvatarUri`（同文件 `fillParticipantData` 里
`values.put("icon", createAvatarUri(participants).toString())`）：
```kotlin
        if (participants.size == 1) return individual(participants[0])
        // joinAvatarUriToGroup(:114-136):最多 4 个参与者 uri 拼 g 型。
        val builder = Uri.Builder().scheme("messaging").authority("avatar").appendPath("g")
        for (p in participants.take(MAX_GROUP_PARTICIPANTS)) {
            builder.appendQueryParameter("p", individual(p).toString())
        }
```
`individual()` 的成员形态三分支（同文件）：
```kotlin
                photo != null && photo.scheme != "android.resource" -> photo   // 裸照片 uri
                    .appendPath("l") + .appendQueryParameter("n", name) + .appendQueryParameter("i", p.lookupKey ?: name)
                    .appendPath("d") + .appendQueryParameter("i", p.normalizedDestination ?: "")
```
核验：`git grep -nF 'builder.appendQueryParameter("p", individual(p).toString())' -- core/data`
核验：`git grep -nF '.appendPath("g")' -- core/data/src/main/kotlin/dev/bipinnatus/messaging/core/data/sync`

**E3a — 成员集合**不含 self**，且 `participant_count` 与它同源**
`createConversationInTransaction`：`values.put("participant_count", participants.size)` 与
`fillParticipantData(values, participants)` 用的是同一个 `participants` 入参，而 self 走独立的
`selfId` 形参（`values.put("current_self_id", selfId.toString())`）。
域侧口径一致：`ConversationListItem` 的 `participantCount` KDoc = "参与者数(不含 self)"，
`isGroup` = `participantCount > 1`。
→ **§6.4 的徽标算术因此是精确的**，不是近似。
核验：`git grep -nF 'values.put("participant_count", participants.size)' -- core/data`

**E4 — 缺陷现状：整个协议串被当成照片 URI**
```kotlin
                        ChatAvatar(
                            name = item.name,
                            photoUri = item.icon,
                            size = MessagingAvatarSize.list,
                        )
```
`feature/conversationlist/.../ConversationListScreen.kt`（另一处同形：`ConversationPickerScreen.kt`
的 `photoUri = row.icon`）。
核验：`git grep -nF 'photoUri = item.icon' -- feature` 与 `git grep -nF 'photoUri = row.icon' -- feature`

**E5 — 存量库里 `g` 串不会被任何迁移改写**
`BugleDatabase.kt` 的 `MIGRATION_3_4` 回填条件三重合取，其中
```
                        "WHERE (SELECT COUNT(*) FROM conversation_participants cp2 " +
                        "WHERE cp2.conversation_id = conversations._id) = 1 " +
```
`= 1` 明确把群发排除；`IconBackfillMigrationTest` 用
`insertConversation(5, "messaging://avatar/g?p=a&p=b")` + 两位都有照片的参与者，断言
`assertEquals("messaging://avatar/g?p=a&p=b", iconOf(5))` 锁死了这一语义。
→ 解析器**必须**假定 `g` 串是长期存在的存量形态，不能指望迁移救场。
核验：`git grep -nF "messaging://avatar/g?p=a&p=b" -- core/data/src/test`

**E6 — 现代侧今天**没有任何**地方解析过这个协议**
`getQueryParameter` / `getQueryParameters` 在 `core/**`、`feature/**` 生产代码 **0 命中**；
唯一"懂协议"的现代代码是 E3 的写侧（只写不读），其 KDoc 自陈：
```
     * Bug 修复(列表头像恒 fallback):此前照片分支缺失,有照片的联系人也只写 tile uri,
     * 而现代渲染面(Coil 头像加载 / Glance widget)解析不了 messaging:// tile 协议
```
核验：`git grep -n --untracked "getQueryParameter" -- core feature ':!:**/build/**'` → **exit 1**

**E7 — 已有的两个位图消费面各自怎么处理群聊（本票不动，仅供后续票参考）**
- 通知：`app/src/main/kotlin/com/android/messaging/util/NotificationImages.kt` 的分支判据只有
  `TYPE_LOCAL_RESOURCE_URI` 与 `TYPE_LETTER_TILE_URI`，**无 `g` 分支** → 群聊落
  `renderDefaultAvatar(…, AvatarUriUtil.getIdentifier(generatedUri))`，而 `g` 串无 `i` 参数
  → identifier 为 null → 纯色底 + 人像字形。
  核验：`git grep -n --untracked "TYPE_GROUP_URI" -- app/src/main` → **exit 1**
- Glance：`GlanceConversationListWidget.kt` 的 `loadAvatar` 用
  `context.contentResolver.openInputStream(photoUri.toUri())`，`messaging://` 无 provider → null
  → 走它自绘的兜底盘（硬编码 36.dp / 18.dp / `Color(0xFFD7E3F9)`）。
  核验：`git grep -nF "openInputStream(photoUri.toUri())" -- feature/widgets`

**E8 — `ListItem` 的 leading 槽不约束尺寸**
`core/components/src/main/java/dev/bipinnatus/messaging/core/components/ListItem.kt` 的
`leadingContent: @Composable (() -> Unit)? = null` 原样转发 M3 `ListItem`，无 size/width/height
参数、无 modifier 注入 → **`AvatarStack` 的外框宽度就是这一行的头像宽度**，改它不影响行几何。
核验：`git grep -nF "leadingContent: @Composable (() -> Unit)? = null" -- core/components`

**E9 — `:core:chatui` 今天的依赖面**（本票要求**零新增**）
`core/chatui/build.gradle.kts`：`api(project(":core:designsystem"))`、`implementation(libs.coil3.compose)`、
`implementation(libs.androidx.compose.material.icons.core)` + 三个 test 依赖。无 `:core:domain`。

---

## 4. 决定

**D1 — 采用"解析 `icon` 协议 + 各渲染面自绘"，不做数据层改动。**
理由即 §0.2 + E1/E2/E5/E6。数据缺口不存在，缺的是解码器。

**D2 — 不引入 Coil 自定义 `Fetcher`。**
四条实测代价：
1. **双渲染器**：`ChatAvatar.kt` 的 `InitialsDisc`（Compose `Canvas` + `BlendMode.Clear` +
   `LETTER_RATIO`）要在 `android.graphics` 上再写一遍。本仓**已经**因此有了两份兜底渲染：
   `NotificationImages.renderLetterTile` 用 `Locale.getDefault()` 大写 + `sans-serif-medium` +
   `R.array.letter_tile_colors` 哈希取色，而 `ChatAvatar` 用 locale 无关的 `uppercase()` +
   `bodyMedium` + `colorScheme.primary`。再叠一份只会加重。
2. **主题掉线**：`Fetcher` 里没有 `MaterialTheme`，圆盘色只能取协议自带的哈希色 →
   ① 的令牌/主题契约在这条路上失效。
3. **断言面归零**：② 建立的 `assertWidthIsEqualTo` + 外框度量断言对一张 bitmap 无从下手。
4. **第一处 ImageLoader 装配**：全仓 `components {` / `ImageLoader.Builder` /
   `setSingletonImageLoaderFactory` **0 命中**（`NotificationImages` 只用 `SingletonImageLoader.get`），
   而协议解析器 `AvatarUriUtil` 在 `:app`，`:core:*` import 不到 → Fetcher 只能落 `:app`，
   等于把头像协议的解释权关进被绞杀的那一侧。
核验：`git grep -n --untracked -e "components {" -e "ImageLoader.Builder" -e "setSingletonImageLoaderFactory" -- . ':!:**/build/**'` → **exit 1**

**D3 — 解析面落 `:core:domain`，且**不得使用 `android.net.Uri` / `java.net.URLDecoder`**。**
- 落 domain 的理由：它是唯一被所有消费面（`:core:data`、`:app`、`feature/*`、`feature:widgets`）
  共同依赖的模块——E7 那两个位图面将来复用同一解析器时**零新增模块依赖**。
- P1 红线：`android.net.Uri` 在纯 JVM 不可用。
- **禁用 `java.net.URLDecoder` 是硬规定**：它按 *form* 编码语义把 `+` 解成空格，而头像协议的值里
  `+` 是号码的合法组成（E5 测试数据 `messaging://avatar/d?i=%2B861000` 就是这个形态）。
  必须手写 `%XX` 十六进制解码，`+` 保持字面量。
- 解码**永不抛**：遇到非法 `%` 序列时保留原字节继续（见 §5.4 R-P3）。

**D4 — `:core:chatui` 不新增 `:core:domain` 依赖**（P2）。
`AvatarStack` 的入参类型是本模块自己的 `ChatAvatarSpec(name, photoUri)`——它就是 `ChatAvatar`
已有的两个形参的形状，属于**原语自己的词汇**，不是域概念。映射一行发生在调用点：
`AvatarTile -> ChatAvatarSpec`。
**已知代价（明确接受）**：两个 4 行的数据类形状相同。换来的是 chatui 保持"只认形状、不认读模型"，
且 ③⑤⑦ 往 chatui 里加原语时不必拖 domain 进来。
核验门见 §11 G3。

**D5 — `AvatarStack` 外框恒等于 `size`；单层时**直接委托** `ChatAvatar(size = size)`。**
这条同时保住两件事：1:1 行的头像**像素级不变**（② 的视觉基线），以及行的 leading 槽宽度不变
（E8），⑦ 的侧滑几何不必重新谈。

**D6 — 叠层上限 `maxLayers = 3`，超出者以 `+N` 徽标表达。**
4 层在 44dp 外框里只剩 17dp 的盘，首字母不可读；3 层（27.3dp）+ 徽标仍可读。
`N` 用 `participantCount`（真实他人总数，E3a）算，**不是**用协议里的 `p=` 条数算——后者被写侧
`take(MAX_GROUP_PARTICIPANTS)` 截到 4，会低报。

**D7 — 徽标不是 `AvatarTile`，由 `AvatarStack` 自己画。**
它表达的是"人数"，不是某个人的身份；给它一个 tile 位置会让人以为那是某位成员。

**D8 — 本票不碰写侧，包括不改成 `r?m=<照片>&f=<兜底>` 形态。**
诱惑是真实的：`individual()` 在成员有照片时**丢掉**了它刚算出的 tile（E3 的 `-> photo` 分支），
于是照片成员在 `icon` 列里**没有姓名、也没有兜底**——协议本有 `r?m=&f=` 表达这对信息
（`AvatarUriUtil.fromLocalResourceWithFallback`），legacy 用过，我们的写侧不用。
**否决理由（实测）**：`icon` 的消费面不只我们一个。Glance 的 `loadAvatar`（E7）只会
`openInputStream`，把它喂 `messaging://avatar/r?m=…` 会让**今天能显示照片的 1:1 行**退化成
首字母盘——那是回归。通知面反而会因为有了 `r` 而变好，但不能拿一个面的改善换另一个面的回归。
→ 记为 §13 后续项，前置条件是"Glance 也接上 §5 的解析器"。

**D9 — 层序：`p=` 的顺序即显示顺序，index 0 画在**最上层**且最靠左。**
写侧顺序 = 参与者入库顺序（`ORDER BY p._id` 语义的同一份列表），首位通常是主回复对象；
不重叠方向反转、不加随机。

**D10 — 无障碍：徽标文本**有**语义，层盘**无**语义。**
`+N` 是信息（TalkBack 应读）；每层盘与 ② 的三条分支同理——旁边就是姓名文本，加标签会重复朗读。
所以 `AvatarStack` 的层不做 `contentDescription`，徽标就是一个普通 `Text`。

**D11 — 测试 tag 由 `AvatarStack` 内部提供**（`chat_avatar_stack_layer_<i>` / `chat_avatar_stack_badge`）。
这是 ② 那条"tag 归调用点"契约的**唯一例外**，理由：N 个内部子节点调用点无法命名。
tag 不进生产语义、不影响布局。

---

## 5. 解析器契约（`:core:domain`）

### 5.1 文件与声明顺序

新建 `core/domain/src/main/kotlin/dev/bipinnatus/messaging/core/domain/AvatarTile.kt`，
声明顺序**固定**（② §5.5 同款约束，便于逐段核对）：

```
AvatarTile (data class)
  → avatarTilesOf(icon: String?, fallbackName: String?): List<AvatarTile>   // 公开入口
    → membersOf(icon: String, fallbackName: String?): List<AvatarTile>       // private，协议分派
      → memberOf(raw: String): AvatarTile                                    // private，成员级
        → tileNameOf(query: String): String?                                 // private
          → percentDecode(value: String): String                             // private
            → valuesOf(query: String, key: String): List<String>              // private（R15-6 补入）
              → 类型段 / 参数名 / 分隔符常量（**不含** QUERY_PARAMETER_I，见 R15-12）
```

> `percentDecode` 内部需要「十六进制位值」和「转义字节游程收尾」两段动作，它们是实现为**局部函数**
> 的（`hexValueOf` / `flushPendingRun`），不占顶层声明名额（R15-6）。

### 5.2 类型

```kotlin
/**
 * 头像协议 `icon` 串解析出的**一位**成员形状。
 * name = 首字母兜底该用的显示名（可为 null）；photoUri = 该交给图片加载器的串（可为 null）。
 * 二者可同时为 null（= 无照片无姓名的成员，渲染成人像字形）。
 */
data class AvatarTile(
    val name: String?,
    val photoUri: String?,
)
```

**不得**给 `AvatarTile` 加第三字段（如 identifier / colorIndex）：解析器的职责到
"Coil 要加载什么 + 兜底显示什么"为止，别的都是投机字段。

### 5.3 入口契约（总数性）

`fun avatarTilesOf(icon: String?, fallbackName: String?): List<AvatarTile>`

| 前提 | 返回 |
|---|---|
| 恒成立 | 返回值**长度 ≥ 1**，任何输入都不抛、不返回 null |
| `icon == null` 或 `isBlank()` | `[(fallbackName, null)]` —— 与今天的行为逐像素等价 |
| 非 `messaging://avatar/…` 开头 | `[(fallbackName, icon)]` —— 裸照片 uri（1:1 的主形态，E3/E5） |
| `messaging://avatar/g?...` | 按 `p` 参数顺序逐个解析（§5.4）；`fallbackName` **不参与** |
| 其它 `messaging://avatar/<type>` | 按 §5.4 表逐型解析 |

> **前缀判定必须是 `messaging://avatar/`**（scheme + authority + 路径分隔），不是只判
> `messaging://`：协议串的解析全部依赖 authority 之后的第一段路径（`g`/`l`/`d`/`r`/`b`）。
> 只判 scheme 会把"第三方 `messaging:` scheme"当协议处理，静默丢照片。

### 5.4 协议形态表（解析器的完整用例，测试须逐行覆盖）

设 `AV = "messaging://avatar"`。

| # | 输入 | 输出 | 说明 |
|---|---|---|---|
| T1 | `<null>` / `""` / `"   "` | `[(fallbackName, null)]` | 与今天等价 |
| T2 | `content://com.android.contacts/contacts/photo/9` | `[(fallbackName, 原串)]` | 1:1 主形态（E3 的 `-> photo` + E5 迁移回填） |
| T3 | `$AV/l?n=Alice&i=alice-key` | `[(name="Alice", photoUri=null)]` | `n` 参数；`i` **不解析**（首字母由 `n` 出） |
| T4 | `$AV/d?i=%2B8613800001111` | `[(name=null, photoUri=null)]` | 无姓名无照片 → 人像字形。`i` 不参与渲染（见下注） |
| T5 | `$AV/r?m=<照片>&f=$AV/l?n=Bob&i=b` | `[(name="Bob", photoUri=<照片>)]` | legacy 包装形态：`m` 是照片，`f` 是兜底；`f` 为 `d` 型时 `name=null` |
| T6 | `$AV/r?m=<照片>`（无 `f`） | `[(name=null, photoUri=<照片>)]` | `f` 缺失不臆造 `fallbackName`（成员级语义） |
| T7 | `$AV/g?p=<T2>&p=<T3>` | `[(name=null, photoUri=<T2 的原串>), (name="Alice", photoUri=null)]` | **主用例**；每个 `p` 的值是**percent-encoded 的整串**，须先解码再递归一次**成员级**解析。**R15-2**：群聊成员的身份只由成员串自己给出，`fallbackName` 一律不参与（会话名 "Alice, Bob" 不属于某一位成员） |
| T8 | `$AV/g`（无 `p`）/ `$AV/g?p=`（空值） | `[(fallbackName, null)]` | 退化群聊：不能返回空列表（§5.3 恒 ≥1） |
| T9 | `$AV/g?p=<成员>&p=<成员>&p=<成员>&p=<成员>&p=<成员>`（5 条） | 5 条全返回 | **解析器不截断**；截断是 UI 的 `maxLayers`（D6） |
| T10 | `$AV/b` | `[(null, null)]` | 默认背景盘（协议里的"无身份"） |
| T11 | `$AV/s?i=1&c=-12345&s=true&g=false` | `[(null, null)]` | SIM 选择器形态；`conversations.icon` 不该有，落"无身份"而不是当照片试 |
| T12 | `$AV/g?p=$AV%2Fg%3Fp%3Dx`（群聊套群聊） | 该成员 → `[(null, null)]` | **只递归一层**：解码后的值仍是 `g` 型时**不得**再进去（写侧不会产生，防御性；`AvatarUriUtil` 的旧断言同为"成员不得是群聊 uri"） |
| T13 | `$AV/l?n=Alice%20Smith&i=a`（名含空格） | `[(name="Alice Smith", null)]` | `%20` 必须还原 |
| T14 | `$AV/l?n=A%26B&i=a`（名含 `&`） | `[(name="A&B", null)]` | 外层按 `&` 切分**之前**，内层的 `&` 是编码态；见 §5.6 |
| T15 | `$AV/l?n=%ZZ`（非法转义） | `[(name="%ZZ", null)]` | R-P3：非法 `%` 序列原样保留，不抛 |
| T16 | `messaging://other/x`（authority 不是 `avatar`） | `[(fallbackName, 原串)]` | §5.3 前缀判定 |

> **T4 为什么不拿 `i` 当 name**：`d` 型的 `i` 是号码/email。② 的 `initialsOf` 对纯号码返回 null
> → 人像字形；若把 email 当 name 就会显示 "F"，与 legacy（`renderDefaultAvatar` = 人像）不一致。
> 统一按"无身份"处理，行为可预测且与兜底分支表成套。

### 5.5 私有分派规则（逐字实现约束）

- `membersOf`：取 `AVATAR_PREFIX.length` 之后的部分；第一段路径（到第一个 `?` 或字符串尾）= 类型。
- 查询串切分只在**当前层**做：按 `&` split，每项按**第一个** `=` 分键值（键须逐字等于 `p`/`n`/`i`/`m`/`f`）。
- 同键多次出现（`p`）→ 按出现顺序全部收集；其它键多次出现 → 取**第一个**。
- `percentDecode` 规则（**不用 `URLDecoder`**，D3）：
  - R-P1 逐字符扫描；遇 `%` 且其后有 ≥2 个十六进制字符 → 解成 1 字节；连续 `%XX` 归入一个 UTF-8 字节缓冲统一解码。
  - R-P2 `+` **保持字面量**（不换成空格）。
  - R-P3 `%` 后不足两位、或非十六进制、或 UTF-8 字节序列非法 → **原样输出该 `%` 及其后字符**，继续扫描，不抛。
- 空值参数（`n=`）解出 `""` 时按 null 处理（与 `ChatAvatar` 的 `initialsOf("")` = null 同语义，避免把空名当名字）。

### 5.6 §5.4/T14 的**唯一**正确性证明要求

外层 `&` 切分之所以安全，前提是写侧用 `Uri.Builder.appendQueryParameter` 把内层串**完整**percent-encode 了。
这是框架行为，不能靠断言。**必须由 `:core:data` 的往返测试证明**（§10.3）：用与 E3 逐字相同的
`Uri.Builder().scheme("messaging").authority("avatar").appendPath("g").appendQueryParameter("p", …)`
造串，再喂给 `avatarTilesOf`，断言成员逐一还原——**含一名成员姓名带空格与 `&` 各一例**。
若该测试红，说明解析器策略要改（例如改为整串扫描），**不得**靠放宽断言让它绿。

---

## 6. `AvatarStack` 契约（`:core:chatui`）

新建 `core/chatui/src/main/kotlin/dev/bipinnatus/messaging/core/chatui/AvatarStack.kt`，
声明顺序固定：

```
ChatAvatarSpec (data class)
  → AvatarStack(...)                      // 公开
    → StackLayers(...)                    // private
      → OverflowBadge(...)                // private
        // avatarTilesOf 在 :core:domain，不在本文件
```

### 6.1 签名（逐字）

```kotlin
data class ChatAvatarSpec(
    val name: String?,
    val photoUri: String?,
)

@Composable
fun AvatarStack(
    layers: List<ChatAvatarSpec>,
    totalParticipantCount: Int,
    size: Dp,
    modifier: Modifier = Modifier,
)
```

- `size` **无默认值**，且必须是 `MessagingAvatarSize.*` 令牌（P4 同款）。
- `modifier` **不得携带尺寸**（P4）。
- `totalParticipantCount` **无默认值**：调用点必须给出"他人总数"（列表族 = `participantCount`）。
  传 0 或负数 → 按 `layers.size` 兜底（见 §6.4 的 `totalCount` 定义），不显示徽标。
- 空 `layers` 不得发生（解析器保证 ≥1）；**不写防御分支**——若 `layers.isEmpty()` 就让它
  走到 `single` 判断为 false、`take(0)` 得空 Box，不额外加 `require`/回退（② 同款克制）。

### 6.2 几何不变式（**本票的核心可测断言**）

```
val maxLayers = MessagingAvatarStack.maxLayers            // 3
val visible = layers.take(maxLayers)                      // D9:顺序即显示顺序
val hidden  = (totalCount - visible.size).coerceAtLeast(0)
val slots   = visible.size + if (hidden > 0) 1 else 0     // 徽标占一格
val layer   = size * MessagingAvatarStack.layerRatio      // 0.62f
val stride  = (size - layer) / (slots - 1)               // R15-13:slots ≥ 2 到这里恒成立,不写 else 分支
```

- **I1**：`AvatarStack` 外层 Box 为 `Modifier.size(size)` → 外框**恒** `size × size`。
- **I2**：`slots ≥ 2` 时，最后一格（层或徽标）的右缘恰为 `size`（即 `(slots-1)*stride + layer == size`）。
- **I3**：**`layers.size == 1` 时不走叠层路径**，直接 `ChatAvatar(name, photoUri, size = size)`
  → 1:1 行**零像素变化**（D5）。
- **I4**：`slots ≥ 2` 时每格直径 = `layer`，垂直居中（`Modifier.align(Alignment.CenterStart)`
  + `offset(x = stride * slot)` + `size(layer)`）。
  按 list 档：`layer = 27.28dp`，`slots = 4` 时 `offset ≈ 5.57dp`。
- **I5**：绘制顺序 = 反索引（先画末格、最后画 index 0）→ index 0 在最上层（D9）。
- **I6（P4 的读法澄清，写票人已定，实现方不必再判）**：`AvatarStack` 在叠层路径里把 `layer`
  传给 `ChatAvatar(size = …)`，**不构成** P4/"不写裸 `.dp`"违约——`layer` 是"调用点所选档 ×
  `MessagingAvatarStack.layerRatio`"，尺寸的**唯一出处仍是调用点传入的令牌**，组件内部只做比例换算
  （§6.5 末条）。`AvatarStack` 的 KDoc **必须**写出这句话，否则 ⑦/后续票读不出这条链路，
  审计方 C 按此判。

> I2 之所以要**由公式保证**而不是把 offset 也做成令牌：`layerRatio` 一动，写死的 offset 就会让外框
> 溢出 `size`，而 I1/I3 是 ⑦ 侧滑几何的前提。少一个魔数、多一个不变式。

### 6.3 分隔环

叠盘不相邻会糊成一坨。每层外包一层环：`MessagingAvatarStack.ringWidth` 宽、
`MaterialTheme.colorScheme.surface` 色、`MessagingShapes.avatar` 形。环**只在叠层路径**加（I3 单层路径
不画环，与今天逐像素一致）。

**环必须是后置兄弟节点**（R15-8，与 ② 的 R13-6 同一类坑）：容器 `Modifier.border(...)` 的描边
画在容器自身，会被**自己的子节点**盖住——只有组合在 `ChatAvatar` **之后**的兄弟描边真的看得见。
逐字形态是格内 `Box(Modifier.matchParentSize().border(ringWidth, surface, MessagingShapes.avatar))`，
而**不是**把 `border` 挂在承载 `ChatAvatar` 的那个 Box 上。

### 6.4 徽标

`+N`，`N = hidden`。画在一个直径 = `layer` 的盘里：底色 `MaterialTheme.colorScheme.surfaceVariant`，
文本 `MaterialTheme.typography.labelSmall`，颜色 `onSurfaceVariant`，居中。
`totalCount = if (totalParticipantCount > 0) totalParticipantCount else layers.size`。

> 为什么是 `totalParticipantCount` 而不是 `layers.size`：`p=` 被写侧截到 4（D6/E3），
> 而 `participant_count` 是真实的他人总数（E3a）。7 人群聊 → 3 层 + `+4`。

### 6.5 不做什么

- 不做头像**点击**（选人跳详情是 ⑥/⑦ 的事，本票只画）。
- 不做 self 特殊标记（协议里不含 self，E3a）。
- 不做动画/交错入场（⑦ 的行 reveal 若需要，由 ⑦ 决定）。
- 不读 `MessagingAvatarSize` 的任何档做内部换算：`size` 是唯一输入，内部只乘比例。

---

## 7. 令牌追加（`:core:designsystem`）

`Dimens.kt` 在 `MessagingAvatarSize` 之后、`MessagingSwipe` 之前插入：

```kotlin
/**
 * 群聊头像叠层几何(规格 ②b)。外框恒等于调用点传入的 MessagingAvatarSize 档,
 * 内部只按这里的人数与比例切分——不在 chatui 里写裸数字,也不从 size 之外取宽度。
 */
object MessagingAvatarStack {
    /** 最多展开的层数。provenance = `us`(超出者由 +N 徽标代表;4 层在 list 档只剩 17dp 盘,首字母不可读)。 */
    const val maxLayers: Int = 3

    /** 层直径相对外框 size 的比例。provenance = `us`(0.62 使 3 层 + 1 徽标恰好在 44dp 外框里各得 5.6dp 叠压)。②b 落地后允许视觉微调。 */
    val layerRatio: Float = 0.62f

    /** 层间分隔环宽度。provenance = `us`(叠盘相邻需要边界;2dp 取 Icons 默认的 1/12 观感)。 */
    val ringWidth: Dp = 2.dp
}
```

**约束**：三档都是 `us` provenance（不锚现有代码），KDoc 里**不得写行号**（P5）；文件头的
"可检索锚"说明段保持原样不动——② 已两轮改过它，本票**只加 object，不改既有注释块**。

---

## 8. 调用点改造表（**2 处**，全在 `feature:conversationlist`）

| # | 文件（写票时行号快照，允许过期） | 现状 | 改为 |
|---|---|---|---|
| 1 | `ConversationListScreen.kt:660-664` | `ChatAvatar(name = item.name, photoUri = item.icon, size = MessagingAvatarSize.list)` | `AvatarStack(layers = avatarTilesOf(icon = item.icon, fallbackName = item.name).map(::toChatAvatarSpec), totalParticipantCount = item.participantCount, size = MessagingAvatarSize.list)` |
| 2 | `ConversationPickerScreen.kt:119-123` | `ChatAvatar(name = row.name, photoUri = row.icon, size = MessagingAvatarSize.list)` | 同上，把 `item` 换成 `row` |

**R15-1**：本表原先写成 `item.icon.avatarTilesOf(item.name)` 的扩展函数调用形态，与 §5.3 的
签名（`avatarTilesOf(icon:fallbackName:)` 是普通顶层函数，**不是** `String?` 的扩展）冲突。
以 **§5.3 签名为准**，本表两行即落地形态。

`toChatAvatarSpec` 是 §6 D4 的映射。**不得**把它写成泛型/反射或放 `:core:chatui`。
**R15-5**：Kotlin 的 `private fun` 是**文件**私有，跨文件取不到——两个调用点在不同文件，
所以**各自写一个**（同名同体的 4 行函数），不是"同文件即可复用"。宁要两个 4 行重复，
也不为它抽一个 `:core:*` 的公共 util（那会把 `AvatarTile → ChatAvatarSpec` 这条调用点映射
搬进库层，违背 D4 的"映射一行发生在调用点"）。

**不改的 4 处**（它们是**单个参与者**，不是会话）：`PeopleAndOptionsScreen.kt`（picker 档）、
`ContactPickerScreen.kt` 的 chip 档与 picker 档、`BlockedParticipantsScreen.kt`（picker 档）。
它们的数据源是 `participant.profilePhotoUri` / `entry.photoUri`，**已是**单值照片形态，与协议无关。

核验（改后应命中 2 次）：`git grep -nF "size = MessagingAvatarSize.list" -- feature`

---

## 9. 依赖与文件清单

**零新依赖、零构建文件改动**（P2/§11 G4）：
- `:core:domain` 只需要 kotlin-stdlib（纯 String 处理）。
- `:core:chatui` 已有的 `api(:core:designsystem)` + material3 + icons-core 足够（不引 coil 之外的东西，
  `ChatAvatar` 已被本票复用）。
- `feature:conversationlist` 在 ② 已加 chatui（E9 邻），domain 经既有依赖可见。

**本票应产出的文件**（R15-4：标题原写"新建 4 / 修改 3"，与下面 fence 的 5 行新建不符——
`AvatarProtocolRoundTripTest.kt` 是新文件。**5 新建 + 3 修改 + 1 追加 = 9**）：
```
新建 core/domain/src/main/kotlin/.../domain/AvatarTile.kt
新建 core/chatui/src/main/kotlin/.../chatui/AvatarStack.kt
新建 core/domain/src/test/kotlin/.../domain/AvatarTileTest.kt
新建 core/chatui/src/test/kotlin/.../chatui/AvatarStackTest.kt
新建 core/data/src/test/kotlin/.../data/AvatarProtocolRoundTripTest.kt
改   core/designsystem/src/main/kotlin/.../designsystem/Dimens.kt      （只加 §7 的 object）
改   feature/conversationlist/.../ConversationListScreen.kt            （§8 #1 + import）
改   feature/conversationlist/.../ConversationPickerScreen.kt          （§8 #2 + import）
```
另可**追加**测试到 `ConversationListScreenTest.kt`（§10.4），但**不得修改任何既有测试方法**。

---

## 10. 测试规格

### 10.1 `:core:domain` `AvatarTileTest`（纯 JUnit4，**不加 Robolectric**）

§5.4 的 T1–T16 **逐条**一个测试，方法名以形态开头（`groupUriWithPhotoAndLetterMembers…`）。
外加三条总数性/行为面（R15-11：**采纳 B 多加的第 20 条**）：
- `arbitraryGarbageNeverThrows`：喂 `"///??&%="`、`"messaging://avatar"`（无类型段）、
  `"%n"`、一个 200 字符随机串 → 不抛、返回 ≥1。
- `nullIconKeepsConversationInitial`：断言 `avatarTilesOf(null, "Alice, Bob")` = `[(("Alice, Bob"), null)]`
  ——**锁住 1:1/无 icon 的行为不变**，这是 D5/I3 的域侧保证。
- `multiByteUtf8NameDecodesAsOneRun`：`l?n=%E4%B8%AD%E6%96%87` → `name = "中文"`，
  不是 `"\u00E4..."` 一类的逐字节乱码（R-P1 的"连续 `%XX` 归进同一个字节缓冲统一解码"只能由这条锁住）。
→ 计数 **20** = T1–T16 的 17 个用例（T1 拆 null / 空白两条）+ R-P1 多字节 1 + 总数性 2。
交付报告口径以 XML `tests=` 为准，不按名字数。

### 10.2 `:core:chatui` `AvatarStackTest`（Robolectric + `createComposeRule`）

**必须**复用 ② 验证过的 API（`assertWidthIsEqualTo` / `assertHeightIsEqualTo`；② 已实测
`ComposeTestRule` **没有** `density`，不得手写 px 容差）：
- `singleLayerKeepsRequestedTierSize`：1 层 → 外框 `44.dp`（I3，且与 ② 的 list 档基线一致）。
- `twoLayersKeepOuterSizeAndShrinkDiameter`：2 层 → 外框仍 `44.dp`，层 tag 各 1 个。
- `fourLayersRenderThreePlusBadge`：4 层 + `totalParticipantCount = 4` → 层 tag 恰 3 个
  （`assertCountEquals`）+ 徽标节点存在且文本 `"+1"`（I2/I4/D6）。
- `sevenParticipantGroupBadgeUsesTrueCount`：3 层 + `totalParticipantCount = 7` → 徽标 `"+4"`（§6.4）。
- `oneToOneCountFromColumnNullFallsBackToLayers`：`totalParticipantCount = 0` → 无徽标（§6.1）。
- `outerSizeIsHonouredForEveryTokenTier`：`chip`/`picker`/`list` 三档各测 2 层外框 == 传入档
  （P4：证明组件没在内部改写尺寸）。

**R15-9（徽标文本的断言形态，已采纳 B 的两步写法）**：Compose ui 1.12.1 的
`assertTextEquals` **没有** `includeSubtree` 形参，徽标节点（`Box` 带 tag）与其内 `Text` 是两个
节点，直接对 tag 节点 `assertTextEquals("+4")` 取不到文本。正解是两步：
`onNodeWithTag(AVATAR_STACK_BADGE_TAG).assertExists()` + `onNodeWithText("+4").assertExists()`。
"无徽标"则对 `onAllNodesWithTag(...)` 断 `assertNothingMatches()`。

**R15-10（档位循环的实现形态）**：一个测试方法里调**两次** `setContent` 会让 Robolectric 下的
`ComponentActivity` 抛 "has already set content"。三档循环必须是**状态驱动**：
`setContent { var tier by mutableStateOf(MessagingAvatarSize.chip); AvatarStack(size = tier, …) }`
，循环体里改 `tier` 后 `waitForIdle()` 再量尺寸——这是 ② 交付里已用过的手法，**记入 README 事实清单**
与 AGENTS.md 的 Testing Quirks（见 §15.1 末段）。

### 10.3 `:core:data` `AvatarProtocolRoundTripTest`（Robolectric；**§5.6 的证明**）

用与 E3 **逐字同构**的 `Uri.Builder` 造串，喂 `avatarTilesOf`，断言还原：
- `groupOfPhotoAndLetterMembers_roundTrips`：成员 = `content://…photo/1` + `l?n=Alice&i=a`。
- `memberNameWithSpaceAndAmpersand_roundTrips`：`n` 分别为 `Alice Smith`、`A&B`。
- `plusInDestination_survivesDecoding`：成员 `d?i=%2B8613800001111` → 解出的串里 `+` **不得**变成空格
  （D3 的 `URLDecoder` 陷阱；这条是 §11 G2 的行为面裁判）。

### 10.4 `feature:conversationlist`（**只增不改**）

`ConversationListScreenTest.kt` 追加 1 条：
`groupConversationIconRendersStackInsteadOfSingleInitial`——喂一条
`ConversationListItem(icon = "messaging://avatar/g?p=…&p=…", participantCount = 2, …)`，
断言 `chat_avatar_stack_layer_0`/`_1` 存在。
**护栏**：本票不得触碰该文件任何既有测试；已知失败
`ConversationListScreenTest.longClickTogglesSelection`（task #10，先于 ② 存在，归因 `db7d097c`）
**保持原样**，B 若发现它变绿/变红都须在交付报告说明，不要顺手修。

### 10.5 变异检验（C 专用，非交付物）

C 须至少做两次变异以证明 §10.2 / §10.1 非空洞，恢复后须与工作树 sha256 一致：
1. 把 `AvatarStack` 单层路径改成恒用 `layer` 直径 → 预期 `singleLayerKeepsRequestedTierSize` 转红。
2. 把 `percentDecode` 换成 `java.net.URLDecoder.decode(..., "UTF-8")` → 预期
   `plusInDestination_survivesDecoding` 转红（`+` 变空格），这是 R-P2 的唯一可执行证据。

---

## 11. 门禁（交付报告须逐条贴命令与退出码）

> 约定沿用 ② 的 R13-9/R14-2：**零命中门必须带 `--untracked`**（交付永不提交，否则新增文件被静默跳过）；
> 用 `--no-index` 时须排除 `**/build/**`。
>
> **R15-15 / R15-3：以下 G1 / G2 / G4 / G6 / G10 已按 §15.1 的修正版改写**（原措辞先天红——命中的都是
> 先于本票的东西，不是本票的违约）。写门的经验已回写成两条通用约束：
> ① 断言**语法形态**（`import android.net.Uri`）而不是**词面**（`android.net.Uri`），否则注释里
> 的一句说明就足让门红；② pathspec 只圈**本票交付面**，别把 `core/mms-protocol` 那种经 `sourceSets`
> 编入 AOSP Java 的既有事实算成违约。

- **G1（零命中）** `git grep -n --untracked -e "import android.net.Uri" -e "import java.net.URLDecoder" -- core/domain ':!:**/build/**'` → **exit 1**
- **G2（零命中）** `git grep -n --untracked "import com.android.messaging" -- core/domain core/chatui core/data/src/main feature/conversationlist` → **exit 1**
- **G3（零命中）** `git grep -n --untracked "project(\":core:domain\")" -- core/chatui/build.gradle.kts` → **exit 1**（D4）
- **G4（零 Coil 装配）** `git grep -n --untracked -e "Fetcher.Factory" -e "components {" -e "ImageLoader.Builder" -e "setSingletonImageLoaderFactory" -- core feature app/src/main ':!:**/build/**'` → **exit 1**（D2；原措辞单查 `Fetcher` 一词会被 androidx.paging 的 `PageFetcherSnapshot` 命中）
- **G5（零命中）** ② 的裸 dp 门保持：`git grep -n --untracked -E "[0-9]+(\.[0-9]+)?\.dp" -- core/chatui/src/main` → **exit 1**
  （`ringWidth`/`layer` 一律来自 §7 令牌）
- **G6（零命中，生产源集）** 协议字面量不得散落到生产面：`git grep -n --untracked "messaging://avatar" -- core/chatui/src/main feature/*/src/main app/src/main` → **exit 1**
  （协议知识**只在** `:core:domain` 的解析器里；测试夹具携带被解析的输入是 §10.4 的本职，不算泄漏）
- **G7（零命中）** 净室门，pathspec 照 ① §7.3 与 ② §10 的既有写法（**不写 `-- .`**）：
  `git grep -n --untracked -i "getstream" -- app core feature build-logic gradle '*.kts' '*.pro'` → **exit 1**
  （R16-1：本门原写 `-- . ':!:**/build/**'`，会把 `docs/spec/*` 里**记述净室规则本身**的文字算成命中——
  ① 与 ② 早就用上面这个"代码/构建面"pathspec，②b 是把它写宽了，属 R15-15 同一类复发。
  规格的 `docs/` 面必然含 `getstream` 字样（那是禁令的原文），**不在**本门的账内。）
- **G8（Dimens 无行号）** `git grep -n --untracked -E "\.kt:[0-9]+" -- core/designsystem/src/main` → **exit 1**（P5）
- **G9（构建文件与 ② 一致）** `git diff --name-only -- gradle/libs.versions.toml '**/build.gradle.kts'`
  的输出必须与 ② 交付报告所列**完全相同**——本票**一个都不许多**（§9）。
- **G10（真跑，R14-1 同款补充条款）**
  `./gradlew :core:domain:test :core:chatui:testDebugUnitTest :core:data:testDebugUnitTest :feature:conversationlist:testDebugUnitTest`
  → **唯一被允许的失败** = `ConversationListScreenTest.longClickTogglesSelection`（task #10，先于本票存在，
  归因 `db7d097c`，本票**不修**）。该条之外的任何 failure/error 都算违约；
  **`assembleDebug` 必须单独再跑一次取 exit 0**——同一条命令里 test 任务失败会让它根本不执行，
  "exit 0" 的原始措辞在此任务组合下不可成立。
  验证命令**不得接** `tail`/`head` 管道（会掩盖退出码）；须贴 XML 的 `tests=/failures=/errors=` 计数。

---

## 12. 预期视觉变更白名单（超出即超纲）

| 面 | 变更 |
|---|---|
| 1:1 会话行（有照片 / 无 icon） | **无**（I3 + T1/T2） |
| 群聊会话行 | 单个首字母盘 → ≤3 层叠盘 + `+N` 徽标 |
| 群聊行中 `l` 型成员（有姓名无照片） | 首字母盘（直径 27.28dp，list 档） |
| 群聊行中 `d`/`b`/未知型成员 | **人像字形**，不再是会话名首字母 —— 见下注 |
| 选择页（`ConversationPickerScreen`）行 | 同群聊行 |
| 通知 / Glance 小部件 / 气泡 / chip / 名单页 | **无**（本票不碰） |

> "未知型成员落人像而非首字母"是一处**行为变更**：今天整个串交给 Coil，失败后用**会话名**出首字母；
> 本票改成"每位成员自己的身份"，成员无名时按 ② 的兜底分支表出人像字形。这是有意的收紧
> （群聊会话名 "Alice, Bob" 的 "A" 并不属于那位无名成员），须在交付报告里确认这条属于本白名单。

---

## 13. 明确不做 + 后续登记

1. **Coil 自定义 Fetcher / ImageLoader 装配**（D2 四条代价）。
2. **通知面 `g` 分支**（E7：现在落纯色底 + 人像）。修法 = 让 `NotificationImages` 用 §5 解析器，
   再叠 4 位或取首位。**新票**。
3. **Glance 小部件**（E7：`messaging://` 恒 null → 硬编码 36dp 兜底盘，且违反 P3 的裸 dp 精神）。
   修它同时才能解锁下面第 4 条（D8 的 `r?m=&f=` 写侧形态）。**新票**。
4. **写侧改形**（D8）。
5. **schema / DAO / 读模型**改动（§0.2）。
6. **⑥ 参与者详情页**的头像行（`MessagingAvatarSize.info` 仍是零调用点档）。
7. **`BubbleAvatar`**（`MessagingAvatarSize.bubble` 零调用点）——归 ③。

## 14. 裁决回写（用户 2026-10-22，两项均按写票人默认值确认）

- **R14-Q1 = 3 层 + `+N` 徽标**（照 D6/§6.2/§6.4 执行，`MessagingAvatarStack.maxLayers = 3`）。
  被否的 4 层无徽标形态的否决理由记录在案：4 个盘的直径只剩约 17.7dp，首字母不可读，
  且协议本身被写侧 `take(MAX_GROUP_PARTICIPANTS)` 截到 4，忠实于 `p=` 也表达不了"还有更多人"。
- **R14-Q2 = 本票只改 Compose 列表族 2 个调用点**。通知面与 Glance 面各开新票，已登记
  （task #12 / #13，见 §13.2、§13.3）；写侧 `r?m=&f=` 形态的解锁挂在 Glance 票上（§13.4）。
  → 交付面**就是** §9 那 9 个文件，任何超出即超纲（② 的 §10.7 门与本票 G9 同判据）。

## 15. 裁决回写（A 对 B 首轮交付的 14 条上报，2026-10-22）

B 首轮交付 = 5 新建 + 3 修改 + 1 追加（§9 围栏），并上报 14 条偏离/阻塞。逐条裁定如下；
**其中 8 条是规格自身的缺陷**（§8/§5.4/§6.3/§5.1/§9/§10.2 的措辞或示例代码不可成立），
按 ② 的先例（R13-1/R13-6 类）由我改写规格，而不是驳回实现。

| # | 议题 | 裁定 |
|---|---|---|
| **R15-1** | §8 表格写 `item.icon.avatarTilesOf(item.name)`（扩展式），§5.1/§5.3 钉的是双参顶层函数 | **§8 作废该写法**，以 §5.3 签名为准。§8 两行改为逐字 `avatarTilesOf(icon = …, fallbackName = …).map(::toChatAvatarSpec)`。B 的选择正确 |
| **R15-2** | T7 行「`[<T2 结果>, <T3 结果>]`」与 §5.3「群聊时 `fallbackName` 不参与」冲突 | **§5.3 胜**。T7 输出改写为 `[(null, <照片>), ("Alice", null)]`。理由与 §12 下注同一条逻辑：会话名 "Alice, Bob" 不属于那位成员，把它的 "A" 画在成员盘上是**假身份**。B 的判断比规格的表格更对 |
| **R15-3** | G6（协议字面量零命中）与 §10.4（测试须喂协议串）互斥，门无法保持 exit 1 | **G6 pathspec 收成生产源集**：`-- core/chatui/src/main feature/*/src/main app/src/main`。测试夹具携带被解析的输入是本职，不是泄漏。G6 的新命中基线 = exit 1 |
| **R15-4** | §9 标题「新建 4 / 修改 3」与其自身围栏（5 + 3）不符 | 标题已改为 **5 新建 + 3 修改 + 1 追加 = 9** |
| **R15-5** | §8「同文件即可复用（file-private）」不成立——Kotlin 的 file-private 顶层声明出不了本文件 | **§8 的该句删除**。两个调用点各写一份 `private fun toChatAvatarSpec` 是正解（§8 自己的后备分支）；**不得**为省这一个函数而放宽成 `internal`/`public` 或新建 util 文件 |
| **R15-6** | §5.1 顺序围栏漏了 `valuesOf`（§5.5 的多值键切分必须有它） | 围栏补 `→ valuesOf(query, key)`，位置在 `percentDecode` 之后、常量块之前；`hexValueOf` / `flushPendingRun` 作为 `percentDecode` 的**局部**函数不占顶层名额（B 的做法） |
| **R15-7** | §6.2 围栏的 `offset` 在实现里叫 `stride` | **保留 `stride`**。`offset` 与 `Modifier.offset` 同词，在同一行里既作变量又作修饰符会读错。§6.2 已按代码回写变量名 |
| **R15-8** | §6.3 示例「每层外包 `Modifier.border(...)`」画不出来：容器自身 modifier 链上的描边被自己的子节点盖住 | **§6.3 改写**：环必须是**后置兄弟节点**——格内 `Box(Modifier.matchParentSize().border(ringWidth, surface, MessagingShapes.avatar))`，组合在 `ChatAvatar` **之后**。属 ② 的 R13-6 同类（示例代码在真实作用域里不成立） |
| **R15-9** | `assertTextEquals(..., includeSubtree = true)` 在本仓 Compose（BOM 2026.09.00 / ui 1.12.1）不存在 | 采纳两步断言：`onNodeWithTag(badge).assertExists()` + `onNodeWithText("+N").assertExists()`。**记入 README 事实清单**（与 ② 那条「`ComposeTestRule` 没有 `density`」同性质：都是本仓版本面的实测） |
| **R15-10** | 同一测试内第二次 `setContent` 抛 `ComponentActivity … has already set content` | 采纳 `mutableStateOf` 驱动档位 + 逐档 `waitForIdle()`。断言内容不变。**记入 AGENTS.md 的 Testing Quirks** |
| **R15-11** | B 多写了一条 §5.4 表里没有的测试 `multiByteUtf8NameDecodesAsOneRun` | **接受并要求保留**：它是 R-P1「连续 `%XX` 攒到完整 UTF-8 序列才解码」的唯一可执行证据（T13/T14/T15 只覆盖 ASCII 与失败回退）。§10.1 计数改 **20** |
| **R15-12** | `QUERY_PARAMETER_I` 声明而不读（§5.1 要求列出） | **规格错，代码对**：未使用的私有常量是死重量。已从 `AvatarTile.kt` **删除**该常量，`i` 不参与渲染的理由由 `memberOf` 的 KDoc 承担；§5.1 围栏同步去掉它 |
| **R15-13** | （A 自查，非 B 上报）`AvatarStack` 里 `stride = if (slots > 1) … else Dp.Unspecified` | **不可达防御分支，已删**（`layers.size == 1` 早退 + `maxLayers ≥ 2` ⇒ `slots ≥ 2` 恒成立）。同 §6.1 的"不写防御分支"约束 |
| **R15-14** | （A 自查）`ConversationPickerScreen.kt` 的 KDoc 把「规格 ②b §8」写成「规格 ⑧」 | 已改。属 C9 那一类：KDoc 里每个可核对的指称都必须对得上 |
| **R15-15** | 门禁 G1 / G2 / G4 / G10 的判据按原措辞**先天红**（均有先于本票的命中：`TelephonySmsGateway.kt` 的注释、`core/mms-protocol` 经 `sourceSets` 编入的 AOSP `PduComposer` import、androidx.paging 的 `PageFetcherSnapshot`、task #10 的已知失败） | 逐条修正，**原意不变**：<br>· **G1** 断言**导入形态**而非词面：`-e "import android.net.Uri" -e "import java.net.URLDecoder"`。<br>· **G2** pathspec 收成本票交付面：`core/domain core/chatui core/data/src/main feature/conversationlist`。<br>· **G4** 改为断言「没有 Coil 组件注册」：`-e "Fetcher.Factory" -e "components {" -e "ImageLoader.Builder" -e "setSingletonImageLoaderFactory"`。<br>· **G10** 加 ② 的 R14-1 同款补充条款：**唯一被允许的失败** = `ConversationListScreenTest.longClickTogglesSelection`（task #10，先于本票），且 `assembleDebug` 须**单独**跑到 exit 0（同一条命令里它会因 test 任务失败而不执行） |

### 15.1 修正后的门禁（G6 / G1 / G2 / G4 / G10 的最终措辞，C 按这一版复跑）

- **G1′** `git grep -n --untracked -e "import android.net.Uri" -e "import java.net.URLDecoder" -- core/domain ':!:**/build/**'` → **exit 1**
- **G2′** `git grep -n --untracked "import com.android.messaging" -- core/domain core/chatui core/data/src/main feature/conversationlist` → **exit 1**
- **G4′** `git grep -n --untracked -e "Fetcher.Factory" -e "components {" -e "ImageLoader.Builder" -e "setSingletonImageLoaderFactory" -- core feature app/src/main ':!:**/build/**'` → **exit 1**
- **G6′** `git grep -n --untracked "messaging://avatar" -- core/chatui/src/main feature/*/src/main app/src/main` → **exit 1**
- **G10′** 见上表 R15-15 第 4 条。

### 15.2 交付给 C 的复核面

B 的 I1–I6 落实自述（含 `slots=4` 时徽标节点边界 `r=44` 的实测）我已在代码面逐条对读通过；
A 本轮另做了 R15-12 / R15-13 / R15-14 三处代码修正（各一处，均为删除或注释更正，无行为变更），
四模块测试与 `assembleDebug` 由 A 重跑取数。**C 的重点**：§5.4 的 T1–T16 是否真被逐条断言覆盖
（尤其 T5/T6 的 `r?m=&f=` 与 T12 的不递归）、R-P1/R-P2/R-P3 的行为面测试是否非空洞（建议变异检验：
把 `percentDecode` 换成 `java.net.URLDecoder` 应使 `plusInDestination_survivesDecoding` 转红）、
§15 各条修正是否落到了代码而不只是写在本文件里。

### 15.3 G7 的例外（R16-1，C 首轮复跑时发现）

净室门**永远不要**用 `-- .`：`docs/spec/*` 本身就是净室禁令的记述面，`getstream` 字样必然命中。
① §7.3 与 ② §10 用的是代码/构建面 pathspec，§11 的 G7 已照此改写（见该条括注）。

---

## 16. 审计回写（C 首轮报告 → A 裁定，2026-10-22）

C 的总判定 = **有条件接受**：实现质量高、T1–T16 无空洞、两次变异均按预期转红、§15 的 8 条
修正确认落到代码；4 条待收口，其中 **1 条是规格的门的缺陷**，3 条是 KDoc 指称级（C9）。

| # | 议题 | 裁定 |
|---|---|---|
| **R16-1** | G7 按 §11/§15.1 字面执行 **exit 0**：`-- . ':!:**/build/**'` 把 `docs/spec/01/02/02b` 里**记述净室规则本身**的文字算成命中，无一在代码 | **门的病，非交付的病**，且是 R15-15 同一类复发（"pathspec 圈宽了"）。§11 的 G7 已照 ① §7.3 / ② §10 的既有写法改成代码/构建面 pathspec；规则回写进 §15.3 与 `docs/spec/README.md` 的门禁约定。**C 的补充核验成立**：收窄后 exit 1 |
| **R16-2** | `AvatarStack.kt` 的 `StackLayers` KDoc 引「规格 §8 的"外框归组件"」——该短语在 `docs/` **全库零命中**，而 §8 是调用点改造表 | **C9 违约，A 本轮直接改掉**（B 的回合已收口，不再返工）：改为引 **§6.2 I1 的"外框恒等于 [size]"**。与 R15-14 同类：KDoc 里每个可打开的指称都必须存在 |
| **R16-3** | `AvatarTile.kt` 的 `memberOf` KDoc 仍用反引号提 `QUERY_PARAMETER_I`，而该常量已按 R15-12 删除 | **A 本轮直接改掉**：删掉符号引用，只留"每型都不解析 `i` 参数"。删常量时没扫 KDoc 残渣——这是 R15-12 的未完成面，本该由我做掉 |
| **R16-4** | `AvatarStack.kt` 头部 KDoc 的公式写 `offset = (size - layer) / (slots - 1)`，R15-7 裁定代码与规格都用 `stride` | **A 本轮直接改掉**（同一句里两处：公式 + "offset 由公式得出"）。语义等价，纯措辞漂移 |

**C 的实证记录**（作为本票的验收底账，不必重跑）：
- 变异甲 `AvatarStack.kt` 单层路径改用 `layer` 直径 → `singleLayerKeepsRequestedTierSize` FAILED
  （`:core:chatui` 27 tests / 1 failed），恢复后 sha256 `8c26db04…` 前后一致。
- 变异乙 `percentDecode` → `java.net.URLDecoder` → `plusInDestination_survivesDecoding` FAILED
  （`:core:data` 215 / 1），并附带 `arbitraryGarbageNeverThrows` / `invalidEscapeSequenceIsKeptVerbatim`
  转红（R-P3 的加分证据：`URLDecoder` 对 `%ZZ` 抛 `IllegalArgumentException`），
  恢复后 sha256 `01a1fffd…` 前后一致。全程未用 `git checkout/restore/stash`，无 `MUTATION` 残留（exit 1）。
- 门禁：G1′/G2′/G3/G4′/G5/G6′/G8 全 exit 1 ✓；G9 与 ①② 基线一致 ✓；G10′ 分两次跑，
  test 组合唯一失败 = `longClickTogglesSelection`（归因 `db7d097c` 经 `git log -1` 核实），
  `assembleDebug` 单独 exit 0 ✓。计数 domain 62 / chatui 27 / data 215 / conversationlist 35(failures=1)。
- C9 的正向面全部打开命中：`builder.appendQueryParameter("p", individual(p).toString())`、
  `values.put("icon", createAvatarUri(participants).toString())`、`"conversations.icon as icon, "`、
  `"WHERE (SELECT COUNT(*) FROM conversation_participants cp2 "`、`IconBackfillMigrationTest` 的
  `messaging://avatar/g?p=a&p=b` 与 `messaging://avatar/d?i=%2B861000`、`.appendPath("g"/"l"/"d")`、
  `val icon: String? = null`；`git grep "规格 ⑧"` exit 1（R15-14 已落地）。
- §15 落地逐条成立（R15-1 / R15-5 / R15-8 / R15-9 / R15-10 / R15-13），R15-12 成立但带 R16-3 的残渣。

**A 的收尾复跑**（R16-2/3/4 三处 KDoc 修正之后，2026-10-22）：
`./gradlew --stop` → `./gradlew :core:domain:testDebugUnitTest :core:chatui:testDebugUnitTest assembleDebug`
→ **exit 0**；XML 取数 `AvatarTileTest tests="20" failures="0" errors="0"`、
`AvatarStackTest tests="6" failures="0" errors="0"`。三处改动都在注释面，测试与构建全绿即证明
KDoc 链接没写坏（`[size]` 一类引用仍在同一文件内可解析）。改后 `AvatarStack.kt` 的 sha256 与
C 的底账不同**是预期的**（那是 A 的修正，不是变异残渣）。

**C 自报的未验证面**（记账，不判违约）：
1. G9 的"与 ② 交付报告所列完全相同"只能以 `02-*.md` §8.1 自记清单为基线间接成立——② 的报告原件不在仓内。
2. `assertWidthIsEqualTo` 的 0.5dp 容差属 ② 的沿用记载，未对 androidx 库源独立核验。
3. **真机视觉未跑**：叠压观感、`ringWidth = 2.dp`、`labelSmall` 在 27.28dp 盘里的可读性只有
   Robolectric 度量证据。§7 的三条 `us` provenance 明确允许"②b 落地后微调"，这条留给用户上手看。
4. G10′ 的四模块组合在 task #10 之下必然 exit 1，C 按"唯一允许失败"条款判通过，未用 `--continue` 等绕法改口径。

**一条由 ②b 引出的文档漂移**（不在本票账内，登记给后续票）：
`SyncConversationOrchestrator.kt` 的 `createAvatarUri` KDoc 写着"现代渲染面解析不了 messaging:// tile
协议 → 加载必败回退首字"。②b 之后这句话**只对通知面与 Glance 面成立**——Compose 列表面已经在解析它。
本票不碰写侧（§14 R14-Q2、§13.4），更正随 task #12 / #13 一起做。

---
## Inspiration (clean-room)

- **结构参考**：Stream Chat Android 的"群聊头像 = 有限层叠盘 + 溢出计数"这一**交互结构**
  （provenance `structure:stream`）。未复制其源码、类名、函数名、资源名、字符串字面量、包名或
  Gradle 坐标（P6/ADR 0005）。
- **数据来源全部是本仓自己的**：`icon` 列协议由我们的写侧
  `SyncConversationOrchestrator.createAvatarUri` 产出（E3），叠层尺寸/比例是 `us` provenance（§7）。
- **与 AOSP/LineageOS 血统的关系**：`messaging://avatar/…` 协议形态源自本仓遗留的
  `src/com/android/messaging/util/AvatarUriUtil.kt`（Apache-2.0，同仓代码），本票**重写**其解析
  于 `:core:domain` 而未 import 它（P7 + §2 说明），参数名（`g`/`l`/`d`/`r`/`p`/`n`/`i`/`m`/`f`）
  是**我们写侧已经在发的线上格式**，不是可改的内部命名。
