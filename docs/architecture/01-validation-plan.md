# 架构验证计划（`ticket/arch-validation` 工作树）

> 状态（2026-12-17）：已执行完成，结果见 `02-validation-report.md`；可观测性/回放见
> `03-observability-and-trace-replay.md`；TLA+ 形式化见 `04-formal-verification.md`；
> 面向人/真实数据的可用性层（场景卡片、数据集、Repro Pack、真机清单）见
> `05-test-ergonomics-and-real-data.md`。
> 验证实现额外补上了 MMS 下载状态机（`MmsDownloadEngine`）与轨迹日志/回放
> （`core:data/trace`），使 SEND-9 与 OBS/FUZZ 场景可执行验证。

基线：`dev` @ `e41e312f`；工作树：`D:/Project/kotlin/worktrees/messaging-arch-validation`
分支：`ticket/arch-validation`
设计依据：`docs/architecture/00-architecture.md`

本工作树的目的**不是**继续迁移产品功能，而是用一个刻意很小、结构可控的验证工程，
把设计里最关键的可靠性/性能假设变成可执行、可重复的测试和可安装的最小 app。工作树
可以删除现有仓库绝大多数文件与模块；产品功能语义保留在验证用例中（测试即契约）。

---

## 1. 验证范围（做什么 / 不做什么）

### 要做（必须通过的验证）
1. **数据内核**：新 schema + 正确索引 + keyset 读；Room 查询计划（索引，无全表扫描/临时排序）；
   单一写入通道（接收/同步/发送结算共用）；写事务原子更新摘要。
2. **发送 Outbox**：状态机（前置条件 vs 失败尝试）；退避 + `next_attempt_at`；按行预算；
   回执台账 `(uri, epoch, attempt, part)`；重复/迟到/乱序回执；delivery report 归一化。
3. **中断/恢复**：进程杀（新引擎实例 + 持久台账/持久队列）；重启（boot epoch + 启动
   reconcile）；默认应用角色丢失/用户切换（PAUSED 不判死）；用户手动重发（新 epoch、
   幂等、旧回执隔离、再次失败按新预算）。
4. **运营商边界**：SIM 移除/换卡（SIM 身份快照、同卡恢复、subId 复用不同卡拦截）；
   短信结果码分类（含 legacy 对照）；MMS 过期/自动下载/失败分类/降级预算；编码边界
   （charset 阶梯 + 多段 SMS + 代理对截断 + 语料 fuzz）。
5. **通知语义**：presence at-least-once / alert at-most-once；持久 ledger + write-ahead；
   diff 更新（不 cancel-all）；已读/已见分离；dismiss 水位；同步导入静默；失败通知去重；
   启动/重启/解锁静默重建；并发串行化。
6. **系统面**：Direct Boot spool → 解锁幂等导入（simulated locked snapshot）；Class 0
   状态机；副用户只通知；快速回复走同一写入通道（用例级验证）。
7. **性能基线**：查询计划断言 + 每屏查询计数 + seeded 库微基准（记录耗时/查询数，回归
   形象化；不在 JVM 上承诺真机绝对 p95）。覆盖会话列表、消息窗口、bigram 搜索、增量同步。

### 不做（明确排除）
- 真实 Telephony/Radio/MMS 网络栈（用注入的 `PlatformSnapshot`/Fake provider/Fake transport
  驱动，真机实测另在 App 诊断页手测）；不要求发真实短信。
- 上游会话页完整 UI 移植（只做最小验证 UI：会话列表、会话详情、诊断面板）。
- 完整 PDU 编解码（验证 charset 解码阶梯/多段组装/截断策略；真实 PDU 解析保留在
  未来 `:core:mms`，此处用等价字节 fixtures）。
- WorkManager/SIM 系统服务绑定（用 `Trigger`/`PendingInboundStore` 抽象 + 真实现留接口；
  app 用进程内调度 + 重启重建模拟）。
- R8/Baseline Profile 实测（验证 app 保持 debug 可构建；相关收支是产品化条目）。
- ADR 决策项（§11 的待拍板）默认采用设计文档中的推荐值，并在代码常量/注释标注。

---

## 2. 验证工程结构（刻意小、边界清晰）

```text
messaging-arch-validation/
├─ docs/architecture/
│  ├─ 00-architecture.md          # 目标架构完整设计（本工作树基线）
│  └─ 01-validation-plan.md       # 本文件
├─ gradle/libs.versions.toml      # 保留版本目录（必要时裁剪未用依赖）
├─ build-logic/                   # 裁剪后的三个约定（application/library/compose），
│                                 # 去掉 detekt/coverage/hilt；保留 Robolectric 测试默认值
├─ core/model/                    # 纯 Kotlin JVM（无 Android 依赖）
│  └─ dev.bipinnatus.messaging.arch.model
│     ├─ Model.kt                 # Message/Conversation/Part/Participant/枚举
│     ├─ PlatformSnapshot.kt      # 角色/锁态/订阅+SIN身份/radio/network/bootId
│     ├─ SendPolicy.kt            # 前置条件、结果码/MMS/HTTP 分类、legacy 对照、重试常量
│     ├─ ReceiptPolicy.kt         # CDMA delivery report 归一化、多段聚合、attempt 键
│     ├─ NotificationPolicy.kt    # shouldAlert / presence 期望判定（纯函数）
│     ├─ ClassZeroSession.kt      # Class 0 队列/定时/保存丢弃状态机
│     └─ InboundDecoder.kt        # charset 阶梯、SMS 多段组装、安全截断
├─ core/data/                     # Android library（Room + KSP + Robolectric 测试）
│  └─ dev.bipinnatus.messaging.arch.data
│     ├─ db/                      # ValidationDatabase + entities + DAOs
│     ├─ store/MessageStore.kt    # 唯一写入口（接收/发送/已读/已见/删除/重发/摘要）
│     ├─ query/ReadQueries.kt     # 会话列表/消息窗口/搜索 keyset 查询
│     ├─ sync/                    # TelephonyProviderSource + SyncEngine + 事件/水位
│     ├─ queue/                   # SendOutbox/SendQueueEngine/ReceiptLedger/DeliveryReports
│     ├─ notification/            # NotificationPublisher + ledger DAO + NotificationSink
│     ├─ system/                  # PendingInboundStore(spool)+UnlockReconciler+ClassZeroUseCase
│     └─ encoding/                # InboundDecoder 的 Android/UTF-8 适配（如需）
├─ app/                           # Android application（Compose 最小 UI + 手测诊断）
│  ├─ MainActivity.kt             # 单 Activity：会话列表 / 会话 / 诊断面板
│  ├─ AppGraph.kt                 # 手动组合根（无 Hilt）：DB、引擎、publisher、fake provider
│  ├─ ui/                         # 极简 Compose 演示（列表、消息、发送、状态、诊断）
│  └─ platform/                   # Android NotificationSink(NotificationManagerCompat) + receiver
└─ 测试源码位于各模块 src/test（JUnit4 / Robolectric；短类名避免 Windows 长路径问题）
```

依赖方向：`app → core:data → core:model`；`core:model` 纯 JVM。删除原仓库其余所有模块、
根 `src/`、feature/*、资源（只保留验证 app 的 manifest/res）、旧 docs/tickets/spec、
config、jni、tools 等。Gradle wrapper 与 `gradle/libs.versions.toml` 版本冻结不变
（AGP 9.5.3 / Gradle 9.9.3 / Kotlin 2.5.0 / KSP 2.3.15 / Room 2.8.5 / Compose BOM
2026.12.00 / Robolectric 4.18.1）。不引入 Hilt；手动组合根本身也是设计主张（减少图仪式）。

---

## 3. 场景与测试矩阵（验收清单）

测试命名约定：每个 ID 对应 1 个测试或测试组；断言直接表达设计契约。

### A. 数据内核（`:core:data` Robolectric / Room）
| ID | 验证点 | 期望 |
|---|---|---|
| DATA-1 | 会话列表 keyset 分页 | 排序稳定无重复/遗漏；`EXPLAIN QUERY PLAN` 使用 `(archive_status, sort_timestamp, id)` 索引，无临时排序 |
| DATA-2 | 消息窗口（Newest/Older/Newer）+ 部件批次 | 每页查询数有界（≤3）；索引 `(conversation_id, received_timestamp, id)`；不加载全会话 |
| DATA-3 | bigram 搜索（CJK 子串） | 命中与 LIKE 语义一致（按字符）；查询走倒排索引；分页全序稳定 |
| DATA-4 | MessageStore 单写入 | 接收写入消息+部件+摘要同事务；重复 URI 幂等；副用户 `NotifyOnly` 不落库；分析拦截行不进消息流/通知 |
| DATA-5 | SyncEngine 增量 | 水位只拉新行；本地 URI anti-join；重放幂等；删除对账；水位与批次同事务；尾部变更不丢 |
| DATA-6 | 写路径摘要维护 | 新消息到达更新 conversations.snippet/sort_timestamp/latest；删除回退；不靠全表聚合 |

### B. 发送 Outbox 与回执（`:core:data` + `:core:model` 纯策略）
| ID | 验证点 | 期望 |
|---|---|---|
| SEND-1 | 正常发送 + 多段回执 | 全 part OK → SENT；重复回执幂等；某 part 失败取最高级 |
| SEND-2 | 可重试失败与退避 | 落 AWAITING_RETRY + `next_attempt_at`；提前 poke 不派发；到期重试；单条 3 次预算；终态 FAILED + reason |
| SEND-3 | 杀进程（新引擎同库） | 5/6→INTERRUPTED 不耗 attempt；台账/宽限后恢复；不重复结算 |
| SEND-4 | 重启（bootId 变化） | 自动 reconcile；超窗 `WINDOW_EXPIRED`；未超窗续发；迟到回执仍可结算 |
| SEND-5 | 拔卡/换卡 | 同 SIM 回来恢复；subId 复用但 SIM 身份不同 → WAIT_SIM_CHANGED 不发送；迟到回执仍结算 |
| SEND-6 | 默认应用角色丢失 / 切用户 | 行 PAUSED 不判死、不耗预算；角色恢复续跑；副用户无写 |
| SEND-7 | 用户手动重发 | 仅 FAILED 可重发；原子 `epoch+1, attempt=0`；双击幂等；旧 epoch 回执忽略；再失败按新预算；telephony-lost 可恢复/明确报错 |
| SEND-8 | delivery report | 3gpp2 归一化表逐行；SENT→DELIVERED；失败报告；与 sent 闸独立；拔卡后晚到仍结算 |
| SEND-9 | MMS 下载/失败/过期 | 过期先 107；transient/permanent 分类；HTTP 降级仅传输类失败一次；中断恢复自动重试不一律 106 |

### C. 通知（`:core:data` NotificationPublisher + fake sink；`:app` 少量 Robolectric 真实通知）
| ID | 验证点 | 期望 |
|---|---|---|
| NOTIF-1 | 新未读 → 提醒一次 | 1 次 alert notify；重复 reconcile/重复事件不再 alert |
| NOTIF-2 | 已读 / 已见 / 同步导入 | read=1 通知消失；seen=1 留存但静默；import 静默出现 |
| NOTIF-3 | 用户划掉（deleteIntent） | 记 dismissal 水位、不改 read；不复活；新消息重新出现且只 alert 一次 |
| NOTIF-4 | 写台账后、notify 前崩溃 | 下次 reconcile 静默存在，无重复 alert |
| NOTIF-5 | 重启/启动/锁屏解锁 | 重启清空后静默重建；未解锁占位→解锁静默补全内容 |
| NOTIF-6 | 失败通知 | 同一失败只 alert 一次；新失败 alert 一次；修复/删除后静默清 |
| NOTIF-7 | 并发串行化 | receive 与 markRead 并发 → 终态与 DB 一致、无残留/重复 |
| NOTIF-8 | diff 更新 | 重建不 cancel 无关会话，不打断其他通知；summary 永不 alert |

### D. 编解码与系统面（`:core:model` 纯 JVM；`:core:data` Robolectric）
| ID | 验证点 | 期望 |
|---|---|---|
| ENC-1 | charset 阶梯 | UTF-8/GBK/GB18030/Shift_JIS/ISO-8859-1/UTF-16/声明缺失/未知 → 文本正确 + issue；未知不直接当 UTF-8 |
| ENC-2 | SMS 多段与截断 | 乱序重排、缺段保留部分+issue、emoji 代理对不截半、fuzz 不抛异常 |
| SYS-1 | Direct Boot spool/解锁 | locked 时只入 DE spool + 脱敏通知；解锁幂等导入 Room + 静默重建；重复 drain 不重复 |
| SYS-2 | Class 0 状态机 | FIFO、5min 自动保存、Save/Cancel、多消息顺序、超时后行为 |
| SYS-3 | 快速回复用例 | 与 UI 发送共用 MessageStore/队列；不改读、不重复；副用户拒绝 |
| PERM-1 | 运行时权限门 | 缺 `smsSend` → 发送队列 Wait 不耗预算，授予后恢复；缺 `smsReceive` → 接收 `Denied`（不 spool/不落库）、MMS 下载 Wait；通知权限/渠道不可用 → Publisher 不写台账、不 post，恢复后 reconcile；`canMutateMessages`/`canReceiveMessages` 纯策略断言 |

### E. 性能/查询基线（JVM/Robolectric，仅作可重复验证证据）
| ID | 验证点 | 期望 |
|---|---|---|
| PERF-1 | seeded 库（如 200 会话/2k 消息）下读取 | 各屏查询计数固定、查询计划走索引；记录耗时用于对比 legacy-like 基线（view 双 JOIN + 全表 group_concat + OFFSET） |

### F. 可观测性 / 回放 / 形式化（2026-12-17 追加）
| ID | 验证点 | 期望 |
|---|---|---|
| OBS-1 | 复合脚本场景 journal 记录 + 回放 | 每步状态 hash 一致；JSON 落盘/读回一致；checkpoint 与 `stateAt` 一致；篡改某步 hash 恰在该步报 divergence；`diff(from,to)` 产出非空行级差异 |
| OBS-2 | 逻辑快照往返/还原 | `toJsonString`→`fromJsonString` hash 相同；`Snapshotter.restore` 后新环境 hash 相同 |
| FUZZ-1 | 随机动作序列不变量 + 确定性回放 | 6 seeds × 80 步：状态合法、预算 ≤3、同 epoch 内 epoch/attemptId/budget 单调、终态稳定、Reconcile 后无 in-flight、每条消息 alert ≤1、ledger 单调、shade 与 DB 可见未读一致、summary 仅在 >1 会话时存在；整条 journal 重放 hash 全一致 |
| FORM-1 | TLA+ Outbox+Receipt 模型 | TLC 检查 TypeOK/BudgetBound/BudgetZeroAfterResend/NoDispatchWithoutGate/InFlightOwned/EpochMonotonic/AttemptMonotonic/BudgetMonotonic/InterruptedDoesNotConsumeBudget/NoDoubleSettlement/DeliveredNoDowngrade/StaleReceiptIgnored 全部通过，无错误 |
| FORM-2 | TLA+ Notification ledger 模型 | TLC 检查 TypeOK/AlertAtMostOnce/AlertedImpliesPostedOrPending/PendingImpliesAlerted/DismissedStaysDismissed/AlertedStaysAlerted/DismissDoesNotRead 等全部通过，无错误 |

> 说明：验证 app 不运行真实 radio，因此 SEND/运营商类场景通过注入 fake transport/provider
> 与 fake clock 在单测与 app 内置自检中复现；真机手测项见 app 诊断面板（通知、锁屏、重启
> 进程重建）。本计划中每条"期望"在实现完成后必须对应一个可见测试或 app 自检项。

---

## 4. App 最小 UI 设计

单 Activity、单 Compose 页面（三段式），无主题装饰、无动画、无导航库：

1. **Conversations 区**：keyset 分页列表（名称、摘要、未读标记、最后时间）+ "New incoming"
   （模拟后台收到短信）+ "Seed data"（生成演示数据）。
2. **Conversation 区**：打开会话显示 keyset 消息窗口（状态/时间/文本/失败原因）；输入框 +
   Send（走 MessageStore + 队列模拟）；失败消息有 Resend 按钮；切换"foreground/background"
   模拟聚焦/seen。
3. **Diagnostics 区**：显示当前 `PlatformSnapshot`（默认应用/主用户/锁定/活动 SIM 身份/radio/
   network/bootId）、队列行状态（attempt/epoch/nextAttemptAt/reason）、通知 ledger
   （alerted/dismissed）+ 操作按钮：
   - SIM：Remove / Reinsert same / Swap different(SIM id 变)；
   - Transport：fail-once(NO_SERVICE) / fail-permanent / timeout / succeed；
   - Lifecycle：Simulate process kill（重建 engine 实例，同 DB，保留持久 state）/ Simulate
     reboot（bootId+1 + 重建）/ Lose default-SMS role / Regain / Switch user (secondary)；
   - Notifications：Reconcile / Simulate swipe dismiss / Clear shade (simulate reboot clear)；
   - Self-check：运行内置确定性场景列表（与单测同逻辑）显示 PASS/FAIL 行。

成员/实现全部通过 `AppGraph` 手动构造；UI 不直接访问 DAO（只调用例/读 StateFlow）。

---

## 5. 实现顺序与验收门

1. 设计文档落盘（本文件 + `00-architecture.md`）。
2. 剪枝 + 最小构建骨架（3 模块可编译，`./gradlew :app:assembleDebug` 绿）。
3. `core:model` 纯策略 + 单测（JUnit）绿。
4. `core:data` schema/DAO/MessageStore/查询/队列/通知/同步/spool + Robolectric 测试绿。
5. `:app` 最小 UI + 诊断 + assembleDebug 绿；app 自检场景通过。
6. 全量 `./gradlew test`（或 `:core:model:test :core:data:testDebugUnitTest`）+ 构建产物
   APK 验证；汇总"已验证/未验证/发现的问题"清单。
