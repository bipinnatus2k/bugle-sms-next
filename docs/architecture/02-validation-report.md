# 架构验证报告（2026-12-17 更新）

分支：`ticket/arch-validation`（基于 `dev` @ `e41e312f`）
工作树：`D:/Project/kotlin/worktrees/messaging-arch-validation`
状态：**验证工程完成，测试全绿，APK 可构建；2026-12-17 测试可用性层与第二轮可测试性修正（操作台/延时/彩信/Class 0/通知规范/可执行 checklist）已实现并提交；2026-12-25 又修复真机复测问题（彩信延时、通知单条划掉隔离、首次解锁前发送门、飞行模式门、传输模式持久化）。**

---

## 1. 结果摘要

| 项目 | 结果 |
|---|---|
| `./gradlew test` | **BUILD SUCCESSFUL** — 30 个测试类，**218 tests / 0 failed / 0 skipped** |
| `./gradlew :app:assembleDebug` | **BUILD SUCCESSFUL** — `app/build/outputs/apk/debug/app-debug.apk`（~13.9MB） |
| 验证工程源码规模 | main 9,097 行 / 64 文件；test 6,142 行 / 32 文件 |
| 验证 app | 单 Activity Compose 五页 UI：**场景**（12 张场景卡片/步骤时间线/diff/导入导出 Repro Pack）/ **操作台**（联系人+任意号码新建消息、SIM/SMS/MMS/延时发送、模拟收件短信/彩信/Class 0、平台快照与传输/彩信模式开关）/ **数据**（真实感数据集+搜索+会话/聊天+人话状态+重发/下载/送达报告）/ **验收**（13 项带真实/模拟标签的 checklist+备注+导出报告）/ **高级**（诊断/通知诊断/权限/环境控制/台账/日志）；内置 SelfChecks（13 项，`AppSelfCheckTest` 锁定全过）；manifest 声明 `POST_NOTIFICATIONS` 并申请，通知采用独立 MessagingStyle（无应用级组摘要，划掉一条只清该会话）+ 快捷回复/标记已读/划掉 Receiver |
| 可观测性（2026-12-17 追加） | `core:data/trace/`：TraceJournal + 逻辑快照/hash + Snapshotter + ReplayHarness + ScenarioEnvironment；`TraceReplayTest`（2）+ `TraceFuzzTest`（6 seeds × 80 步）全过；详见 `03-observability-and-trace-replay.md`；`ReproPack`/`PackReplay` 已接入场景页导入导出/回放 |
| 测试可用性（2026-12-17 追加） | `core:data/scenario/`（12 场景 + ScenarioRunner + ReproPack）、`core:data/dataset/`（DatasetGenerator small/realistic/large）、`app/ui/` 五页 UI（含 `LabTab` 操作台）、`app/selfcheck/DeviceChecklist`（13 项可执行 checklist）、通知诊断事件；`ScenarioCatalogTest`（3）、`DatasetGeneratorTest`（3）、`AppControllerTest`（5）、`AndroidNotificationSinkTest`（1）全过；详见 `05-test-ergonomics-and-real-data.md` §8–§10 |
| TLA+ 形式化（2026-12-17 追加） | `formal/outbox/` 与 `formal/notification/` PlusCal/TLC 模型；详见 `04-formal-verification.md` |
| 真机/模拟器运行 | **未执行**（本机无虚拟化，无法起模拟器；APK 可手动 `adb install`；自检逻辑已在 Robolectric 跑通） |
| 工作树剪枝 | 删除原仓库 1,380 个受控文件/模块与旧 docs/资源；保留 3 个模块（`:app`、`:core:model`、`:core:data`）与裁剪后的 build-logic；基线/轨迹/TLA 与 2026-12-17 可用性层均已提交在 `ticket/arch-validation` |

重新运行：
```bash
cd D:/Project/kotlin/worktrees/messaging-arch-validation
./gradlew test
./gradlew :app:assembleDebug
```

---

## 2. 场景 → 测试映射（全部通过）

| 场景 ID | 覆盖测试类（测试数） | 关键断言/证据 |
|---|---|---|
| DATA-1/2/3/4/6, PERF-1 | `CoreDataTest`（6） | keyset 列表 25 条三页无重漏；消息窗口 100 条只取页内 20 + 1 次 parts 查询语义；bigram CJK 搜索及 LIKE 单字回退；单写入口 URI 去重/摘要维护/已读/重发 epoch；`EXPLAIN QUERY PLAN` 断言会话列表与消息窗口走索引且无 `TEMP B-TREE FOR ORDER BY`；bigram 计划使用索引；80 会话×10 消息 seeded 计时：list 18ms / window 33ms / search 8ms（JVM Robolectric，非真机） |
| DATA-5 | `SyncEngineTest`（6） | 分页增量、水位推进与幂等重放；仅拉水位后新行；运行中 trailing event 触发二次 pass；已有 URI 跳过但水位仍推进；fullReconcile 删除 provider 缺失行并级联清理 parts/bigrams；导入行 `suppress_alert=1` |
| SEND-1/2/3/4/5/6/7 + timeout + trigger | `OutboxBasicTest`（17）、`OutboxRecoveryTest`（6）、`OutboxCarrierTest`（8） | 多 part 聚合与幂等；退避 5s→10s→20s、到期前 poke 不发送、3 次重试后第 4 次失败（legacy 语义）；GENERIC/NO_SERVICE 可重试、RADIO_OFF 等待不耗预算、NULL_PDU/紧急号码终态；进程死亡由新 owner 识别 → `INTERRUPTED`、预算不变、grace 后重发且 attemptId+1；重启 bootId 变化 heal；旧 attempt 回执被忽略；重发仅从 FAILED、epoch+1/预算清零、双击幂等、再失败走全新预算；SIM 身份不同（同 subId 被回收）→ 永不发送；角色丢失/副用户暂停不判死；telephony-lost 终态 |
| SEND-8 | `DeliveryReportTest`（7）、`LateDeliveryReportGuardTest`（5） | 3gpp2 complete/failed/pending 归一化、3gpp 透传；SENT→DELIVERED；失败报告→FAILED 且 failure_epoch+1；不降级已 DELIVERED；不依赖 sent gate/在途/当前订阅；**TLA+ 模型暴露并修复的迟到回执缺口**：queued/awaiting/sending 行不被旧回执改为 DELIVERED/FAILED，FAILED 不被重复 failure 报告再次计失败，FAILED→DELIVERED 允许，DELIVERED 不可降级 |
| SEND-9 | `MmsDownloadTest`（7） | MMS 过期先判 107 且不调 transport；transient AUTO_RETRY 退避重试后成功；NO_RETRY→107、MANUAL_RETRY→106；platform→HTTP fallback 仅在 `transportFailure=true` 且只一次；自动下载中断 heal 回 104 不耗预算、手动下载中断回 101；网络断开 Wait 不尝试 |
| NOTIF-1..8 | `NotifBasicTest`（6）、`NotifLedgerTest`（3）、`NotifFailureTest`（2）、`NotifDiffTest`（2）、`NotifConcurrencyTest`（2） | 后台未读只 alert 一次；重复 reconcile/重复 URI 不再响；已读取消通知、seen 仅静默保留、同步导入首次即静默；dismiss 后不复活、新消息再现且只响一次；`beforeAlertPost` 抛异常模拟崩溃 → 台账已写，下次静默恢复存在；锁定脱敏→解锁静默更新→重启清空后静默重建；失败通知每失败 epoch 只响一次/修复静默清；5 并发 reconcile 恰好 1 次 alert、reconcile+markRead 收敛到 DB；diff 更新不取消无关会话、summary 永不响铃 |
| ENC-1/2 | `InboundDecoderTest`（23）、`SendPolicyTest` 中 MMS/HTTP 分类 | charset 阶梯 UTF-8/UTF-16 BOM/Shift_JIS/ISO-8859-1/GBK/GB18030、声明错误与未知 MIB 回退、坏字节不抛异常；SMS 多段乱序重排、缺段、重复段、空列表；emoji 代理对安全截断；MmsFailurePolicy 全部状态区间 + HTTP 分类 + fallback 条件 |
| SYS-1 | `SystemIngressTest`（4）、`PendingInboundStoreTest`（3） | locked 只进 DE spool、不写 CE DB；unlock 幂等导入（suppressAlert）、二次 drain 无重复；spool 重放命中已有 URI 不重复且移除事件；副用户 NotifyOnly 不落库不 spool；未锁直接入库；文件 spool 圆角/排序/损坏文件跳过/同 id 替换 |
| SYS-2 | `ClassZeroSessionTest`（10） | FIFO、5 分钟定时、多消息顺序、自动保存/手动保存/丢弃、最后一条清理、自定义定时 |
| SYS-3 | `QuickReplyTest`（4） | 快速回复与 UI 发送走同一 `MessageStore.createOutgoing`，生成 YET_TO_SEND 行（epoch 0）、部件/bigram/摘要更新；副用户/非默认应用/未知会话拒绝 |
| PERM-1 | `PermissionPolicyTest`（5）、`PermissionGateTest`（3）、`NotifBasicTest.disabledSinkWritesNoLedgerAndPostsNothing` | 缺 `smsSend` → `SendGate.Wait(PERMISSION_DENIED)`（先于窗口过期，不耗预算）且 `canMutateMessages=false`；`permissionGranted` 显式覆盖；缺 `smsReceive` → `SystemIngress.Denied`（不 spool/不落库，含 locked 分支）、MMS 下载 Wait 不调 transport；授予后发送/下载恢复完成；`canReceiveMessages=false` |
| 纯策略 | `SendPolicyTest`（42）、`ReceiptPolicyTest`（11）、`NotificationPolicyTest`（16） | 新/旧结果分类对照表；MMS 状态与 HTTP/IO/fallback；退避常量与 2h 封顶；SendGate 全矩阵；CDMA 归一化表；通知可见性/提醒/焦点/失效/失败 epoch 判定 |
| app 集成 | `AppSelfCheckTest`（2） | 在 Robolectric 内跑 app 内置 13 项自检（写入口、退避、进程恢复、SIM 门、角色门、重发、通知去重/划掉、未解锁 spool、provider 同步、权限门、trace 回放确定性、12 场景目录、编码），全部 PASS；并锁定真机 checklist JSON 往返与报告内容 |
| 场景卡片回归 | `ScenarioCatalogTest`（3） | 12 个中文场景全部通过（重试/中断/新 epoch/拔卡换卡/角色/权限/通知只响一次/已读+同步静默/锁屏 spool/增量同步/迟到送达报告守卫/编码+Class 0）；每步 hash + diff 生成；Repro Pack JSON 往返回放一致；篡改发送正文后回放恰在对应步报分叉 |
| 真实感数据 | `DatasetGeneratorTest`（3） | SMALL 20 会话/175 消息含未读/失败/彩信/垃圾/分页两页无重漏/bigram 搜索+单字 LIKE；同 seed 两次生成统计/会话摘要/搜索结果完全一致；REALISTIC 200/3145 与 LARGE 500/5360 计数与库行数一致 |
| OBS-1 / OBS-2 | `TraceReplayTest`（2） | 约 45 步复合场景（收件/重试退避/权限暂停恢复/dismiss 复活/派发中被杀+迟到回执/重启 heal/换卡/送达报告/provider 同步/锁屏 spool）逐步 hash 全部一致；JSON 落盘读回一致；checkpoint/stateAt/diff；篡改 hash 恰在该步 divergence；逻辑快照 JSON 往返与 restore 后 hash 相同 |
| FUZZ-1 | `TraceFuzzTest`（1，6 seeds × 80 步） | 每步不变量（状态合法、预算≤3、同 epoch 单调、终态稳定、Reconcile 后无 in-flight、每条消息 alert≤1、ledger 单调、shade=DB 可见未读、summary 仅多会话）；整条 journal 回放逐步 hash 一致 |

---

## 3. 这次验证实际证明了什么

1. **单写入口 + keyset 读是可执行的**：`MessageStore` 事务内完成消息/部件/摘要/bigram 更新；窗口查询在 100 条会话中只取页内 20 条且计划使用复合索引、无临时排序；列表与窗口读取计划由测试硬断言。
2. **通知"不漏且不重复响"可实现**：持久 ledger + 写前台账使 presence 由 DB 幂等重建（重启/崩溃/解锁/同步导入/并发均覆盖），alert 至多一次；dismiss 用每消息 dismissal ledger 而非复用 read，新消息能正确重新弹出；全程 diff 更新、无 cancel-all。
3. **中断、失败、用户重发可以彻底分开**：`attempt_id`（回执关联）+ `budget_used`（仅失败计费）拆分后，"进程被杀/重启不烧预算"、"旧回执不串新尝试"、"新 epoch 预算清零"同时成立并有测试。
4. **运营商不确定性可被约束成纯策略**：SIM 身份快照（同 subId 新卡被拦截）、角色/用户暂停不判死、决定可重试/等待/终态的分类表（含 legacy 对照表）、MMS 过期/分类/降级/中断恢复。所有分支用注入 snapshot/fake transport/fake clock 确定性测试，不需要真实无线环境。
5. **系统面（未解锁/副用户/零级/快速回复）可以走同一批用例**：spool 在锁定期间不触碰 CE DB，解锁幂等导入；副用户通知路径在入口策略层阻断写入；QuickReply 与 UI 共享写入口；Class 0 为纯状态机。
6. **权限作为前置条件而非异常**：`PermissionSnapshot` 纳入 `PlatformSnapshot`，缺 `smsSend`/`smsReceive` 只让队列/下载/接收等待或拒绝，不消耗预算、不崩溃、恢复即续跑；通知权限与渠道可用性门在 `NotificationSink.isEnabled()`，不可用时不写 `alerted` 台账（恢复后 reconcile 补发，仍至多提醒一次）；app 已声明 `POST_NOTIFICATIONS` 并提供运行时申请/设置入口/模拟撤销按钮。
7. **代码结构可控**：3 模块（model 纯 JVM、data Android/Room、app 组合根+四页验证 UI），手工组合根无 Hilt，61 个 main 文件 / 7.6k 行完成全部验证，unused abstraction 极少。

---

## 4. 观察到的设计细化 / 遗留风险（诚实清单）

1. **设计文档修正（已回写 `00-architecture.md` §4）**：attempt 字段拆为 `attempt_id`（单调派发序号，回执键）与 `budget_used`（失败计费）；否则"中断不耗预算"与"旧回执隔离"无法同时满足。
2. **`MessageStore.createOutgoing` 本身不做角色门**：当前由 `AppController` 和 `QuickReplyUseCase` 调用前检查 `canMutateMessages()`。生产落地应把门收进唯一的 `SendMessageUseCase`，避免未来新入口绕过（验证工程里两条入口都正确守门并有测试，但这是 API 形状的隐患）。
3. **验证工程直接暴露了 `ValidationDatabase`/Room 类型给 :app**（`api(room-runtime)`），只是为最小验证；正式实现应让 :app 只见用例/读模型接口，DB 构造藏在 :core:data 内部。
4. **验证 app 无真实 WorkManager/Telephony/Notification 系统集成**：触发、SIM、provider、transport、MMS 下载均为注入 fake/快照；通知已接真实 `NotificationManager`（分组 MessagingStyle、渠道、RemoteInput 回复、标记已读、deleteIntent），但未真机验证系统表现。真机 checklist 13 项已改成可执行步骤（带真实/模拟标签）；真实 app 的完整权限/角色语（READ_SMS/RECEIVE_SMS/READ_PHONE_STATE/READ_CONTACTS/ROLE_SMS/FOREGROUND_SERVICE/CAMERA/RECORD_AUDIO/USE_FULL_SCREEN_INTENT）按 `00-architecture.md` §6.6 接入，验证工程只用 `PermissionSnapshot` 模拟 SMS 权限、用真实 `POST_NOTIFICATIONS` 验证通知权限路径。
5. **性能只做了 JVM/Robolectric 级验证**：断言了索引使用与无临时排序，记录了 seeded 读取耗时（list 18ms / window 33ms / search 8ms on 800 消息），但没有做旧实现对比、也没有真机 Macrobenchmark/"100×" 端到端测量；100× 结论仍需真机基线与基线 profile/R8 实施后验证。
6. **MMS 验证为策略+下载状态机级**，不包含真实 PDU 编解码、HTTP/APN 网络请求、SMIL/附件落盘；完整 `:core:mms` 仍需独立实现与真实样例语料。
7. **手动下载入口**：已在验证 app 接线（会话内 101/106 状态「下载彩信」→ `OutboxDao.requestManualDownload` → `MmsDownloadEngine`）；生产需要正式 `RequestManualDownloadUseCase` 并在通知动作接线。
8. **重试预算语义**沿用 legacy：`MAX_SEND_RETRIES=3` 表示 3 次重试（首次 + 3 次 = 4 次派发），由 `OutboxBasicTest.send2_threeRetriesExhaustBudgetThenFail` 锁定；如果产品想要"总计 3 次"，需改 `SendSettler` 判定并同步测试与票据。
9. **通知渠道策略**：验证 app 已改为显式分组（`MESSAGES_GROUP` + `setGroupSummary` + `InboxStyle`）+ `MessagingStyle` + 双渠道（响铃 HIGH / 静默 LOW，中文渠道名）；仍需按用户设置/Android 版本做一次真机确认单/双渠道语义与锁屏 `publicVersion` 表现。
10. **工作树状态**：基线（`db2e8a93`）、轨迹/TLA（`668c9a90`）与 2026-12-17 可用性层（场景/数据集/Repro Pack UI/真机清单/文档 05）均已提交在 `ticket/arch-validation`；未 push。
11. **可用性层的剩余边界**（详见 `05-test-ergonomics-and-real-data.md` §8.2 与 §9.4）：真实 SmsManager/Telephony Provider/SubscriptionManager/RoleManager/Keyguard/UserManager/真实网络/APN 下载/系统 Class 0 广播仍是快照或假适配器模拟；生产 app 的结构化 debug journal 导出尚未接线；Repro Pack 仅完整本地模式（脱敏档待做）；100k 消息性能预设未加入；真机 checklist 13 项仍待人工实跑。

---

## 5. 建议的下一步

1. 在真机上安装 `app-debug.apk`：先跑「场景」页 12 张卡片与「高级」自检，在「操作台」新建联系人发送/模拟收件，按「验收」页 13 项 checklist 走一遍（真实通知/权限/分组/快捷回复/滑掉脱敏 + 模拟发送/延时/彩信/Class 0/平台状态），导出验收报告；「数据」页加载 REALISTIC 数据集复测分页/搜索/聊天状态。
2. 把验证结论回写主仓票面：优先做 `:core:model` 纯策略 + `:core:data` 数据内核/outbox/通知 ledger 的正式迁移（行为对照测试即现成 oracle）；UI 移植层和遗留删除再跟进。
3. 用真机 Macrobenchmark 对会话列表/打开会话/搜索/同步做 legacy vs 新实现基线，替代 JVM 计时作为 "100×" 验收依据。
4. 就设计文档 §11 的待拍板项（GENERIC/RADIO_OFF 新策略、重启不确定消息重发策略、Direct Boot 回复策略、解锁后是否补响等）做一次快速裁定。
