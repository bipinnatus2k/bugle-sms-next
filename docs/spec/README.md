# 聊天 UI 移植规格索引

本轮 9 份规格。**执行顺序就是下表排列顺序**(①②②b⑦③⑤④a④b⑥),不要跳号开工。

流程约束见 `docs/adr/0005-clean-room-chat-ui-port.md`:设计方写规格 → 无上下文实现方
按规格实现 → 审计方对照规格验收并执行 KDoc 一致性审计。实现方发现规格与实际代码矛盾
时停下来报告,不得自行改数值。

状态取值:`规格就绪，待实现` / `未开始` / `进行中` / `已实现待审计` / `已审计`
(`未开始` 现在只作历史值——九份规格文件已全部落盘)

> **2026-10-25 追记(规格重规划)**:chatui 规格重规划(chatui-spec-replan 票)产出三份
> 三层规格草案,经同日 grilling 全部落定,**已裁定生效**——
> [`drafts/03-bubble-and-overlay-draft.md`](drafts/03-bubble-and-overlay-draft.md)(气泡 +
> 全屏覆盖窗浮层 + 共享元素过渡,**替代 ③-r2 方向**,DropdownMenu 路线作废)、
> [`drafts/05-composer-capsule-draft.md`](drafts/05-composer-capsule-draft.md)(composer 胶囊
> 自绘切片,⑤ 原票其余裁定照旧)、[`drafts/07-list-row-and-swipe-draft.md`](drafts/07-list-row-and-swipe-draft.md)
> (三层化补齐,六格维持现网)。动画数值按用户裁定整体调慢 ~1.2×(provenance `us`,
> 参照原值保留可溯)。实施载体 = 批2;`drafts/00-template.md` 为后续组件的三层文体模板。

| # | 规格 | 文件 | 状态 |
|---|---|---|---|
| ① | `:core:chatui` 模块骨架 + 设计令牌单点 | [`01-chatui-module-and-design-tokens.md`](01-chatui-module-and-design-tokens.md) | 已审计（判定"接受"；C 报出的规格侧缺陷由设计方在第 9.2 节裁决收口，写 ② 时浮出的四处修订在第 9.4 节） |
| ② | 头像原语 `ChatAvatar` + 6 个调用点迁移 + 退役 `ContactAvatar` | [`02-chat-avatar-and-call-sites.md`](02-chat-avatar-and-call-sites.md) | 已审计（C 判"有条件接受"，7 项条件已在第 14 节 R14-1…R14-7 全部收口；设计方复跑四条零命中门 + 契约/度量测试 + `assembleDebug` 全绿。**整票已提交 `ed13d420`（规格文档同批）**） |
| ②b | 列表行参与者投影 + `AvatarStack` | [`02b-participant-projection-and-avatar-stack.md`](02b-participant-projection-and-avatar-stack.md) | 已审计(C 判"有条件接受";4 条待收口在第 16 节 R16-1…R16-4 全部收口:1 条是门的缺陷,3 条 KDoc 指称由设计方改掉。两次变异检验均按预期转红且 sha256 前后一致;T1–T16 无空洞;G1′…G10′ 复跑除 G7 外全通过,而 G7 是 ②b 把 pathspec 写宽了——已照 ①§7.3/②§10 收窄)。路线在写票时改过:不新增读模型/DAO 查询,改为**解析 `conversations.icon` 里已有的 `messaging://avatar/g?p=…` 协议串**(第 0 节记了否掉的三条路)。**整票已提交 `b76a4bdd`** |
| ⑦ | 会话列表行 + reveal-in-place 侧滑 + 列表长按浮层 | [`07-conversation-list-row-and-swipe.md`](07-conversation-list-row-and-swipe.md) | **已实现、已审计**;五轮增量各成笔:⑦ 整票 `dd97aa2d` → ⑦-r2 `2cf26e72`(docs `3b36a8dc`)→ ⑦-r3 `2f614b99`(docs `5fa0a872`)→ ⑦-r4 代码 **`ec0899fb`**(文档笔 **`8a7e2753`**,登记手法照 ⑦-r2 那轮的 `3b36a8dc`)→ ⑦-r5 代码 **`4e496060`**(文档笔随后,照 ⑦-r2 那轮 `3b36a8dc` 的登记手法)。**C 的两轴审计已跑完**(基准 `b76a4bdd`,Standards 与 Spec 共 18 条发现),处置三条线:行为级那条(W14 跨行互斥没闭合)→ ⑦-r4 两处修法 + 两条新锁,记 **§18**(D23 / D24);文档与注释失实 → C-1–C-15 在 r3 收口(§17.10)、C-16–C-22 在 r4 收口(§18.5);三条待裁(边缘 24dp 死区、G8 净室盲区、upstream 死锚族)→ §13.2 **R-10 / R-11 / R-12**,不阻塞 ③。**契约演进留痕**:触发模型 reveal-then-tap(§17,取代 D4;每侧 1–2 动作、揭示态外提 Screen、新增 G13–G16 与 W11–W14)、行去 m3 化(§16 / D15:`SubcomposeLayout` 自实现 + 令牌 `MessagingRow` 16/12/64/16 ⇒ W8 作废、W10 新增、G11 翻转、G12 新增)、揭示层尺寸只能 `matchParentSize()`(§3.12 + T15)、m3 槽里的 `Modifier.weight(1f)` 从来读不到(§3.11 ⇒ W9)、**滚动中禁侧滑**(⑦-r5 / 用户裁"禁用 + 收回 + 吞掉点击":三只门全读 `LazyListState.isScrollInProgress` 本身 ⇒ **§19** D25 + 新锁 T19/T21 + **G17/G18**、**W15**;同轮实测 M-7/M-8/M-9 翻案了写票时"不许用 bounds 断言"那句,T20 实测确认**无可测脸**已如实记账不写成通过)。**当前读数**:`:core:chatui` 73 测、`:feature:conversationlist` 45 测全绿,G1–G18 逐条复跑记在 ⑦ §11 末注与 §19.5。早期会话编号 task #10 由本票收口(根因 §3.1);追加裁定 R-1(删除确认按行为措辞)/ R-2(选中态用底色)/ ⑦-r2 三条(尾列置顶+置底、几何基线、摘要行数维持现网)已折进 |
| ③ | 气泡操作浮层 + 手势矩阵 + SIM 区段 | [`03-bubble-action-overlay-and-gestures.md`](03-bubble-action-overlay-and-gestures.md) | **已实现待审计**(2026-10-23 交付,③-a…③-f 六段一轮)。**交付读数**:`:core:chatui` **72 测**、`:feature:conversation` **58 测**全绿(新增 `ChatBubbleTest` 12 / `ChatBubbleActionOverlayTest` 4 / `ConversationBubbleGestureTest` 9,既有冒烟 13 条里 7 条改了长按形状),G1–G13 逐条复跑 + G14 三条 exit 0。**规格侧 6 处失实已就地翻案并留在本票**:P5/§5.2/§10.5 的"`selected = selected` 自赋值能编译"(`'val' cannot be reassigned`,同时更正 ⑦ §5.2/§10.1/§10.5/§16 与 `ChatListRowTest` T4 的 KDoc)、§8.5 的 `rows.getOrNull`(该 API 不在 `LazyPagingItems` 面上)、§8.2 缺 `showsMeta` import、§7.2 两处 provenance 锚计数(`AttachmentChipsRow` 的假锚 + `spacedBy(4.dp)` 实为 5→4 处)、§9 交付清单漏两个测试文件、§10.4 T16 的测试形状测不出 `&& !selectionMode`。**两条门 pathspec 收窄**:`G3` 原来扫整个 chatui 而打死 ②b 的 `AvatarStack`(头像环合法用 `Modifier.border`)、`G7` 中文串半边把 zh-rCN 译文一起扫进来而与同门 G7c 的"≥5"互打死;圆角半边按用户裁收到 `200/240` 两档 ⇒ **§13.2 R-8**(`AttachmentChipsRow` 的 `8.dp` 归 ⑤)。**新浮出的工具链事实见下方"③ 回合浮出"的交付期小节**(Robolectric 墙钟不可钉、merged bounds 塌成同一矩形、日期分隔行成对且标签按整 24 小时)。写票期 7 个探针、24 条测试的结论仍然有效(那 4 条红就是结论);门禁表 G2/G4/G6/G7/G9 的 `\|` 改写在 ⑦-r3 回合完成,本轮只在其复活后的形态上收窄。**规格文档已提交 `1aef6e69`,实现代码已提交 `14af939f`(文档笔 `6c7eed67`;那一笔的 commit message 把这两个号登记成了 `b1f81d68` / `83398017`,是错的,以本行为准)**。**u8(2026-11-22 用户裁定)追加:浮层动作集扩为五条 + 多选批量复制/转发 + 转发断腿修复(DraftMessage extra 从此有消费者),D10/R-1 被推翻,见 ③ §17 与 [`docs/tickets/u8-message-action-completion.md`](../tickets/u8-message-action-completion.md)** |
| ⑤ | 底部输入区(composer + 附件面板三态 + chips + SIM 选择器) | [`05-composer-and-attachment-panel.md`](05-composer-and-attachment-panel.md) | **已实现待审计**(2026-10-23 交付)。**交付读数**:`:core:chatui` 全绿(新增 `ChatComposerBarTest` 8 / `ChatChipRowTest` 5 / `DesignTokenContractTest` +3)、`:feature:conversation` 全绿(新增 `ConversationComposerPanelTest` 5)、`:feature:mediapicker` 全绿(夹具补两个实参,既有断言零放宽)、`:app` 全绿(`ConversationMediaPanelTest` 改定位方式 + 增 1 条 W2 断言);**G1–G11 逐条复跑**,9 条零命中门已用临时 `.txt` 双向验过。**规格侧 5 处失实 + 2 处留白已就地翻案并留在本票 §16**:§5.1 缺 attach/send 两个朗读文案形参、§6 缺 `removeLabel`、D11 需要一个新的 `implementation(project(":core:designsystem"))`(`:feature:mediapicker` 此前不依赖令牌模块)、**ui-test 1.12.1 没有 `assertWidthIsGreaterThan`**、**G9 先天红**(`conversation_send_disabled_not_default` 在 zh-rCN 从来就缺,登记 R-8)。③ §13.2 R-8 留的尾巴(`AttachmentChipsRow` 的 `8.dp`)随本票闭环:`MessagingShapes.chip` 拿到第一个生产调用点,`MessagingAttachmentPanel` 把 mediapicker 四档几何收成单处真相。四件事(composer 上提 / 三态外提 / chips 常驻 / SIM 挪进 account slot)全部落地;纯附件发送的现网缺陷(§3 E3+E4)已修 |
| ④a | 通讯录镜像缓存 + A-Z 区段 | [`04a-contacts-mirror-cache-and-a-z-sections.md`](04a-contacts-mirror-cache-and-a-z-sections.md) | 规格就绪，待实现（2026-10-22 落盘。**本轮唯一动 schema 的票**:新建联系人镜像表(今天读路径是每次直查 provider)+ 在镜像上做 A-Z 区段 ⇒ `BugleDatabase.version` 4→5,门禁因此比别家重。**收件人 chip 输入框(`:core:chiptextfield`)一个字不动**。§4b 是 2026-10-22 由 ④b 写票回合追加的**两条修正**(M1 锚点取数必须与分页源同一 ORDER BY、不用窗口函数;M2 字母节头不是 item + `isSectionStart` 取代 `shouldShowSectionHeader`),**实现本票时以修正版为准**） |
| ④b | A-Z 侧边索引条 | [`04b-a-z-index-bar.md`](04b-a-z-index-bar.md) | 规格就绪，待实现（2026-10-22 落盘。组件 `ChatIndexBar` 进 `:core:chatui`,"字母 → 第几个 item"的算术留 `:feature:contactpicker`;**单指针面**(不给每个字母挂 `clickable`)、固定 27 格 A–Z 后 `#`、禁用格只变颜色、不触发回调。**删除面**:`VerticalScrollbar` + `IndexScrollbarAdapter` + 其测试 + contactpicker 两行 fastscroller 依赖(catalog alias 与 `:feature:conversation` 那两行留着)。前置是 ④a,但 §6 的两条修正要在 ④a 实现时就照办。八条 `[待探针]` 里 **PT-6(抬手事件解析)与 PT-3(索引条不抢列表滚动)是"停下报告"级,不许自行换形状**） |
| ⑥ | `PeopleAndOptionsScreen` | [`06-people-and-options-screen.md`](06-people-and-options-screen.md) | 规格就绪，待实现（2026-10-22 落盘。**不是新建页**——按净室结构**重写既有页**成"身份优先的详情页":页头 = `AvatarStack(size = MessagingAvatarSize.info)`(那档 96dp 至今零调用点)+ 会话标题 + 成员数 plurals 副行;分区重排 身份→参与者→操作→媒体;新增**会话媒体网格**(3×2、`LIMIT` 进 SQL)。**schema 零改动**——读已在位而零读者的 `conversation_image_parts_view`,视图 SQL 被 `SchemaParityTest` 逐字锁死所以不许改;门禁**全部按 diff 判**(执行顺序在最后,届时 DB 版本可能已是 5)。代价已申报:接口加一条成员 = **12 个测试 fake** 各补一项(E17),挂哪张仓库待用户裁(R-5)） |

> **九份规格文件已全部落盘**(2026-10-22:⑤④a④b⑥ 四份补齐,上表链接不再是占位;
> 那四份文件本身提交在 **`8a2952b9`**,与 ③ 的实现笔 `14af939f` 分票落)。
> `:core:designsystem` 的 `Dimens.kt` 令牌由 ① 建立,②②b③⑤④a④b⑥⑦ 消费并各自
> 追加本票所需的新令牌(②b `MessagingAvatarStack`、③ `MessagingBubble`、
> ⑤ `MessagingComposer`/`MessagingAttachmentPanel`/`MessagingChip`、
> ④a `MessagingContactList`、④b `MessagingIndexBar`、
> ⑥ `MessagingPeopleHeader`/`MessagingPeopleOption`/`MessagingMediaGrid`);
> 数值改动必须同步更新 provenance 标注,否则 C9 审计不通过。
> **每张新落盘的票都要往 `DesignTokenContractTest` 里钉一条"scale is"读数锁**(⑤/④b/⑥ 已各自写入该要求),
> 否则令牌改了没人知道。
> **provenance 的证据写法(② 回合定的规则):可检索锚(字面量片段 + 文件名),不写行号。**
> 行号会因任何一次无关编辑漂移——② 迁移头像时一次漂了 12 条,而数值一个都没错。
> 核验用 `git grep -nF "<片段>" -- <文件>`;需要行号快照时留在各票的迁移表里(时间切片,
> 允许过期)。详见 `02-*.md` 第 13 节 R13-3。

## 门禁写法约定(② 回合定的,后续每票照此写)

- **零命中门一律 `git grep -n --untracked`**。`git grep` 默认只搜已跟踪文件,而本流程全程
  不提交,新建模块/新建文件会**被静默跳过**——门看起来"过了",其实是空跑。
  这是 ② 的第二遍才发现的(见 `02-*.md` 第 13 节 R13-9);① 的结论事后用 `--untracked`
  复跑仍然成立,但写法必须更正。
- **`--no-index` 交叉变体必须排除构建产物**:`--untracked` 尊重 `.gitignore`,
  `--no-index` 不尊重,会把 `**/build/**` 里的陈旧 dex/class 也算命中(C 在 ② 审计时踩到)。
  需要它时加 `-- ':!:**/build/**'`。见 `02-*.md` 第 14 节 R14-2。
- **核验命令不要接管道**(`| tail` / `| head` 吞掉退出码)。
- **门命令的"或"用多个 `-e` 表达,不写竖线**(⑦-r3 实测)。为什么不是"裸写 `|` 也行":
  `-E` 下 `\|` **不是"或",是一个字面竖线**,整条模式变成"A 紧跟字面 `|` 紧跟 B",
  交付面里不可能有这种行(实测:`-E "class Probe\[A-Z\]\|ScratchRevealTapProbe"` 对着含两种
  类名的文件 exit 1;去掉反斜杠即 exit 0)。而 `\|` 在**默认 BRE** 下确实是的"或",所以旧规格里
  不带 `-E` 的 `\|` 写法是活的,别照抄到 `-E` 上、也别反过来把 BRE 改"规范"。
  `-E` 里的 `\[A-Z\]` 同理是字面方括号,不是字符类(同一条模式测过:`class Probe[A-Z]` 命中、
  `class Probe\[A-Z\]` 不命中)。裸 `|` 在 `-E` 下语法正确,但**表格单元格里必须转义才不折断这一行**,
  而转义就变成上面那条死门——所以规则取"表内不写竖线"这一侧:多个 `-e` 天然相或,或把锚收到共同前缀。
  两个失效方向都要会认:**零命中门 → 先天绿**(和上面 `--untracked` 那条同一种坏,门"过了"其实是空跑);
  **`≥ N` 门 → 先天红**(自暴露,但会把人引去改断言而不是改命令)。
  这个形态在仓内复发了 9 条门(⑦ G3/G6/G12/G16 + ③ G2/G4/G6/G7/G9),已全部改成 `-e` / 前缀形式。
  **门复活之后禁令可能变严**(③ G7 的圆角那一半今天就命中 6 行):变严是修死的副产物,
  要在交付前确认"严到哪一档"是规格本意,而不是让 B 去猜。
- **每条门写完之后要证明它"能红"**:把该门**要禁的旧形状**逐行写进交付面 pathspec 里的一个
  临时 `.txt`(`.txt` 不进编译),新写法必须命中(exit 0)、旧写法必须不命中(exit 1),
  两个方向都过再删掉它。只跑"零命中"这一侧,永远看不出一扇门是死的。
- **provenance 写可检索锚,不写行号**(见上一节 R13-3 的同一注记)。
- **登记提交号要从打印它的那条命令的输出里抄,不许凭印象写**(③ 交付收口回合犯的):
  短 SHA 与真号长得一模一样,编出来的值会同时进规格头行、README 状态表和下一笔的 commit
  message,下游没人分得出(实测:两个臆造号 `b1f81d68` / `83398017` 落了 3 处 + 1 条 message,
  真号 `14af939f` / `8a2952b9` 是 `git log --oneline` 打出来的)。留痕用**字面串**而不是
  "上方那张表"这类靠排版的指称——表会重画,字面串是 `git grep -F` 的对象,同上一条规矩。
- **零命中门断言语法形态,不断言词面**(②b 回合定的,见 `02b-*.md` 第 15 节 R15-15):
  查 `import android.net.Uri` 而不是 `android.net.Uri`——KDoc 里"本模块零 Android,所以不用
  `android.net.Uri`"这样一句**说明**就会让门先天红。同理查 `import java.net.URLDecoder`,
  而"没有 Coil 装配"要断言注册点(`Fetcher.Factory` / `components {` / `ImageLoader.Builder` /
  `setSingletonImageLoaderFactory`),单查 `Fetcher` 一词会被 androidx.paging 的 `PageFetcherSnapshot` 命中。
- **pathspec 只圈本票交付面**:全仓 `-- core feature` 会撞上 `core/mms-protocol` 里经 `sourceSets`
  编入的 AOSP Java(`import com.android.messaging.mmslib.pdu.PduComposer`,先于本票存在且合法)。
  **"圈整个模块目录"还有一种死法:打死上一票的合法交付面**。③ 的 G3 查"描边不走 `Modifier.border`",
  pathspec 写成 `-- core/chatui/src/main`,而 ②b 的 `AvatarStack.kt` 用 `Modifier.border` 画**头像环**
  (宽度/形状都走自己的令牌)——门被扫进来一个与本票无关的文件,先天红(实测命中 1 行 = 那文件的 import)。
  同一句"零命中"要成立,pathspec 就只点本票那两个文件(③ §11 G3 注)。
- **同一道门的两半不许互相打死**(③ 的 G7,2026-10-23 浮出):G7 第一半查"硬编码中文串清零"
  (`发送失败` / `发送中` / `图片附件`),第四半要求这五个 key **在 `values-zh-rCN` 里必须有中文**。
  两半共用 `-- feature/conversation/src/main` 时,第一半必然扫到第四半要求的那份译文 ⇒ 一个要 0、一个要 ≥5,
  **门永红**(实测宽 pathspec 命中 3 行,全在 `res/values-zh-rCN/strings.xml`;收成 `src/main/kotlin` 后零命中)。
  写完一道多半边门,拿"另一半为正"的那几条命令去搜第一半的 pathspec,能对答不上就是门写错了。
- **"全仓"必须含仓库根的 `src/` `res/` `assets/`(⑤④a④b⑥ 写票回合发现,2026-10-22)**:
  `:app` 把**仓库根**那三棵 AOSP 树经 `java.srcDirs("../src")` + `kotlin.srcDirs("../src")` +
  `res.srcDirs("../res")` + `assets.srcDirs("../assets")` 编进自己的源集(锚:
  `git grep -n --untracked -F "srcDirs" -- app/build.gradle.kts`)。所以历史写法
  `-- app core feature` **看不见它们**——实测 `AvatarUriUtil` 一条词,窄 pathspec 命中 3 个文件、
  宽 pathspec 命中 7 个(多出 `src/com/android/messaging/util/AvatarUriUtil.kt` 等 4 个)。
  规模:`git ls-files src | wc -l` = **73**,`res` = **424**,`assets` = **1**,全是 tracked。
  ⇒ 这是"零命中门先天绿"的**第四种复发形态**,而且是最阴的一种:被搜的树**参与编译**,却不在门的路径里。
  本轮已把净室门复跑成宽 pathspec(`-i "getstream" -- app core feature build-logic gradle src res assets '*.kts' '*.pro'`
  → **exit 1**,即现状确实是零命中),⑤④a④b⑥ 四票的门禁照此写;
  **后续票若申报"全仓零命中",pathspec 一律带上那三棵树。**
- **净室门永远不要 `-- .`**:`docs/spec/*` 本身就是净室禁令的记述面,`getstream` 字样必然命中。
  照 ① §7.3 / ② §10 的写法只圈代码与构建面:
  `git grep -n --untracked -i "getstream" -- app core feature build-logic gradle src res assets '*.kts' '*.pro'`。
  ②b 的 G7 用 `-- .` 又踩了一遍(见 `02b-*.md` 第 16 节 R16-1)——这是"pathspec 圈宽了"的第三次复发。
- **测试夹具携带被解析的输入,不算知识泄漏**:②b 的 G6 因此把 pathspec 收成 `*/src/main`
  生产源集(R15-3)。写"字面量零散落"门时先问一句"谁**必须**知道这个字面量才能测它"。
- **真跑门不许把 test 和 `assembleDebug` 写在同一条命令里**(R14-1 在 ② 定、②b 复踩):
  test 任务失败会让 build 任务**根本不执行**,写"→ exit 0"是不可成立的措辞。分两次跑、分别贴退出码,
  并显式列出**唯一被允许的既有失败**。历史上那条例外是
  `ConversationListScreenTest.longClickTogglesSelection`(早期会话的 task 编号 #10,已随 ⑦ 收口)——**⑦ 起作废**:
  ⑦ 把长按语义改成"弹行操作浮层,首项翻选"(⑦ D7),该测试被拆成两条并全绿,
  此后 feature 测试面**不允许任何既有失败**。

## 写后续规格前必须知道的既有事实(①② 回合浮出)

- **⑥ 不是新建页**:`PeopleAndOptionsScreen.kt`(339 行)与 `PeopleAndOptionsViewModel.kt`
  (130 行)已存在于 `:feature:conversation`。⑥ 的任务是按净室设计**重写既有页**。
- **③ 与 ⑦ 分属两个页面,不存在裁决冲突**:`ConversationScreen.kt:546-547` 那段"放弃
  ModalBottomSheet"的既有 KDoc(源自 `99f9c85d`)作用面是**会话页**的消息操作,该页当前并无
  bottomsheet;本轮用 ModalBottomSheet 的是**会话列表页**的长按行。用户 2026-10-21 已确认
  两者不构成同一处的推翻关系——旧实现的真问题是"sheet 当万能入口、点什么都弹",不是形态本身。
  ③ 按本轮裁定做气泡操作浮层(**浮层**自带 `SelectionContainer`、首项是「多选」、tap 行为不变),
  ⑦ 做列表行 ModalBottomSheet(首项"多选")。详见 `01-chatui-module-and-design-tokens.md` 第 9.1 节。
  "自带"的主语是浮层不是气泡:③ §3.1 实测气泡正文上的 `SelectionContainer` 会抢走长按,
  所以正文那个必须摘掉(③ D1/W2)。
- **工具链冻结面已收窄**:Gradle wrapper 实为 **9.7.1**(不是 8.13),早期 toml/AGENTS.md 里
  由"Gradle 8.13 内嵌 Kotlin 2.0.21 天花板"推出的整批降级论证已失效。后续规格不得再以
  Kotlin/BOM/lifecycle 的旧天花板作为不升级的理由。
- **投机依赖禁令(裁决 R8)**:`:core:chatui` 现在只带 `api(:core:designsystem)`。
  ② 引入 `coil3.compose`(头像照片加载)+ `material-icons-core`(一个 `AccountCircle`
  兜底字形)、
  ~~⑤ 引入 `:core:chiptextfield`~~ **作废**(⑤ 写票回合实测翻案)——那条依赖的前提是"会话页要装
  收件人 chip 输入框",而实测 `feature/conversation/src/main` 里 `chiptextfield` **零命中**(⑤ §3 E13,
  `git grep -n --untracked -e "chiptextfield" -- feature/conversation/src/main` → exit 1)。
  `:core:chiptextfield` 的**唯一**消费者是选人页的 `RecipientChipField`,属 ④a 的页面、且 ④a 明确不动它;
  ⑤ 自己那批待发附件 chips 是 `ChatChipRow`(⑤ 自绘),不需要 chiptextfield。
  ⇒ **⑤ 也是零新增依赖票**,composer 附件入口图标照 ⑦ 的做法由调用方以 `ImageVector` 传入(⑤ P7)。
  ~~⑦ 引入 `material-icons-extended`(列表行图标)~~ **作废**——⑦ 把侧滑动作的图标做成
  `ChatSwipeAction(icon: ImageVector)` 参数,chatui 一个图标都不 import,extended 集留在已在位的
  `:feature:conversationlist`;**各自在自己的票里加,不在 ① 预置**(⑦ 是零新增依赖票,⑦ §13.1)。
- **material3 1.4.0 不再传递 `material-icons-core`**:实测 `:core:chatui` 的
  `debugCompileClasspath` 里 material-icons 命中数为 **0**。任何用 Material 图标的
  新模块都必须**自己声明**图标集,别指望 transitive。
- **头像调用点是 6 处不是 5 处**(① 的 §8 原写 5,已在 9.4 S1 修订):
  `ContactPickerScreen.kt:200`(18dp)、`:301`(40dp)、`ConversationPickerScreen.kt:119`(44dp)、
  `ConversationListScreen.kt:659`(44dp)、`BlockedParticipantsScreen.kt:135`(40dp)、
  `PeopleAndOptionsScreen.kt:305`(40dp)。
- **现有头像组件的尺寸是被内部常量覆盖的**(28dp / 37dp 硬编码),所以"迁移后头像变大"
  是**本票要修的缺陷**,不是回归——`02-*.md` 第 11 节给了预期视觉变更白名单。
  后续规格若发现某处头像尺寸与请求不符,先查是不是还有没迁完的 legacy 调用点。
- **⑥ 的参与者行现在画的是 40dp 头像**,`MessagingAvatarSize.info = 96dp` 直到 ⑥ 才会有
  第一个调用点;② 只登记它、不使用它。

## 写后续规格前必须知道的既有事实(②b 回合浮出)

- **列表族两处 44dp 调用点已改 `AvatarStack`**:上一条快照里的 `ConversationPickerScreen` /
  `ConversationListScreen` 两处不再是裸 `ChatAvatar`,而是
  `AvatarStack(layers = avatarTilesOf(…).map(::toChatAvatarSpec), …)`。`AvatarStack` 在
  **单层时直接委托 `ChatAvatar`**(不变式 I3),所以 1:1 行像素级不变;⑦ 排列表行几何时可以
  把这两处当作"永远存在一个头像形"的前提。`toChatAvatarSpec` 在两个文件里**各有一份**
  (Kotlin 的 `private` 是文件私有,R15-5)——别把它当重复代码去抽公共 util。
- **Compose ui 1.12.1 的 `assertTextEquals` 没有 `includeSubtree` 形参**(②b 实测,R15-9)。
  带 tag 的容器节点读不到子 `Text` 的文本,断言必须两步:`onNodeWithTag(…).assertExists()`
  + `onNodeWithText(…).assertExists()`。
- **同一测试方法里第二次 `setContent` 抛** `ComponentActivity … has already set content`
  (②b 实测,R15-10)。多档位/多输入的量测要**状态驱动**:`mutableStateOf` 持有入参,
  `setContent` 只调一次,循环里改状态后 `waitForIdle()` 再断言。
- **`conversations.icon` 是视图的直接列,群聊成员集合全在**这一个 `messaging://avatar/g?p=…`
  串里,且已透到 `ConversationListItem.icon`(②b §3 E1/E2)。写 ⑦/⑥ 时不要为"取参与者"新开
  DAO 查询——**协议串 `p=` 被写侧截到 4**,真实他人总数在 `participant_count` 列。
- **`messaging://avatar/g` 存量永不被迁移改写**:`MIGRATION_3_4` 的回填条件带单参与者计数限定,
  `IconBackfillMigrationTest` 锁死了这条语义,解析器必须长期支持 `g` 形态(②b §3 E6)。
- **通知面与 Glance 面各有独立的解码器**,不共享 `:core:domain` 的解析器:
  `NotificationImages` **没有 `g` 分支**,Glance 只走 `openInputStream`(对 `messaging://` 恒 null)。
  ②b 明确不碰(§13.2/§13.3),**这两条至今未做**,现挂在当前任务表的 **#5(hygiene)** 上;
  后续若要把它们折进某张票,先在票里重新申报,不要当作"已经有人做过"。

## 写后续规格前必须知道的既有事实(⑦ 回合浮出)

- **工具链解析实值**(⑦ 用编译 + 测试实测,不是查文档):
  `foundation-android 1.12.1` / `material3-android 1.4.0` / `ui 1.12.1`(BOM 2026.09.00 之下)。
- **material3 1.4.0 自己那份 `AnchoredDraggable` 是 Kotlin `internal`**(`androidx.compose.material3.internal`),
  外部够不着;能用的只有 foundation 1.12.1 的公开版,而 m3 的 `SwipeToDismissBox` 内部**也正是**
  转发到它(`import androidx.compose.foundation.gestures.anchoredDraggable`)。
  ③(气泡手势)不要再去寻 m3 的锚定拖拽 API。
- **`animateTo` / `snapTo` 是 `AnchoredDraggableState` 的扩展函数**,必须显式 import;
  当成员函数写会得到 `Unresolved reference 'animateTo'`(⑦ §3.5 编译探针实测行)。
  ~~`settle`~~ 一起写在上一条里曾是**无锚断言**(C9 违规,⑦-r3 §17.10 C-6 清理):
  探针只证过 `animateTo` 与 `snapTo`,别把没量过的函数名搭在这条上。
- **`Modifier.offset` 在本工具链没有 `rtlAware` 形参**,只有 `offset(x: Dp, y: Dp)` 和
  `offset(offset: Density.() -> IntOffset)`(编译器原文:`No parameter with name 'rtlAware' found.`)。
  m3 的 `SwipeToDismissBox` 也**零** RTL 处理(锚就是裸像素 ±width),所以"要不要镜像"在本仓
  一直是未做项,不是 ⑦ 引入的回归(⑦ §3.4,登记 ⑦ §13 R-3)。
- **ui-test 的手势作用域**:`TouchInjectionScope : InjectionScope : Density`,
  所以 `center` / `width` / `height` / `toPx()` 在 `performTouchInput { }` 里直接可用,
  但**没有 `size` 属性**(⑦ 写票时实踩 `Unresolved reference 'size'`)。
  且 `swipeLeft()`/`swipeRight()` 的位移 = **被命中节点宽度的 80%**:打在行内窄子节点上会
  连 56dp 阈值都过不去,`waitUntil` 直接超时(⑦ §3.6-2)。**手势测试一律打满宽节点**。
- **`ModalBottomSheet` 在 Robolectric 下可达、可点**(它的 `ComponentDialog` 窗口参与合成测试的
  窗口合并,⑦ §3.6-1 实测)。③ 实测另一半:**同样挂在独立窗口上的裸 `Popup` 内容点不动**
  (`performClick` 无回执),而 material3 `DropdownMenu` 的项可点——见下一条 ③ 回合。
- **`assertIsSelected()` / `assertIsNotSelected()` 在 ui-test 1.12.1 存在**,两半边各杀一种"写死":
  true 半边杀"漏挂 semantics / 恒 false",false 半边杀"恒 true"。而 **`semantics { this.selected = … }`
  里的 `this.` 是编译要求**:省掉它,赋值左边的简单名按词法作用域绑到外层函数的同名形参,编译器报
  `'val' cannot be reassigned`(③ §10.5 变异 A 实测)。早前记的"`selected = selected` 是自赋值、
  能编译、只能靠 false 半边杀"**已翻案**——那个变异根本不存在。
- **一个节点上叠第二个 `pointerInput` 选择器会吃掉长按**:⑦ §3.1 的 2×2 探针证明
  `combinedClickable(...).selectable(...)` 无论外层是不是 `SwipeToDismissBox`,长按都不送达
  (`selectable` 的 `onClick` 恰好同一个回调,所以点击"看着还行")。③ 的气泡若要
  "点击 + 长按 + 选中"三件事,照 `ChatListRow` 的**单指针栈 + semantics 表达选中**形状写。
- **`:core:components` 已由 ⑦ §9 整模块删除**(它只剩 `ListItem` 这一个文件、一个消费者:
  6 个 tracked 文件 + `settings.gradle.kts` 的 include + feature 依赖 + AGENTS.md 三处)。
  聊天 UI 原语此后只有一个家:`:core:chatui`。
- **material3 1.4.0 的 `ListItem` 没有 `selected` 形参**,`ListItemColors` 也没有
  `selectedContainerColor`(那是旧版 m3 的槽位)。它的形参表只有 `headlineContent / modifier /
  overlineContent / supportingContent / leadingContent / trailingContent / colors /
  tonalElevation / shadowElevation`,而行的底色来自 `Surface(color = colors.containerColor())`,
  默认 `ListTokens.ListItemContainerColor = Surface`(**不透明**)。
  → **想给行加任何底色,只能走 `ListItemDefaults.colors(containerColor = …)`**;
  挂 `Modifier.background(…)` 会被 Surface 整层盖住(⑦ §3.8:路 A 实测红,行右侧量到
  `0xfffef7ff` = M3 默认 light `surface`,探针填的 `0xFF112233` 一点没露)。
  旧包装 `selected` 只进了 `.selectable()` = 纯语义,零像素。
  → 同一版本的槽位布局是**自定义 `Layout` 不是 `Row`**,所以槽内容里挂
  `Modifier.weight(…)` 永远读不到(⑦ §3.11:`weight` 开/关两态全图像素逐点相等)。
  它只在"外面恰好套着一个 `RowScope` 接收者"时才编得过——那条 `weight(1f)` 是死代码。
  → **但 ⑦-r2 之后本仓不再用 m3 `ListItem` 铺行**(⑦ §16 / D15):上面那两条"只能走
  `containerColor`"的结论是**那一层自己的性质**,自实现行之后底色走 `Modifier.background`。
  事实留着是给"为什么曾经那样写"的证据,**规则以 ⑦ §16.4 为准**。
- **像素断言在本仓可行**(⑦ §3.8 实测):`onNodeWithTag(…).captureToImage().asAndroidBitmap()
  .getPixel(x, y)`,测试类必须带 `@GraphicsMode(GraphicsMode.Mode.NATIVE)`;
  **`toBitmap()` 不可用**(编译原文 `Unresolved reference 'toBitmap'.`)。
  色值在被测 composition 里从 `MaterialTheme.colorScheme` 取进变量再比,别写死十六进制。
- **Indefinite snackbar 可测,但只测得到"按键"那半边**(⑦ §3.9 实测):正文与动作键
  `waitForIdle()` 后即可 `onNodeWithText` 命中、`performClick()` 打得动,不需要推主时钟;
  而 host 藏在 composable 内部时,从外部**划不走**它——正文节点 / host tag 节点 ×
  `performTouchInput` / `performGesture` 四种打法全部 `ComposeTimeoutException`。
  要断"没按键就该执行"这条半边,得把 `SnackbarHostState` 外提成**带默认值的形参**(⑦ D14)。
- **`performGesture` / `GestureScope` 在 ui-test 1.12.1 已弃用**(编译警告原文
  `Replaced by performTouchInput`),且 `GestureScope` 里**没有 `swipeEnd`**
  (编译原文 `Unresolved reference 'swipeEnd'.`)。手势一律写 `performTouchInput { … }`。

### ⑦-b 实现期追加(2026-10-22,`ChatSwipeToReveal` 落地时实测;数据见 ⑦ §3.10)

- **`AnchoredDraggableState` 的 `positionalThreshold` 在 1.12.1 是死的**:抬手后落位**只看
  "离哪个锚点近"**,边界恒等于锚距的一半。把阈值令牌 56dp→20dp 做敏感性对照,边界一动不动;
  按弃用提示把同一个阈值再喂 `AnchoredDraggableDefaults.flingBehavior(..)` 也不动。
  **唯一能改落位的公开口是 `confirmValueChange`**(它在落位前读到实时位移,实测有效),
  而它也 @Deprecated("without replacement",官方替代是动态锚点)。
  还有一条形状限制:`AnchoredDraggableState` 的四个构造器形态**都不接受** `positionalThreshold`
  (原文 `No parameter with name 'positionalThreshold' found.`),接受它的是那只整体弃用的 6 形参工厂。
  → 任何"滑动阈值"规格都别再写"接 positionalThreshold";写 `confirmValueChange`,
  并给令牌加下界不变式(阈值不能低于锚距一半,否则静默失效)。
- **拖拽位移要补 touch slop**:`performTouchInput { down + moveTo + up }` 起手那段
  `ViewConfiguration.touchSlop`(实测 16.0)被 draggable 吃掉、**不计入**组件的让出量。
  所以"让出 Xdp"必须把指针拖过 `slop + X`,阈值断言才有 1dp 的分辨率。slop 从
  `LocalViewConfiguration.current.touchSlop` 在 composition 里读(它返回 **Float**,
  按 Dp 换算反而不编译:`Candidate 'fun Dp.toPx(): Float' is inapplicable because of a
  receiver type mismatch.`)。
- **`getBoundsInRoot()` / `getUnclippedBoundsInRoot()` 在,但它们是顶层扩展函数,不 import 就不解析**
  (⑦-r3 C-8 翻案:当初那句"两个都是 `Unresolved reference … on receiver of type 'SemanticsNodeInteraction'`"
  量的其实是漏 import;补上 import 后编译 `EXIT=0`,运行时返回 **`DpRect`、单位 dp、不需要 `@GraphicsMode`**)。
  真不存在的是 `SemanticsNodeInteraction.positionInRoot()` / `.boundsInRoot()`(成员写法与 import 写法各试一次,全红)。
  → 几何断言有**三条面**:像素(`captureToImage()`,⑦ §3.8)、语义节点存在性、bounds/尺寸档
  (`getBoundsInRoot()` 与 `assertWidthIsEqualTo` / `assertHeightIsEqualTo`,②/②b 已在用)。
  但 bounds 是**布局坐标**:挂了 `.offset { IntOffset(50, 0) }` 的 `Box` 仍报 `left=0.0.dp`(实测),也不带颜色
  —— "画没画到新位置"这一类仍只有像素加真点击能读(⑦ §3.14)。
- **`@GraphicsMode` 属 `org.robolectric.annotation`,不在 `androidx.compose.ui.test`**;
  **`Orientation` 属 `androidx.compose.foundation.gestures`**(其余五种候选全 `Unresolved`)。

### ⑦-r2 实现期追加(2026-10-22,揭示层几何 + 行去 m3 化;数据见 ⑦ §3.12 / §3.13 / §16)

- **覆盖层用 `matchParentSize()`,不要用 `fillMaxSize()`**:同一个 `Box` 里的兄弟覆盖层写
  `fillMaxSize()` 时,尺寸由**外层约束**决定,于是两种容器里两种坏法(都实测过):
  `LazyColumn` 的行里揭示层只剩**子内容自身高**(24dp,行 48dp → "没铺满 + 图标不居中"),
  有限高容器里反过来**顶到父高**(48dp 行截出 470px)。`matchParentSize()` 才叫"跟兄弟一样大"。
  它是 `BoxScope` 的**成员扩展,不能 import**(`Unresolved reference 'matchParentSize'.`)。
- **空心 `ImageVector` 不画像素**,所以"图标居中"没有可测面:测试宿主要用实心 path
  (`PathParser().parsePathString(…).toNodes()` + `fill = SolidColor(…)`;ui 1.12.1 **没有**
  `PathData {}` DSL,也**没有** `Fill` 密封类),并且 m3 `Icon` 的 tint 走
  **`androidx.compose.material3.LocalContentColor`**,不是 foundation 那份。
- **一个 `Measurable` 只能 `measure()` 一次**:两遍测量(先取子内容尺寸、再按它定约束)在
  `Layout` 里直接抛 `IllegalStateException: measure() may not be called multiple times on the
  same Measurable…`;消息推荐的 intrinsics 对**任意槽内容**不可用。正解 = `SubcomposeLayout`,
  同一内容用**两个 slotId** 各子组合一次。
- **两个 layout 入口的 policy 形状不同**(都踩过编译错):
  `Layout(content, modifier, measurePolicy)` 的 policy 是
  `MeasureScope.(List<Measurable>, Constraints) -> MeasureResult`(**measurables 是形参**,
  不是 receiver 属性);`SubcomposeLayout(modifier, measurePolicy)` 的是
  `SubcomposeMeasureScope.(Constraints) -> MeasureResult`,内容从 `subcompose(slotId) { … }` 取。

### ⑦-r3 写票期追加(2026-10-22,侧滑驻留 + 揭示格点击;数据见 ⑦ §3.14 / §3.15 / §17)

- **触发时刻是产品级契约,不是视觉细节**:"松手即执行"与"滑开驻留、点图标才执行"是**两种交互**,
  写进规格时必须单独向用户确认一次。⑦ 的 D4 当年把"揭示"与"执行"焊在同一刻(停稳 → 回调 → 回弹),
  于是代码逐字符合规格、审计两轴都过,却与需求无关(⑦ §17.1 的归因;用户反馈原文登在 §17.0)。
  → 后续规格里"什么时候执行"要和"长什么样"分两行写。

- **modifier 的排法决定命中区,不只是绘制**:`Modifier.offset { … }` 挪的是**绘制与子节点**,
  它自己所在节点的命中区不动。所以 `.anchoredDraggable(…).offset { … }` 会让**拖拽层自身满宽停在原位**,
  把行让出来的那一条的 `down` 全部吃掉——底下那一层的 `clickable` 既收不到点击,正文也收不到
  (⑦ §3.14 第 1 轮:"bandTaps 与 bodyTaps **双空**")。写成 `.offset { … }.anchoredDraggable(…)`
  才对(第 3 轮 10 测全绿)。**任何 anchoredDraggable / draggable 旁边叠点击层都照这条排**。
- **"别在可点的行上叠第二层指针输入"(AGENTS.md 常见坑 9)的例外条件已量清**:两层是 `Box` 的
  **兄弟**且命中区**不相交**(上层用 `matchParentSize().padding(<开口侧> = revealLimit)` 扣掉那条),
  则轻点归上层 `clickable`、下层揭示格仍可达、反手一划仍能关(⑦ §3.15,四条绿 + 一条对照)。
  该形状**只在揭示态驻留时存在**,所以静置态一切照 I-1。
- **`performClick()` 在 Android 上就是真实触摸**:ui-test 1.12.1 的实现体是
  `performTouchInput { click() }`,**没有** `ClickAction` / `interactionWithMerger` 形参;
  `assertHasClickAction()` 读的是 `hasKey(SemanticsActions.OnClick)`。而
  `fetchSemanticsConfiguration()` 与 `SemanticsConfiguration.containsAny(…)` **不可用**
  (`Unresolved reference`;公开的是 `fetchSemanticsNode()`)。
  → "语义有 `OnClick`"与"点得动"是**两件事**,前者过不代表后者过(⑦ §3.14 第 1 轮正是这个组合)。
- **像素比较别用 `Color(0xFF112233).value.toInt()`**:它**不是** ARGB(实测打出 `0`)。
  要 `toArgb()`(`import androidx.compose.ui.graphics.toArgb`)。另外 `InjectionScope` **没有** `size`
  成员(裸 `size` 会被 `androidx.compose.foundation.layout.size` 抢走,得编译错),几何用
  `centerRight` / `Offset(center.x − Nf, center.y)` 表达;`assertIsDisplayed` 只在元素**完全**离屏时抛。

### ⑦-r4 实现期追加(2026-10-22,跨行揭示互斥的闭环;数据见 ⑦ §18)

- **`snapshotFlow` 在订阅那一帧就发当前值**:用它做"**变化**上报"通道必须 `.drop(1)`,否则每只
  **新**组合的行都会推一次静置态。在 `LazyColumn` 里这一条不是理论问题:调用点照单写回时,
  滚进视口的那一行就把当前开着的那一行抹回静置位。`LaunchedEffect(state)` 的 key 不含 lambda,
  所以重组不会重新订阅,`drop(1)` 一辈子只吃掉真正的首帧(⑦ §18.2 D23,T27 锁它)。
- **"落回静置位"是真变化,`drop(1)` 挡不住**:`AnchoredDraggable` 只保一个当前锚点值,开第二行
  会把第一行动画拉回 `None` ⇒ 第一行照实推一次"已收回"。所以**上报侧**过滤不了,只能在
  **写回侧**按 id 过滤(`null` 只有来自当前权威那一行才生效,⑦ §18.2 D24)。两处各杀一半,
  单独任一处都留缺陷——实测:组件端已 `drop(1)`、调用点仍无条件写,双行锁当场红。
- **一屏一行的测试看不见跨行缺陷**:⑦-r3 交付时 `:core:chatui` 16 测 + feature 19 测全绿,
  而"开第二行必然两行同关"是结构性必然(探针原文 `after row 2 swipe expected:<(2, StartToEnd)>
  but was:<null>`)。**凡"同屏至多一个"类的互斥裁定,至少要有一条两实例的锁**,
  并且要证明它只在坏形状下红(⑦ §18.4 的双向读数:变异后恰好 1 条红,其余 19 条仍绿)。

### ⑦-r5 交付期追加(2026-10-23,滚动中禁侧滑的三只门;数据见 ⑦ §19.1 M-7 / M-8 / M-9)

- **一个只在单个注入手势内为真的 flag,组合可能永远观察不到它**(M-7):同一段向下 60px 拖拽,
  `down → moveTo(一跳)→ up` 让列表真走了 44dp(60 扣 `touchSlop` 16),而 `isScrollInProgress`
  那一帧**从没被提交**——行原地不动。拆成三跳就观察到并收回了。所以"滚动时禁某动作"这类契约的
  **测试手势必须是多跳拖拽**,而组件本身没有缺陷可修;把它当契约失败去放宽组件,就退回 §3.1 那个形状。
  另注:门读的是 flag **本身**不是位移——列表已到底、位移为 0 的边界上三跳照样触发收回。
- **几何读数分三只,裁剪版在负方向会把开/关塌成同一个值**(M-8):挂着 `Modifier.offset` 的节点
  自己两种 bounds 都报 `left = 0`(§3.14),而它的**子节点**两种都跟着 `offset` 走;区别在
  `getBoundsInRoot()` 取与父视口的交集,归档侧那一档开到 −96dp 仍读 **`l = 0`**,于是"收回了没有"
  在这一档**没有脸**。读揭示位移一律用 `getUnclippedBoundsInRoot()`(−96 ↔ 0 实测可分)。
- **fling 距离随分步数变,断言里不许出现具体位移**(M-9):同一段 60px 向下拖,三跳把行顶推到 416、
  四推到 304。前提写成不等式(`bodyTop > topBeforeDrag`)+ `assertIsDisplayed`。
  组合基线一并记档:视口顶部让给 topBar 64dp,行高实测 96dp,初始只组合 row0..row4。

## 写后续规格前必须知道的既有事实(③ 回合浮出)

- **文本选择与长按不共面**:气泡正文带 `SelectionContainer` 时,`performTouchInput { longClick() }`
  打在文本区**不送达**外层 `combinedClickable`,并且**整个 Robolectric 会话被打死**在系统放大镜
  (原文 `Cannot invoke "android.view.Surface.destroy()" because "this.mSurface" is null`);
  摘掉它同一条手势就绿(③ §3.1:a1 绿 vs a2/a5 红)。按**离文本的内边距条**仍能送达(a4)。
  → 任何"既要自由复制、又要长按"的表面,把 selection 搬进浮层/另一层(③ D1)。
  浮层里的复制手感**本工具链不可证**(h9 同样打死),交付报告写"真机复核"。
- **`performSemanticsAction(SemanticsActions.OnLongClick)` 绕过真实手势分发**:SelectionContainer
  在场与否都送达 clickable(③ §3.2 a3)。所以现网那批长按测试对这一类回归**零区分度**;
  长按测试一律用 `performTouchInput { longClick() }`(要显式 `import androidx.compose.ui.test.longClick`)。
- **嵌套的普通 `clickable` 子节点把父节点的长按吞成它自己的点击**(③ §3.5 g2:`fired=[attachment-tap]`);
  子节点换成 `combinedClickable` 并**显式转传** `onLongClick` 就通(h1)。节点**边界外**按压什么都不发(g2/h10)。
- **浮层形态是实测选出来的**:m3 `DropdownMenu` 的项 findable **且** `performClick()` 送达
  (b3/g4/h2/h8),嵌进 `LazyColumn` 行内气泡自己的 Box 也成立;裸 `Popup` 的内容 findable 却**点不动**
  (b1 红),只有语义点击可达(b6)。`DropdownMenu` 在 1.4.0 **不是** `@ExperimentalMaterial3Api`
  (探针不带 OptIn 就编过)。
- **material3 1.4.0 的 `DropdownMenu` 没有任何锚定 API**:无 `anchor` 形参(编译原文
  `No parameter with name 'anchor' found.`)、无 `DropdownMenuAnchor`、无 `Modifier.dropdownMenuAnchor`
  (均 `Unresolved reference`)。位置只由**组合位置**决定 → 后续规格里不要写位置契约、也不要写位置断言(③ D4)。
  已核验存在的具名形参:`modifier / offset: DpOffset / properties: PopupProperties / shape /
  containerColor / tonalElevation / shadowElevation / onDismissRequest`。
- **点浮层外部不发 `onDismissRequest`,而且这一半边测不到**:语义点击(b4/b5)与真实触摸节点外(h10)
  都不触发。写了必红,红了也不说明产品坏了。**这条直接决定状态所有权**——浮层开关挂在**该行自己**的
  `remember` 里;外提到屏幕级会让"滚回来自己重开"变成不可测的隐患(③ D5/§3.9)。
- **像素/宽度断言再收窄一档**:Robolectric 文本度量退化(短串 `boundsInRoot.width` 量到 `2.0px`),
  所以宽度**只断上限这一边**(③ §3.7:`capPx=249.59999 longPx=250.0`);ui-test 1.12.1 **没有**
  `assertWidthIsAtMost`;`SemanticsNode.boundsInRoot` 是**属性**不是函数。
- **`Surface` 的"边"两条画法都画得出**:`Modifier.border(…)` 挂在 Surface 自己的 modifier 链上,与
  `Surface(border = BorderStroke(…))` 像素**完全相同**(③ §3.8 h6/h7 同为 `x0=ff0000ff`)——
  与 ⑦ §3.8 的**填充**情形正相反(那里 `Modifier.background` 被 Surface 整层盖住)。
  所以描边选哪条看"形状真相是否只有一处",不看能不能画出来(③ D9);像素测不出这条变异,由门 G3 的 import 形态抓。
- **两个 API 坑**(③ 写票期实踩):`TouchInjectionScope` **没有** `click(Offset)` 成员(用 `down(Offset)` + `up()`);
  `asAndroidBitmap` / `toArgb` / `longClick` 都要**显式 import**。
- **`createComposeRule` 在 ui-test 1.12.1 已弃用**(替代在 `androidx.compose.ui.test.junit4.v2`)。
  本仓**所有** Compose 测试文件都还在 v1 上;③ 没动它,登记为 ③ §13.2 R-7——**迁移要用户裁**,别在功能票里顺手改。

### ③-e/f 交付期追加(2026-10-23,`ConversationBubbleGestureTest` 落地时实测;数据见 ③ §10.4 / §10.6 / §13.2)

- **Robolectric 4.17 的 `System.currentTimeMillis()` 是真实墙钟,钉不住**。三条实测路径全部无效:
  `composeRule.mainClock.advanceTimeBy(60_000)` 之后 Δ≈2ms、`ShadowSystemClock.advanceBy(Duration.ofMinutes(1))`
  之后 Δ=0,而 `ShadowSystemClock.setCurrentTimeMillis` **不存在**(编译器原文
  `Unresolved reference 'setCurrentTimeMillis'`;`javap` 只给 `currentTimeMillis` / `nanoTime` / `setNanoTime` /
  `advanceBy` / `simulateDeepSleep` / `reset`)。`setContent` + `waitForIdle` 一轮自然漂移约 +916ms。
  ⇒ **凡与"现在"比较的时间行为(簇窗 60 秒、`Today` 判定),测试要把两条消息钉在同一个时间戳、
  或锚在本地午夜两侧**,让假阳性窗口在设计上归零;别写 `now ± 半个窗口` 那种跑得快就红的断言。
- **merged semantics 会把兄弟节点的 bounds 塌成同一个矩形**。气泡容器 `MergeDescendants = true`,
  所以 `onNodeWithText("正文")` 与 `onNodeWithText("时间")` 的 `getBoundsInRoot()` 实测都是
  `DpRect(8,180,35,268)` → 任何"谁在谁下面"的方向断言恒假。**取叶子位置必须 `useUnmergedTree = true`**
  (`onNodeWithText(x, useUnmergedTree = true).getBoundsInRoot()`),它返回 dp 的 `DpRect`、不需要 `@GraphicsMode`。
- **日期分隔行在一条 2 消息的流里会成对出现**:`ConversationRows.dateSeparatorBetween` 对**最旧一组**
  也补一条头部分隔(`after == null` 分支),所以"恰好 1 条分隔"的写法必红 ——
  只能 `onAllNodesWithTag("conversation_date_separator").onFirst().assertExists()`。
- **分隔行的插入判定用日历日、标签文案用整 24 小时**,两口径不重合:午夜前 30 秒与午夜后 30 秒之间
  **插了分隔行**,而两条标签都写 `Today`(`MessageTimeFormat.numberOfDaysPassed`)。既有产品行为,
  ③ 只在 T21 的 KDoc 与 §13.2 R-9 记账,不擅自修。
- **计数/几何那一族 API 全是顶层扩展,不 import 就 `Unresolved reference`**:
  `assertCountEquals`、`onAllNodesWithText`、`onAllNodesWithTag`、`onFirst`、`getBoundsInRoot`。
  `onAllNodesWithText(x)[i]` 的**索引访问可用**(点浮层第 0 项就靠它)。
- **变异检验必须逐个隔离,而且每条都要问"这个测试形状真的走到被改的那行吗"**。把 4 条浮层/多选变异合跑那一次,
  手势类 9 条红 3 条(T15/T17/T18),而 `&& !selectionMode` 那条(M4)注入后 **T16 仍是绿的** ——
  不是被别的失败掩盖,而是当时的 T16 形状"多选态下长按另一条"里 `overlayOpen` 从来没被置起,
  于是那个半边根本不改变可观察行为。把 T16 重写成"先在非多选态开两行浮层 → 进多选 → 计数归 0"之后,
  **单独注入** M4 才转红。合跑给人的"锁住了"错觉,恰恰会把这种空档留在交付面上。

## 写后续规格前必须知道的既有事实(⑤④a④b⑥ 写票回合浮出,2026-10-22)

这一轮是**四份规格同时落盘**,浮出的多是"数据面 / 依赖面"的既有事实,不是手势 mechanics。

- **仓库根那三棵 AOSP 树参与编译,却在门禁 pathspec 之外**:`app/build.gradle.kts` 用
  `java.srcDirs("../src")` + `kotlin.srcDirs("../src")` + `res.srcDirs("../res")` +
  `assets.srcDirs("../assets")` 把根 `src/`(**73** 个 tracked 文件)、`res/`(**424**)、`assets/`(**1**)
  编进 `:app`。历史门禁一律写 `-- app core feature`,于是这些文件**从来没被搜过**
  (实测:`AvatarUriUtil` 一条词,窄 3 命中 / 宽 7 命中)。⇒ 已在「门禁写法约定」立规则;
  净室门已按宽 pathspec 复跑(`-i "getstream"` → **exit 1**,现状确实干净),⑤④a④b⑥ 的门照此改;
  **①–⑦ 各票正文里残留的窄写法在下一轮审计时按同一条改,不要当成"门过了"**。
- **`conversation_image_parts_view` 在两张库里各建一次、全仓零读者**:Room 侧 `@DatabaseView`
  + legacy 侧 `src/com/android/messaging/datamodel/DatabaseHelper.kt` 的
  `ConversationImagePartsView.getCreateSql(),`(绞杀期双库,ADR-0003),两份 SQL 由
  `SchemaParityTest.assertSelectBody` **逐字节**锁成一致。它的消费面在 **S7b L2.2 就判死**
  (类 KDoc 原文"photoviewer 的 UI 查询消费面已死(provider + vendor builder 删除)"),
  而 Room 视图自己的 KDoc 仍写着"photoviewer 分页数据源"——**那是旧意图的残留陈述**。
  ⇒ ⑥ 因此做到**零 schema 改动**;同一句 `message_status <> 3` 会变成两处(R-2 记账)。
- **SQL 能力面:框架 SQLite,不是 bundled driver**。全仓 `BundledSQLiteDriver` 零命中,
  `LegacyDatabaseBridge.kt` 写明 Room 的实现类是 sqlite-framework 的 `FrameworkSQLiteDatabase`;
  `minSdk = 26`(两个 convention 各一处)。**窗口函数在 minSdk 26 的机型上不可假定**
  (SQLite 3.25+ 才有 `ROW_NUMBER() OVER`),仓内现在也**零**窗口函数用法。
  ⇒ ④b §6 M1 据此否掉了"一条 `ROW_NUMBER() OVER (PARTITION BY letter)`"的取数方案,
  改用**有序轻量投影 + Kotlin 扫描**;后续票要写窗口函数前先立探针。
- **fastscroller 是双消费者依赖,不是一根线**:`feature/contactpicker` 与 `feature/conversation`
  **各自**声明 `implementation(libs.fastscroller.core)` + `…material3`(catalog 别名
  `fastscroller = "0.3.2"`)。④b 只删 contactpicker 那两行(它改用 `ChatIndexBar`),
  `:feature:conversation` 的 `adapter = rememberReverseScrollbarAdapter(listState),`(会话页快滚条)
  与 catalog 别名**必须留着**——fastscroller 两条别名**不是**"零消费者"那一类(会话页还在用)。
  真正零消费者的 alias 是 `coil3-gif` / `coil3-video`(`gradle/libs.versions.toml` 有声明,
  全仓 `libs.coil3.gif` / `libs.coil3.video` **EXIT=1**),挂在 task #5;
  **删别名之前先按这个形状实测,别按名字猜。**
- **接口加一条读方法 = 12 处机械补齐**:`ConversationRepository` 有 **12** 个测试 fake
  (+ `RoomConversationRepository`);`MessageRepository` 只有 **4** 个 fake,但它是**纯写接口**
  (六条成员全 `suspend fun`,零 `Flow` 读面,KDoc 自陈"发送与草稿的写路径")。
  ⇒ 新增读流的落点选择要先数这两个数,并按"读写分家"判(⑥ D11/R-5)。
  补齐动作有既有先例与注释写法可抄:`// S10/T10.1 补接口新成员(分页读面;非分页测试 fake 发空 PagingData)。`
- **显示名回退链散在 5 个文件 / 6 条链位,形状互不相同**(四级带 `takeUnless` / 两级 `?.let` /
  `:app` 两处无 `sendDestination` 的三级 / 仓库层无 `takeUnless` 的三级)。
  ⇒ 任何"取显示名"的新调用点先查这六条,别抄成第七条(⑥ D12 收成一处 `participantDisplayName`)。
- **本仓唯一的 `URLSpan` 用法在 legacy 通知面,而且方向相反**:`stripUrls()` 把链接 span **摘掉**
  (注释原文 "Since we don't want to show URLs in notifications");`extractLinks` / `Linkify` 全仓零命中。
  ⇒ 写"链接 chip / 正文可点链接"之前,要先把这条 legacy 反向语义纳进来讨论,别默认"本仓没有链接面"(⑥ E13)。
- **方形格 + `weight` 的画法在本仓生产面已有先例**:`GalleryTab.kt` 的 `.aspectRatio(1f)`
  (mediapicker 九宫格)。⑥ 的媒体网格照此写,不是无锚推定;但**窄宿主里会不会压塌行高**仍是
  `[待探针]`(⑥ PT-4),因为 ⑦-r2 量过"同一个 fill 在不同容器里两种坏法"。
- **这四张票写票期都没有立一次性探针**(与 ③⑦ 不同)。`[待探针]` 条目是**推定**,
  各票把它们单列成表(⑤ §11.5、④a §11.5、④b §10.5、⑥ §11.5),B 落地时**先量再写交付面**,
  读数写回表、探针文件删除。④b 的 **PT-6(抬手事件解析)与 PT-3(索引条不抢列表滚动)**
  是"停下报告"级——不许自行换成逐格 `clickable` 之类退路。
- **④a 与 ④b 之间有一次规格内互相修正**:④b §6 的 **M1/M2** 是对 ④a D8/D9 的更正
  (锚点取数与分页源同一 `ORDER BY`;字母节头**不是** item、`shouldShowSectionHeader` 换成
  `isSectionStart`),已镜像进 **④a §4b**。**实现 ④a 时以 §4b 的口径为准**,不是"等 ④b 再回头改"。
