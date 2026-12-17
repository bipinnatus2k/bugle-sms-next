# 可观测性：结构化轨迹、逻辑快照与时间旅行回放

状态：验证实现（`ticket/arch-validation`，2026-12-17）
配套：`00-architecture.md` §7（通知协议）、`01-validation-plan.md`；TLA+ 正式模型见 `formal/README.md` 与 `04-formal-verification.md`。

---

## 1. 为什么 RingLog 不够

主仓 `RingLog`（`core/data/.../debug/RingLog.kt`）是 2×512KB 的文本环形日志：行是
`MM-dd HH:mm:ss.SSS [TAG] message`，时间取真实墙钟，只有选定站点的字符串，没有事件序号、
没有外部输入、没有状态快照、没有跨 actor 顺序保证。多因素重叠（换卡 × 弱网重试 × 进程死亡 ×
回执迟到 × 通知 dismiss/read）时，只能靠人脑从结果日志猜输入与顺序，且无法重放验证。

验证工程把"可重放性"作为一等设施实现，核心思想：

> **记录外部输入（external inputs）+ 确定性环境；状态是输入的函数。回放同一事件序列必须得到
> 逐字节相同的逻辑状态；每一步比较状态 hash 即可在首次分叉处定位问题。**

---

## 2. 实现结构（`:core:data` · `dev.bipinnatus.messaging.arch.data.trace`）

| 文件 | 职责 |
|---|---|
| `TraceAction.kt` | 外部输入事件模型（sealed interface）+ `payload()`/`fromEvent()` 编解码：`Incoming / Send / SetSnapshot / SetTransportMode / SetGatewayFail / Receipt / DeliveryReport / Resend / MarkRead / MarkSeen / Dismiss / Reconcile / AdvanceClock / ProcessKill / Reboot / InterruptInFlight / ProviderAdd / Sync / ReconcileUnlock` |
| `TraceJournal.kt` | 有序 `TraceEvent(seq, kind, payload)` + 每步 `hashes` + 可选 `checkpoints`（完整逻辑快照）+ metadata（initialSnapshot、initialClock）；JSON 序列化/文件保存/读取 |
| `LogicalSnapshot.kt` | 规范化数据库快照（表→列+行、`sqlite_sequence`）；`canonicalString()` / `sha256()` / `toJsonString()` / `fromJsonString()` / `diff(other)`（行级 +/- 差异） |
| `Snapshotter.kt` | 从 Room DB 捕获/还原逻辑快照（覆盖 conversations/messages/parts/message_bigrams/send_receipt_expectations/send_receipts/notification_ledger/sync_state + sqlite_sequence） |
| `SnapshotCodec.kt` | `PlatformSnapshot`（角色/权限/SIM/radio/network/lock/boot/focus）的 JSON 编解码 |
| `ScenarioEnvironment.kt` | 确定性组合根：in-memory Room、`ControllableClock`、`DeterministicIds`、`MessageStore(idGenerator)`、`SystemIngress(idGenerator)`、`SendQueueEngine(processOwner)`、`NotificationPublisher`、`SyncEngine`、可脚本化 transport/gateway/sink/provider/spool；`execute(action)` 执行外部输入 |
| `TraceRunner.kt` | 执行 action → 捕获快照 → 记录 hash（可选每 N 步存 checkpoint） |
| `ReplayHarness.kt` | 从 journal（metadata 的 initial snapshot/clock）重放并逐步比较 hash 与 checkpoint；`verify`、`stateAt(journal, step)`（有 checkpoint 用 checkpoint，否则前缀重放）、`diff(fromStep, toStep)`；返回首个分叉步 `divergedAt` |

为了可重放性补的注入点（不改变生产语义）：
- `MessageStore(idGenerator)`：外发 URI / MMS 占位 URI 不再直接 `UUID.randomUUID()`；
- `SystemIngress(idGenerator)`：spool 事件 id 可注入；
- `SendQueueEngine(processOwner)`：已有参数，环境按 `proc-1..N` 递增；
- 时钟/传输/网关/通知 sink/provider/spool 全部由 `ScenarioEnvironment` 注入；
- `InterruptInFlight` 是显式的"派发途中进程死亡"外部事件：原子把行置为 SENDING、写入
  `in_flight_owner=dead-N`/attempt_id+1 并 arm 回执 expectation（模拟真实 dispatch 在调用
  transport 前死亡），可被 `Receipt` 结算或被 `Reconcile` heal。

## 3. 回放/时间旅行语义

- **记录**：`TraceRunner.perform(Send / Reconcile / SetSnapshot / Receipt / ...)` 执行后捕获
  `LogicalSnapshot`，将 `sha256` 存入 journal；`checkpointEvery=N` 时同时存完整快照。
- **校验**：`ReplayHarness.verify(journal)` 在全新内存库中从 `initialSnapshot/initialClock`
  重放事件；每一步重算 hash 与 journal.hashes 比较，若 journal 带 checkpoint 还比较其
  canonical snapshot；任一不一致返回 `ReplayResult(ok=false, divergedAt=step, expectedHash,
  actualHash)`，调用方可在该环境上继续检查现场。
- **时间旅行**：`stateAt(journal, step)` 返回任意步的逻辑快照（checkpoint 直接取，否则前缀
  重放）；`diff(journal, from, to)` 输出行级增删（`+table row`/`-table row`/`~seq`），用于
  "step 12 到 step 37 之间 messages 表改了什么"一类问题。验证规模下前缀重放成本很低；
  生产可把 `checkpoints` 扩展为含内存态（clock/ids/owner/sink active keys/transport mode）
  的环境快照以支持 O(1) 跳转。
- **诊断价值**：一旦回归或线上导出包（journal JSON + checkpoints）到手，就不需要复现环境：
  直接 `verify` 找第一个分叉步 / `stateAt` 看该步的 outbox & ledger / `diff` 看变化；
  把一个失败序列缩成最小前缀后可原样作为回归测试（测试资源里的 journal JSON）。

## 4. 验证测试

| 测试 | 内容 |
|---|---|
| `TraceReplayTest.scriptedComplexScenario_replaysToIdenticalHashesAndSupportsTimeTravel` | 约 45 步复合场景：收短信+alert、NO_SERVICE 重试 5s 退避后成功、权限撤销暂停后恢复、dismiss 后新消息复活、派发中被杀后迟到回执结算、重启 boot 变化 heal 重试、SIM 换卡阻断、delivery report（3gpp）、provider 增量同步静默导入、锁屏 spool→解锁导入；验证 JSON 落盘/读回、逐步 hash 全部一致、checkpoint 一致、`stateAt`/`diff`、以及篡改一个 hash 恰好在该步报 divergence |
| `TraceReplayTest.logicalSnapshot_roundTripAndRestore` | 快照 JSON 往返 hash 相同；新环境 `restore` 后 hash 相同 |
| `TraceFuzzTest.fuzzSeedsHoldInvariantsAndReplayDeterministically` | 6 个种子 × 80 步随机动作（收件/发送/失败模式/回执含 stale/送达报告/重试/权限/SIM/角色/锁屏/杀进程/重启/断网/读完划掉/同步/spool/崩溃注入），每步断言不变量（状态合法、预算 ≤3、同 epoch 内 epoch/attemptId/budget 单调、终态稳定（含 FAILED→DELIVERED 迟到升级例外）、Reconcile 后无 in-flight、每条消息 alert 至多一次、ledger alerted/dismissed 单调、Reconcile 后 shade 与 DB 可见未读集合一致、summary 仅在 >1 会话时存在）；结束后整条 journal 重放逐步 hash 必须一致 |
| `app/.../SelfChecks` 第 12 项 | 应用内快速自检 trace journal replay determinism（4 步，ReplayHarness.verify ok） |
| `ScenarioCatalogTest`（3） | 12 个场景逐步执行并把 journal/hash/diff 包装为 `ScenarioResult`；`ReproPack` JSON 导出/导入回放一致；篡改发送正文后 `replayPack` 在对应步报分叉（2026-12-17 追加，详见 `05-test-ergonomics-and-real-data.md` §8） |

> 2026-12-17：`ReproPack`（journal + metadata + checkpoints）与 `ScenarioRunner.replayPack`
> 已接入验证 app「场景」页——选中场景结果可经系统文件选择器导出/导入复现包并查看逐步时
> 间线与 diff；生产 app 的自动采集/导出仍按 §5 待接线。

---

## 5. 生产化建议（按优先级）

1. **事件日志覆盖到所有外部输入边界**：接收广播、provider 分页/observer 触发、用户操作、
   `PlatformSnapshot` 刷新（角色/SIM/权限/锁屏/网络/boot）、transport/回执/送达报告、
   WorkManager poke、通知 post/cancel/dismiss。只记输入与外部结果，不记每一条 SQL。
2. **确定性注入**：IdGenerator（或把生成 ID 写入事件）、可注入时钟、通知 sink 的可重放
   抽象；debug 构建用单写者序列化 actor 以保证事件全序；并发场景记录事件序号而非依赖
   wall-clock。
3. **存储与隐私**：app 私有目录环形 journal（如 2000 事件 + 2 个快照，压缩），
   默认脱敏导出（正文哈希/号码掩码）与完整导出两档；绝不自动上传；repro pack 带
   schema/version/snapshot hash。
4. **诊断 UI**：时间线列表（seq/kind/摘要）、单步快照与 outbox/ledger、行级 diff、
   导出/导入 repro pack、失败自检自动保存最小 journal。
5. **快照边界**：逻辑快照仅导出引擎相关表（outbox/messages/ledger/receipts/sync_state），
   不整库 dump 大消息历史；物理整库快照（`VACUUM INTO`/checkpoint+copy）只在用户导出时按需；
   若需 checkpoint 跳转，快照必须包含内存环境状态（clock/id 计数/owner/sink active keys/
   transport mode/provider 游标/spool 清单）。
6. **性能预算**：结构化事件仅在外边界追加（异步批量 flush，环形上限），预期 <1% 开销；
   状态 hash 仅在 checkpoint/调试/导出时计算（fuzz 场景每步计算是验证用途）。
7. **与 TLA+ 共享 trace 词表**：同一个 journal 可作为 TLA+ 模型的 trace validation 输入
   （见 `04-formal-verification.md`），实现侧事件名与模型动作一一映射，减少模型-代码漂移。
