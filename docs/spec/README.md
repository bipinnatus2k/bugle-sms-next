# 聊天 UI 移植规格索引

本轮 9 份规格。**执行顺序就是下表排列顺序**(①②②b⑦③⑤④a④b⑥),不要跳号开工。

流程约束见 `docs/adr/0005-clean-room-chat-ui-port.md`:设计方写规格 → 无上下文实现方
按规格实现 → 审计方对照规格验收并执行 KDoc 一致性审计。实现方发现规格与实际代码矛盾
时停下来报告,不得自行改数值。

状态取值:`未开始` / `进行中` / `已实现待审计` / `已审计`

| # | 规格 | 文件 | 状态 |
|---|---|---|---|
| ① | `:core:chatui` 模块骨架 + 设计令牌单点 | [`01-chatui-module-and-design-tokens.md`](01-chatui-module-and-design-tokens.md) | 已审计（判定"接受"；C 报出的规格侧缺陷由设计方在第 9.2 节裁决收口，写 ② 时浮出的四处修订在第 9.4 节） |
| ② | 头像原语 `ChatAvatar` + 6 个调用点迁移 + 退役 `ContactAvatar` | [`02-chat-avatar-and-call-sites.md`](02-chat-avatar-and-call-sites.md) | 已审计（C 判"有条件接受"，7 项条件已在第 14 节 R14-1…R14-7 全部收口；设计方复跑四条零命中门 + 契约/度量测试 + `assembleDebug` 全绿。**整票已提交 `ed13d420`（规格文档同批）**） |
| ②b | 列表行参与者投影 + `AvatarStack` | [`02b-participant-projection-and-avatar-stack.md`](02b-participant-projection-and-avatar-stack.md) | 已审计(C 判"有条件接受";4 条待收口在第 16 节 R16-1…R16-4 全部收口:1 条是门的缺陷,3 条 KDoc 指称由设计方改掉。两次变异检验均按预期转红且 sha256 前后一致;T1–T16 无空洞;G1′…G10′ 复跑除 G7 外全通过,而 G7 是 ②b 把 pathspec 写宽了——已照 ①§7.3/②§10 收窄)。路线在写票时改过:不新增读模型/DAO 查询,改为**解析 `conversations.icon` 里已有的 `messaging://avatar/g?p=…` 协议串**(第 0 节记了否掉的三条路)。**整票已提交 `b76a4bdd`** |
| ⑦ | 会话列表行 + reveal-in-place 侧滑 + 列表长按浮层 | [`07-conversation-list-row-and-swipe.md`](07-conversation-list-row-and-swipe.md) | **已实现、已审计**;四轮增量各成笔:⑦ 整票 `dd97aa2d` → ⑦-r2 `2cf26e72`(docs `3b36a8dc`)→ ⑦-r3 `2f614b99`(docs `5fa0a872`)→ ⑦-r4 代码 **`ec0899fb`**(文档即本笔,其号照 ⑦-r2 的手法在下一次动文档时登记)。**C 的两轴审计已跑完**(基准 `b76a4bdd`,Standards 与 Spec 共 18 条发现),处置三条线:行为级那条(W14 跨行互斥没闭合)→ ⑦-r4 两处修法 + 两条新锁,记 **§18**(D23 / D24);文档与注释失实 → C-1–C-15 在 r3 收口(§17.10)、C-16–C-22 在 r4 收口(§18.5);三条待裁(边缘 24dp 死区、G8 净室盲区、upstream 死锚族)→ §13.2 **R-10 / R-11 / R-12**,不阻塞 ③。**契约演进留痕**:触发模型 reveal-then-tap(§17,取代 D4;每侧 1–2 动作、揭示态外提 Screen、新增 G13–G16 与 W11–W14)、行去 m3 化(§16 / D15:`SubcomposeLayout` 自实现 + 令牌 `MessagingRow` 16/12/64/16 ⇒ W8 作废、W10 新增、G11 翻转、G12 新增)、揭示层尺寸只能 `matchParentSize()`(§3.12 + T15)、m3 槽里的 `Modifier.weight(1f)` 从来读不到(§3.11 ⇒ W9)。**当前读数**:`:core:chatui` 55 测、`:feature:conversationlist` 44 测全绿,G1–G16 逐条复跑记在 ⑦ §11 末注。task #10 由本票收口(根因 §3.1);追加裁定 R-1(删除确认按行为措辞)/ R-2(选中态用底色)/ ⑦-r2 三条(尾列置顶+置底、几何基线、摘要行数维持现网)已折进 |
| ③ | 气泡操作浮层 + 手势矩阵 + SIM 区段 | [`03-bubble-action-overlay-and-gestures.md`](03-bubble-action-overlay-and-gestures.md) | 规格就绪，待实现（写票期 7 个一次性探针、24 条测试，其中 **4 条按预期转红——那 4 条红就是结论**：`SelectionContainer` 抢走长按并把 Robolectric 打死在系统放大镜、裸 `Popup` 的内容点不动。浮层形态据此定死 `DropdownMenu`；m3 1.4.0 **没有任何锚定 API**，所以位置契约整类放弃（§3.4 / D4）。SIM/meta 的**规则一条不改**，本票给它们第一批测试（今天零覆盖）。**门禁表 5 条命令在 ⑦-r3 回合被改写**（G2/G4/G6/G7/G9 旧写法的 `\|` 在 `-E` 下是字面竖线，那些门本来先天绿／永远红）；复活之后 G7 的圆角那一半今天就命中 6 行，**禁令收到哪一档要在交付前裁**（见 `03-*.md` §G 的 G7 注与 `07-*.md` §17.10 C-9）。**规格文档已提交 `1aef6e69`，实现未开工**） |
| ⑤ | 底部输入区(composer + 附件面板三态 + chips + SIM 选择器) | [`05-composer-and-attachment-panel.md`](05-composer-and-attachment-panel.md) | 未开始 |
| ④a | 通讯录镜像缓存 + A-Z 区段 | [`04a-contacts-mirror-cache-and-a-z-sections.md`](04a-contacts-mirror-cache-and-a-z-sections.md) | 未开始 |
| ④b | A-Z 侧边索引条 | [`04b-a-z-index-bar.md`](04b-a-z-index-bar.md) | 未开始 |
| ⑥ | `PeopleAndOptionsScreen` | [`06-people-and-options-screen.md`](06-people-and-options-screen.md) | 未开始 |

> ⑤④a④b⑥ 的文件尚未写出,上表链接为**占位**(文件名按此命名约定登记,文件待
> 设计方补)。`:core:designsystem` 的 `Dimens.kt` 令牌由 ① 建立,②②b③⑤⑦ 消费并各自
> 追加本票所需的 new 令牌(②b 加了 `MessagingAvatarStack`,③ 加 `MessagingBubble`);数值改动必须同步更新 provenance 标注,否则 C9 审计不通过。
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
- **零命中门断言语法形态,不断言词面**(②b 回合定的,见 `02b-*.md` 第 15 节 R15-15):
  查 `import android.net.Uri` 而不是 `android.net.Uri`——KDoc 里"本模块零 Android,所以不用
  `android.net.Uri`"这样一句**说明**就会让门先天红。同理查 `import java.net.URLDecoder`,
  而"没有 Coil 装配"要断言注册点(`Fetcher.Factory` / `components {` / `ImageLoader.Builder` /
  `setSingletonImageLoaderFactory`),单查 `Fetcher` 一词会被 androidx.paging 的 `PageFetcherSnapshot` 命中。
- **pathspec 只圈本票交付面**:全仓 `-- core feature` 会撞上 `core/mms-protocol` 里经 `sourceSets`
  编入的 AOSP Java(`import com.android.messaging.mmslib.pdu.PduComposer`,先于本票存在且合法)。
- **净室门永远不要 `-- .`**:`docs/spec/*` 本身就是净室禁令的记述面,`getstream` 字样必然命中。
  照 ① §7.3 / ② §10 的写法只圈代码与构建面:
  `git grep -n --untracked -i "getstream" -- app core feature build-logic gradle '*.kts' '*.pro'`。
  ②b 的 G7 用 `-- .` 又踩了一遍(见 `02b-*.md` 第 16 节 R16-1)——这是"pathspec 圈宽了"的第三次复发。
- **测试夹具携带被解析的输入,不算知识泄漏**:②b 的 G6 因此把 pathspec 收成 `*/src/main`
  生产源集(R15-3)。写"字面量零散落"门时先问一句"谁**必须**知道这个字面量才能测它"。
- **真跑门不许把 test 和 `assembleDebug` 写在同一条命令里**(R14-1 在 ② 定、②b 复踩):
  test 任务失败会让 build 任务**根本不执行**,写"→ exit 0"是不可成立的措辞。分两次跑、分别贴退出码,
  并显式列出**唯一被允许的既有失败**。历史上那条例外是
  `ConversationListScreenTest.longClickTogglesSelection`(task #10)——**⑦ 起作废**:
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
  兜底字形)、⑤ 引入 `:core:chiptextfield`、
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
  已登记为 task #12 / #13,②b 明确不碰(§13.2/§13.3)。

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
- **`assertIsSelected()` / `assertIsNotSelected()` 在 ui-test 1.12.1 存在**,而
  `semantics { selected = selected }` 这种**自赋值能编译**——只能靠"false 半边"的断言杀它
  (⑦ §5.2 / T4)。同理 `Modifier.semantics { }` 里对同名属性要用 `this.` 限定。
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
