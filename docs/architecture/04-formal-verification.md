# 形式化验证：Outbox+回执 与 通知 ledger 的 TLA+ 模型

状态：验证完成（`ticket/arch-validation`，2026-12-17）
工具：`tla/tla2tools.jar`（TLC + PlusCal translator；本地放置，`.gitignore` 排除二进制；
TLAToolbox zip 同样不提交）。本机无全局 `tlc`/`tla2tools` 命令，全部经
`java -cp tla/tla2tools.jar ...` 调用。

## 1. 为什么只建模这两个协议

对架构里并发/崩溃/交错最密集、且日志与单测最容易漏掉组合的状态机：

1. **Outbox + 回执台账**：发送引擎、进程内回执、manifest 回执、启动 heal、用户重发、
   delivery report、SIM/权限/角色/radio 环境变化共同作用于同一行状态；
   `epoch/attemptId/budgetUsed/nextAttemptAt/in-flight owner` 的关系单靠测试难以穷尽。
2. **通知 Publisher + 持久 alert ledger**：写前台账与 post 之间可崩溃、并发 reconcile、
   dismiss/read/seen/new-message 交错；"presence 至少一次、alert 至多一次"是协议性质。

不建模：UI、编码、SQL 查询计划、Android 框架/真实 radio、真实计时；它们由普通测试/
真机/Fuzz 覆盖，TLA+ 只验证协议层的抽象不变量。

---

## 2. Outbox + Receipt 模型（`formal/outbox/`）

- `Outbox.tla`：PlusCal（`--fair algorithm Outbox`）+ `pcal.trans` 生成 TLA+。
- `Outbox.cfg`：`Msgs={"m1","m2"}`，`MaxRetries=1`，`MaxEpoch=1`，`MaxProcesses=1`，
  `MaxBoots=1`；12 个不变量；`SPECIFICATION Spec` + `VIEW View`（按 `GateReady` 合并环境态，
  避免无用状态爆炸）。
- `run.sh`：`pcal.trans` 后跑 TLC；Windows 上使用单 worker（TLC 2026.12.16 的
  `-workers auto` 多 worker 会偶发 `StatePoolReader` pool 文件缺失，见 §5）。
- 模型状态：每条消息 `status ∈ {YET,SENDING,RESENDING,AWAITING,FAILED,COMPLETE,DELIVERED}`、
  `epoch`、`attemptId`、`budget`、`owner`、`boot`、`due`、`windowOpen`、`routeSim`；环境
  `simPresent/simMatches/roleDefault/permSend/radioOn`；历史变量用于不变量。
- 动作：`Dispatch`（gate+due+window 才可派发，attemptId+1）、`Expire`、`SettleReceipt`
  （任意 e/a，只有匹配当前 epoch/attemptId 才可结算；`StaleReceipt` 显式覆盖不匹配时
  不改变状态）、`Timeout`、`Crash`、`Reboot`、`Heal`（只对旧 owner/boot 的在途行，回
  AWAITING 且不改 budget）、`TimerTick`/`CloseWindow`、`Resend`（仅 FAILED，epoch+1、
  attemptId=0、budget=0）、`EnvironmentChange`、`DeliveryReport`。
- 不变量（TLC 全部通过）：
  `TypeOK`、`BudgetBound`、`BudgetZeroAfterResend`、`NoDispatchWithoutGate`、
  `InFlightOwned`、`EpochMonotonic`、`AttemptMonotonicWithinEpoch`、
  `BudgetMonotonicWithinEpoch`、`InterruptedDoesNotConsumeBudget`、
  `NoDoubleSettlement`、`DeliveredNoDowngrade`、`StaleReceiptIgnored`。
- 结果（本机实测，单 worker，Microsoft JDK 17）：
  `11929222 states generated, 379939 distinct states found, 0 states left on queue.`
  depth 32，约 `01min 30s–2min`（配置注释 ~27–31s 为多 worker 结果；本机单 worker 实测约 90–112s）。
- 与 Kotlin 的对应：`OutboxDao` 条件 UPDATE 的 `status IN (5,6)` 守卫对应
  `SettleReceipt`/`Heal` 的 enabled 条件；`attempt_id` 单调对应 `AttemptMonotonic`;
  `budget_used` 只在失败结算增加、`Heal` 不动对应 `InterruptedDoesNotConsumeBudget`;
  `epoch` 仅 `Resend` 增加且仅从 FAILED 对应 `EpochMonotonic`/`BudgetZeroAfterResend`;
  `InFlightOwned` 对应 dispatch 先写 `in_flight_owner`；`DeliveredNoDowngrade` 对应
  `markDeliveryFailed` 的 `status <> 2` 守卫。
- 模型边界：时间抽象为 `due`/`windowOpen` 布尔；无线不可观测结果用 nondeterministic
  receipt/timeout 覆盖；不模拟多 part 数值与 UI；未检查 liveness（配置只跑 INVARIANTS；
  公平性/活性在模型规模下不是首要风险，见 README 说明）。

## 3. Notification ledger 模型（`formal/notification/`）

- `Notify.tla`：PlusCal（3 条消息公式 `convOf(m) = IF m="m3" THEN C2 ELSE C1` 保留；默认
  config 用 `Msgs={"m1","m3"}` 每会话一条以控制状态空间；3 条全量会爆炸：实测 60s 已
  1.89M distinct / >1M queued，估算 ~3.7e7）。
- `Notify.cfg`：`Conversations={"C1","C2"}`、`MaxCrashes=1`、`INVARIANT SafetyInvariants`。
- 状态：每条消息 `arrived/read/seen/suppressed/intercepted/alerted/dismissed/pendingPost/
  alertPosts`；每会话 `inShade[c]`；全局 `processActive/crashes/sinkEnabled`；历史变量
  `seenWhenAlerted/suppressedWhenAlerted/eligibleAtAlert/prevDismissed/prevAlerted/prevRead/
  lastAction/lastArg`。
- 动作：`Arrive`、`MarkRead`（不动 alerted/seen）、`MarkSeen`、`Dismiss`（只置 dismissed，
  不动 read）、`Suppress`/`Intercept`、`ReconcileCancel`、`ReconcileSilentPost`、
  `WriteAheadAlert`（先提交 ledger，alerted=true + pendingPost=true）、`PostAlert`
  （崩溃后需 `Restart` 才可执行；alertPosts+1）、`Crash`/`Restart`、`SetSinkEnabled`、
  `TriggerLiveness` 等。
- 不变量（`SafetyInvariants` 聚合，TLC 全部通过）：
  `TypeOK`、`AlertAtMostOnce`（alertPosts ≤1）、`AlertedImpliesPostedOrPending`、
  `PendingImpliesAlerted`、`NoAlertWhenSeenOrSuppressedOrReadOrDismissed`、
  `AlertOnlyWhenEligible`、`DismissedStaysDismissed`、`AlertedStaysAlerted`、
  `DismissDoesNotRead`、`DismissedNotInShadeAfterReconcile`、`PresenceAfterReconcile`。
- 结果（本机实测）：
  `2605449 states generated, 373609 distinct states found, 0 states left on queue.`
  depth 22，约 14–15s。
- 模型结论：写前 ledger 使"崩溃在 ledger 写入与 post 之间"只会丢一次 alert、不会重复；
  presence 由 reconcile 静默补；seen/suppressed/focused 不触发 alert；dismiss 不改 read，
  新消息到来（同会话）重新可见。
- 实现观察（非模型 bug）：Kotlin `NotificationPublisher` 在 `alerted_at` 提交后调用
  `sink.post`，若 post 抛异常/被禁不回滚台账（`AndroidNotificationSink` 捕获
  `SecurityException` 后丢弃本次 post）；这符合"宁可少响一次、不可重复"的 at-most-once
  取舍，但与设计文档 §7.3 中"可选重试标记"的措辞相比是明确实现了"丢 alert 保安全"。
- 模型边界：未建模 3 天 cutoff、焦点抑制、锁屏脱敏、lastSignatures/activeKeys 内容
  diff、summary、failure 通知、sink 异常重试；`pendingPost` 在 Crash/Restart 后保留是
  对崩溃窗口的 over-approximation（仍保守保证 alertPosts≤1）；未检查 liveness（环境可
  在 reconcile 前 read/dismiss/intercept 或关闭 sink，活性需要显式公平性约束，留待后续）。
- 模型价值实证（发现→修复）：建模/README 记录了一个真实实现缺口——原
  `DeliveryReportProcessor`/`OutboxDao.markDelivered` 对状态无守卫，迟到的旧发送/旧轮
  delivery report 可把排队/重试/发送中的新状态改为 `DELIVERED`/`FAILED`，并可重复失败。
  已在验证实现中修复（处理器的状态守卫 + `markDelivered` 限 `status IN (1,8)`、
  `markDeliveryFailed` 限 `status = 1`），新增 `LateDeliveryReportGuardTest`（5 tests）回归；
  生产仍需把 `epoch/attemptId` 带进 DELIVERED PendingIntent 做精确关联。
- 输出：`README.md` 含动作↔Kotlin 映射、运行命令、TLC 完整摘要与限制（含上述发现）。

## 4. 运行方式

```bash
cd D:/Project/kotlin/worktrees/messaging-arch-validation

# Notification model (已验证; 约 15s)
bash formal/notification/run.sh

# Outbox model (已验证; 单 worker 约 90s)
bash formal/outbox/run.sh
```

注意（Windows/TLC 2026.12.16）：
- `formal/outbox/run.sh` 使用单 worker（不要 `-workers auto`：多 worker + 磁盘状态队列
  可能报 `StatePoolReader ... 系统找不到指定的文件`）。
- `tla2tools.jar` 与 TLAToolbox 放在 `tla/` 下，已在 `.gitignore` 排除；新环境需自行放置
  （TLAToolbox 1.8.0 / TLC 2026.12.16 已验证）。
- CI 建议：固定 `tla2tools.jar` 版本/校验和，分别运行两个模型；Windows runner 用单 worker，
  Linux 可尝试多 worker 但以单 worker 结果为准（当前记录均为单 worker 可复现）。

## 5. 局限与下一步（模型 ↔ 实现闭环）

1. **模型是抽象，不是实现证明**：TLA+ 验证的是动作级协议不变量；SQLite/Room 事务、
   Kotlin 协程取消、真实 Android 调度不在模型内。下一步做 **trace validation**：把
   `03` 的 `TraceJournal` 事件（映射到 `Dispatch/SettleReceipt/Heal/Resend/...`）导出为
   TLA+ trace，在模型侧验证实现轨迹是否满足同一 spec；模型侧反例（最小 trace）可直接
   转成 `TraceReplayTest` 的回归用例。
2. **不变量覆盖边界**：当前未覆盖 liveness、多 part 数值、通知内容 diff、失败通知、
   MMS 下载协议（MMS 引擎目前只由单元测试与策略测试验证）；若 MMS 下载协议继续复杂化，
   可复制 outbox 模式建第二个小模型。
3. **维护成本**：修改 outbox/notification 状态机时必须同步更新模型与 `run.sh` 结果；
   建议把 `bash formal/*/run.sh` 加入 CI 的可选 job（先非阻塞观察，稳定后设为门禁）。
4. **规模参数**：默认常量是"能穷举且快速"的边界（2 消息、MaxRetries=1、MaxEpoch=1、
   MaxProcesses=1、MaxBoots=1；通知 2 消息/2 会话、MaxCrashes=1）。不要把这些小常量
   误读为"模型证明了任意参数"——穷举性质随参数变化；增大参数前先看状态数。
