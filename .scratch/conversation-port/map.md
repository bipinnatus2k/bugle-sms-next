# Map — conversation 页面移植(GrapheneOS Messaging → 本仓)

## Destination

在 worktree `ticket/conversation-port`(base `dev` a77cc3b9)把参照项目 GrapheneOS/Messaging
(`f245ba61`)的 conversation 页面主体(`screen/` + `messages/` + `metadata/` + `links/` +
`attachment/`,约 1.7 万行)**整页移植**进本仓,数据访问收敛到适配层对接 `:core:domain`,
**底栏保留本仓 `ChatComposerBar`**;页面质量与交互以参照为基线。
本图的交付 = **决策完备、可直接执行的分票**;执行按票推进(同一 worktree)。

## Notes

- 参照仓:`D:\Project\kotlin\Messaging`,GrapheneOS/Messaging,`f245ba6119cc002458fdcafbf5871eae0193d14c`。
  它随系统本身许可(AOSP 平台许可,Apache-2.0),是系统组件、不单独发布;AOSP 内
  `packages/apps/*` 无 per-repo LICENSE 是常态 —— 用户 2026-12-09 裁定,见 04 票。
- 本仓硬规则:`feature → :core:*` 单向依赖、跨 feature 走 slot(AGENTS.md / hygiene T2.2)。
  其中 ADR-0005 已按 04 票限定为「stream-chat 源」;ADR-0006 已按 12 票对移植包豁免
  (移植包允许 m3 组件);裸 dp 按 11/08 票提取为 `MessagingConversation*` 令牌。
- **范围裁定(2026-12-10)**:conversation 页全部按上游设计,包括其其他 UI 组件;
  **排除** = 底栏 composer、媒体选择器、相机、SIM 卡选择器(保留本仓实现)。
- 参照页规模:conversation 树 192 files / 35,699 行;页面主体 ≈17.4k 行
  (screen 4.6k + messages 10.8k + metadata 1.1k + links 0.3k + attachment 0.4k);
  可排除面:composer 5.9k、audio 0.8k(录音在 composer 侧)、mediapicker 5.1k。
- 参照**不引 androidx paging**:自定义 windowing(`ConversationMessagesWindow` 请求/响应);
  本仓 `ConversationRepository` 暴露 `Flow<PagingData<Message>>` → 数据缝的核心分歧(03 票)。
- 参照长按 = **进入选择模式**(动作在选择态顶栏/无障碍自定义动作里,无浮层);
  本仓 u8 的 `ChatBubbleActionOverlay` 浮层是既有签名交互(10 票)。
- 版本差:参照 Kotlin 2.5.0 / BOM 2026.12.00 / nav3 1.2.2 / Hilt 2.61 / **minSdk 36**;
  本仓 Kotlin 2.4.20 / BOM 2026.09.00 / nav3 1.2.0 / Hilt 2.60.1 / **minSdk 26**(02 票)。
- 参照页的共享面在 `ui/common/components`(attachment/participant/snackbar/insets)、
  `ui/core/AppTheme`、`ui/subscription`;本仓对应物是 `:core:chatui` + `:core:designsystem`,
  不存在 `ui.common` 模块(08 票)。
- 工作纪律:子代理必须先 `git remote -v` 验证仓库路径 —— 本轮曾发生子代理读错仓;
  非交互提交用 `-c commit.gpgsign=false`;Windows 测试前 `./gradlew --stop`。

## Decisions so far

- [页面范围与深度(烤问)](issues/05-grilling-page-scope.md):
  会话页全部按上游设计、包括其其他 UI 组件;上游能复用的直接复用。排除面 =
  底栏 composer + 媒体选择器 + 相机 + SIM 卡选择器;外围独立屏沿用本仓。
- [长按交互(烤问)](issues/10-grilling-longpress-ux.md):
  长按 = 进入选择模式(上游形态);u8 浮层从会话页退役,行为契约迁入
  `availableMessageActions()`;「标为垃圾」作为唯一功能增补加进去向动作。
- [令牌与视觉(烤问)](issues/11-grilling-token-value-conflict.md):
  会话页视觉唯一来源 = 上游值(气泡 24/6、头像 32、入向 `surfaceContainerHigh`);
  气泡由上游组件自带绘制,既有 `:core:chatui` 令牌**不改值**、金标准不重录;
  上游裸 dp 按 08 票机械提取为 `MessagingConversation*` 令牌族(值不变)。
- [ADR-0006 豁免(烤问)](issues/12-grilling-adr0006-compliance.md):
  移植包整体豁免 ADR-0006(允许 m3 组件),范围限定 `feature/conversation` 内新移植子包;
  `:core:chatui` 既有/新增通用组件仍守自绘;新增 ADR 记录例外。
- [消息模型形状(烤问)](issues/13-grilling-message-model-shape.md):
  扩域(最小必要):`MessageAttachment` 补 partId/宽高、`Message` 补 mmsSubject/
  大小/过期;`MessageRepository` 补批量删除与点查索引;元数据/联系人仍在适配层组装。
- [窗口 vs paging(烤问)](issues/14-grilling-window-vs-paging.md):
  选窗口保真:域增 `observeMessagesWindow` + data 双查询,复用上游窗口委托,
  保留固定窗口/新消息横幅/latestMessage;P2 用计时对比首载并保留回退方案。
- [落位与分期(烤问)](issues/06-grilling-placement-phasing.md):
  就地改造 `:feature:conversation`,上游同构子包 + 保留上游类名;保持 Activity 桥与
  assisted VM;P0 尖峰 → P1 骨架 → P2 列表/数据缝 → P3 交互 → P4 富内容 → P5 顶栏动作
  → P6 底栏缝 → P7 删旧 + 门禁。
- [执行记录:P0/P1 上游代码落地(任务)](issues/15-task-port-execution.md):
  上游 UI/model/mapper/preview + `ui.common`/`ui.core` 共 200+ 文件已按包岛
  (`...feature.conversation.port`)落地,资源 `port_` 前缀合并,legacy DTO/util 用兼容层替代;
  port 岛全量编译 BUILD SUCCESSFUL;screen/数据委托/仓储实现暂 park 在 `port-hold/`,
  下一步接适配层与底栏 seam。
- [真机缺陷二:升级 37.1 最新依赖线,撤自绘菜单(任务)](issues/25-task-dependency-upgrade-37-1.md):
  2026-12-11 用户裁决 —— 依赖更新到 compileSdk 37.1 支持的最新版并同步更新其余依赖;
  工具链对齐参照仓 f245ba61(AGP 9.5.3 / Gradle 9.9.3 / Kotlin 2.5.0 / KSP 2.3.15 /
  Hilt 2.61 / BOM 2026.12.00 / compileSdk 37.1 / detekt alpha.7 / compose-rules 0.6.10);
  `localbroadcastmanager` 补显式依赖、Hilt 侧补 `kotlin-metadata-jvm`(2.5 元数据上限);
  **撤自绘文本菜单**,恢复上游 `appendTextContextMenuComponents` 原样。24 票的「ActionMode
  stub」结论修正:点击本就走 MenuItem listener(1.12.1/1.13.1 相同);上游零自绘即证明
  正确形态是默认 provider。
- [真机缺陷:Select message 无反应(任务)](issues/24-task-select-message-fix.md):
  逐层回归锁定根因 = foundation 1.12.1 平台文本菜单 ActionMode 的
  `onActionItemClicked` 是 stub(自定义项点击不分发);修复 = 自绘
  `ConversationTextContextMenuProvider` + Popup 就地渲染并直接分发
  `item.onClick`;新增委托/VM/壳/菜单四层回归测试;APK 已重建。
- [P7 清旧 + 移植层测试(任务)](issues/22-task-p7-cleanup-tests.md):
  删旧屏/VM/rows/actions/timeformat/scrollbar + 8 个旧测试 + :app 旧槽冒烟 + `port-hold/`;
  保留底栏/媒体 slot 契约与 People&Options;新增 `PortConversationViewModelTest`(4 例:
  草稿回流/发送清空+存草稿/附件入框移除/非默认短信门禁);baseline 重生成;
  assembleDebug/test/detekt 全绿。
- [移植页测试与截图轨(后续,open)](issues/23-task-port-testing-screenshots.md):
  会话屏三截图轨、:app 槽冒烟、适配器映射直测、首载耗时对比。
- [真机测试交接(任务)](issues/21-task-device-handoff.md):
  APK 已出(`app-debug.apk`);测试 `:feature:conversation:test`/`:core:data:test` 绿,
  detekt plain gate(`:feature:conversation:detekt`/`:app:detekt`)绿(baseline 重生成);
  交接 11 项真机清单 + 已知缺口(转发/详情导航、加人、联系人卡、链接确认、vCard 详情、
  附件草稿种子、置顶/未读降级、首载性能观测);设备验证后 P7 删旧屏/补测试/定上游同步。
- [P4 壳 + lean VM + public 入口(任务)](issues/20-task-shell-lean-vm.md):
  `PortConversationScreenModel`/`PortConversationViewModel`/`PortConversationScreen`/
  `PortConversationScreenEntry`;底栏 slot 收敛为 (state, actions) 两参(绕 Compose
  编译器 10 参 composable lambda 缺陷);三委托 + 本仓 composer 状态;编译绿。
- [P3 screen 组件接回(任务)](issues/19-task-screen-components.md):
  Content(+PreviewSupport)/SelectionTopAppBar/BlockedBanner/TargetMessageEffects/
  AutoScrollPolicy/AttachmentEffects(含 openAttachmentPreview 兼容)/PickContacts/
  DetailPlaceholder;Effects/Dialogs 待壳回调面;编译绿。
- [P2b 适配层(任务)](issues/18-task-port-adapters.md):
  上游 `ConversationsRepository` 活接口 + 域适配实现(元数据四流组合/窗口→兼容 DTO/
  动作直传/缺能力显式降级)+ 余下仓储适配(AppSettings/VCard/Blocked/Attachments)+
  CheckActionRequirements 域重写 + 三处数据委托(消息/元数据/选择态)接回;编译绿。
  下一步 screen seam。
- [P2 数据缝(任务)](issues/17-task-p2-data-seam.md):
  域扩域(`Message` MMS 字段、`MessageAttachment` partId/宽高、批量删除、行位点查)+
  窗口读(`MessageWindow`/`ConversationWindowRepository` + data 六条查询 + Room 实现 + DI);
  `:core:data:test`/`:core:domain:test` 绿;批量删除单事务列后续优化。
- [兼容层审计(任务)](issues/16-task-compat-audit.md):
  `MessageState`/`avatarTilesOf`/`UserManager` 语义直接复用;`ContentType` 谓词提升为
  `:core:domain ContentTypes`(附单测);DTO/LogUtil/UiUtils/YouTubeUtil/scratch/
  duration/qualifiers/PortAppContext 无等价或形状不一致,保留并逐项记录。
- [许可裁定(烤问)](issues/04-grilling-license-ruling.md):
  参照是系统组件、随 AOSP 平台许可(Apache-2.0),无 per-repo LICENSE 不构成阻断;
  整页复制按指示推进,执行期新增 ADR 记录来源/commit/许可依据,并把 ADR-0005
  的净室约束显式限定为 stream-chat 源。
- [参照页依赖面清单(研究)](issues/01-research-reference-manifest.md):
  页面主体 = screen/messages/metadata/links/attachment;composer/audio/mediapicker 为可排除面;
  依赖面细到包/类级,含视图模型—委托结构与测试形态。
- [worktree 与分支引导(任务)](issues/07-task-worktree-bootstrap.md):
  worktree `D:\Project\kotlin\worktrees\messaging-conversation-port`,
  branch `ticket/conversation-port`,base `dev` a77cc3b9。
- [主题/令牌映射(研究)](issues/08-research-token-theme.md):
  参照主题只是动态配色壳(无自有配色/字体);页面 107 处裸 dp,3 个既有令牌要改值
  (气泡圆角 12→24、聚簇 4→6、气泡头像 28→32),约 7–8 人日,含金标准重录;
  顶栏/对话框/snackbar/进度指示按 ADR-0006 需自绘或豁免。
- [数据缝(研究)](issues/03-research-data-seam.md):
  页面主体由 5 个吃数据委托装配;参照窗口查询 vs 本仓 paging 是核心分歧,
  推荐改写消息委托走 paging(弃窗口状态机约 600 行);另需补 `parts`/MMS 字段、
  批量删除、点查索引、链接开关等小域接口。
- [版本兼容审计(研究)](issues/02-research-version-compat.md):
  jar 级复核(本仓 BOM 2026.09 = foundation/ui/ui-text 1.12.1 + material3 1.4.0):
  contextmenu/SelectionState/LocalClipboard/ContextClick/LinkAnnotation/TopAppBarExpandedHeight
  全部存在;**唯一缺口 `LocalInputModeManager`(1.13.1 才有)**,用
  `LocalView.current.isInTouchMode` 替代;唯一新增依赖 `kotlinx-collections-immutable 0.5.2`;
  无需 bump 版本。

## Not yet specified

- 字符串/本地化合并(参照含 zh-rCN 全量翻译,键名/占位符需对齐)。
- detekt baseline/代码风格(参照无本仓规则;移植包会新增大量 finding)。
- 入口/深链/pending launch payload(draft seed、scroll target、startup attachment)
  与 `ConversationActivity` 桥的映射细节。
- 通知点按进入会话的焦点/高亮行为(参照 `focus/` + `ConversationMessageHighlight`)。
- 附件预览打开路径(参照 `OpenAttachmentPreview` → photoviewer;本仓 `openAttachment`)。

## Out of scope

- **底栏 composer**(参照 `composer/` 5.9k 行 + 录音条):用户明确保留本仓 `ChatComposerBar`。
- RCS(u12 票,在 `ticket/u12-rcs-contract` 分支,不在 `dev`)。
