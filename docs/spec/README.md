# 聊天 UI 移植规格索引

本轮 9 份规格。**执行顺序就是下表排列顺序**(①②②b⑦③⑤④a④b⑥),不要跳号开工。

流程约束见 `docs/adr/0005-clean-room-chat-ui-port.md`:设计方写规格 → 无上下文实现方
按规格实现 → 审计方对照规格验收并执行 KDoc 一致性审计。实现方发现规格与实际代码矛盾
时停下来报告,不得自行改数值。

状态取值:`未开始` / `进行中` / `已实现待审计` / `已审计`

| # | 规格 | 文件 | 状态 |
|---|---|---|---|
| ① | `:core:chatui` 模块骨架 + 设计令牌单点 | [`01-chatui-module-and-design-tokens.md`](01-chatui-module-and-design-tokens.md) | 已审计（判定"接受"；C 报出的规格侧缺陷由设计方在第 9.2 节裁决收口，写 ② 时浮出的四处修订在第 9.4 节） |
| ② | 头像原语 `ChatAvatar` + 6 个调用点迁移 + 退役 `ContactAvatar` | [`02-chat-avatar-and-call-sites.md`](02-chat-avatar-and-call-sites.md) | 已审计（C 判"有条件接受"，7 项条件已在第 14 节 R14-1…R14-7 全部收口；设计方复跑四条零命中门 + 契约/度量测试 + `assembleDebug` 全绿。**未提交**） |
| ②b | 列表行参与者投影 + `AvatarStack` | [`02b-participant-projection-and-avatar-stack.md`](02b-participant-projection-and-avatar-stack.md) | 已审计(C 判"有条件接受";4 条待收口在第 16 节 R16-1…R16-4 全部收口:1 条是门的缺陷,3 条 KDoc 指称由设计方改掉。两次变异检验均按预期转红且 sha256 前后一致;T1–T16 无空洞;G1′…G10′ 复跑除 G7 外全通过,而 G7 是 ②b 把 pathspec 写宽了——已照 ①§7.3/②§10 收窄)。路线在写票时改过:不新增读模型/DAO 查询,改为**解析 `conversations.icon` 里已有的 `messaging://avatar/g?p=…` 协议串**(第 0 节记了否掉的三条路)。**未提交** |
| ⑦ | 会话列表行 + reveal-in-place 侧滑 + 列表长按浮层 | [`07-conversation-list-row-and-swipe.md`](07-conversation-list-row-and-swipe.md) | 未开始 |
| ③ | 气泡操作浮层 + 手势矩阵 + SIM 区段 | [`03-bubble-action-overlay-and-gestures.md`](03-bubble-action-overlay-and-gestures.md) | 未开始 |
| ⑤ | 底部输入区(composer + 附件面板三态 + chips + SIM 选择器) | [`05-composer-and-attachment-panel.md`](05-composer-and-attachment-panel.md) | 未开始 |
| ④a | 通讯录镜像缓存 + A-Z 区段 | [`04a-contacts-mirror-cache-and-a-z-sections.md`](04a-contacts-mirror-cache-and-a-z-sections.md) | 未开始 |
| ④b | A-Z 侧边索引条 | [`04b-a-z-index-bar.md`](04b-a-z-index-bar.md) | 未开始 |
| ⑥ | `PeopleAndOptionsScreen` | [`06-people-and-options-screen.md`](06-people-and-options-screen.md) | 未开始 |

> ⑦③⑤④a④b⑥ 的文件尚未写出,上表链接为**占位**(文件名按此命名约定登记,文件待
> 设计方补)。`:core:designsystem` 的 `Dimens.kt` 令牌由 ① 建立,②②b③⑤⑦ 消费并各自
> 追加本票所需的 new 令牌(②b 加了 `MessagingAvatarStack`);数值改动必须同步更新 provenance 标注,否则 C9 审计不通过。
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
  并显式列出**唯一被允许的既有失败**(本票 = `ConversationListScreenTest.longClickTogglesSelection`,task #10)。

## 写后续规格前必须知道的既有事实(①② 回合浮出)

- **⑥ 不是新建页**:`PeopleAndOptionsScreen.kt`(339 行)与 `PeopleAndOptionsViewModel.kt`
  (130 行)已存在于 `:feature:conversation`。⑥ 的任务是按净室设计**重写既有页**。
- **③ 与 ⑦ 分属两个页面,不存在裁决冲突**:`ConversationScreen.kt:546-547` 那段"放弃
  ModalBottomSheet"的既有 KDoc(源自 `99f9c85d`)作用面是**会话页**的消息操作,该页当前并无
  bottomsheet;本轮用 ModalBottomSheet 的是**会话列表页**的长按行。用户 2026-10-21 已确认
  两者不构成同一处的推翻关系——旧实现的真问题是"sheet 当万能入口、点什么都弹",不是形态本身。
  ③ 按本轮裁定做气泡操作浮层(自带 `SelectionContainer`、内含多选入口、tap 行为不变),
  ⑦ 做列表行 ModalBottomSheet(首项"多选")。详见 `01-chatui-module-and-design-tokens.md` 第 9.1 节。
- **工具链冻结面已收窄**:Gradle wrapper 实为 **9.7.1**(不是 8.13),早期 toml/AGENTS.md 里
  由"Gradle 8.13 内嵌 Kotlin 2.0.21 天花板"推出的整批降级论证已失效。后续规格不得再以
  Kotlin/BOM/lifecycle 的旧天花板作为不升级的理由。
- **投机依赖禁令(裁决 R8)**:`:core:chatui` 现在只带 `api(:core:designsystem)`。
  ② 引入 `coil3.compose`(头像照片加载)+ `material-icons-core`(一个 `AccountCircle`
  兜底字形)、⑤ 引入 `:core:chiptextfield`、
  ⑦ 引入 `material-icons-extended`(列表行图标)——**各自在自己的票里加,不在 ① 预置**。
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
