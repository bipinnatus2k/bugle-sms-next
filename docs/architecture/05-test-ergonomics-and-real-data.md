# 测试可用性与真实数据（真机验收的重新设计）

状态：**已实施（2026-12-17，`ticket/arch-validation`）**——`ScenarioCatalog`/`ScenarioRunner`、
`DatasetGenerator`、`ReproPack` 导入导出回放、四页验证 UI（场景 / 数据 / 真机验收 / 高级）、
真机 checklist 持久化与报告导出均已落地并有测试锁定（详见 §8）。
缘起：真机尝试反馈——当前验证 app 的界面是"工程诊断面板"而不是"人类可测的场景工具"；
且缺少真实规模/形态的数据，问题难以暴露。本文记录重新设计的方向与落地结果。

---

## 1. 问题定位

当前验证 app 的问题不是"按钮不够多"，而是**测试对象错位**：

1. **暴露内部状态机而不是可观察行为**：Diagnostics 显示 `status=7 budget=1 route=0:simA`
   并要求人手工组合"设置权限→发送→切传输模式→Reconcile→Advance 15s"，人类需要懂
   `attemptId/budgetUsed/nextAttemptAt` 才能设计用例；真实用户不会这样操作。
2. **两层验证混在一起**：
   - 逻辑/协议/并发/崩溃（多因素重叠）本质上是**机器验证问题**（单测/模型 fuzz/
     TLA+/trace replay），不该让人点按钮；
   - 真机只有人才能确认的是**系统集成与观感**：通知是否只响一次/锁屏是否脱敏/
     权限弹窗/真实 SIM 拔插与 radio 失败/重启与用户切换/快捷回复/Class 0/交互手感。
3. **数据不真实**：3 条演示消息无法触发：分页/窗口边界、长会话、群聊/MMS 附件、
   双卡混合、未读/已读/垃圾/拉黑/草稿/失败混合、3 天通知年龄、WAL/大库性能、
   真实中文/emoji/运营商编码内容。缺数据也就看不到"大库 + 多因素"的问题。
4. **没有从真实故障回到可重放的闭环**：真机上遇到的 bug 只留下文本日志，无法变成
   验证 app 的一句话重放包。

---

## 2. 分层原则

| 层 | 谁做 | 测什么 | 形式 |
|---|---|---|---|
| L1 协议/状态机 | **机器（CI/JVM）** | outbox/回执/epoch/预算、通知 ledger、同步水位、Direct Boot spool、编码、查询计划 | 单测、随机动作 fuzz + 不变量、TLA+/TLC、TraceJournal 回放（已有） |
| L2 场景回归 | **机器（Robolectric/真机自跑）** | 组合场景（失败重试→切卡→杀进程→重启→回执）与性能基线 | `ScenarioCatalog` 的 `TraceAction` 脚本；每步断言 + 状态 hash |
| L3 真机验收 | **人（≤10 分钟 checklist）** | OS 可见行为：通知提醒/锁屏脱敏/权限弹窗/真实 carrier/重启/用户/快捷回复/Class 0/UI 手感 | 引导式场景卡片 + 观察项 Yes/No + 自动采集 journal |
| L4 真实故障 | **人导出→机器重放** | 线上/真机问题的最小复现 | Repro Pack（快照+事件 journal）导入验证 harness → 自动定位首个分叉步 |

**结论：尽可能把 L1/L2 做到自动化，人只做 L3 的观察与 L4 的导出。**

---

## 3. 验证 app 的界面重设计（面向人）

把当前 Diagnostics-first 改为 **Scenarios 首页**：

1. **场景卡片列表**（不是原始按钮）：
   - 每个卡片有用户语言标题/目的/预期观察结果，例如：
     * 「发送失败重试」：发送一条短信 → 无服务第一次失败 → 5s 后自动重发成功；预期：气泡经历"发送中→等待重试(1/3)→已发送"，无重复发送、无重复通知。
     * 「发送中进程被杀」：发送卡在途中 → 杀进程 → 重启；预期：不重复计预算，恢复后完成（或失败可见）。
     * 「拔卡/换卡」：拔卡发送 → 等待；同卡插回 → 自动发出；换另一张卡（同 subId）→ 不发送、给出等待原因。
     * 「通知」：后台来信 → 只响一次；点开/标已读 → 通知消失；划掉但未读 → 不复活，新消息来 → 只响一次。
     * 「锁屏/未解锁」：锁定收到 → 脱敏占位；解锁 → 静默补全内容。
     * 「重启/恢复」：在途/待发跨重启恢复；错误不丢、不重复。
     * 「同步导入」：provider 来的历史消息静默进栏、不响铃。
   - 每张卡片：**Run / Step / 观察确认（Yes/No / 备注）**；内部时钟由场景脚本自动推进
     （不需要人点 "Advance 15s"）；自动断言失败时展示人类可读解释 + 状态 diff。
2. **用户语言状态**：把 `status=7 budget=1 nextAt=...` 渲染为"发送失败（无服务），等待
   第 1/3 次重试，约 5 秒后"；原因枚举映射为中文；不把内部 ID/枚举丢给测试者（折叠进
   Advanced）。
3. **时间旅行/时间线**：右侧/底部展示事件序列（收件/发送/失败/回执/快照/重启/通知），
   点任意步骤看"这一步前后发生了什么"（行级 diff），支持 Replay / Export Repro Pack /
   Import Pack。
4. **Advanced 折叠区**：现有 Diagnostics 原始控制保留给开发定位，不占主流程。
5. **真机清单模式**：只列需要在真机观察的项（权限、通知声/横幅、锁屏、真实发信/收信、
   MMS 下载、快捷回复、Class 0、重启/切用户），每项一句话预期 + 一键记录结果并自动保存
   这次运行的 journal/hash。

## 4. 真实数据策略

### 4.1 确定性真实感数据集生成器（`DatasetGenerator`）

在验证 app / 测试中提供可重复 seed 的数据集预设（不依赖随机真机数据）：

- 规模预设：`small`（~20 会话/200 消息）、`realistic`（~200 会话/3–5k 消息、含 MMS 占位、
  多个日期跨度、分页边界）、`large`（10k+ 会话/100k 消息用于性能/索引计划）。
- 形态：单/双卡混合（0/simA、0/simB、1/simC）、群聊、长会话（边界时间戳/同刻多条）、
  中英文/emoji/验证码/营销/个人对话真实模板、未读/已读/已见/拦截/拉黑/草稿/失败/待重试
  混合、附件与 MMS、3 天年龄边界、运营商编码样本。
- 结果可导出为 snapshot/JSON 供各种场景复用；同一 seed → 同一数据 → 回放/截图/性能
  基线可比较。

### 4.2 Repro Pack（真实故障 → 机器重放）

- 真机/真实 app 的 debug 构建导出 **Repro Pack**：最近结构化 journal（`TraceEvent` 同词表）
  + 起始/检查点逻辑快照 + app version/schema/boot/permissions 快照；可选脱敏（正文哈希/
  号码掩码）或完整模式（仅本地）。
- 验证 app 导入 Repro Pack：在临时 DB 里从起始快照按序重放，显示首个分叉/不变量违反/
  每步 diff；修复后同一个包自动变成回归测试夹具（`fixtures/`）。
- 验证 app 也支持导入真实导出的逻辑快照（真实消息/会话/回执/ledger）作为"真实数据
  场景"跑场景卡片与 UI 列表（不是只靠合成数据）。

### 4.3 真机真实数据验收

- 与真实 world 交互的部分（真实 SIM 拔插、欠费/弱网、真实 SMS/MMS、通知渠道、锁屏、
  权限、重启/切用户、Class 0、快捷回复）在**真实 app 的 debug 构建**上跑 10 分钟清单，
  由 app 自动记录 journal + 快照，问题直接导出 Repro Pack 给验证 harness 重放。
- 验证 app 本身不伪装真实 radio：它的定位是确定性 harness；真机清单负责真实平台语义，
  两者用同一 `TraceEvent`/快照格式衔接。

## 5. 已知历史问题 → 场景/夹具化（待办）

用户过去真机遇到过的问题应优先转成 `ScenarioCatalog` 卡片 + `fixtures/` Repro Pack：

1. 打开会话首载 5–8s / markRead 8.4s（大库）→ `large` 数据集 + 查询计划/耗时基线；
2. 重发失败后持续失败 / 重发后状态回退 → 重发 epoch + 迟到回执场景；
3. 通知重复提醒/已读仍弹/划掉复活 → 通知 ledger 场景（已覆盖，移植到卡片）；
4. 飞行模式/弱网发送失败、关飞行模式后不续发 → 真实 radio + 等待/恢复场景；
5. 拔卡/换卡/重启后未发消息丢失或误发 → SIM 身份 + 进程恢复场景；
6. 锁屏前收短信解锁后只显示数字（ISSUE-003）→ 锁定/解锁/重启通知场景；
7. 同步/副用户/Class 0/验证码/编码乱码 → 对应卡片 + 真实样例语料。

## 6. 下一步实施顺序（在验证工作树）

1. `ScenarioCatalog` + `ScenarioRunner`（复用 `ScenarioEnvironment`/`TraceRunner`）+
   app 场景首页：先实现 6–8 张核心卡片（纯自动化断言 + 1–2 个人工观察项）。
2. `DatasetGenerator`（small/realistic/large）+ 现有 Chats/Chat 界面展示真实格式数据；
   跑通 `realistic` 下的分页/滚动/通知。
3. `ReproPack` 导入/导出 + `Replay`/`diff` 页面；把 `TraceReplayTest` 场景变成可打开的包。
4. 真机清单模式 + 与真实 app debug journal 导出对接（真实 app 侧需要结构化事件采集）。
5. 之后再把 UI 从"验证 app 实验台"回到真实产品界面的可测性（语义化标签/可观测日志
   开关），避免用验证 app 代替产品体验测试。

## 7. 判定标准（怎么知道改好了）

- 一个没看过内部代码的人，10 分钟内能按卡片跑完核心场景并判断 PASS/FAIL；
- 每个失败自动给出：失败步骤、预期 vs 实际（人类语言）、状态 diff、可导出的 Repro Pack；
- `realistic` 数据集能暴露分页/通知年龄/双卡/长会话等此前 demo 数据看不到的问题；
- 真实故障能通过 Repro Pack 在毫秒级重放并定位到具体事件步，而不是翻文本日志。

---

## 8. 落地结果（2026-12-17）

### 8.1 已实现

| 能力 | 位置 | 说明 |
|---|---|---|
| 场景定义/目录 | `core:data` `scenario/ScenarioCatalog.kt` | 12 个中文场景卡片：发送失败自动重试、发送途中进程被杀、失败后手动重发新 epoch、拔卡/换卡、角色丢失暂停恢复、发送权限撤销恢复、通知只响一次/已读消失/划掉不复活、已读清除+同步导入静默、锁屏 spool 解锁幂等、Provider 增量同步、迟到送达报告守卫、编码回退+Class 0 |
| 场景执行/断言 | `scenario/ScenarioDefinition.kt`、`ScenarioRunner.kt` | 每个场景在全新 `ScenarioEnvironment` 中脚本化执行；每步记录状态 hash 与行级 diff；断言失败返回人类可读中文原因；生成 `ScenarioResult`（summary/steps/journal） |
| Repro Pack | `scenario/ScenarioRunner.kt`（`ReproPack`、`PackReplay`） | journal + metadata（initialSnapshot/initialClock/场景信息/导出时间）+ checkpoints 的 JSON 容器；`replayPack(json)` 在全新环境逐步重放并比对 hash，报告首个分叉步；支持在没有原场景定义的情况下独立回放 |
| 真实感数据 | `core:data` `dataset/DatasetGenerator.kt` + `DatasetDao.kt` | 确定性 seed；`SMALL` 20 会话/175 消息、`REALISTIC` 200 会话/3145 消息、`LARGE` 500 会话/5360 消息；含双卡混合、群聊、同时间戳并列、未读/已读/已见、拦截垃圾、失败外发、MMS 占位、中英 emoji/验证码/营销模板、3 天通知年龄边界；单事务批量写入并重建 bigram 索引 |
| 验证 UI | `app` `ui/ValidationScreen.kt` + `ScenarioTab/DataTab/ChecklistTab/AdvancedTab/StatusText.kt` | 四页：**场景**（卡片列表→详情/运行/步骤时间线/diff/导入导出复现包/回放结果）；**数据**（预设生成+seed、统计、搜索、分页"加载更多"、会话/聊天、人话状态、模拟收信、发送/重发）；**真机验收**（11 项 checklist + 备注 + 导出报告）；**高级**（原有诊断/权限/环境控制/队列/台账/自检/日志） |
| 人话状态 | `app/ui/StatusText.kt` | `MessageState`/`FailureReason` 映射中文（如"等待第 2/4 次重试（无服务）"、"彩信待手动下载"），原始枚举仍保留在高级页 |
| 真机 checklist | `app/selfcheck/DeviceChecklist.kt` | 11 项 OS 可见行为（通知权限、真实收发、只响一次、已读清除、划掉不复活、锁屏脱敏/解锁补全、快捷回复、杀进程/重启、飞行模式/弱网、拔卡换卡、副用户/Class 0/彩信）；结果 PASS/FAIL/未记录 + 备注落地 `filesDir/device-checklist.json`，导出纯文本报告含平台快照 |
| 自动化锁定 | `ScenarioCatalogTest`（3）、`DatasetGeneratorTest`（3）、`AppSelfCheckTest`（2）、`AppControllerTest`（1） | 12 个场景全部通过；Repro Pack 导出/导入回放一致 + 篡改在第 N 步分叉；数据集规模/分页/搜索/确定性；app 自检新增"human scenario catalog"（13 项）与 checklist 序列化/报告 |

### 8.2 与设计稿的差异 / 仍待做

1. **数据规模**：当前 `LARGE` 为 500 会话/5360 消息（可供真机交互与分页/滚动验证）；
   设计稿提到的 10k 会话/100k 消息性能压测预设尚未加入（需要独立 perf 基准与更长的生成/查询基线测试）。
2. **真实 app 侧 debug journal 导出**：验证 app 内已具备 Repro Pack（journal+snapshot+checkpoints）
   导入/回放与导出；但**生产 app** 的结构化事件采集与"一键导出 Repro Pack"还未接线
   （`03-observability-and-trace-replay.md` §5 已列生产化条目）。
3. **Repro Pack 脱敏模式**：当前导出为完整本地 JSON（含正文/号码，仅 app 私有/用户自选文件），
   正文哈希/号码掩码档未实现；生产导出应提供两档并默认脱敏。
4. **场景人工观察项**：`ScenarioDefinition.manualChecks` 字段已预留，现有 12 个场景的 OS 级观察
   集中在真机 checklist 页，未在卡片内重复列出。
5. **真机复测**：本机无虚拟化/真机，UI 编译与 Android 自检（Robolectric）已跑通；
   真机 checklist 11 项与通知声/锁屏/真实 radio 仍需在一台设备上人工走一遍并导出报告。

---

## 9. 可测试性第二轮修正（2026-12-17，回应真机反馈）

反馈：场景卡片能通过，但真机验收页仍缺可操作入口——没有普通短信应用式"选联系人→发"入口、
不能延时发送、不能模拟彩信/零级短信收发；通知呈现不符合 Android 规范，无法区分是系统自动
合并、应用实现还是样式问题；checklist 实际不可执行。本轮把"缺失的功能入口"补齐，并把
checklist 改写成每项都有可执行入口。

### 9.1 操作台（新增「操作台」Tab，`app/ui/LabTab.kt`）

- **新建消息**：联系人快捷按钮（妈妈/同事/银行/10086/快递员）+ 任意号码输入；SIM A/B（同
  subId 换卡）/SIM C（副卡）；SMS/MMS 类型；延时发送（立即/5s/15s/30s 或自定义秒数）。
  对应 `MessageStore.openConversation` + `createOutgoing(notBefore=...)`。
- **延时发送真正自动触发**：`RecordingTrigger` 按延迟真实调度 wake-up，控制器 1s ticker 在
  有待发/下载/Class 0 时自动 reconcile/刷新；`Message.nextAttemptAt` 驱动气泡显示
  「定时发送（约 N 秒后）」；`AppController.start()` 启动时 reconcile 持久化队列，模拟进程
  重启恢复。
- **模拟收件**：任意发件人/内容 + 延时；短信；彩信（自动下载/手动下载/过期）；Class 0 闪信。
- **平台状态**：无 SIM/原卡 A/换卡 B/副卡 C、默认/非默认短信应用、主/副用户、锁屏/解锁
  （解锁自动导入 spool）、radio/网络切换、发送/接收权限撤销与恢复、Telephony 回写失败、
  6 种短信传输模式、对账/快进 15s/5min/模拟进程被杀/模拟重启；通知权限状态与授权/设置入口。
- **彩信下载**：`AppGraph` 接入 `MmsDownloadEngine` + `ScriptedMmsTransport`（成功/一次临时
  失败自动重试/下载失败 106/永久失败 107 不可用/一次超时）；会话内 101/106 状态提供
  「下载彩信」按钮（`OutboxDao.requestManualDownload`）；操作台可切下载器模式。
- **Class 0**：`ClassZeroSession` 接入应用（`AppGraph.classZero`）。操作台「收到 Class 0 闪信」
  以全屏弹层按 FIFO 展示（队列计数、保存/丢弃/快进 5 分钟），5 分钟自动保存写入会话
  （`MessageStore.ingestIncoming`，suppressAlert 静默）；保存/丢弃推进下一条。Class 0 语义
  是网络下发/终端展示，应用侧无发送方向，故只提供接收模拟。
- **送达报告**：会话内已发送气泡可点「模拟送达成功/失败」，驱动 `DeliveryReportProcessor`，
  显示已送达或发送失败（送达失败）。

### 9.2 通知规范化与诊断（`platform/AndroidNotificationSink.kt`）

- **MessagingStyle**：会话通知使用 `Notification.MessagingStyle`（会话标题 + 发件人/内容/
  时间戳；`RenderedNotification.messages` 结构化承载）。
- **通知独立呈现（§10 修正）**：每会话一条独立通知，**不再建应用级 group/组摘要**
  （§10 修复「划掉一条清空全部」）；每会话 PendingIntent 带独立 data URI；系统对 4+ 条
  通知的自动合并属于 OS 行为（诊断里 app group=null/summary=false 可区分）。
- **渠道**：「消息提醒（响铃）」(HIGH，响铃/振动) 与「静默更新（仅显示）」(LOW，无声)；
  `lockscreenVisibility=PRIVATE`。
- **锁屏脱敏**：Publisher 在 LOCKED 状态下输出标题「新消息」+「内容已隐藏」（不再泄露会话
  标题/号码）；非脱敏通知 `VISIBILITY_PRIVATE` + 脱敏 `publicVersion`（系统锁屏只显示
  「新消息/内容已隐藏」）；脱敏通知 `VISIBILITY_PUBLIC` 以便锁屏可见且无敏感内容。
- **交互**：contentIntent 带会话 id 打开 MainActivity 并直达会话（标记已读、清除通知）；
  「回复」RemoteInput 动作 → `ReplyReceiver` → `QuickReplyUseCase.reply`（同一发送写入口，
  随后标记已读）；「标记已读」动作 → `MarkReadReceiver`；`deleteIntent` 仅按当前会话划掉
  （`DismissReceiver`，无全局 dismiss-all 路径）。
- **通知诊断（高级页）**：显示权限/渠道被禁状态、当前活动通知（tag/id/channel/group/summary/
  alert/redacted/title/lines）、最近 post/cancel/clearAll 事件（含 `post-failed`），用于区分
  「系统合并 vs 应用分组 vs 样式/渠道」问题。

### 9.3 Checklist 重写（`DeviceChecklist`，13 项）

- 每项带 `ChecklistKind`：`[真实系统]`（走真实通知/权限/RemoteInput/划掉，消息输入为模拟）或
  `[模拟触发]`（走快照/假传输/假 Provider）；步骤直接引用操作台/数据页/通知栏按钮标签。
- 覆盖：通知权限渠道；联系人发送 + 自动重试；延时发送后台调度；通知样式/分组/只响一次；
  点通知进会话/标记已读清除；划掉不复活；通知快捷回复；锁屏脱敏/解锁；失败通知 + 重发；
  SIM/网络/角色/权限等待恢复；杀进程/重启 + 锁屏 spool；彩信接收/下载/发送；Class 0 FIFO。
- 页面底部与报告附加 `NOT_WIRED_NOTE`：明确真实 SmsManager/Telephony Provider/
  SubscriptionManager/RoleManager/Keyguard/UserManager/真实网络/APN 下载/系统 Class 0 广播
  仍是快照模拟，不是真机真实链路。

### 9.4 测试与结果

- `./gradlew test`：**30 个测试类，214 tests / 0 failed / 0 skipped**
  - `AppControllerTest` 新增：联系人发送 + 延时发送（未到期不发/到点发出）+ 快捷回复；
    彩信自动/手动下载/下载失败 106/过期 107；Class 0 FIFO + 保存 + 5 分钟自动保存。
  - `AndroidNotificationSinkTest`：子通知/摘要的 channel、group、summary、alert、redacted
    事件与活动通知跟踪。
  - `NotifBasicTest` 新增摘要划掉 `dismissAllConversations`；通知脱敏断言更新为
    「新消息 / 内容已隐藏」并校验 `messages` 结构。
- `./gradlew :app:assembleDebug`：成功（~13.9MB）。
- 本机无真机/模拟器，仍**未执行真机人工复测**；需安装 APK 按新 checklist 走一遍。

---

## 10. 真机复测问题修正（2026-12-25）

### 10.1 问题 → 根因 → 修复

| 真机反馈 | 根因 | 修复 |
|---|---|---|
| 模拟延时收到短信时，彩信立即收到 | 只有 `simulateIncomingSms` 读取收件延时；操作台彩信/Class 0 按钮没传延时 | `simulateIncomingMms`/`simulateClassZero` 增加 `delaySeconds`；操作台所有收件按钮（短信/彩信自动/手动/过期/Class 0）共用「收件延时（秒）」；测试 `mmsDelayedHonorsDelay` |
| 划掉一条通知，其他会话通知也被划掉（不论渠道） | 应用级 group 摘要的 deleteIntent 调 `dismissAllConversations()`，划掉摘要/收起组会清空全部；且 PendingIntent 仅靠 requestCode+extras 区分 | 移除应用级 group/summary 与 `dismissAllConversations()`；每会话一条独立通知，PendingIntent 增加唯一 data URI（`arch://dismiss/{id}` 等）；DismissReceiver 只按单个 `conversationId` 处理，缺失/负值直接忽略；`NotifDiffTest`/`NotifBasicTest` 改断言并新增单会话 dismiss 不影响其他会话 |
| 锁屏时未解锁仍然发送成功 | 语义混淆：`LockState.LOCKED` 之前只用于收件 spool 与通知脱敏，`SendGate`/`canMutateMessages`/QuickReply/Composer 都没检查解锁；且普通熄屏锁屏与 Direct Boot 首次解锁前未区分 | 明确 `LockState.LOCKED` = **首次解锁前（Direct Boot）**（普通熄屏锁屏不阻止发信，由系统锁屏显示 + publicVersion 脱敏）；`SendGate` 新增 `Wait(DEVICE_LOCKED)`（在窗口过期之前，不耗预算）；`canMutateMessages()` 要求 `isUnlocked`；`sendFromComposer`/QuickReply 拒绝；已在队列的消息在锁定期间保持待发送，解锁后恢复；操作台按钮改名「用户锁定（首次解锁前/Direct Boot）」/「已解锁（首次解锁后）」并加说明；测试覆盖锁定拒绝 + 已排队在锁定期间不发、解锁后发送 |
| 飞行模式测试仍发送成功 | 两个原因：①操作台只有「radio 开」切换按钮（点它反而把 ON 切 OFF），无明确飞行模式按钮；②传输模式「一次飞行模式失败」返回 RADIO_OFF 后 `SendSettler` 置 `WAIT_RADIO` 且 `nextAttemptAt=now`，但快照 radio 仍 ON，1 秒 ticker 立即重发且模式已自动回到成功 → 成功 | 操作台提供显式「radio 开（正常信号）/飞行模式（radio 关）」与「网络连接/网络断开」；移除传输模式的 RADIO_OFF 种类（飞行模式统一走 radio 状态门）；`SendGate` 在 radio OFF 时 Wait 不发送；气泡显示「待发送（等待：飞行模式（radio 关））」；恢复 radio 后才发送；测试锁定/飞行模式均不发送、恢复后只发一次 |
| 操作台传输模式（无服务/超时/通用/飞行模式）状态被重置，难测试 | `ScriptedTransport` 的 ONCE 模式在第一次发送后把 mode 自动改回 SUCCESS，导致操作台选中态瞬间重置；后台 ticker 也可能提前消耗这次失败 | `TransportMode` 改为 5 个**持久**模式：成功 / 无服务失败（持续）/ 通用失败（持续）/ 超时（持续）/ 永久失败（NULL_PDU）；选择保持到手动切换，不再自动重置；高级页与操作台共用同一套中文标签；`StatusText` 对 `WAIT_RADIO`/`NO_NETWORK` 显示「等待飞行模式关闭/等待网络恢复（不耗预算）」而不是重试计数；测试断言发送后模式仍保持选中 |

### 10.2 语义澄清

- `PlatformSnapshot.lockState = LOCKED` 在验证工程中代表 **Direct Boot / 首次解锁前**
  （`UserManager.isUserUnlocked() == false`）：入站进 spool、通知脱敏、禁止发送/快捷回复，
  解锁后恢复。它**不代表普通熄屏锁屏**；普通锁屏下 Android 允许已经首次解锁的用户发短信，
  验证 app 通过通知 `VISIBILITY_PRIVATE + publicVersion` 验证锁屏只显示「新消息/内容已隐藏」。
- 操作台「飞行模式（radio 关）」是信号/radio 前置条件门（不发请求、不耗预算）；传输模式
  「无服务/通用/超时」是运营商/传输失败结果码路径（按退避消耗重试预算，最终失败）。

### 10.3 测试结果（2026-12-25）

- `./gradlew test`：**30 个测试类，218 tests / 0 failed / 0 skipped**
  - 新增：`PermissionPolicyTest` 锁定门；`QuickReplyTest` 锁定拒绝；
    `AppControllerTest` 锁定/飞行模式阻止发送并在恢复后发送、传输模式保持选中、彩信延时；
  - 更新：`NotifDiffTest`、`NotifLedgerTest`、`NotifBasicTest`、`TraceFuzzTest`（移除应用级
    summary/group 断言，新增单会话 dismiss 隔离）；`AndroidNotificationSinkTest` 无组摘要/
    独立通知/脱敏断言。
- `./gradlew :app:assembleDebug`：成功（APK 大小见构建输出）。
- 仍未真机人工复测；本轮修复需重新安装 APK 按更新后的 checklist 验证。
