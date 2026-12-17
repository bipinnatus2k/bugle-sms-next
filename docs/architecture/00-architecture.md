# 目标架构设计：单模型、单写入口、事件驱动、可恢复系统面

状态：设计基线（2026-12-16，基于 `dev` @ `e41e312f`）
范围：在不改变现有用户可感知功能的前提下，重构为可验证、可长期演进的架构；本文件是
`ticket/arch-validation` 验证工作树的实现依据。验证范围见 `01-validation-plan.md`。

---

## 0. 为什么重做架构（不是重写代码）

仓库是 AOSP Bugle 的绞杀式迁移产物：旧栈与新栈长期共存，功能逐行移植语义完整，
但留下了**结构税**，并且已经出现多个由结构导致的可靠性/性能问题：

| 现象 | 证据（dev @ e41e312f） |
|---|---|
| 打开会话首载 5–8s（大库） | `core/data/.../di/SyncAccess.kt:83-87` 注释；三重止血：3s 延迟、15s 让路轮询、3s 合并跳过 |
| `markConversationRead` 事务 8.4s | `core/data/.../RoomConversationRepository.kt:353` 注释 |
| WAL checkpoint 拖死读写 | `BugleDatabase.kt:306-320`：`PRAGMA wal_autocheckpoint=256` 止血 |
| 同步整窗物化 + 大批量事务 | `RoomSyncService.scanBatch` 无 LIMIT；`applyBatch` 单事务逐条 get-or-create |
| 读路径全表聚合 | `ConversationDao.observeMessageRows`、`SearchDao`、`AnalysisDao`、`NotificationDao` 的 `group_concat` 子查询不按会话过滤 |
| 搜索全表 LIKE | `SearchDao` 前导通配 `LIKE '%kw%'`；u7 登记"大库时延未测" |
| 一个消息四套模型 | Room Entity ↔ `core:domain` ↔ `port/datamodel` ↔ `port/ui` + `ConversationsRepositoryAdapter` |
| UI 移植体量 | `feature:conversation` 25,782 行，其中 `port/` 25,255 行 / 230 文件；~3.7k 行 preview 进 main 源集；~3.9k 行已验证死代码 |
| 系统面逻辑散落 | Receiver/Service/Activity、9 个静态 `*Access`、`GlobalScope`、`runBlocking`；`ClassZeroActivity` 兼 UI/队列/定时器/提示音；空通知重建无台账 |
| 通知重复/竞态 | `MessagingNotifierImpl` 每次全量 `cancelAll` 再重发；`seen` 兼作提醒门而非"已提醒"；`setOnlyAlertOnce` 被移除；无 `deleteIntent`/失效水位 |
| 遗留面积 | 根 `src/` 7,365 行 39 文件仍编进 `:app`；app Java mmslib 2,203 行；`core:mmslib` 8,096 行；未接线 `jni/`；18 个 Gradle 模块 |
| 构建/运行配置 | `isMinifyEnabled=false`；无 Baseline Profile；release APK 27.6MB / debug 44MB |

需要保留并遵守的前提：
- **ADR-0002**：DB 即队列；按 subId 串行发送车道；FGS 窗口 + WorkManager 扳机；启动自愈。
- **ADR-0003**：自有 Room 库为真相源，Telephony Provider 是互操作镜像。
- **ADR-0001**：继续绞杀式演进，不做大爆炸重写；`CONTEXT.md` 词汇表。
- **产品语义**：接收/发送/同步/重试/通知/Class 0/副用户/默认短信应用门都必须等价或明确
  登记为增强；每个变更以测试锁定。

---

## 1. 设计原则

1. **一个概念一份模型**：`core:model` 只有一份 `Message/Conversation/Part/Participant/...`；
   Room 实体是存储投影；UI 行模型在屏幕层派生一次，不再有 port 数据层/适配器。
2. **唯一写入通道**：所有消息域变更（接收、同步导入、发送结算、草稿、已读、删除、垃圾箱）
   经 `MessageStore`（或它拥有的小用例）落库；telephony 镜像写入只经 `MirrorWriter`。
3. **读按屏收敛**：每屏一个 ViewModel + 一个 `StateFlow<UiState>`；每屏读查询数固定
   （会话列表 1 查询；消息窗口 1 条消息查询 + 1 条页内部件查询）；keyset 分页，无 OFFSET、
   无 placeholders COUNT；索引由 `EXPLAIN QUERY PLAN` 测试锁定。
4. **外部不可靠输入显式建模**：订阅/SIM 身份、radio/网络、默认短信应用角色、锁屏/解锁、
   系统时钟都是可注入 `PlatformSnapshot`；`Prerequisites` 判 `Ready/Wait/Expire`；失败
   由纯分类器归一为 `SENT/RETRYABLE/WAIT/TERMINAL` + reason + raw。
5. **DB 里的行是唯一真相，扳机可丢可重建**：进程、WorkManager、静态钩子、通知都只是
   "唤醒/投影"；任何边界（进程启动、boot、解锁、用户切换、角色变化）跑幂等 `Reconciler`。
6. **中断 ≠ 失败 ≠ 用户重发**：中断不消耗尝试预算；用户重发开新 `epoch`；推送提醒按台账
   至多一次；通知存在按 DB 投影至少一次。
7. **系统面是一等公民**：Receiver/Service/透明 Activity 只做薄入口（校验 + `PlatformSnapshot`
   + 调用例 + `goAsync`/WorkManager），业务全在无界面用例里，UI 与系统入口共用。
8. **模块数量服从编译/认知成本**：8 个左右模块而非 18 个；feature 间禁令保留为包级约束；
   slot 只在真正跨 feature 复用时保留。
9. **性能以预算验收**：把已观测的秒级病态路径做成目标预算（见 §10），不承诺所有路径 100×。
10. **UI 与业务分离**：最小 UI 只消费 UiState 与命令；验证 app 的 diagnostic 面板只调
    同一批用例，不绕过用例直接写 DB。

---

## 2. 目标架构总览

```
┌──────────────────────────── :app（壳 + 系统入口 + 组合根，~4k 行）───────────────────────────┐
│ MainActivity(Nav3: 会话列表/会话/设置/搜索/垃圾箱) │ ConversationActivity(系统入口壳,可选) │
│ Receiver/Service/透明 Activity：只校验→PlatformSnapshot→用例；goAsync/WorkManager          │
│ 手动 DI 组合根（AppGraph）或精简 Hilt；Notification 平台适配器（NotificationSink 实现）        │
└───────────────▲──────────────────────────────────────────────▲───────────────────────────┘
                │ UiState(单 StateFlow)/命令                    │ 事件/Intent/DeepLink
┌───────────────┴──────────── :feature:*（2~3 个模块，按屏拆）────────────────────────────────┐
│ home(会话列表+搜索+垃圾箱) │ conversation(消息流+composer+媒体+联系人) │ settings           │
│ 1 ViewModel → 1 UiState；直接消费 core:model；共享 :core:ui（designsystem+chatui+chip）     │
└───────────────▲────────────────────────────────────────────────────────────────────────────┘
                │ 只依赖 core:model 契约 + 用例
┌───────────────┴──────────── :core:data（唯一数据内核）──────────────────────────────────────┐
│ MessageStore（唯一写入口） │ MirrorWriter（telephony 镜像，单向/可重放）                       │
│ SyncEngine（事件+水位 keyset 增量+SQL anti-join+分块事务）                                    │
│ SendQueue（DB 即队列+Prereq/Outcome/ReceiptLedger/NextAttemptAt/Epoch）                      │
│ NotificationPublisher（投影 + 持久 alert ledger）                                             │
│ InboundDecoder（唯一编解码边界）                                                               │
│ Room DB（WAL；正确复合索引；消息/部件/会话/台账/发件箱/分析侧表）                                │
└───────────────▲────────────────────────────────────────────────────────────────────────────┘
                │ 纯 Kotlin（无 Android 依赖）
        :core:model（Message/Conversation/Part/Participant/枚举/失败分类/状态机）
        :core:analysis（规则引擎；正则预编译；纯 Kotlin）
        :core:mms（PDU codec + transport facade；legacy mmslib 合并于此）
        :core:system（PlatformSnapshot 能力契约、DurableEventInbox/Spool 契约、Intent 常量）
```

模块收敛目标（18 → ~8）：
`:app`、`:core:model`、`:core:data`、`:core:ui`、`:core:mms`、`:core:analysis`、
`:feature:home`、`:feature:conversation`、`:feature:settings`（+widgets 可并入 app 或单独）。

---

## 3. 数据层

### 3.1 模型与 schema（新库，验证项目可独立建库）

主表（规范化、无 legacy 视图双 JOIN）：
- `conversations(id, thread_id UNIQUE, name, snippet, sort_timestamp, archive_status, ...)`
  索引 `(archive_status, sort_timestamp DESC, id DESC)`（列表 keyset）。
- `messages(id, conversation_id, sender_id, self_id, protocol, status, read, seen,
  received_timestamp, sent_timestamp, sms_message_uri UNIQUE, raw_status,
  retry_start_timestamp, attempt, epoch, next_attempt_at, route_sub_id, route_sim_id,
  reason, ...)`
  索引 `(conversation_id, received_timestamp DESC, id DESC)`（消息窗口）；
  `(status, next_attempt_at)`（队列扫描）；`(status, read)` 或按通知查询需要加
  `(read, received_timestamp)`；`sms_message_uri` 唯一索引（同步 anti-join + 回执）。
- `parts(id, message_id, text, content_type, uri, width, height, charset?)`
  索引 `(message_id)`；不存全表聚合，snippet 在写入路径同事务维护。
- `participants` / `conversation_participants`（唯一键约束同现有）。
- 台账与辅助表：
  - `send_receipts(message_uri, epoch, attempt, part_id, code, at, PRIMARY KEY(uri,epoch,attempt,part_id))`
  - `send_receipt_expectations(message_uri, epoch, attempt, parts_total, armed_at, PK(uri,epoch,attempt))`
  - `delivery_reports(message_uri, raw_code, format, normalized_status, received_at)`（幂等）
  - `notification_ledger(message_id PK, alerted_at, dismissed_at)`（或 conversation 水位）
  - `class_zero_pending(id PK, sender, body, received_at, sub_id, state, expires_at)`
  - `pending_inbound(id PK, kind, payload BLOB, meta, received_at, state)`（DE spool 用）
  - `sync_state(key PK, value)`（水位与批次同事务提交）
  - `message_analysis(message_id PK, ...)`（若带分析；验证项目可简化）
- 保留 `messages.read` 为通知存活锚；`seen` 仅表示 UI 曾展示；`alerted_at` 独立。

### 3.2 读路径规则

- **会话列表**：单查询覆盖索引：`WHERE archive_status=? ORDER BY sort_timestamp DESC, id DESC LIMIT ?`；
  keyset 翻页参数 `(sort_timestamp, id)`，不使用 LIMIT/OFFSET；不 JOIN 大表；snippet 物化在
  `conversations` 列（写入同事务更新）。
- **消息窗口**：
  - Newest：`WHERE conversation_id=? AND status<>draft ORDER BY received_timestamp DESC, id DESC LIMIT n+1`；
  - Older/Newer：围绕锚 `(received_timestamp, id)` 的两条 keyset 查询；
  - 部件：`SELECT * FROM parts WHERE message_id IN (页内 ids)` 一条查询；
  - 禁止窗口查询触发全表聚合。
- **搜索**：字符 bigram 倒排表（`search_bigram(gram, message_id)`，或 FTS5 trigram + bundled
  SQLite；CJK 按字符切分，规避 u7 否决 unicode61 的理由）+ LIKE 兜底仅短关键词（<2 字符）；
  结果仍按 `received_timestamp DESC, id DESC` 全序 keyset 分页。
- **更新/失效**：Room InvalidationTracker 驱动 UI；写路径小事务（≤200 行/批），避免大 WAL
  checkpoint；读查询通过 WAL 并发，写事务内不做 provider 网络/内容查询。
- **查询契约测试**：`EXPLAIN QUERY PLAN` 断言走索引、无 `SCAN`/临时排序；屏幕加载查询计数
  断言（列表 1、消息窗口 ≤3）； seeded DB 性能回归（收 sample 运行记录，不写死脆性阈值）。

### 3.3 同步（Telephony Provider ↔ Room）

- **触发**：
  - `SMS_DELIVER` / `WAP_PUSH_DELIVER`（默认短信应用）：接收主路径写本地，镜像随后；
  - Provider ContentObserver：**常开**（不再只非默认/副用户），150ms 去抖，仅作对账信号；
    自身写入回声由 URI 唯一键 + 幂等 upsert 吸收；
  - 启动 / `BOOT_COMPLETED` / `USER_UNLOCKED` / `MY_PACKAGE_REPLACED` / 默认应用角色变化 /
    订阅变化 / 用户切换回前台：`SyncReconciler`；
  - 全量对账：低频 WorkManager 周期（充电/空闲/网络约束），不跑在前台关键路径。
- **算法**：水位入 `sync_state`；`(date, id)` keyset 从 provider 按批 `LIMIT n` 拉取；
  本地按 `(received_timestamp, id)` 索引查同窗，SQL/内存按 `sms_message_uri` 做差集；
  participants/thread 批量预解析（一次查询）；单批（≤200 行）一个事务，水位同事务推进；
  失败重试回退水位，不出现"数据落库但水位丢"或反之。
- **唯一写入**：接收、同步、发送结算共用 `MessageStore` 的 upsert/元数据维护；新消息摘要、
  latest_message_id、snippet 在同事务更新，不再靠独立 orchestrator 逐条刷新。
- **事件丢弃防护**：事件入 `DurableEventInbox` 或 dirty 标记（不靠内存 channel 合并跳过）；
  单飞 + 尾重跑；进程死亡后启动扫描未完成事件。

---

## 4. 发送 Outbox（短信 / 彩信）

### 4.1 状态与字段

对外沿用状态值兼容：`4 YET_TO_SEND`、`5 SENDING`、`6 RESENDING`、`7 AWAITING_RETRY`、
`8 FAILED`（含 `OUTGOING_FAILED_EMERGENCY_NUMBER` 特殊态）；新增语义列：

- 尝试标识与预算分离（验证实现采用的拆分）：`attempt_id`（每次派发单调递增，
  回执关联键）与 `budget_used`（仅在失败结算时 +1；进程中断/前置条件等待不消耗预算）。
  这一拆分同时满足"中断不烧预算"与"旧 attempt 的迟到回执不会命中新尝试"两个约束。
- `next_attempt_at`（可派发时间；poke 只唤醒，不越过它）；
- `epoch`（用户重发轮次，初始 0；重发时 `attempt_id=0/budget_used=0`，epoch 保证回执键全局唯一）；
- `reason`（`NONE/WAITING_SIM/WAITING_RADIO/WAITING_NETWORK/PAUSED_NOT_DEFAULT_APP/
  INTERRUPTED/FAILED_WINDOW_EXPIRED/FAILED_EMERGENCY/...`）；
- `route_sub_id + route_sim_id`（入队时 SIM 身份快照：ICCID/subscriberId，取不到则降级并标记）；
- `last_attempt_id`，与回执台账 `(uri, epoch, attempt, part)` 对位；
- 启动周期标记 `boot_id`（持久化 boot counter/时间），识别"上次开机残留的在途"。

### 4.2 派发门（Prerequisites，纯函数）

```
evaluate(item, snapshot) → Ready | Wait(reason) | Expire(reason)
```
- 非默认短信应用 → `Wait(PAUSED_NOT_DEFAULT_APP)`（不消耗预算、不判死；角色恢复后续跑）；
- 订阅不在 active 列表 → `Wait(WAITING_SIM)`；SIM 身份与 route 快照不一致（subId 被回收）
  → `Wait(WAITING_SIM_CHANGED)`，绝不自动换卡发送；
- radio off/无服务 → `Wait(WAITING_RADIO)`；MMS 无 MMS 网络/APN → `Wait(WAITING_NETWORK)`；
- `now >= retry_start + resendWindowMs`（SMS 20min）/ `mms_expiry` → `Expire`；
- 副用户/无权限 → `Wait(PAUSED_NO_CAPABILITY)`（能力矩阵）。

规则：**Wait 不增加 attempt、不消耗退避预算、不触发失败通知**；Expire 才终态。

### 4.3 失败分类（纯函数）

- SMS 结果码（`SmsManager` sent resultCode）→ `SendOutcome`：
  - `RESULT_OK` → `SENT`；
  - `RESULT_ERROR_NO_SERVICE` → `RETRYABLE`；
  - `RADIO_OFF` → `WAIT_RADIO`（不烧预算，等 radio 恢复触发）；
  - `RESULT_ERROR_GENERIC_FAILURE`/未知 → 默认可配置：预算内 `RETRYABLE`（带原因 `GENERIC`），
    超过预算 `TERMINAL`（登记与 legacy 行为差异，`LegacyPolicy` 表保留旧映射作为对照测试）；
  - `NULL_PDU`/空地址/分段失败/紧急号码 → `TERMINAL`（紧急号码走 `FAILED_EMERGENCY_NUMBER`）；
  - 超时（`withTimeout`）→ `RETRYABLE`。
- 回执映射与 legacy 保持：多段 sent 取最高失败级；`RESULT_ERROR_NO_SERVICE` 可重试；
  CDMA `3gpp2` delivery report 归一化表逐行移植并测试。
- MMS：`retrieve-status`/`SendConf response-status` 区间（transient → AUTO_RETRY；
  permanent → MANUAL/NO_RETRY）；HTTP 分类（408/429/5xx/IOException 瞬时；4xx 永久）；
  无效 PDU/超限/不支持 content-type 永久；transport fallback（platform→HTTP）只在
  传输不可用类失败时允许一次，不在永久拒绝上降级。
- 分类器与重试决策都是纯函数，带 `LegacyPolicy` 对照表，测试固定每类结果。

### 4.4 重试策略

- 保留 legacy 常量：退避 5s→10s→…翻倍封顶 2h；SMS 自动重试 3 次；SMS 窗口 20min；
  MMS 下载窗口 20min；单次发送硬超时 5min（API34+ `shortService` 下 165s）。
- **按行记账**：`attempt`/`next_attempt_at` 在 message 行；车道仅负责同 sub 串行。
  修复现有 per-sub 计数器共享污染。
- 退避/恢复触发去抖合并；任何 poke 都先检查 `next_attempt_at`；进程死亡后
  `QueueReconciler` 从 DB 恢复，不依赖静态 `onPoke` 钩子存活。

### 4.5 回执台账（attempt 关联）

- 每次派发武装 `(uri, epoch, attempt, parts_total)`；sent/delivered 回执写
  `send_receipts(uri, epoch, attempt, part)`，收齐才结算。
- PendingIntent 的 requestCode/data 与 extras 带 `attempt`（或每次 attempt 用唯一 URI 参数），
  manifest `SendReceiptReceiver` 与进程内 receiver 共用台账，`goAsync` 内协程处理（不
  `runBlocking` 主线程）。
- 迟到/重复/旧 attempt 回执：记录/忽略，不得结算新一轮；结算前校验
  `row.status ∈ {5,6}` 且 `attempt` 匹配；状态守卫幂等。
- Delivery report 独立于 sent 闸：按 URI 读回消息行，`3gpp2` 归一化，写 telephony 状态与
  本地状态；允许 `SENT → DELIVERED`；失败报告可转失败；不要求当前订阅存在；保留 legacy
  微秒 quirk 或单独迁移修正（二选一需测试）。
- **迟到/旧轮 delivery report 守卫**（TLA+ 模型暴露、验证代码已加）：COMPLETE 类报告只
  可作用于 `COMPLETE`/`FAILED` 行（失败后迟到证明可升级为 `DELIVERED`）；失败类报告只可
  把 `COMPLETE` 转 `FAILED`；`YET/AWAITING/SENDING/RESENDING` 行忽略旧报告，`DELIVERED`
  不可降级，`FAILED` 不再计一次 failure_epoch。生产加固：DELIVERED PendingIntent extras
  带 `epoch/attempt_id` 并在处理器里按 attempt 关联（仅 URI 在重发复用 URI 时不足以区分
  旧轮），相关契约由 `LateDeliveryReportGuardTest` 锁定。

### 4.6 中断恢复（杀进程 / 重启 / 切用户 / 手动重发）

- **进程被杀**：5/6 行 → 下次启动 `QueueReconciler` 标 `INTERRUPTED`（不消耗 attempt）；
  先收/查残留回执台账，给短宽限（如 receipt 宽限窗口）再按 `next_attempt_at` 重排；
  `SendReceiptReceiver` 可在新进程独立结算。`DOWNLOADING` 遇中断：自动下载回
  `RETRYING_AUTO`（窗口内）/过期则终态，手动下载回 101；不一律 106。
- **重启**：boot epoch 变化识别残骸；`BOOT_COMPLETED`/`USER_UNLOCKED` 显式投递
  reconcile + ensure 触发；作业窗按墙钟超出 → `WINDOW_EXPIRED` 可见失败；选择
  at-least-once 重发（可能重复）需在 reason/日志中标注"可能已提交"，或按产品决策
  wait-for-receipt 宽限后重发。
- **切换用户**：每用户 DB/队列隔离；副用户只通知不写；**非默认角色/用户后台不清队列**
  （删除现有 `failAllInFlight` 行为，改 `PAUSED_NOT_DEFAULT_APP`）；切回时由角色回调/
  `USER_UNLOCKED`/启动/WorkManager 恢复触发续跑。
- **用户手动重发**：仅 `FAILED(8)` 可重发；原子条件更新
  `status=4, epoch=epoch+1, attempt=0, retry_start=now, next_attempt_at=now, reason=null`；
  0 行受影响则幂等忽略（双击安全）；旧 epoch 回执被忽略；telephony 行状态回写；
  重发再失败走新 epoch 预算，UI 显示原因与再次重试/复制/存草稿；紧急号码不可重发。

### 4.7 Telephony 镜像一致性

- 发送/结算/自愈/失败都同步更新 telephony 行（`updateSmsSendingStatus` 等）；heal 同理，
  不能只改本地 DB。
- 镜像写失败记 dirty，交对账重试；删除消息/会话时同样处理。

---

## 5. 编解码边界（接收短信/彩信）

- **单一位置** `InboundDecoder`（`core:mms`，纯函数）：输入原始 PDU/字节 + 声明 charset，
  输出 `DecodedText(text, charsetUsed, issues, rawRef)`；入库统一 UTF-8 `String`，不二次
  编解码；保留 raw 引用可回溯。
- **SMS**：优先框架 `SmsMessage`（GSM 7-bit/扩展表/UCS2/EMS/拼接），加安全包装：
  - 多段按段序排序、缺失段记录并展示部分；
  - 不吞 `getDisplayMessageBody()` 的 null/异常；`msgs[0]` null 防护；空 body 可回退 raw
    PDU 解析（intent `pdus`）；
  - `replaceFormFeeds` 行为作为显式规则保留/登记。
- **MMS**：charset 解析阶梯：声明 charset → 严格解码（REPORT）→ BOM/UTF-8 严格校验 →
  CJK 特征回退 GB18030/GBK → 最后 ISO-8859-1 + issue（未知 MIB 不直接当 UTF-8）；
  part 级 `Content-Type` charset 与 PDU MIB/EncodedStringValue 一致性处理；subject 同边界。
- **截断**：按 code point 边界（不切断代理对）；`MMS_TEXT_LIMIT` 改为安全截断。
- **测试语料**：GSM7 基本/扩展、UCS2 中文、emoji 代理对、多段乱序/缺段、national
  language shift、MMS 的 UTF-8/GBK/GB18030/Shift_JIS/ISO-8859-1/声明缺失/未知 MIB/
  UTF-16 BOM/截断/混合 part；fuzz 断言不抛异常且长度有界。
- **发送编码**：SMS `divideMessage` 由平台决定 GSM7/UCS2 段数，不强制 UCS2；MMS 文本 part
  固定 UTF-8；`supportHttpCharsetHeader`/`sendMultipartSmsAsSeparateMessages` 照配置。

---

## 6. 系统面（UI 之外的行为）

所有入口统一为：**薄入口 → `PlatformSnapshot` → 无界面用例 → 通知投影**；入口无业务
逻辑、无 `GlobalScope`、无 `runBlocking`；广播接收器用 `goAsync()`（10s 预算内）或入队
`DurableEventInbox` 交 WorkManager/FGS。

### 6.1 后台同步 / 接收
- `SMS_DELIVER` / `WAP_PUSH_DELIVER`：默认应用主路径；解析 + 单事务落库 + 分析门禁，
  `goAsync` 完成；分析正则预编译缓存；`NotificationPublisher` 投影触发。
- 非默认/副用户场景的观察策略由 `PlatformSnapshot` 决定；默认应用也常开 observer 作为对账。
- 启动/开机/解锁、角色变化、订阅变化：`SyncReconciler` + `QueueReconciler`。

### 6.2 通知回复（Quick Reply / RESPOND_VIA_MESSAGE）
- `QuickReplyUseCase` 与 UI 发送共用 `MessageStore` + 队列；RemoteInput action 用显式
  immutable `PendingIntent` 直达 `QuickReplyReceiver`（`goAsync`），不启动透明 Activity；
  `ACTION_RESPOND_VIA_MESSAGE` Service 保留但薄（权限校验 → 入队）；`showUI` 改通知/
  显式 PendingIntent；移除 `GlobalScope`/`runBlocking`/手工通知刷新。

### 6.3 零级短信（Class 0）
- `ClassZeroSession` 纯状态机（FIFO、展示、5min 自动保存、手动 Save/Cancel），状态持久化到
  `class_zero_pending`（DE spool if locked）；`ClassZeroPresenter` 决定对话框 or 高优先级/
  full-screen-intent 通知（检查 `canUseFullScreenIntent`，降级 heads-up），不在 Receiver 裸
  `startActivity`；Save 走统一 `MessageStore` 接收（保存到 provider + 本地 + 会话 + 通知），
  Cancel 删除；提示音走统一通知音路径。

### 6.4 非主用户
- `PlatformSnapshot.userRole` + `IngestPolicy`: `StoreAndNotify | NotifyOnly | Drop`；
  副用户 = `NotifyOnly`（通用无正文通知，不写 provider/DB，不能发送/重下）；
  capability 由 domain 策略统一（UI/入口同源）；接收器启用状态集中 `RolePolicySynchronizer`。

### 6.5 未解锁 / Direct Boot
- 现状无任何 Direct Boot 支持（无 `directBootAware`/`LOCKED_BOOT_COMPLETED`/
  `DeviceProtectedStorage`；`BugleApplication.onCreate` 立即开 CE 库）。
- 目标基线：**未解锁只收/存 spool/脱敏通知，不允许发/回复**；解锁后完整恢复。
- 直启组件最小集：SMS/WAP 接收器、Class-0 入口、Boot/Unlock 接收器；
  `UnlockGate`：`!isUserUnlocked` 只初始化最小图（不碰 CE DB/DataStore）；解锁后
  `UnlockReconciler` 从 DE `PendingInboundStore` 逐条幂等导入 `MessageStore`，并让
  `NotificationPublisher` 静默重建完整内容（修复 ISSUE-003 类问题）。
- DE spool 只存最小事件（去重键、payload、时间、subId、TTL），导入后删除；需 ADR 记录
  安全取舍；可选独立 `:directboot` 进程（先单进程 + 守卫）。

### 6.6 权限与能力模型（运行时权限）
- 权限是外部前置条件，纳入 `PlatformSnapshot.permissions: PermissionSnapshot`（`smsSend /
  smsReceive / smsRead / contactsRead / phoneStateRead / notifications / camera / microphone`），
  与 SIM、radio、默认短信角色同级；策略可纯函数测试，不以捕获 `SecurityException` 作为控制流。
- 真实 app 的权限/角色清单与请求时机：
  - 默认短信角色：`RoleManager.createRequestRoleIntent(ROLE_SMS)`；`READ_SMS / RECEIVE_SMS /
    RECEIVE_MMS / SEND_SMS / READ_PHONE_STATE / READ_CONTACTS` 在首启引导页
    （`PermissionCheckActivity`）成组请求；`RECEIVE_BOOT_COMPLETED`、`FOREGROUND_SERVICE`
    （含 `SHORT_SERVICE`/`DATA_SYNC` 类型）、`INTERNET / ACCESS_NETWORK_STATE` 为普通权限。
  - Android 13+ `POST_NOTIFICATIONS` 运行时申请（首启引导或首次启用通知时）；用户拒绝时
    `NotificationSink.isEnabled()==false` → Publisher 不写 `alerted` 台账、不 post；重新授予后
    reconcile 补发（提醒仍至多一次），应用内提示并给系统通知设置入口。渠道 importance 被设为
    NONE 同样视为不可用（双渠道全禁时）。
  - `CAMERA / RECORD_AUDIO` 仅在媒体选择器相应 tab 打开时按需请求；Class 0 的
    `USE_FULL_SCREEN_INTENT` 需 `NotificationManager.canUseFullScreenIntent()` 检查，失败降级为
    heads-up/普通通知；不使用 `WRITE_CONTACTS`、`CHANGE_NETWORK_STATE`、`VIBRATE`、
    `MANAGE_EXTERNAL_STORAGE`、`READ_MEDIA_*`（用系统 Photo Picker / SAF 替代）。
- 权限门映射（等待不是失败）：
  - `SendGate`：primary + 默认短信应用 + `permissions.smsSend`；缺失 → `Wait(PERMISSION_DENIED)`，
    不耗预算、不按窗口过期；授予后恢复。`canMutateMessages()` 同步包含 `smsSend`。
  - MMS 下载：`permissions.smsReceive` 缺失 → Wait；`SystemIngress.receive` 缺 `smsReceive`
    → `Denied`（不 spool、不写库）。
  - 同步/订阅源：缺 `READ_SMS`/`READ_PHONE_STATE` 时平台适配器安全降级（空结果/空订阅集 → 队列
    Wait），不崩溃；联系人权限缺失 → 显示原始号码；camera/mic 缺失仅禁用对应入口。
- 刷新时机：onResume、权限回调、角色变化、订阅变化、boot/unlock、用户切换时刷新
  `PlatformSnapshot`；撤销权限只让相关行进入 Wait，不误判 failure。`SecurityException` 只在最外层
  平台适配器捕获并转为降级结果，策略层不依赖异常。
- 验证实现：`PlatformSnapshot.permissions`、`SendGate`/`canMutateMessages`/`canReceiveMessages`、
  `SystemIngress.Denied`、MMS 下载权限等待；app manifest 声明 `POST_NOTIFICATIONS`，Diagnostics
  通过 `ActivityResultContracts.RequestPermission` 申请并显示权限/渠道状态；`AppPermissions` 检查
  permission + `areNotificationsEnabled()` + 双渠道 importance；Diagnostics 可模拟撤销/恢复
  `smsSend`/`smsReceive`；测试 `PermissionPolicyTest` / `PermissionGateTest` / SelfChecks 第 10 项。

---

## 7. 通知系统（presence at-least-once, alert at-most-once）

### 7.1 三个概念分离
- `read`：用户已读 → 通知集存活锚（保留 S11 用户规格）；`read=1` 不进通知集。
- `seen`：UI 里已见过（列表停在最新/会话聚焦）；影响是否再提醒，不等于已读。
- `alerted_at`（持久 ledger）：提醒动作已签发；决定是否响铃/横幅。

### 7.2 发布器
- 唯一 `NotificationPublisher.reconcile(reason)`，单协程串行 actor（conflated 触发合并）。
- 触发：Room invalidation（messages/parts/analysis/conversations 任何变更）、启动、
  `BOOT_COMPLETED`、`USER_UNLOCKED`、`MY_PACKAGE_REPLACED`、焦点变化、通知渠道状态。
  删除散落在入口的手工 `updateMessages()/updateErrors()` 调用（可保留兼容薄壳）。
- 每次 reconcile：读 DB 快照 + ledger → 计算期望集合 → 与上次已投递集合 **diff**：
  只 `notify` 新增/内容变化会话（稳定 tag/id 原位更新），只 `cancel` 已不再需要的；
  绝不 `cancelAll` 后全量重发。
- 允许条件：`status IN (incoming complete, manual download needed)`、`read=0`、非拦截、
  时间在 3 天窗口（沿用 `NOTIFICATION_MAX_AGE_MS` 产品规则）、`broadcast sender` 查询
  聚合同现有；会话名/icon/最新文档时间来自 DB；汇总通知永远静默，多会话才存在。

### 7.3 提醒决策与崩溃一致性
- `shouldAlert(rows, ledger, focus, policy)`：`read==0 && !seen && alerted_at==null &&
  !suppressAlert && !focused`。
- **Presence 至少一次**：DB 是真相；重建边界覆盖进程死/重启/解锁/启动；系统通知栏
  在进程死后由系统持有（重启清空后由 reconcile 恢复）。`notify()` 异常/渠道禁用不误写
  `alerted_at`（或保留待重试标记），下次重试。
- **Alert 至多一次**：`notify(alert)` 前先持久化 `alerted_at=now` 并提交（write-ahead）；
  若在 ledger 写入与 notify 之间进程死亡，下次 reconcile 只做静默 presence（宁可少响
  一次，不可重复）；notify 后死亡不重响。
- 平台第二道保险：非提醒更新带 `setOnlyAlertOnce(true)`/静默渠道；只有 ledger 判定
  新 alert 的那次使用响铃配置；避免同 id 反复在响铃/静默渠道间切换。
- **用户划掉 dismissal**：`deleteIntent` receiver 记录 `dismissed_at`/会话水位（不改
  `read`）；reconcile 不复活旧消息；新消息 id/timestamp 超过水位后重新出现并仅提醒一次。
- **已读/已见**：read → 从通知集消失（reconcile cancel）；seen → 保留通知但静默更新。
- **同步导入/补投**：写 `suppressAlert=1`（或 `alerted_at`），presence 静默，绝不
  因同步到未读而响铃；live 接收才提醒。
- **失败通知**：同 ledger，每条 `(messageId, failureVersion)` 只提醒一次；新失败响一次；
  状态离开失败集后静默清/更新；汇总静默。
- **锁屏/未解锁**：未解锁占位脱敏通知；解锁后同 id 静默替换完整内容（不二次响）；
  若解锁前未提醒且策略允许响一次需显式决定并测试。
- **系统禁通知/DND**：应用无法保证被听到；检测 `areNotificationsEnabled`/渠道 importance，
  可降级应用内提示；不得把"无通知能力"误记为已读。

---

## 8. UI / 屏幕

- 会话列表：单 ViewModel + 单 `UiState`；keyset PagingSource（或自管窗口）无 `placeholders`；
  行消费 `ChatListRow` 级共享组件；滑动/选择/乐观删除状态在 VM reducer，不用 delegate 链。
- 会话页：单 ViewModel reducer（window/selection/composer/metadata 合并）；消息窗口
  keyset；单条消息行 composable 按 part 类型分支；Coil 统一缩略图；`:core:ui` 统一头像/
  主题/token；日期时间/文本链接/音频时长在映射层预计算；preview 只放 screenshotTest/debug；
  `LazyColumn` reverseLayout + 稳定 key/contentType；无全窗口 BoxWithConstraints/无每行 IPC。
- 系统入口壳：`MainActivity`(Nav3) + 必要系统入口 Activity（如独立 task 会话/Class0 对话框）；
  收敛 19 个 Activity 壳、`UIIntents` 838 行到薄 Router object。
- 诊断面板（验证 app）：只调用例/读 ledger，用于真机手测；逻辑与单测共享。

---

## 9. 启动、构建与性能预算

- 启动：Application.onCreate 只做最小上下文；CE 初始化在后台/首帧后；同步/heal/通知重建
  不阻塞主线程；`PrefsMigrator` 等 `runBlocking` 移除或延后。
- 构建：release 开 R8（清理全量 `-keep class com.android.messaging.* { *; }`）+
  resource shrink + Baseline Profile；locale 精简；18 模块→~8。
- 真机 Macrobenchmark 验收（本机无模拟器则上真机；JVM 侧用查询计划/查询计数测试）。

诚实预算表（"100×"= 已测病态路径的消除，不是所有操作）：

| 路径 | 现状（注释自证） | 目标 p95 | 机制 |
|---|---|---|---|
| 打开会话首帧 | 5–8s（大库） | ≤120ms | 去止血桩；窗口 2 查；无全表聚合；keyset；小事务/读写分离 |
| markConversationRead | 8.4s 事务 | ≤10ms 事务（通知/telephony 异步出临界） | 小事务、checkpoint 离 UI 写路径、WAL 读并发 |
| 会话列表重算 | 每次写触发全量视图/分页重载 | ≤16ms | 物化摘要 + 覆盖索引 + 无 OFFSET/COUNT |
| 搜索大库 | LIKE 全表扫 | ≤50ms @100k 消息 | bigram 倒排 / FTS5 trigram |
| 增量同步 10 条 | 整窗物化+逐条写 | ≤100ms | provider keyset + SQL anti-join + 批量预取 + 分块事务 |
| 冷启动 | 主线程初始化、无 profile、R8 关 | TTI ≤400ms（2–4×） | 首帧后初始化、Baseline Profile、R8、懒图 |
| 滚动组合 | 多流/每行派生 | 120fps 稳定 | 单状态流、预计算、稳定 key |

---

## 10. 代码削减账本（目标 89k → ~48k main 行，约 −46%）

| 区域 | 现在 | 目标 | 主要动作 |
|---|---:|---:|---|
| `feature:conversation` | 25,782 | ~9,000 | port 数据/模型/适配器/影子 utils 删除；delegate → 单 VM reducer；preview 迁出 main；共享 core:ui；死代码 −3.9k |
| `core:data` | 16,698 | ~9,000 | sync orchestrator(2,229)+RoomSyncService(1,064) → MessageStore + SyncEngine（约 2k）；SendQueueEngine 881→~400；DataModule 788→~300；聚合 SQL/重复实例/临时日志清理 |
| `app` + 根 `src/` + app Java | 18,001 | ~7,500 | 删 PduPersister Java 2,203；根 src 7,365 绞杀到 ~1.5k；jni 未接线删除；19 Activity → 2；UIIntents 838→~150 |
| `core:mmslib` + `:core:mms-protocol` | 10,928 | ~9,000 | 合并模块 `core:mms`；去重配置栈；保留 PDU codec |
| 其余 feature | 7,682 | ~5,500 | 共享 Nav3 entry/Scaffold/EmptyState；VM 惯用法统一 |
| core 其余 | ~10,000 | ~8,000 | 模块合并、清死代码、正则预编译 |
| 合计 | 89,052 | ~48,000 | 测试 34k 保留为行为 oracle，随接口重构转契约测试 |

保留不改写：ADR-0002 DB-as-queue、ADR-0003 Room 真相源 + Telephony 镜像、领域词汇、
PDU codec、现有行为测试/截图金图精神（作为 parity 门）。

---

## 11. 需要拍板的产品/ADR 决策（登记）

1. 会话页"功能等价重写" vs 上游像素级复刻（决定能否减半）。
2. 重开 ADR-0004：多 Activity → 单 Activity/Nav3 + 系统入口壳；模块合并修改 AGENTS 约束形态。
3. "100×" 以已测秒级路径预算验收，不写全局承诺。
4. 运营商失败分类偏离 legacy：`RADIO_OFF`/`GENERIC_FAILURE` 改为等待/有限重试（需
   `LegacyPolicy` 对照测试与用户确认）。
5. 重启后不确定在途消息策略：at-least-once 自动重发（可能重复）vs 等待回执宽限。
6. Direct Boot 是否允许未解锁回复/DE spool 的安全取舍（默认不允许回复）。
7. 通知解锁后是否允许补响一次（默认静默补全内容）。
8. 3 天通知年龄上限、失败通知 3 天过滤（当前用户手动禁用）的最终策略。

---

## 12. 参考与证据索引（dev @ e41e312f）

- `core/data/.../SyncConversationOrchestrator.kt`（2,229 行，62 处 raw SQL）
- `core/data/.../RoomSyncService.kt`（1,064 行）、`queue/SendQueueEngine.kt`（881 行）
- `core/data/.../di/SyncAccess.kt:83-98,178-181`（5–8s、3s 延迟/让路/合并）
- `core/data/.../RoomConversationRepository.kt:353`（8.4s 注释）
- `core/data/.../BugleDatabase.kt:279-325`（WAL + wal_autocheckpoint=256）
- `core/data/.../dao/ConversationDao.kt:86-124`（全表聚合/分页）
- `core/data/.../dao/NotificationDao.kt`、`app/.../MessagingNotifierImpl.kt`（通知现状）
- `core/data/.../receive/ReceiveSmsUseCase.kt`（read/seen 判定、runBlocking、副用户）
- `core/data/.../queue/`（PlatformSmsTransport、SendReceiptProcessor、DeliveryReportProcessor、
  RadioRecovery、QueuePokeWorker、SendSettler）
- `core/data/.../mms/`（ReceiveMmsUseCase、MmsPlaceholderWriter、MmsReceiveFinalizer、
  MmsEngineChannels）
- `core/mms-protocol/...`（PduFacade、HttpMmsTransport、MmsTransportSelector）
- `app/.../receiver/`（SmsReceiver、SmsDeliverReceiver、MmsWapPushDeliverReceiver、
  BootAndPackageReplacedReceiver、NotificationReceiver 等）
- `app/.../ui/ClassZeroActivity.kt`、`ui/RemoteInputEntrypointActivity.kt`、
  `datamodel/NoConfirmationSmsSendService.kt`
- `docs/tickets/open-issues.md`（ISSUE-001 通知守卫、ISSUE-003 解锁前通知）
- `docs/tickets/u7-message-search.md`（LIKE-vs-FTS 裁定）
