# 规格 ⑥:People & Options 页(身份优先 + 会话媒体网格)

> 状态:**规格就绪,待实现**。写票日期 2026-10-22。执行顺序里它在**最后**
> (`docs/spec/README.md`:①②②b⑦③⑤④a④b⑥),所以它写的时候 ④a 可能已把
> `BugleDatabase.version` 推到 5——本票的门禁因此**全部按 diff 判**,不按绝对值判(§12 G3)。
>
> **探针状态**:本票写票期**未立一次性探针**。§3 的每条锚都是 `git grep` 实测;标
> **`[待探针]`** 的条目 B 落地前先量(§11.5),读数写回表里,探针文件交付时删。
>
> **本票不是新建页**:`PeopleAndOptionsScreen.kt`(339 行)与 `PeopleAndOptionsViewModel.kt`
> (130 行)已在位(README 的既有事实第 1 条)。本票是**按净室结构重写既有页**。

---

## 0. 本票为什么存在,以及它**不是**什么

**是什么**:把"会话详情页"从一张 AOSP 传统的**设置清单**改成一个**身份优先的详情页**。三件事。

1. **页头**(今天完全没有)。今天的顶栏只有一行标题
   (`title = { Text(stringResource(R.string.people_and_options_title)) }`,§3 E2),
   页面上没有任何"这个人/这些参与者是谁"的视觉主语。页头 = 大头像 + 会话标题 + 成员数副行,
   头像是 `:core:chatui` 的 `AvatarStack`,尺寸走 `MessagingAvatarSize.info`——
   **那一档 96dp 至今零生产调用点**(E4),README 早就把它登记成"⑥ 起用"。
2. **会话媒体网格**。数据面**已在位但一个读者都没有**:
   `conversation_image_parts_view` 在 `BugleDatabase` 的 views 里(E7),
   而 `FROM conversation_image_parts_view` 全仓**零命中**(实测 EXIT=1)。
   本票是它的第一个读者,因此**schema 零变更**(不加表、不动视图 SQL、不写 migration)。
3. **显示名单点**。同一条"取哪个名字"的回退链在本仓有**五处平行副本且形状互不相同**(E16)。
   本票立一个 `:core:domain` 的纯函数,并把**本页**(含 `:app` 宿主的两处)接上;
   其余两处**只登记不动**——它们与本页不同形,合并就是改行为(§7)。

**本票不是**:

- **不是新的导航目的地**。宿主仍是 `PeopleAndOptionsActivity`(`:app`,`@AndroidEntryPoint` 壳,
  manifest 不动),**不迁 Nav3**——ADR-0004 的多 Activity 形态,加参与者模式仍就地换
  `ComposeView` 内容(E1 的 KDoc 已写明这条 flip)。
- **不做视频**。视图 SQL 的 WHERE 只有 `parts.content_type like 'image/%'`(E9),
  播放面另是一整套。登记 R-1。
- **不做"链接"节**。上游结构里详情页有"共享的链接"一节,本仓没有任何链接抽取面
  (`parts` 无 URL 列、没有正文解析器)。**明确不做**,不是暂缓(E13 的替代论证见 §14.1)。
- **不改拉黑/解拉黑/归档/删除的四条委托缝语义**(VM 的 `setDestinationBlocked` /
  `archiveConversation` / `unarchiveConversation` / `deleteConversations` 一字不动),
  也不改两个确认对话框的时序(拉黑有对话框、解拉黑没有——这是旧行为锚,S7a 已对齐)。
- **不改拉黑名单页**。`BlockedParticipantsScreen` 在 `:feature:conversationlist`,
  经 `:app` 的 `UIIntents.launchBlockedParticipantsActivity` 达(E14)——本票**不**新建
  feature→feature 依赖。
- **不动 `conversation_image_parts_view` 的 SQL 体**:它被 `SchemaParityTest` 的
  `assertSelectBody(room, "conversation_image_parts_view",` 逐字锁着(E8)。
  本票要的顺序/上限/草稿过滤**全在 DAO 查询侧**表达。

---

## 1. 目标 / 非目标

**目标**

- **G-A** 页头:`AvatarStack(layers, totalParticipantCount, size = MessagingAvatarSize.info)` +
  标题 + 成员数副行;`MessagingAvatarSize.info` 由此得到**第一个生产调用点**(E4/README 快照)。
- **G-B** 分区重排为**身份 → 参与者 → 操作 → 媒体**;两个既有节头资源串
  (`people_options_section_general` / `people_options_section_participants`)**文案不改**(E15 的锁)。
- **G-C** 媒体网格:一行 3 格、最多 6 件、最新在前;点一格 → 新回调 `onOpenPhoto(uri)`;
  `:app` 宿主用**已在位**的 `UIIntents.get().launchFullScreenPhotoViewer(...)`(E12/D6)。
- **G-D** 数据面:`ConversationDao` 新增**一条**查询(读现成视图),
  `ConversationRepository` 新增**一条** `observeConversationMedia(...)`,
  `:core:domain` 新增 `ConversationMediaTile`。**零 schema 变更**(G3)。
- **G-E** 显示名单点:`:core:domain` 的 `participantDisplayName(participant): String`,
  本页(屏 + `:app` 宿主的两处回退)接上;其余两处登记(§7)。
- **G-F** 本票触碰到的 6 处裸 dp 收进新令牌对象,并**必须**进 `DesignTokenContractTest`
  的取值锁(分工照 ⑦-r4 C-22:关系式锁不住取值)。
- **G-H** 给页头/网格补 testTag(本页已有 8 个 tag 的既有纪律,E15)。

**非目标**

- 不做 `ConversationMediaGridFragment` 那类全屏相册(点一格只进**全屏照片查看器**,
  序列浏览的 `extraToDisplay` 那条链不扩,E12)。
- 不做参与者行的长按复制号码(S7a 票面就申报"暂不迁移",锚在 `PeopleAndOptionsScreen.kt`
  的 KDoc 里)。登记 R-4,不替它发明可测面。
- 不改 `people_and_options_title` 顶栏、不改 TopAppBar 形态。
- 不动 `peopleViewModel.state.value.participants` 在 `:app` 里的**取数时机**(只是把回退链换成单点函数)。
- 不合并 `MessagingRowBadge` / `MessagingContactList`(④a)与本页令牌的档差(§8 注)。

---

## 2. 前置契约(照 ⑤ §2 的 P1–P14 全表,此处只列本票特有的)

| # | 契约 | 出处 |
|---|---|---|
| Q1 | feature 模块**只依赖 `:core:*`**;跨 feature 只走"消费者定义回调 + `:app` 装配" | AGENTS.md Dependency Rule + 常见坑 1 |
| Q2 | `:core:chatui` **不依赖 `:core:domain`**(它只认形状) | `AvatarStack.kt` KDoc「本模块因此**不**依赖 `:core:domain`…映射一行发生在调用点」 |
| Q3 | `AvatarStack` 的 `size` **无默认值且必须是 `MessagingAvatarSize.*` 档**;`modifier` **不得携带尺寸** | `AvatarStack.kt` KDoc(P4/I6)+ AGENTS.md 常见坑 7 |
| Q4 | 视图 SQL 与旧体**逐字 parity**,由 parity 测试锁;本票只能**新增查询**,不能**改视图** | `SchemaParityTest.java` 的 `assertSelectBody(room, "conversation_image_parts_view",` |
| Q5 | 领域 id → 行 id 的解析形状是 `toLongOrNull() ?: 空流`(不可解析 id 无对应行) | `RoomConversationRepository.kt` 的 `val rowId = conversationId.toLongOrNull() ?: return flowOf(emptyList())` |
| Q6 | 接口新增成员 → 所有测试 fake 各补一条,**这是既有的、被申报过的动作**(S10/T10.1、T10.2 两轮都这样做并在注释里写明票号) | `PeopleAndOptionsScreenSmokeTest.kt` 的 `// S10/T10.1 补接口新成员(分页读面;非分页测试 fake 发空 PagingData)。` |
| Q7 | **既有断言一条不许放宽**;只许补形参/补 fake 成员/改定位方式 | 用户长期约束 + README 门禁写法约定 |
| Q8 | 会话页的 `icon` 协议投影(`avatarTilesOf`)**不是本页的数据源**——本页已有一条真实的参与者流,不得再开第二条 | README「写 ⑦/⑥ 时不要为取参与者新开 DAO 查询」+ E11 |
| Q9 | 门禁写法全套照 README:零命中门 `--untracked`、"或"用多个 `-e`、pathspec 只圈本票交付面、验证命令**不接管道**、每条门先证明它能红、schema 面用 **diff** 判(本票排在 ④a 之后) | README |
| Q10 | 像素断言要 `@GraphicsMode(GraphicsMode.Mode.NATIVE)` + `captureToImage()` + `toArgb()`;`performClick()` 在 Android 上**就是**真实触摸 | ⑦ §3.8 / ⑦-r3 |

---

## 3. 证据表(写票时实测;每条给核验命令)

| # | 断言 | 锚(逐字)与宿主 | 核验命令 |
|---|---|---|---|
| E1 | 本页已在位(重写,不是新建) | `fun PeopleAndOptionsScreen(`(`feature/conversation`) | `git grep -n --untracked -F "fun PeopleAndOptionsScreen(" -- feature/conversation/src/main` |
| E2 | 今天**没有页头**:顶栏只有标题串 | `title = { Text(stringResource(R.string.people_and_options_title)) }` | `git grep -n --untracked -F "R.string.people_and_options_title" -- feature/conversation/src/main` |
| E3 | 参与者行今天画 **40dp** 头像(`picker` 档) | `size = MessagingAvatarSize.picker,`(`ParticipantRow` 内) | `git grep -n --untracked -F "size = MessagingAvatarSize.picker," -- feature/conversation/src/main/kotlin/dev/bipinnatus/messaging/feature/conversation/PeopleAndOptionsScreen.kt` |
| E4 | `MessagingAvatarSize.info`(96dp)**生产面零消费者**,只有契约测试那一行 | `assertEquals(96.dp, MessagingAvatarSize.info)`(`DesignTokenContractTest.kt`) | `git grep -n --untracked -F "MessagingAvatarSize.info" -- app core feature build-logic gradle src res assets`(现状**恰好 1 命中**,即那条测试;本票交付后必须多一条**生产**命中。宽 pathspec 的理由见 README「门禁写法约定」——仓库根 `src/` 也编进 `:app`) |
| E5 | `AvatarStack` 的形参表逐字可用(本票不猜它) | `totalParticipantCount: Int,` + `layers: List<ChatAvatarSpec>`(`AvatarStack.kt`) | `git grep -n --untracked -F "totalParticipantCount: Int," -- core/chatui/src/main` |
| E6 | 单层直接委托 `ChatAvatar`(I3)→ **1:1 会话的页头就是一个盘,不需要任何分支代码** | `// I3:唯一的单层形态直接委托,尺寸原样透传。`(`AvatarStack.kt`) | `git grep -n --untracked -F "唯一的单层形态直接委托" -- core/chatui/src/main` |
| E7 | `conversation_image_parts_view` **在两张库里各建一次、全仓零读者**:Room 侧 `@DatabaseView`(views 列表) + legacy 侧 `DatabaseHelper.kt` 的 `ConversationImagePartsView.getCreateSql(),`(绞杀期双库,ADR-0003)。它的**判死证据是它自己的 KDoc**(`src/com/android/messaging/datamodel/ConversationImagePartsView.kt`,原文分三行、每行单独可 grep:"S7b L2.2:photoviewer 的 UI 查询消费面已死(provider + vendor builder 删除)" / "唯一读者 DatabaseHelper create 列表 + SchemaParityTest 字节级" / "删除须与 :core:data 的 Room view 同步")——Room 视图 KDoc 那句"photoviewer 分页数据源"是**旧设计意图的残留陈述**,不是现状。本票是 Room 侧的**第一个**读者 | `viewName = "conversation_image_parts_view",` + `ConversationImagePartsView::class,` + `ConversationImagePartsView.getCreateSql(),`;`FROM conversation_image_parts_view` **EXIT=1**(pathspec 含仓库根 `src/`,见 README 门禁那条) | `git grep -n --untracked -F "FROM conversation_image_parts_view" -- app core feature build-logic gradle src res assets; echo "EXIT=$?"`(期望 exit 1)+ `git grep -n --untracked -F "ConversationImagePartsView.getCreateSql()," -- src` |
| E8 | 视图 SQL 被 parity 测试逐字锁(本票不许改它) | `assertSelectBody(room, "conversation_image_parts_view",` | `git grep -n --untracked -F "assertSelectBody(room, \"conversation_image_parts_view\"," -- app/src/test` |
| E9 | 视图**只含图片**、**不滤草稿**、**排序是 ASC** | `" WHERE parts.content_type like 'image/%'"` / `" ORDER BY messages.received_timestamp ASC, parts._id ASC"`(`LegacySchemaSql.kt`,草稿状态只作为**列**输出:`"messages.message_status as message_status "`) | `git grep -n --untracked -F "WHERE parts.content_type like 'image/%'" -- core/data/src/main` |
| E10 | 草稿剔除谓词的**现网同形句**在消息流查询里 | `"AND messages.message_status <> 3"`(`ConversationDao.kt` 的 `observeAttachmentPartRows`) | `git grep -n --untracked -F "\"AND messages.message_status <> 3\"" -- core/data/src/main` |
| E11 | 本页已有参与者流与选项流,VM 用二元 `combine` | `repository.observeConversationOptions(conversationId),`(`PeopleAndOptionsViewModel.kt`) | `git grep -n --untracked -F "repository.observeConversationOptions(conversationId)," -- feature/conversation/src/main` |
| E12 | 全屏照片查看**已有路由**,本票不需要新 slot 接口 | `abstract fun launchFullScreenPhotoViewer(activity: Activity, initialPhoto: Uri)` + `UIIntents.get().launchFullScreenPhotoViewer(this, Uri.parse(extraToDisplay))`(`ConversationActivity.kt`) | `git grep -n --untracked -F "launchFullScreenPhotoViewer(activity: Activity, initialPhoto: Uri)" -- app/src/main` |
| E13 | 本仓**没有面向会话 UI 的链接抽取面**:`parts` 只有 `text`/`uri`/`content_type`,无 URL 列;`extractLinks` / `Linkify` 全仓零命中。**唯一的 `URLSpan` 用法在 legacy 通知面,而且做的是反方向**——`stripUrls()` 把 span 摘掉,注释原文 "Since we don't want to show URLs in notifications"(它在仓库根 `src/`,经 `app/build.gradle.kts` 的 `kotlin.srcDirs("../src")` 编进 `:app`,所以窄 pathspec 看不见它) | `@ColumnInfo(name = "text")` / `@ColumnInfo(name = "uri")`(`PartEntity.kt`);`src/com/android/messaging/datamodel/MessageNotificationState.kt` 的 `import android.text.style.URLSpan` + `val spans = text.getSpans(0, text.length, URLSpan::class.java)` | `git grep -n --untracked -i -e "extractLinks" -e "Linkify" -- app core feature build-logic gradle src res assets; echo "EXIT=$?"`(期望 exit 1)+ `git grep -n --untracked -F "text.getSpans(0, text.length, URLSpan::class.java)" -- src` |
| E14 | 拉黑名单页属另一个 feature,经 `:app` 达 | `override fun launchBlockedParticipantsActivity(context: Context)`(`UIIntentsImpl.kt`) | `git grep -n --untracked -F "launchBlockedParticipantsActivity(context: Context)" -- app/src/main` |
| E15 | 既有 smoke 只断**存在性**(不断节序、不断节数)→ G-B 的重排不与它冲突 | `composeRule.onNodeWithText("General").assertExists()` / `performScrollToNode(hasTestTag("people_participant_2"))` | `git grep -n --untracked -F "onNodeWithText(\"General\").assertExists()" -- feature/conversation/src/test` |
| E16 | 显示名回退链散在 **5 个文件 / 6 条链位**,形状**互不相同**(宽 pathspec 还会多命中 `debug/DebugScreen.kt` 的 `name=${it.fullName ?: "∅"}`——那是调试转储,不是显示名链,不计入) | ①`PeopleAndOptionsScreen.kt` 的 `val displayName = participant.fullName?.takeUnless { it.isEmpty() }`(四级:`sendDestination` → `displayDestination` → `normalizedDestination`);②同文件紧邻的 `val details = participant.fullName?.takeUnless { it.isEmpty() }`(两级,`?.let { participant.sendDestination }`)——**与①不是同一条链,别合并**;③`BlockedParticipantsScreen.kt` 同族四级;④⑤`:app/PeopleAndOptionsActivity.kt` 两处**无 `sendDestination`**的三级;⑥`RoomConversationRepository.kt` 的 `it.fullName ?: it.displayDestination ?: it.normalizedDestination`(**无 `takeUnless`**) | `git grep -n --untracked -e "fullName?.takeUnless" -e "fullName ?:" -- app core feature build-logic gradle src res assets`(实测 **7 行**命中 = 上述 6 条链位 + DebugScreen 那 1 行) |
| E17 | `ConversationRepository` 的 fake 有 **12 个文件**(接口加成员 = 12 处机械补齐) | `git grep -l` 命中 13 个文件 = 12 个测试 fake + 1 个生产实现(`RoomConversationRepository.kt`)。**两条独立 marker 交叉核过,计数一致**:`override fun observeBlockedParticipants` 与 `override fun observeConversationParticipants` 命中同一批 13 个文件 | `git grep -n --untracked -l -F "override fun observeBlockedParticipants" -- app core feature build-logic gradle src res assets`(宽 pathspec 后计数不变,仍 13) |
| E17b | `MessageRepository` 的 fake 只有 **4 个文件**,但它**今天是纯写接口**——六条成员全是 `suspend fun`,零 `Flow` 读面(KDoc 原文:"消息仓库(phase-5 U2):发送与草稿的写路径。") | `interface MessageRepository` + `suspend fun redownloadMms(messageId: String)`;fake marker `override suspend fun sendMessage` 命中 5 个文件 = 4 fake + `RoomMessageRepository.kt`(宽 pathspec 后计数不变) | `git grep -n --untracked -l -F "override suspend fun sendMessage" -- app core feature build-logic gradle src res assets` |
| E18 | 本页 6 处裸 dp 是本票的收口对象 | `.padding(horizontal = 16.dp, vertical = 14.dp)` / `.padding(start = 16.dp, top = 16.dp, bottom = 4.dp)` / `Box(modifier = Modifier.size(24.dp)` / `Spacer(modifier = Modifier.width(24.dp))` / `.padding(horizontal = 16.dp, vertical = 10.dp)` / `Spacer(modifier = Modifier.width(12.dp))` | `git grep -n --untracked -E "\b[0-9]+\.dp" -- feature/conversation/src/main/kotlin/dev/bipinnatus/messaging/feature/conversation/PeopleAndOptionsScreen.kt` |
| E19 | 方形格 + `weight` 的画法在**本仓生产面有先例**(不是无锚断言) | `import androidx.compose.foundation.layout.aspectRatio` + `.aspectRatio(1f)`(`GalleryTab.kt`) | `git grep -n --untracked -F ".aspectRatio(1f)" -- feature/mediapicker/src/main` |
| E20 | 复数资源在本仓**已在用**(成员数副行不需要临时发明机制) | `<plurals name="message_time_minutes_ago">`(`feature/conversation/src/main/res/values/strings.xml` 同目录) | `git grep -n --untracked -F "<plurals name=" -- feature/conversation/src/main/res` |
| E21 | `:app` 测试**能**驱动 compose 并读 started activity(宿主侧那条链可证) | `private val registerComposeHostActivity = TestRule { base, _ ->`(`ConversationMediaPanelTest.kt` / `PermissionCheckScreenSmokeTest.kt`)+ `import org.robolectric.Shadows` | `git grep -n --untracked -F "private val registerComposeHostActivity = TestRule { base, _ ->" -- app/src/test` |

**`[待探针]` 五条**

- **PT-1** Room 能否直接以视图 data class 作 `@Query` 返回载体
  (`@Query("SELECT * FROM conversation_image_parts_view WHERE …")` → `Flow<List<ConversationImagePartsView>>`)。
  探针问题:in-memory `BugleDatabase` 里插一条图片部件并读回。**退路已定**:DAO 侧自定义
  row 载体(`ConversationMediaRow(uri, contentType, receivedTimestamp)`),照 `AttachmentPartRow` 的既有形状。
- **PT-2** 草稿剔除在 DAO 侧真的生效:造一条 `message_status = 3` 的带图消息,
  网格查询**不**返回它(视图自己不滤,E9)。量不到就停下报告——那不是本票的实现问题,是谓词形状问题。
- **PT-3** Coil 在 Robolectric 下对 `content://` 图片走哪条分支:
  `SubcomposeAsyncImage` 的 `loading`/`error` 是否被命中(锚:`ChatAvatar.kt` 的
  `loading = { AvatarFallback(name = name, size = size) },` 是同族先例)。
  它决定 T10(网格 tile 的可断言面)写"error 占位存在"还是"像素有色"。
- **PT-4** 网格 6 格用 `Modifier.weight(1f).aspectRatio(1f)` 时,**在窄宿主里会不会把行高压塌**
  (⑦-r2 的 `fillMaxSize()` 教训:同一 fill 在不同容器里两种坏法)。
  探针问题:在 360dp 与 500dp 两档 test root 宽度下量格高(照 ②b 的状态驱动多档位手法,
  **一个 `setContent`**,P8)。
- **PT-5** 大图内存面:`thumbnailUri` 在视图里**恒为字面 NULL**(视图 data class 的 KDoc 已写明),
  所以网格只能让 Coil 按 composable 尺寸下采样。探针问题:Tile 是否真的把尺寸约束传给
  `SubcomposeAsyncImage`(`captureToImage` 量不到解码尺寸)。**量不到就登记真机复核**,
  并在 §13 W6 写明"6 格上限同时是本票的内存上限"。

---

## 4. 决定

| # | 决定 | 理由 / 否掉的路 |
|---|---|---|
| D1 | 页头 = `LazyColumn` 的**第一个 `item`**(随列表滚走,不钉住) | 与其余各节同列,不需要嵌套滚动容器;否掉:塞进 `TopAppBar`——那要改顶栏形态,而 Q7/E2 的顶栏是既有断言与旧行为锚 |
| D2 | 页头头像走 `AvatarStack(layers = <本页参与者映射>, totalParticipantCount = participants.size, size = MessagingAvatarSize.info)` | E5/E6:1:1 会话自动委托单盘,**页头一行代码不用分支**;`totalParticipantCount` 传**真实**参与者数(不是 ②b 的协议截断值 4)——本页有真流(Q8/E11)。否掉:用 `avatarTilesOf(conversation.icon)` 再解一遍协议 = 同一页两个真相 |
| D3 | 页头标题走**已在位的** `observeConversationTitle(conversationId)`,本票**不新算**标题 | 它就是 `RoomConversationRepository` 那条 `fullName ?: displayDestination ?: normalizedDestination`(E16 的第⑤处)。页头读它 = 零新真相;群聊标题的拼串语义归它自己 |
| D4 | 副行 = 成员数,走**新增 plurals 资源** `people_header_participant_count`(1 Other 两档) | E20 说明本仓已有 plurals 手法。否掉:硬编码 "N 人" 字面量——Q7 + ⑤ §9.3 的"组件不持文案"同一规矩 |
| D5 | 分区顺序 = **身份 → 参与者 → 操作 → 媒体** | 净室结构借鉴的是"身份优先的详情页";现网"常规在前"继承自 AOSP 设置清单。E15 证明重排**不碰**既有断言(它只断存在性)。行为变更进 §13 W1 |
| D6 | 媒体网格 = **一行 3 格 × 2 行**,固定 6 件上限(`MessagingMediaGrid.maxTiles`) | 上限是产品呈现值,同时是**内存上限**(PT-5)。否掉:`LazyVerticalGrid` 嵌进 `LazyColumn`——两个嵌套滚动容器,高度不可判定 |
| D7 | 每格 `Modifier.weight(1f).aspectRatio(1f)`(E19 的先例),间隙 `MessagingMediaGrid.tileGap` | 3 格铺满行宽且不写死格宽 = 窄屏不溢出。PT-4 量压塌风险 |
| D8 | 网格数据走**新增的一条 DAO 查询**,读现成视图;SQL 侧自带 `ORDER BY received_timestamp DESC LIMIT :limit` + 草稿剔除 | E7(视图零读者)/E9(视图排 ASC、不滤草稿)。**不改视图 SQL**(Q4/E8)。谓词 `"AND message_status <> 3"` 与 E10 同形 → 这是本票**唯一**的重复真相,登记 R-2 + G8 钉"全仓该句恰好 2 处" |
| D9 | `LIMIT` 进**域签名**:`fun observeConversationMedia(conversationId: String, limit: Int): Flow<List<ConversationMediaTile>>` | 只有 SQL 侧 LIMIT 能防"整会话图片全驻留"(同 ④a D11 的论证)。UI 传 `MessagingMediaGrid.maxTiles`,所以 6 的真相在令牌里而不是散在 UI(G6) |
| D10 | 新形状 `data class ConversationMediaTile(val uri: String, val contentType: String, val receivedTimestamp: Long)` 进 `:core:domain` | 否掉复用 `MessageAttachment(uri, contentType)`:它缺排序依据,且"一条消息的附件"与"会话级媒体格"是两个概念(混用会让 ③ 的气泡面跟着抖) |
| D11 | 方法挂 `ConversationRepository`,**不挂** `MessageRepository` | 本页另外两股流(participants/options)都从它取,VM 的依赖形状不变(D2 的页头也用它)。代价算过:12 个 fake 补齐(E17)。挂 `MessageRepository` 只碰 4 个 fake(E17b),但**它是一个纯写接口**(六条成员全 `suspend fun`,零 `Flow` 读面,E17b),往里塞一条读流是接口角色反转;而且 `PeopleAndOptionsViewModel` 今天不依赖它,要新增构造依赖 + `:app` 宿主 + 两个 VM 测试的构造点。**设计方按"不挂"写**,计数与角色面都留给用户裁(§13.2 R-5) |
| D12 | 显示名单点 = `:core:domain` 的 `fun participantDisplayName(participant: Participant): String`,**返回非空** | 链尾 `normalizedDestination` 是非空列(`Participant.kt` 的 `val normalizedDestination: String`),所以整条链不可能落到 null——写成 `String?` 只会逼调用点再解一次 |
| D13 | 本票只接**本页**的三处(屏的 `ParticipantRow` + `:app` 宿主的 chips 预载与通知组命名两处);②`BlockedParticipantsScreen` 与⑤`RoomConversationRepository` 的 title 链**不动** | E16 证明五处**不同形**:④⑤两处没有 `takeUnless`(空串会透出)。合并 = 改行为,属独立裁决(R-3) |
| D14 | 网格点击 = 新回调 `onOpenPhoto: (String) -> Unit`,`:app` 宿主实现为 E12 的 `launchFullScreenPhotoViewer(this, Uri.parse(uri))` | 跨 feature 禁令 Q1:会话页与照片查看页**都不引用对方**;`:app` 早已装好这条路 |

---

## 5. 页头契约（逐字签名）

```kotlin
/**
 * 会话身份页头(规格 ⑥ D1–D4):`AvatarStack` + 标题 + 成员数副行,作为列表首 item。
 *
 * 头像档位恒为 `MessagingAvatarSize.info`(96dp,⑥ 是它的第一个生产调用点);
 * 形参里没有 size——把"详情页头像多大"这件事留在规格里,调用点改不动它。
 *
 * @param title   会话标题,来自 `observeConversationTitle`(D3);null/空 → 不画文本行,
 *                头像仍画(与 [ParticipantRow] 今天的"总能算出名字"不同:标题是拼串,可能真空)。
 * @param participantCount 参与者人数(不含 self,同 `observeConversationParticipants` 的语义),
 *                驱动副行的复数资源(D4)。
 * @param layers  成员盘,顺序即叠放顺序(`AvatarStack` 的 D9:`layers[0]` 画在最上层且最靠左)。
 */
@Composable
private fun ConversationIdentityHeader(
    title: String?,
    participantCount: Int,
    layers: List<ChatAvatarSpec>,
    modifier: Modifier = Modifier,
)
```

- 它是 `PeopleAndOptionsScreen.kt` 里的 **private** Composable(不新增 chatui 原语:
  页头是"这一页的排布",不是可复用原语——与 `ChatListRow` 那种原语不同类)。
- `layers` 的映射在**同一文件**内,私有 `fun participantAvatarLayers(participants: List<Participant>)`
  → `ChatAvatarSpec(name = participantDisplayName(it), photoUri = it.profilePhotoUri)`。
  Q2 决定了映射只能在调用点做;这份 helper 是本仓**第三份**同族小函数
  (`toChatAvatarSpec` 在两个文件里各有一份,Kotlin 的 `private` 是文件私有,README R15-5:
  **别去抽公共 util**)。
- 几何:`Column(modifier.testTag("people_and_options_header").padding(…))`,
  盘居中、标题 `titleMedium` + `maxLines = 1`、副行 `bodySmall` + `onSurfaceVariant`。
- 空参与者(`participants.isEmpty()`)时 `layers` 为空:交给 `AvatarStack` 自己的兜底分支
  ——**本票不写空列表防御**(照 `AvatarStack` KDoc 里"长度 ≥1 由解析器保证,本组件不写空列表
  的防御分支"的同一克制);但页头**必须**在 `layers.isEmpty()` 时改画
  `ChatAvatar(name = title, photoUri = null, size = MessagingAvatarSize.info)`?
  **否掉**:那是一条新的分支真相。决定:**空参与者时页头整块不画**(D1 的 item 直接跳过),
  并登记进 §13 W5;理由:本页的参与者流是 Room 失效驱动,真空只在"会话刚建、参与者未回"时出现,
  画一个没有身份的 96dp 圆盘比不画更容易被读成 bug。

---

## 6. 媒体网格契约（数据 + 呈现）

### 6.1 DAO（新增**一条**,落在 `ConversationDao.kt`）

```kotlin
    /**
     * 会话内最新 `:limit` 张图片附件(规格 ⑥ D8):读**已在位**的
     * `conversation_image_parts_view`(它自己已按 `content_type like 'image/%'` 过滤,
     * 视图体被 SchemaParityTest 逐字锁着,本票不改它),
     * 顺序与上限在**本查询**侧表达(视图是 ASC,详情页要"最新在前")。
     *
     * 草稿剔除在本侧:视图不滤(它只把 message_status 作为列输出),
     * 谓词与 [observeAttachmentPartRows] 的 `"AND messages.message_status <> 3"` 同形——
     * 这是规格 ⑥ 登记的第二处真相(R-2 / 门禁 G8)。
     */
    @Query(
        "SELECT uri, contentUri, contentType, received_timestamp AS receivedTimestamp, " +
        "message_status AS status FROM conversation_image_parts_view " +
        "WHERE conversation_id = :conversationId AND status <> 3 " +
        "ORDER BY received_timestamp DESC LIMIT :limit",
    )
    fun observeConversationMediaRows(conversationId: Long, limit: Int): Flow<List<ConversationMediaRow>>
```

- **`SELECT` 的列名/别名照现网视图的输出列**(`uri` / `contentUri` / `contentType` /
  `received_timestamp` / `message_status`,§3 E9 那七行原文);
  `ConversationMediaRow` 是 DAO 侧的 row 载体(PT-1 的主案是复用视图 data class,
  退路才是这个——**两者只落一个**,交付报告写明用了哪个)。
- `contentUri` 与 `uri` 在视图里是**同一列的两个别名**(`parts.uri as uri` / `parts.uri as contentUri`),
  本票取 **`contentUri`**——它是 photoviewer 那条数据源的既有别名的载体(Dao 映射时只读它),
  并把这条选择写进 row 载体的 KDoc,免得后来者以为两者不同。
- **不建 `@DatabaseView`、不动 `BugleDatabase`**(G3 diff 门)。

### 6.2 仓库 + 域

- `RoomConversationRepository.observeConversationMedia(conversationId, limit)`:
  按 Q5 的既有形状解 id(`toLongOrNull() ?: return flowOf(emptyList())`),
  映射 `ConversationMediaTile(uri = row.contentUri.orEmpty(), contentType = …, receivedTimestamp = …)`。
  **`contentUri` 为 null 的行直接丢弃**(`LEFT JOIN parts` 允许无部件的消息行?不——视图已按
  `parts.content_type like 'image/%'` 过滤,无部件行进不来;所以 null 只可能来自脏数据,丢弃即正确)。
- `ConversationRepository` 加一条成员(E17:12 个 fake 各补 `flowOf(emptyList())`,
  注释照 Q6 的既有写法标票号)。

### 6.3 VM

`PeopleAndOptionsUiState` 增 `val media: List<ConversationMediaTile> = emptyList()`、
`val title: String? = null`;`combine` 由二元改**多元**(现网是
`combine(a, b) { … }` 的具名形参形状,§3 E11)——**决定**:用
`combine(flows = listOf(…4 股…))` 会丢静态类型,所以保持**具名多形参**写法,
分两层 `combine`:先 `combine(participants, options) { … }` 再 `combine(_, titleMedia) { … }`,
可读性与现网一致。VM 的三条写方法一字不动(Q: 委托缝不改)。

### 6.4 呈现

```kotlin
@Composable
private fun ConversationMediaGrid(
    tiles: List<ConversationMediaTile>,
    onOpenPhoto: (String) -> Unit,
    modifier: Modifier = Modifier,
)
```

- `tiles.isEmpty()` → **整节不画**(节头也不画;D5 的第四节在无媒体时不该留一个空节头)。
- 两行 × 三格:`Column { Row(…spacedBy(tileGap)) { chunk.take(3) } ; if (size > 3) Row(…) }`;
  每格 `SubcomposeAsyncImage(model = tile.uri, …, modifier = Modifier.weight(1f)
  .aspectRatio(1f).clip(MessagingShapes.attachment).clickable { onOpenPhoto(tile.uri) })`
  (E19 的先例 + PT-3 的分支)。
- testTag:`people_media_grid_root` + 每格 `people_media_tile_<序号>`(序号而非 uri:
  uri 含 `/` 与 `:`,tag 里塞它是给自己找解析麻烦)。
- **contentDescription**:每格用既有资源串 `conversation_attachment_image`(气泡图片附件在用),
  网格不新写文案(Q7/⑤ §9.3 同一规矩)。

---

## 7. 显示名单点（`:core:domain`）

```kotlin
/**
 * 参与者显示名(规格 ⑥ D12/D13)。链序 = `PeopleAndOptionsScreen` 的参与者行
 * 今天用的那一条(S7a P3/P4 的取数锚),逐字为:
 * fullName(非空串)→ sendDestination → displayDestination → normalizedDestination。
 *
 * 返回**非空**:[Participant.normalizedDestination] 是非空列,链尾不可能落空。
 *
 * 本仓另有四处平行回退链且**形状不同**(规格 ⑥ §3 E16);它们**不**由本票收口——
 * 收口会改它们的输出(那两处不跳空串)。
 */
fun participantDisplayName(participant: Participant): String
```

- 落在新文件 `core/domain/src/main/kotlin/dev/bipinnatus/messaging/core/domain/ParticipantDisplayName.kt`,
  **零 Android import**(`:core:domain` 的既有纪律,④a Q1 同条)→ 门禁 G7。
- 本页三处接入:屏的 `ParticipantRow`(取 `displayName`)、`:app` 宿主的 chips 预载与
  通知组命名。`:app` 那两处今天**没有** `sendDestination` 档(D13 的表里第③④处),
  接上单点**会**让它们的输出多一个候选——这条**是行为变更**,进 §13 W3。
- 不变式 **I-1**:`participantDisplayName` 的输出**永不为空白串**(链尾非空列);
  **I-2**:同一条 `Participant` 在本页的头像 `name` 与行文本**同源**(都走这个函数)。

---

## 8. 令牌追加（`Dimens.kt`,只加不改数值）

```kotlin
/**
 * 会话身份页头几何(规格 ⑥)。头像**不在这里**——它是 `MessagingAvatarSize.info`(② 立的档,
 * ⑥ 是第一个调用点);这里只管页头自己的内缩与间隙。
 * 使用锚 = `git grep -n "MessagingPeopleHeader\." -- feature/conversation`。
 */
object MessagingPeopleHeader {
    /** 页头左右内缩。provenance = `m3-default`(16dp,与 `MessagingRow.horizontalPadding` 同档)。 */
    val horizontalPadding: Dp = MessagingSpacing.l

    /** 页头上下内缩。provenance = `us`(详情页首块比列表行需要更多留白)。 */
    val verticalPadding: Dp = 20.dp

    /** 盘到标题的缝。provenance = `us`。 */
    val titleGap: Dp = MessagingSpacing.m

    /** 标题到副行的缝。provenance = `us`。 */
    val subtitleGap: Dp = MessagingSpacing.xs
}

/**
 * 会话媒体网格几何(规格 ⑥)。`maxTiles` 既是呈现上限也是**内存上限**(§3 PT-5)。
 * 使用锚 = `git grep -n "MessagingMediaGrid\." -- feature/conversation`。
 */
object MessagingMediaGrid {
    /** 最多几格。provenance = `us`(= 3 列 × 2 行,D6)。 */
    const val maxTiles: Int = 6

    /** 每行几格。provenance = `us`(D7 的 `weight(1f)` 算术的分母)。 */
    const val columnsPerRow: Int = 3

    /** 格间隙。provenance = `us`。 */
    val tileGap: Dp = MessagingSpacing.xs

    /** 媒体节与上一节的间顶留白。provenance = `us`。 */
    val sectionTopPadding: Dp = MessagingSpacing.l
}

/**
 * 会话操作行几何(规格 ⑥)。E18 六处裸 dp 里**没有现成档**的两处开在这里,其余四处
 * 复用 `MessagingRow.horizontalPadding` / `MessagingSpacing.m` / `.xs` / `.l`。
 * 使用锚 = `git grep -n "MessagingPeopleOption\." -- feature/conversation`。
 */
object MessagingPeopleOption {
    /** 操作行垂直内缩。provenance = `current-code`(数值 = 本票删掉的那条 `vertical = 14.dp` 字面量,E18 的锚)。 */
    val rowVerticalPadding: Dp = 14.dp

    /** 行首图标位。**复用** `MessagingSwipe.iconSize`(那一档 provenance = `m3-default`),不新开数值。 */
    val iconSlotSize: Dp = MessagingSwipe.iconSize
}
```

- 操作行的 6 处裸 dp(E18)收进**已有**档:`MessagingRow.horizontalPadding`(16)、
  `MessagingSpacing.m`(12)、`MessagingSpacing.xs`(4)、`MessagingSpacing.l`(16)。
  **两处没有现成档**:`vertical = 14.dp`(操作行垂直内缩)与头像 `Box(size = 24.dp)`
  → 开 `MessagingPeopleOption` 两档:`rowVerticalPadding: Dp = 14.dp`(provenance
  `current-code`,数值 = 本票删掉的那条字面量,E18 的锚)与 `iconSlotSize: Dp = MessagingSwipe.iconSize`
  (**复用** 24dp 那一档,不新开——Dimens 的头注释就写着"新增档位前先看这里能不能复用")。
- **三个新对象都要进 `DesignTokenContractTest`**:`people header scale is 16 20 12 4` /
  `people option scale is 14` / `media grid scale is 6 3 4 16`(手法照现网
  `bubble geometry scale is 078 200 240 2 2 56`;`Int` 档用 `assertEquals(6, …)` 不带 delta)。
- §8 的 `verticalPadding = 20.dp` 与 ④a 的 `rowVerticalPadding = 10.dp`、
  `placeholderRowHeight = 60/56.dp` 一律**不合并**(R-6):跨页统一留白是一次设计裁决,不是本票的顺手动作。

---

## 9. 调用点改造

### 9.1 `feature/conversation/PeopleAndOptionsScreen.kt`

- 签名追加一条出参:`onOpenPhoto: (String) -> Unit`(放在 `onOpenNotifications` 之后,
  与既有"回调出参"纪律同形)。**默认值不加**——这是本页唯一宿主,加了默认值就等于让宿主忘记接线。
- 顺序:`item { ConversationIdentityHeader(…) }` → 参与者节 → 常规(操作)节 → 媒体节(D5)。
  既有 8 个 testTag 与全部资源串**一字不改**(E15/Q7)。
- `ParticipantRow` 的 `ChatAvatar(size = MessagingAvatarSize.picker)` **保持不变**(E3):
  参与者行不是页头;96dp 只在页头出现一次。

### 9.2 `:app` 宿主 `PeopleAndOptionsActivity.kt`

- `PeopleAndOptionsScreen(…, onOpenPhoto = { uri ->
  UIIntents.get().launchFullScreenPhotoViewer(this, Uri.parse(uri)) })`(E12/D14)。
- chips 预载与通知组命名两处回退链 → `participantDisplayName(p)`(D13,注意 W3)。

### 9.3 新资源串(两侧同批,G5 的对称门)

`people_header_participant_count`(plurals,`%d participant` / `%d participants`;zh:
`%d 位参与者`)、`people_options_section_media`("Media"/"媒体")。
**共 1 plurals + 1 string**,`values/` 与 `values-zh-rCN/` 各一份。

---

## 10. 交付文件清单

**新增**:`core/domain/…/ParticipantDisplayName.kt`、`core/domain/…/ConversationMediaTile.kt`、
`core/data/…/dao/ConversationDao.kt` 里**一条查询 + 一个 row 载体**(或复用视图 data class,PT-1);
测试:`ParticipantDisplayNameTest`(纯函数)、`ConversationMediaQueryTest`(in-memory Room)、
`PeopleAndOptionsMediaTest`(屏)、`app/…/PeopleAndOptionsPhotoLaunchTest`(`:app` 集成,E21 手法)、
`SchemaParityTest` **不动**(它已经替本票守住了视图)。

**修改**:`ConversationRepository.kt`(+1 成员)、`RoomConversationRepository.kt`(+1 实现)、
`PeopleAndOptionsScreen.kt`、`PeopleAndOptionsViewModel.kt`、`feature/conversation` 两份 strings.xml、
`Dimens.kt`、`DesignTokenContractTest.kt`、`:app/PeopleAndOptionsActivity.kt`、
**12 个 `ConversationRepository` fake 各补一条方法**(E17,注释标票号;T12 单列其中两个)。

**删除**:无。**新增依赖:无**(§14.1)。

---

## 11. 测试规格(T1–T14)

- **T1** `participantDisplayName` 链序真值表(纯函数):`fullName=""` 必须被跳过(链的第一档是
  "非空 fullName",不是"非 null");四档逐个退化;全链只剩 `normalizedDestination` 时输出它。
- **T2** 页头存在 + tag:`people_and_options_header` 命中;`onNodeWithText("Alice")` 仍在(E15 的既有断言不许动)。
- **T3** **`info` 档的第一次消费**:页头的头像节点宽高等于 `MessagingAvatarSize.info`
  (照 ② 的 `ChatAvatarSizeTest` 手法,`assertWidthIsEqualTo`;**不是**像素门)。
- **T4** 1:1 与群聊两形态都画得出一个头像形:1 人 → 单盘(I6 的委托面);4 人 →
  `chat_avatar_stack_layer_0` + `chat_avatar_stack_badge` 命中(`AvatarStackTest` 的同款 tag)。
- **T5** 标题为 null → 页头**不画标题文本**但**画头像与副行**(D3 的边界)。
- **T6** 参与者为空 → 页头整块不画(§5 末的裁定),页面其余两节照常。
- **T7** 媒体查询:6 件以上只回 6 件、**最新在前**、`status = 3` 被剔除(PT-2)。
- **T8** 网格呈现:7 件输入 → 屏上 **6** 格;4 件 → 第二行只有 1 格;0 件 → `people_media_grid_root`
  **不存在**且 `Media` 节头也不存在(D6/§6.4)。
- **T9** 点击一格 → `onOpenPhoto` 收到**那一格的 uri**(用日志列表断 `fired == listOf(uri)`;
  Q10:`performClick()` 就是真实触摸)。
- **T10** tile 的 Coil 分支:按 PT-3 的量法写"error 占位存在"或"该格像素有色"之一,**不许两条都写**、
  不许写"图片加载成功"。
- **T11** `:app` 集成:`onOpenPhoto` 路径上 `Shadows.shadowOf(activity).nextStartedActivity`
  的 component == `BuglePhotoViewActivity`(E12/E21;这是"跨 feature 禁令下这条路真的通"的唯一锁)。
- **T12** 既有 `PeopleAndOptionsScreenSmokeTest` / `PeopleAndOptionsViewModelTest`:
  **只**允许补 fake 的新成员与 `onOpenPhoto = {}` 形参,**断言一条不许改**(Q7);
  交付报告单列这两个文件 + 其余 10 个 fake 的 diff。
- **T13** 令牌取值:§8 三条 `DesignTokenContractTest` 新测试。
- **T14** 变异检验(C 专用,不入交付):把 D12 的链序里 `sendDestination` 与
  `displayDestination` 对调 → T1 必须红;把 `LIMIT` 从 SQL 挪到 Kotlin 侧 `take(6)` →
  T7 的"只读 6 行"面(可用 `querySql` 断 DAO 查询串含 `LIMIT`)必须红。

### 11.5 探针读数表(交付时填,探针删)

五行(PT-1…PT-5),每行"命令 + 读数 + 采用主案还是退路"。
PT-1/PT-2 在 `:core:data` 的 in-memory 测试里量,PT-3/PT-4/PT-5 在 `:feature:conversation` 的
compose 测试里量;复跑命令各贴一条,**不与 `assembleDebug` 串同一条命令**。

**本票不可证的面**(交付报告写"真机复核",不写通过):大图下采样(PT-5)、
96dp 页头在真机字体缩放下的观感(W5)、`content://` 附件在 Coil 真机管线里的加载(T10 只能证分支)、
长按复制号码(不在本票面)。

---

## 12. 门禁(交付报告须逐条贴命令与退出码;命令不接管道)

- **G1** 页头头像档单点:`git grep -n --untracked -F "MessagingAvatarSize.info" -- app core feature build-logic gradle src res assets` →
  命中集合 = {`Dimens.kt` 的声明、`DesignTokenContractTest.kt` 的取值锁、`PeopleAndOptionsScreen.kt`}
  (本票**新增**第三条:E4 的零消费者状态由此关闭。pathspec 含仓库根 `src/`——理由见 README「门禁写法约定」)。
- **G2** 不猜 `AvatarStack` 的形参:`git grep -n --untracked -E "AvatarStack\(.*size *=" -- feature` →
  **exit 0**(必须有具名 `size =` 形态)且 `git grep -n --untracked -F "Modifier.size(" -- feature/conversation/src/main/kotlin/dev/bipinnatus/messaging/feature/conversation/PeopleAndOptionsScreen.kt` → **exit 1**(Q3:"调用点不得带尺寸")。
- **G3** schema 面一字不动(本票排在 ④a 之后,所以**只能按 diff 判**):
  `git diff --exit-code <⑥基线 sha> -- core/data/src/main/kotlin/dev/bipinnatus/messaging/core/data/BugleDatabase.kt core/data/src/main/kotlin/dev/bipinnatus/messaging/core/data/db/LegacySchemaSql.kt core/data/schemas` → **exit 0**(E7/E8/D8 的锁;交付报告写出基线 sha)。
- **G4** 视图 SQL 未被改写:`git grep -n --untracked -F "WHERE parts.content_type like 'image/%'" -- core/data/src/main` → **恰好 1 命中**(E9)。
- **G5** 资源串两侧对称:`diff <(git grep -ho 'name="[a-z_]*"' -- feature/conversation/src/main/res/values/strings.xml | sort) <(git grep -ho 'name="[a-z_]*"' -- feature/conversation/src/main/res/values-zh-rCN/strings.xml | sort)` → **exit 0**(§9.3)。
- **G6** 网格上限不散落:`git grep -n --untracked -e "take(6)" -e "limit = 6" -- feature core; echo "EXIT=$?"` → **exit 1**(D9:6 的唯一真相是 `MessagingMediaGrid.maxTiles`)。
- **G7** `:core:domain` 零 Android import:`git grep -n --untracked -e "import android." -e "import androidx." -- core/domain/src/main/kotlin/dev/bipinnatus/messaging/core/domain/ParticipantDisplayName.kt core/domain/src/main/kotlin/dev/bipinnatus/messaging/core/domain/ConversationMediaTile.kt; echo "EXIT=$?"` → **exit 1**。
- **G8** 草稿谓词只两处:`git grep -n --untracked -c -F "message_status <> 3" -- core/data/src/main` → **文件集合恰好 = {`ConversationDao.kt`}`**、命中行数 = **2**(R-2 记账:消息流一条 + 本票一条;出现第三条就是又开了一个真相)。
- **G9** 本票交付面零裸 dp:`git grep -n --untracked -E "\b[0-9]+\.dp" -- feature/conversation/src/main/kotlin/dev/bipinnatus/messaging/feature/conversation/PeopleAndOptionsScreen.kt; echo "EXIT=$?"` → **exit 1**(E18 的 6 处是本票的删除对象;跑门前后各贴一次,证明它从 6 命中变 0 命中)。
- **G10** 跨 feature 禁令:`git grep -n --untracked -e "import dev.bipinnatus.messaging.feature.photoviewer" -e "import dev.bipinnatus.messaging.feature.conversationlist" -- feature/conversation/src/main; echo "EXIT=$?"` → **exit 1**(D14/Q1)。
- **G11** 净室:`git grep -n --untracked -i "getstream" -- app core feature build-logic gradle src res assets '*.kts' '*.pro'` → **exit 1**。**永不 `-- .`**;pathspec 必须含仓库根 `src/` `res/` `assets/`(经 `app/build.gradle.kts` 的 `srcDirs("../src")` 编进 `:app`,窄写法等于空跑;见 README「门禁写法约定」)。

真跑门(分次跑,分别贴退出码;feature 面**不允许任何既有失败**):
`./gradlew :core:domain:testDebugUnitTest :core:data:testDebugUnitTest --offline`
→ `./gradlew :feature:conversation:testDebugUnitTest --offline`
→ `./gradlew :app:testDebugUnitTest --offline` → `./gradlew assembleDebug`。

---

## 13. 预期行为/视觉变更白名单

| # | 变更 | 依据 |
|---|---|---|
| W1 | 分区顺序改为"身份 → 参与者 → 操作 → 媒体"(今天"常规"在前) | D5;既有断言不受影响(E15) |
| W2 | 页面顶部多出一块 96dp 头像 + 标题 + 成员数副行(今天没有页头) | G-A/D1–D4 |
| W3 | `:app` 宿主的 chips 预载名与通知组名**多一个候选档**(`sendDestination`) | D13:两处链从三档变四档,**这是行为变更**,不是收口副产品 |
| W4 | 新增"媒体"节:会话最新 6 张图片,点击进全屏照片查看器 | G-C/D6/D14 |
| W5 | 参与者流为空时**整块页头不画**(今天没有页头,谈不上回归) | §5 末 |
| W6 | 6 格上限同时是本票的**内存上限**(`thumbnailUri` 恒 NULL,只能靠下采样) | D6/PT-5 |
| W7 | 操作行/参与者行的裸 dp 换成令牌后**观感应为零变化**(同值换名) | E18/§8 |

---

## 14. 明确不做 + 后续登记

### 14.1 依赖面：**零新增依赖**

`AvatarStack`/`ChatAvatar` 在 chatui 已在位(coil3.compose 由 ② 引入);
DAO/Room/paging 在 `:core:data`;compose foundation 由 `messaging.compose` 约定给齐;
照片查看的路由在 `:app` 已在位(E12)。链接节不做的实证理由见 E13(不是"暂不",是"没有数据面")。

### 14.2 登记

- **R-1** 视频节:视图 SQL 只过 `image/%`(E9)。要视频需要**新增查询或改视图**(改视图 = 动
  parity 锁的那条,另票裁),外加播放面(本仓现在只有静图查看器)。
- **R-2** 草稿谓词 `message_status <> 3` 的第二处真相(G8 记账)。统一成一条 SQL 常量的代价是
  `@Query` 必须编译期字符串常量,Room 不允许拼接——所以这条**只能靠门禁数命中**,不是"没做好"。
- **R-3** 显示名链的另两处(`BlockedParticipantsScreen`、`RoomConversationRepository` 的 title 链):
  形状不同(E16),收口 = 改它们的输出,属独立裁决。
- **R-4** 参与者行长按复制号码(S7a 申报"暂不迁移"):它需要对话框 + 剪贴板权限语义,
  不在详情页重写范围内。
- **R-5** `observeConversationMedia` 挂 `ConversationRepository`(12 个 fake,E17)还是
  `MessageRepository`(4 个 fake,E17b;但它是**纯写接口**——放进去一条 `Flow` 读流要同时给
  `PeopleAndOptionsViewModel` 新增构造依赖 + `:app` 宿主 + 两个 VM 测试的构造点)。
  **待用户裁**,本票按前者写;设计方读数后倾向已写在 D11。
- **R-6** 留白档统一:本页 20dp / ④a 10dp / ③ 56dp vs ④a 60dp 三族。跨页统一是一次设计裁决。
- **R-7** 页头是否该可点进"联系人详情页"(本仓没有那个页,⑥ 就是最接近的页面)。
- **R-8** 媒体网格做"查看全部相册"(需要序列浏览,`launchFullScreenPhotoViewer` 只带一张 E12)。

---

## 15. Inspiration (clean-room)

本票借鉴的是**页面结构**:会话详情以身份开头(大头像 + 名称 + 成员数),其下依次是参与者、
可执行操作、以及会话内共享的图片缩略网格,点缩略图进全屏查看器。实现全部走本仓已在位的
公开 API——`:core:chatui` 的 `AvatarStack` / `ChatAvatar`(②/②b 的净室原语)、
`foundation` 1.12.1 的 `weight` + `aspectRatio`(本仓 `GalleryTab` 已在用,E19)、
`material3` 1.4.0 的 `SubcomposeAsyncImage` 走 Coil 3.6.3、`Room` 对**本仓自有视图**的一条新查询、
以及 `:app` 早已装好的照片查看路由(E12)。
96dp 档、20dp 页头留白、3 列 6 格、"空参与者不画页头"、链序与四档命名(D12)都是**本仓自己的
算术与裁断**(provenance 逐条标在 §8);`content_type like 'image/%'` 的谓词与
`conversation_image_parts_view` 的列名来自本仓自己的历史 schema 与 Android framework 公开契约,
不是上游实现的知识。
未复制、未移植、未改名引用上游 Stream Chat Android 的任何源码、类名、函数名、资源名、
字符串字面量或包名。
