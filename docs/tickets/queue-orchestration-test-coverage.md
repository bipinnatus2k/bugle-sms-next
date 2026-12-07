# QueueEngine 与 Orchestration 引擎测试覆盖方案（正典 backlog）

- 状态：**Phase 0–1 已提交（`90b88273`，2026-11-03）；Phase 2–5 待开工——本票是测试内容的
  唯一正典清单。**
- 门禁：覆盖率 + CI(PR → `dev`)见 [`docs/tickets/quality-gates.md`](quality-gates.md)
  （2026-12-04 落地；`jacocoUnitTestVerification` CI-only）。
- 复核提醒（2026-12-04）：本票写于 u10/u11 之前，§1.1 的"现有"列、行号引用与 Phase 2 的
  缺口判断需在开工前**重跑现有队列/编排测试子集并回写**；只把复核后仍成立的条目当红测依据。
- 日期：2026-11-03（原文）；2026-12-04 状态刷新。
- 范围：`:core:data` 的队列引擎（`SendQueueEngine` / `QueueDao` / `SendSettler` /
  `SendReceiptProcessor` / 扳机与自愈）与同步编排引擎（`RoomSyncService` +
  `SyncConversationOrchestrator`；下文统称 Orchestration）。
- 非目标：不重测 `:core:domain` 的纯枚举/常量（`MessageStateTest` /
  `QueueEngineLimitsTest` 已覆盖）；不测 `MmsEngineChannels` 的 PDU 协议细节
  （`MmsEngineChannelsTest` 已覆盖）；不测 legacy `src/` 待删代码；不追求行覆盖率数字。

## 复核记录（2026-12-04，`dev` @ `e68dfead`）

对账方式：`git grep` 测试名 + 清点 `@Test` 数量 + 全量 `:core:data:testDebugUnitTest` 绿；
**未逐条读断言**，因此下列"已覆盖"是名称→行为的判断，开工该 Phase 时仍按票规"一条红测试 →
修复 → 绿"逐条确认。实际文件计数：`SendQueueEngineTest` 20、`SendQueueLaneStateTest` 11、
`MmsLaneEngineTest` 13、`MmsSendLaneStateTest` 6、`MmsDownloadLaneStateTest` 1、
`QueueStartupHealTest` 5、`QueuePokeWorkerTest` 4、`RadioRecoveryWorkerTest` 2、
`SendReceiptProcessorTest` 6、`DeliveryReportProcessorTest` 10、`QueueTriggerContractTest` 3、
`QueueNotifierImplTest` 2、`RoomSyncEngineTest` 12、`RoomSyncServiceLoopTest` 9、
`RoomSyncServiceStateTest` 6、`RoomSyncFailureTest` 2、`RoomSyncMappingTest` 3、
`SyncConversationOrchestratorSendTest` 1、`SyncConversationConcurrencyTest` 1、
`RoomMessageSendTest` 6、`RoomMessageLifecycleTest` 6、`RoomMessageRepositoryTest` 1。

- **已完成（超出 Phase 0–1）**：QS-01/02/02b/03/04/05/06/07/08/14/16（`SendQueueLaneStateTest`，
  部分名字与票面建议不同）；QS-17/18 由 `SendQueueEngineTest` 的 per-sub 账本与 depth 用例覆盖；
  QM-01..06（`MmsSendLaneStateTest`）；QD-01（`MmsDownloadLaneStateTest`）与
  QD-02..06 的形态（`MmsLaneEngineTest` 的 no-retry/manual/out-of-window/backoff/ledger 用例）；
  QT-01..05（`QueueStartupHealTest`）；SI-03b、SI-03（`RoomSyncFailureTest`）；
  SO-01..03（`RoomSyncMappingTest`）；OR-01/02/03 与 OR-10/11（部分）。
- **2026-12-04 追加（本次开工，已绿）**：QD-10
  (`pendingDownloadSubIdsIncludes103And105_butPeekSkipsThem`)、QT-06
  (`healNoStaleRows_isNoOp_butSweeps`)、QM-07
  (`missingChannels_leavesMmsRowQueued_andBlocksSmsBehind`)、QM-08
  (`notificationProtocol_routesToMmsLane`)、QS-11 (`poke_doesNotEnqueueWorkManager`)、
  QS-12 (`enqueueDownload_pokesMmsTriggerOnly`)、QS-13
  (`sendRequest_carriesRecipientTextServiceCenterAndReport`)、SI-04
  (`firstIncremental_noWatermark_behavesAsFull`)、QM-09
  (`effectiveTelephonyUri_usedForSettle`)、QM-10 (`success_resetsOnlyMmsLedger`)、
  QM-11 (`smsAndMmsInterleaved_dispatchInReceivedOrder`)、QT-07/08
  (`recoverableSubIds_onlySendRetrySet_distinctPerSub`,DAO 投影锁 D4)、SO-04
  (`mmsGroupNoAddr_usesUnknownSender`)、SO-05
  (`mmsOneToOne_senderIsThreadRecipient_notAddr`)、SO-06
  (`mmsParts_filterTypes_truncateText`)、SO-07
  (`mmsSize_prefersMessageSize_elseContentLength`)、SO-08
  (`mmsSubject_decodesByCharset`)、SO-09
  (`smsOutgoing_usesSelfAsSender_andSentTimestamp`)、SI-05
  (`observeInitialSyncPending_trueThenFalse`)、SI-06
  (`countQueryFailure_treatedAsSynchronized`)、SI-07
  (`duplicateLocalRows_sameTimestamp_deletedOnce`)、SO-12 (`deleteChunksAt128`)、
  QM-12 (`rawStatus_landsOnRetryAndTerminal`)、SO-10
  (`deleteWithRemainingRows_refreshesConversationMetadata`)。
- **缺陷修正（2026-12-04，QM-10 红暴露）**：`drain` 收尾 `retryCounter.reset` 原以
  `peekOldestPending == null` 为门——该查询不分协议，MMS-only 排水会把 SMS 退避账本清零
  （跨车道互踩的另一半）。现改为 `dispatchedSms && countPendingSms(protocol=0)==0`，
  新增 `QueueDao.countPendingSms`；SMS 成功/终态/重发既有测试全绿。
- **QS-10 / QD-07 / QD-08 未落地（夹具限制）**：闸门式"在途"观测（重复 poke 合并、同订阅串行、
  异订阅并行）在 `runTest` 虚拟时钟下会被 `withTimeout(sendTimeoutMs)` 抢先判超时——引擎线程内
  可读到已提交的 105，测试线程轮询却只看到 104/未完成，测试红但非产品缺陷。需给夹具加
  "真实时钟/可控发送闸门"（或等价的可控调度器），留作 Phase 2 后续；在补上之前不以放宽断言
  的方式绕过。
- **2026-12-06 P3-0 复核 + P3-1/2 落地**：OR-07（`writeDraft_receivedTimestampIsNow`、
  `writeDraft_missingConversation_returnsNull`，状态 3/清行/清列/seen/read 由既有
  `writeDraft_createsDraftRow_andEmptyBodyClearsIt` 覆盖）、OR-08
  （`writeDraft_orphanAttachmentsDestroyed`）、OR-09（`deleteMessage_missingRow_noOp`）、
  OR-10（`resendMms_roundsTimestamp_andReturnsSubId`）、OR-11
  （`resendStatus9_notResendable`）。OR-13..29 复核结论：仅 OR-15/18/19 有邻近覆盖
  （GetOrCreate/Sanitize），其余无直接测试，按 P3-3..6 批次推进。
- **2026-12-06 P3-3 落地**：OR-13..16 新增 `SyncConversationCacheTest`——同 thread 命中缓存
  （recipients 只查一次）、clearCache 后复用既有会话并重查 recipients、unknown 兜底不入缓存、
  预置 `sms_thread_id` 会话复用、同 thread 双行抛 ISE。
- **2026-12-06 P3-4 落地**：OR-17..19 新增 `SyncParticipantGetOrCreateTest`——未解析
  contactId 先跑 initializer（已解析不刷新）、self/other get-or-create 幂等且键正确、
  sanitize 经公开发送链验证（去重 / 群发剔 self / 全员 self 保留）。
- **2026-12-06 P3-5 落地**：OR-20..24 + OR-29 新增 `SyncConversationMetadataTest`——snippet
  多 part 行分隔符拼接 / preview 首个可预览附件 / subject 取 mms_subject；auto-switch 三分支
  （订阅不同切、slot=-1 不写、self 缺失不切）；被拉黑发送者保持归档（对照未拉黑取消归档）；
  maybeRefresh latest 已匹配不写、新增行才刷；离开消息形态 latest==leaving 刷 / 不等不刷 /
  id<0 无条件刷；telephony uri 跳过 NULL。
- **2026-12-06 P3-6 落地**：OR-25..28 新增 `SyncConversationCloseoutTest`——仅草稿空会话
  可删/有非草稿保留；名称/头像变体（单人照片优先、无照片 letter tile、群发 g 型 ≤4 层）；
  self-id 落列 slot 门（-1 不写、0 写）；按他人地址反查仅 1:1 命中（群发/无行 null）。
  **OR-01..32 至此全部有测试。**
- **2026-12-06 P3-7 落地（Phase 3 关门）**：SO-11 新增
  `applyBatchFailure_rollsBackWholeBatch`——测试专用 SQLite trigger 让文本 part 插入
  `RAISE(ABORT)`，断言半批消息/会话全回滚、失败结算后移除注入可重跑全量。
  **Phase 3 主体（OR-01..32 + SO-01..12）至此全部有测试**；剩余仅 P3-H harness 轨。
- **2026-12-07 Phase 4 落地**:`OutgoingPipelineDriver`(测试缝:真编排器 + 真仓库 +
  真引擎装配,queuePoke 只记录 subId、`processPoke`/`processPokeDownload` 显式驱动,
  对应生产 `QueueEngineAccess.pokeSendAndDownload` 的两个半边)+ E2E-01..05、06 全部
  在 `OutgoingPipelineE2ETest`(提交 d8897ab6 / a8862d0b / c7957701 / 90608542 /
  382cf8a1)。E2E-01/03/04/05/06 ✅;E2E-02 曾 @Ignore 登记生产缺陷(见下条)。
- **2026-12-07 E2E-02 生产缺陷修复,E2E-02 解封 ✅**:null-uri MMS 首发被
  `updateSendingStatus` 的 `uri != null && …` 判 telephony-lost,dispatchMms 直接
  `markTelephonyLostFailed` 落 8,`sendMms` 永不触达——与 dispatchMms KDoc
  「uri 缺失(首发)→ 跳过回写视为成功(旧 :395-403)」及 updateSendingStatus 自身
  KDoc 矛盾;MmsLaneEngineTest 的 seed 行都带 uri 故单测层未暴露,E2E-02 是第一条
  从仓库发起(占位 uri=null)的真链路。修复 = `updateSendingStatus` 对 null-uri/
  null-box 跳过回写并返回 true(按 KDoc 原语义;QM-05 的 telephony-lost 腿是
  gateway 返回 false 的脚本路径,不受影响);去掉 @Ignore 后 6/6 全绿,
  MmsSendLaneStateTest/MmsLaneEngineTest 回归通过。
- **仍缺（P3-H harness / Phase 5）**：QS-10、QD-07/08/11（闸门夹具）；SI-02（取消注入）；
  Phase 5 全部。
- §1.1 的「现有」列与行号引用以本节为准；原表保留作设计依据。

---

## 0. 结论（TL;DR）

1. **已有测试是"点状正确"，不是"状态机完整"**：QueueEngine 20 + 13 个测试覆盖了主
   成功/失败路径，但四条车道（SMS 发送、MMS 发送、MMS 下载、启动/扳机）各缺一整批
   状态与边界；Orchestration 的 Sync 批次循环覆盖较好，但 `SyncConversationOrchestrator`
   的发送/草稿/元数据/参与者编排大量分支只被间接走过，没有断言。
2. **影响面复查后的优先级更正**（详见 §1.3）：原拟的 3 个"P0"里，
   `mms == null` 自旋在生产装配下**不可达**（仅缺省测试构造/未使用的 app harness），
   `sendMessageToRecipients` 的丢 poke / 丢 subId 只影响**外部** `ACTION_RESPOND_VIA_MESSAGE`
   的"仅收件人"路径——应用内通知快捷回复走 `conversationId` 分支，已经 `queuePoke`。
   真正更高风险的是两个结构性失败面：
   - 非 `SQLiteException`（如同刻重复远端 uri 的 `check`）在 `isBatchDirty` 之前抛出时
     批次窗口不关闭，后续每次 `sync()` 都在 `startSyncBatch` 再次抛 ISE；`SyncAccess`
     又不捕获 → 进程崩溃路径；
   - 会话 get-or-create 存在**非事务 check-then-insert**（接收/占位/广播发送三处），
     并发写可产生同 `sms_thread_id` 双行，随后 `check(cursor.count == 1)` 在接收线程
     抛出未被捕获的 ISE。
3. 方案按**垂直切片**执行：每个切片一条测试 → 红 → 最小修复/实现 → 绿 → 再下一条；
   不先写一整批测试。P0 先闭风险，P1 补状态矩阵，P2 才碰外围与极端输入。
4. 缝合纪律：QueueEngine 只经 `QueueEngine` 接口；Sync 只经 `SyncService`；编排器优先经
   `MessageRepository` / `ConversationRepository` 的公开接口；DB 状态断言是合法的，因为
   ADR-0002 明确"DB 即队列"。不 mock 编排器内部协作者，不测 private 方法。

---

## 1. 现状盘点

### 1.1 已有测试地图

| 测试文件 | 数量 | 已覆盖的行为 |
|---|---:|---|
| `core/data/.../queue/SendQueueEngineTest.kt` | 20 | 同 subId 串行/异 subId 并行、硬超时→7、超窗→8、退避倍增、预算耗尽→8、永久失败→8、紧急号→9、黑洞修正、无效订阅留队、送达报告偏好入请求、heal 5→7/8、通知显示/清除、depth、enqueue 扳机一次、poke 回程、telephony 先行/丢失兜底 |
| `core/data/.../queue/MmsLaneEngineTest.kt` | 13 | MMS 发送 4→1、4→7 退避、下载 104→100/104/106/107、102→102、超下载窗→106、车道账本分账、队列深度含 102-105、heal 105→106 |
| `core/data/.../queue/SendReceiptProcessorTest.kt` | 6 | 回执聚合→1/7/8、迟到幂等、超时映射、死台账清扫 |
| `core/data/.../queue/QueuePokeWorkerTest.kt` | 4 | 发送/下载钩子路由、expedited/网络约束、唯一工作 REPLACE |
| `core/data/.../queue/RadioRecoveryWorkerTest.kt` | 2 | 恢复钩子、周期工作注册 |
| `core/data/.../queue/DeliveryReportProcessorTest.kt` | 10 | 送达报告归一化、1/2/8 回写、失败通知、未知 uri |
| `core/data/.../RoomSyncEngineTest.kt` | 12 | 批次推进、脏重扫、clamp、全量节流、单飞、注入时钟、入口提升、olders 复查、同刻组、失败路径 |
| `core/data/.../RoomSyncServiceLoopTest.kt` | 9 | 首启全量（SMS+MMS 编排/parts/专有列）、删除收敛、增量、幂等、脏批、失败双水位、MMS 行不误删、无部件补 empty part、群发 MMS 发件人 |
| `core/data/.../RoomSyncServiceStateTest.kt` | 6 | 单飞、全量节流、脏窗语义（clamp/超上界）、批次单发/违例 ISE、orphan 判定、首个同步完成标志 |
| `core/data/.../RoomMessageSendTest.kt` | 6 | 编排器发送：非默认门、单发 SMS、broadcast、MMS 占位、草稿写/清、孤儿附件 |
| `core/data/.../RoomMessageLifecycleTest.kt` | 6 | 重发/重下载门、删除/空会话级联、telephony uri 先取后删 |
| `core/data/.../RoomConversationRepositoryLifecycleTest.kt` | 15 | 归档、删除 cutoff/空会话/无线程逐条删、已读、SEEN-only、拉黑、聚焦 |
| `core/data/.../RoomConversationRepositoryGetOrCreateTest.kt` | 4 | 首建会话 legacy 行形、幂等、重复收件人 sanitize、不同收件人 |
| `core/data/.../receive/ReceiveSmsUseCaseTest.kt` | 7 | 接收列集、read/seen、短信中心、消息行/文本 part、次用户、通知时序 |
| `core/data/.../mms/ReceiveMmsUseCaseTest.kt` | 4 | 手动/自动接收、重复通知、坏 PDU |
| `core/data/.../mms/MmsPlaceholderWriterTest.kt` | 5 | 101/104 占位、拉黑归档、失败 toast、缺行 |
| `core/data/.../mms/MmsEngineChannelsTest.kt` | 9 | 发送/下载协议段、SendConf/NotifyResp、错误映射、finalize |

### 1.2 结构性缺口

**QueueEngine**

- **SMS 发送车道**：7→6（RESENDING）从未被直接断言；窗口基准在重发时是否保持
  `retry_start` 没有断言；窗口边界（恰好 20 分钟）没有测试；`retry_start=0` 哨兵只测了
  "旧行"，没有测试 `0`；"终态失败立即接力下一条"与"可重试失败截断本轮排水"没有测试；
  外部在途行（5/6）的串行防御没有测试；无 self 行、未知 messageId、重复 poke 合并、
  poke 不排 WM、`enqueueDownload` 的 MMS 扳机都没有测试。
- **MMS 发送车道**：只测了成功与"窗口内可重试"。永久失败、超窗、预算耗尽、紧急号、
  telephony 丢失、7→6、通道缺位、protocol=2 路由、`telephonyUri` 回写、与 SMS 混排
  全部缺失。
- **MMS 下载车道**：只测了单行往返。无通道（潜在死循环）、manual 的 106/107 终态、
  成功清零账本、退避倍增、同 sub 串行、异 sub 并行、无 self、FIFO 顺序、103/105 的
  poke 语义都缺失。
- **启动/扳机**：heal 只测了单行 5→7/8；6 残骸、无 self 残骸、预算边界与多行同 sub 的
  预算消耗、非默认短信应用全量清算、`healDownloading=false`、无残骸 no-op、
  `pokeRecoverable` 的订阅集合、`pokePending` 双车道、heal+pokePending 的启动组合流
  都没有测试。
- **通知/深度**：只测了 4/5 与 102-105 的 `first()`；8 个 pending 态的全集、失败终态
  清除、双行深度变化、Flow 响应性没有测试。

**Orchestration**

- **Sync 批次循环**：post-scan orphan 分支没有测试；取消是否释放单飞没有测试；
  非 `SQLiteException`（如同刻重复远端 uri 的 `check`）的失败面没有测试；
  首次增量（`lastSyncTime=-1`）、`observeInitialSyncPending`、
  `isWindowSynchronized` 查询失败容错、同刻组的多行/本地重复行没有测试。
- **Sync 落库映射**：MMS 通知态（m_type=NOTIFICATION_IND → protocol=2/status=101）、
  出向 MMS 的 OUTBOX/SENT/FAILED 映射、SMS 缺正文/缺地址兜底、MMS 群发 addr 表/未知
  发件人、1:1 发件人短路、parts 类型过滤/2000 字截断/补 empty part、m_size 计算、
  主题解码、删除后非空会话元数据刷新都没有测试。
- **Orchestrator 发送/草稿/生命周期**：self 解析的四种分支（显式 subId/未绑定/会话缺失/
  会话已绑定）、无收件人、broadcast 单收件人失败隔离、`forceMms` 空主题、MMS 时间戳
  取整、草稿写/清/孤儿/草稿列、删除缺行 no-op、resend 的 MMS 取整与状态 9 拒绝、
  redownload 的次用户/101/106 门都没有直接测试。
- **Orchestrator 参与者/会话/元数据**：线程收件人缓存与 unknown sender 兜底、按线程复用
  会话、同线程多会话 ISE、参与者 initializer 只对未解析 contactId 调用、self/他人
  get-or-create、sanitize 的去重/去 self/全 self、元数据 snippet/preview/subject/
  auto-switch/拉黑保归档、`maybeRefresh` 的"未变化不写"、leaving-message 形态、
  草稿-only 空会话、名称/头像重算（照片/tile/group）、`updateConversationSelfId` 的
  slot 门、1:1 反查、telephony uri 列表。
- **纯模型/编解码**：`SyncParticipant` 的 unknown sender 列裁剪、`fromRow` 往返、
  displayName 回退；`SyncPhoneCodec` 的 SIM/系统国别、display 格式、`effectiveSubId`
  负值归并、Unicode 数字、email 与 `Name <addr>`；`SyncMessageText` 的拼接与可预览类型。
  这些是纯函数，测试成本最低、回归收益最高。

### 1.3 规划期发现的缺陷候选（必须先写红测试）

| ID | 位置 | 现象 | 期望 | 风险 |
|---|---|---|---|---|
| D1 | `SendQueueEngine.drainDownloads` / `dispatchDownload` | `mms == null` 时 `dispatchDownload` 返回 `true`，循环继续 `peek` 同一条 102/104 行 → **无限自旋**；KDoc 却承诺"通道缺位 → 不裁决，行留队" | 返回 `false` 或直接 `break`，行保持原状 | **P1（潜在）**：生产 `DataModule` 恒传非空 `mms`；仅缺省测试构造与未被调用的 app harness 可触发。修复 1 行，建议顺手做，但别当用户可见缺陷 |
| D2 | `RoomMessageRepository.sendMessageToRecipients` | 调用 `ops.sendMessageToRecipients` 后**丢弃返回的 subId，也没有 `queuePoke`** | 与 `sendMessage`/`resendMessage`/`redownloadMms` 同型：拿到 subId 后 `queuePoke(subId)`（poke **返回值**，不是入参） | **P1（外部集成）**：只影响 `ACTION_RESPOND_VIA_MESSAGE` 的"仅收件人"分支（Wear/SystemUI 等外部调用）。应用内通知快捷回复走 `conversationId` 分支，已由 `sendMessage` poke |
| D3 | `SyncConversationOrchestrator.sendMessageToRecipients` | `subId` 只用于构造 self/参与者；末尾 `sendMessage(..., requestedSubId = DEFAULT_SELF_SUB_ID)`；新建会话的 `current_self_id` 是默认 self，发送链又用 `shouldAutoSwitchSelfId=false` | 显式指定的 subId 必须成为消息行 `self_id` / 实际派发订阅（legacy `InsertNewMessageAction.getSelf` 的 requestedSubId 分支同此语义） | **P1（双卡外部调用）**：仅外部"仅收件人"路径；应用内快捷回复不经过。修复选项 (a) 影响小，见 §9 |
| D4 | `SendQueueEngine.pokeRecoverable` KDoc vs `QueueDao.pendingSubIds` | KDoc 说"有可续发行(4/7)"，查询实际含 5/6/102-105；且只 `poke(subId)` 发送车道，不 `pokeDownload` | 明确契约：只唤醒 4/7（新增独立 DAO 查询，不动 `pendingSubIds` 的启动 drain 口径）；或明确"任意 pending 行都唤醒发送车道" | P1：语义漂移，可能造成无意义唤醒或漏唤醒下载 |
| D5 | `SendQueueEngine.dispatchMms` | MMS 行在 `drain` 的协议守卫后直接派发，**不经过** SMS 分支的超窗预裁决 | 明确"MMS 超窗只在结算时裁决"是 legacy 等价行为，并用测试锁住 | P1：否则未来有人"补"预裁决会改变 MMS 行为 |
| D6 | `SendQueueEngine.healNow` | 预算按"每修复一条残骸计一次"；同一 sub 多条残骸会在一次启动内连续消耗预算 | 明确这是有意保守预算；测试锁住"第 N 条起转 FAILED" | P1：否则多行残骸的终态数量不可预测 |
| D7 | `RoomSyncService.scanBatch` | 同刻组内远端重复 uri 触发 `check` → `IllegalStateException`，不被 `runBatchLoop` 的 `SQLiteException` 捕获；且 `scanBatch` 在 `isBatchDirty` **之前**，窗口不会被消费 | 明确语义并处理窗口：见 D10；重复 uri 在 AOSP provider 下不可达（uri 由唯一 `_id` 构造，SMS/MMS 命名空间不同），但 vendor/自定义 provider 可触发 | **P1（防御性）**：不要把它当成日常用户路径；但它是一个"数据异常 → 同步永久楔死"的形状 |
| D8 | `SyncConversationOrchestrator.getOrCreateConversation` | 新建会话的 `current_self_id` 恒为默认 self，与 `refSubId` 无关 | 锁住 legacy 语义（后续 auto-switch 负责纠正）；与 D3 的发送链分开处理 | P1：避免误把 sync 链的 legacy 行为当 bug 改掉 |
| D9 | `ReceiveSmsUseCase.kt:132-135`、`MmsPlaceholderWriter.kt:84`、`SyncConversationOrchestrator.insertSendingSmsRow:498` | 会话 get-or-create 是**非事务 check-then-insert**：先 `getExistingConversation`，事务/插入在更晚处；WAL 下并发接收/发送/同步可同时看到 0 行并各自插入同 `sms_thread_id` 的会话。随后 `getExistingConversation` 的 `check(cursor.count == 1)` 在后续调用中抛 ISE；接收侧 `ReceiveOpsDirect` executor 无 catch | 明确是否为接受风险；若要修：把三段调用点包进 `database.withTransaction`（与已安全的事务包裹调用点同型），不引 unique 索引/迁移 | **P0（可复现的结构性竞态）**：接收线程未捕获 ISE；双行坏库无修复路径 |
| D10 | `RoomSyncService.runBatchLoop` / `SyncAccess.immediateSync` | 非 `SQLiteException` 从 `scanBatch` 抛出时：`closeBatchWindow()` 未执行、双水位未落、`complete()` 只靠 `finally`；下一次 `sync()` 在 `startSyncBatch` 因窗口仍开而再次 ISE。`SyncAccess` 的 `syncScope.launch` 无 catch，异常走 `BugleApplication.uncaughtException` → 默认处理器终止进程 | **已拍板 Q3(b)**：非取消异常统一转 `SyncResult.failed` + `closeBatchWindow()` + 双水位 + `complete()` + 日志；`SyncService.failed` 文档扩为“扫描/落库失败” | **P0（进程崩溃/崩溃循环）**：与 D7 同一根因族；修复面小，收益比 D2/D3 高 |

> 说明：D2/D3 是同一外部流程的两半；`NoConfirmationSmsSendService` 的 `conversationId`
> 分支还**解析了 `EXTRA_SELF_ID` 但从未使用**（legacy 会用它构造草稿；见 git 历史
> `407df280^`），modern 只把 `DEFAULT_SELF_SUB_ID` 传给 `sendMessage`。这是 D11 候选，
> 但应用内通知传 `self_id=null`，当前无用户可见影响；**2026-11-03 拍板：本轮只登记，
> 不改代码**。

---

## 2. 测试 seam（写测试前先确认）

TDD 纪律：**只测预先同意的缝**。本方案只使用下列缝；任何"想测 private 方法"的冲动都
应改为通过下列缝观察。

### 2.1 QueueEngine seam

| Seam | 形态 | 能观察什么 | 不能观察什么 |
|---|---|---|---|
| `QueueEngine` 接口 | `enqueue/enqueueDownload/poke/pokeDownload/pokeRecoverable/pokePending/healOnStartup/observeQueueDepth` | 行状态迁移、外部效果（transport 调用、gateway 回写、notifier、trigger、FGS 进出）、depth | 私有 `drain`/`dispatch` 的中间变量 |
| `SendReceiptProcessor` | `registerExpectation/onSentReceipt/sweepDead` | 进程死亡后的回执结算、台账清空、幂等 | 引擎内部快路径 |
| `QueuePokeWorker` / `WorkManagerQueueTrigger` | worker 输入、唯一工作名/约束 | 扳机路由与 WorkManager 请求形态 | 真实 FGS 生命周期 |
| `SendWindowSession`（仅在 P2） | `WindowSession.withWindow` | 窗口升起/关闭与"窗口缺失仍执行 block" | 真实 `startForeground` 的系统行为 |

**DB 状态断言是合法的**：ADR-0002 定义"DB 即队列"，`message_status` 就是公开契约；
但断言值用**字面量 + legacy 注释**（如 `4` = YET_TO_SEND），不要用
`MessageState.X.toLegacyValue()` 反算期望值（避免同义反复）。

### 2.2 Orchestration seam

| Seam | 形态 | 能观察什么 | 不能观察什么 |
|---|---|---|---|
| `SyncService`（`RoomSyncService`） | `sync/startSyncBatch/onNewMessageInserted/isBatchDirty/shouldSync/complete/isSyncing/delayUntilFullSync/hasFirstSyncCompleted/resetLastSyncTimestamps/observeInitialSyncPending` | 批次循环、水位、单飞、脏批、失败、orphan、取消 | 私有扫描归并的中间集合 |
| `MessageRepository`（`RoomMessageRepository`） | `sendMessage/sendMessageToRecipients/saveDraft/deleteMessage/resendMessage/redownloadMms` | 端到端发送/草稿/生命周期 + `queuePoke` 契约 | 编排器内部写入顺序 |
| `ConversationRepository`（`RoomConversationRepository`） | `getOrCreateConversation/archive/delete/markRead/markSeen/block` | 会话写族 + UI 通知 | 元数据内部 SQL |
| `SyncConversationOrchestrator` 公开方法 | 仅在 repository 没有对应面时使用（如 `maybeRefresh*`、`getOrCreateParticipant`、`deleteConversationIfEmpty`、`conversationTelephonyMessageUris`） | 编排语义、DB 列结果 | private helper |
| 纯模型/编解码 | `SyncParticipant`、`SyncPhoneCodec`、`SyncMessageText` | 值语义、规范化、拼接 | 无 |

**不测**：`SendQueueEngine` 的 private `drain/dispatch/settle*`；`RoomSyncService` 的
private `scanBatch/applyBatch/storeSms/storeMms`（通过 `sync` 观察）；编排器的 private
`createAvatarUri`（通过 `conversations.icon` 列观察）。

---

## 3. 状态/流程矩阵

### 3.1 SMS 发送车道（`SendQueueEngine.drain` + `SendSettler`）

| 起始态 | 事件/结局 | 目标态 | 外部效果 | 现有 | 新增 |
|---|---|---|---|---|---|
| 4 YET_TO_SEND | SENT | 1 COMPLETE | gateway TYPE_SENT；账本清零 | ✅ | — |
| 4 | FAILED_PERMANENT | 8 FAILED | gateway TYPE_FAILED；seen=0；失败通知 | ✅ | — |
| 4 | FAILED_RETRY/TIMEOUT ∧ 窗口内 ∧ 预算内 | 7 AWAITING_RETRY | gateway AWAITING_RETRY；`pokeAfter(backoff)` | ✅ | QS-16 成功后清零 |
| 4 | FAILED_RETRY ∧ 窗口外 | 8 | 无退避 | ❌ | QS-02 |
| 4 | 窗口恰好到界（`now - retryStart >= window`） | 8 | 不派发 | ❌ | QS-02/03 |
| 4 | `retry_start = 0` | 8 | 不派发 | ❌ | QS-03 |
| 4 | 紧急号码 ∧ 任意失败 | 9 | 无退避 | ✅（单收件人） | QS-15 多收件人 |
| 4 | telephony 行丢失 | 8 | 不调 transport | ✅ | — |
| 4/7 | 订阅不在活动列表 | 不调度，留队 | 无 transport/无退避 | ✅ | — |
| 4/7 | 无 self 行 | 不调度，留队 | 无 transport | ❌ | QS-08 |
| 5/6 | 外部在途（他路写） | 不调度 | 重复 poke 不派发 | ❌ | QS-07 |
| 7 | RESENDING | 6 | gateway RESENDING；`retry_start` 不动 | 间接 | QS-01 |
| 7 | SENT | 1 | 账本清零 | 间接 | QS-01 |
| 7 | FAILED_PERMANENT | 8 | seen=0 | ❌ | QS-02（重发腿） |
| 7 | telephony 丢失 | 8 | 不调 transport | ❌ | QS-14 |
| 8/9/1 | 任何扳机 | 不被选取 | — | 隐式 | QS-07/QT-08 |

### 3.2 MMS 发送车道（`dispatchMms`）

| 起始态 | 事件/结局 | 目标态 | 外部效果 | 现有 | 新增 |
|---|---|---|---|---|---|
| 4 | SENT | 1 | telephony box SENT；账本清零 | ✅ | — |
| 4 | FAILED_RETRY ∧ 窗口内 ∧ 预算内 ∧ 非紧急 | 7 | box SENT；raw_status；`pokeAfter` | ✅ | — |
| 4 | FAILED_PERMANENT | 8 | box FAILED；seen=0；失败通知 | ❌ | QM-01 |
| 4 | FAILED_RETRY ∧ 窗口外 | 8 | 无退避 | ❌ | QM-02 |
| 4 | 预算耗尽 | 8 | 无退避 | ❌ | QM-03 |
| 4 | 紧急号码 | 9 | 无退避 | ❌ | QM-04 |
| 4 | telephony 丢失 | 8 | 不调 `sendMms` | ❌ | QM-05 |
| 7 | RESENDING | 6 | `retry_start` 不动 | ❌ | QM-06 |
| protocol=1/2 | 入 MMS 车道 | 同上 | `sendMms` 被调 | 部分 | QM-08 |
| 通道缺位 | 留队 | 4 | 不裁决；队头阻塞后方的 SMS | 隐式 | QM-07 |
| 任意 | `result.telephonyUri` 非空 | 终态回写用新 uri | gateway 第二次写的 uri = 新值 | ❌ | QM-09 |

### 3.3 MMS 下载车道（`drainDownloads` + `dispatchDownload`）

| 起始态 | 事件/结局 | 目标态 | 外部效果 | 现有 | 新增 |
|---|---|---|---|---|---|
| 104 | 成功 | 100 | legacy finalize；账本清零 | ✅ | QD-05 清零断言 |
| 104 | AUTO_RETRY ∧ 窗口内 | 104 | 回退态；`pokeMmsAfter`；失败交接 | ✅ | QD-07 倍增 |
| 104 | MANUAL_RETRY | 106 | DEFERRED（auto）；终态交接 | ✅ | — |
| 104 | NO_RETRY | 107 | 无 DEFERRED | ✅ | — |
| 104 | 超窗 | 106 | 不派发；auto → DEFERRED | ✅ | — |
| 102 | AUTO_RETRY | 102 | 回退态；`pokeMmsAfter` | ✅ | — |
| 102 | MANUAL_RETRY | 106 | **无** DEFERRED | ❌ | QD-03 |
| 102 | NO_RETRY | 107 | 无 DEFERRED | ❌ | QD-02 |
| 102 | 超窗 | 106 | 不派发；无 DEFERRED | ❌ | QD-05 |
| 103/105 | heal true | 106 | — | ✅（105） | QT-05（103） |
| 103/105 | heal false | 不变 | — | ❌ | QT-05 |
| 102/104 | 无 MMS 通道 | 留队 | 不派发，**不无限循环** | ❌ | QD-01 |
| 任意 | 无 self 行 | 不派发 | — | ❌ | QD-10 |
| 多行同 sub | FIFO | 逐条 | 串行、无重叠 | ❌ | QD-08/12 |
| 多 sub | 并行 | 逐条 | maxConcurrent ≥ 2 | ❌ | QD-09 |

### 3.4 启动/扳机/自愈

| 场景 | 期望 | 现有 | 新增 |
|---|---|---|---|
| 残骸 5/6 → 预算内 | 7；计数 +1；`pokeNow` | ✅（5） | QT-01（6） |
| 残骸 5/6 → 预算耗尽 | 8；seen=0；不 poke | ✅（5/单行） | QT-03（多行边界） |
| 残骸无 self（subId null） | 8；不 poke | ❌ | QT-02 |
| 非默认短信应用 | 4/5/6/7 全 8；102-105 不动；sweep；不 poke | ❌ | QT-04 |
| `healDownloading=false` | 103/105 不动 | ❌ | QT-05 |
| 无残骸 | no-op；sweep 仍跑 | ❌ | QT-06 |
| `pokeRecoverable` | 仅可续发订阅各一次 | 部分 | QT-08/09 |
| `pokePending` | 发送 4-7 + 下载 102-105 都拉起 | ❌ | QT-10 |
| heal + pokePending 组合 | 启动后所有残骸/队列收敛 | ❌ | QT-10 |

### 3.5 Sync 批次循环（`RoomSyncService`）

| 分支 | 期望 | 现有 | 新增 |
|---|---|---|---|
| 单批扫尽 | 1 批、双水位 | ✅ | — |
| 上限分批（80） | 3 批、200 条 | ✅ | — |
| 脏批 | 弃批同窗重开 | ✅ | — |
| 超上界插入 | 不脏 | ✅ | — |
| 全量节流 | 拒绝且不置单飞 | ✅ | — |
| 单飞并发 | 只进一个 | ✅ | — |
| recents 复查 | 追加批 | ✅ | — |
| 入口失同步提升 | promotedToFull | ✅ | — |
| olders 复查 | 追加全量 | ✅ | — |
| 同刻组替换 | 删旧增新 | ✅ | — |
| 失败（SQLite） | failed、双水位、关窗 | ✅ | — |
| post-scan orphan | orphaned、不落库、不推水位 | ❌ | SI-01 |
| 取消 | 释放单飞、不推水位 | ❌ | SI-02 |
| 非 SQLite 异常 | 抛出但释放单飞 | ❌ | SI-03 |
| 首次增量（last=-1） | 等同全量 | ❌ | SI-04 |
| 首同步 pending 流 | true → false | ❌ | SI-05 |
| 计数查询失败 | 视为已同步，不无限批 | ❌ | SI-06 |
| 本地重复行 | 删重复、留一条 | ❌ | SI-07 |
| 同刻多行混合 | 组内判等/增删正确 | ❌ | SI-08 |
| MMS 通知/出向映射 | 101/protocol2；8/1 | ❌ | SO-01/02 |
| SMS 缺正文/地址 | ""/unknown sender | ❌ | SO-03 |
| MMS 群发/未知发件人/1:1 | addr/unknown/短路 | 部分 | SO-04/05 |
| parts 类型/截断/empty | 过滤/2000/补空 | 部分 | SO-06 |
| m_size/主题解码 | 计算/解码 | ❌ | SO-07/08 |
| 删除后非空会话刷新 | 元数据指向剩余最新 | ❌ | SO-10 |

### 3.6 Orchestrator 写路径

| 流程 | 期望 | 现有 | 新增 |
|---|---|---|---|
| 显式 subId 发送 | self/sub 归属正确 | 部分 | OR-03 |
| 未绑定会话发送 | 系统默认订阅 | ❌ | OR-03 |
| 会话缺失 | null，不落行 | ❌ | OR-03 |
| 无收件人 | null | ❌ | OR-04 |
| broadcast 单收件人失败 | 隔离，其余继续 | ❌ | OR-05 |
| `forceMms` 空主题 | 占位 MMS | ❌ | OR-06 |
| 草稿写/清/孤儿/列 | 状态 3、清列、回调 | 部分 | OR-07/08 |
| 删除缺行/最后一条/telephony | no-op/级联/事务后删 | ✅ | — |
| resend MMS 取整/状态 9 | 4/拒绝 | 部分 | OR-10/11 |
| redownload 101/106/次用户 | 102/拒绝 | 部分 | OR-12 |
| 会话缓存/unknown 兜底 | 命中/不污染 | ❌ | OR-13/14 |
| 按线程复用/多会话 ISE | 复用/抛 | ❌ | OR-15/16 |
| 参与者 initializer 门 | 仅未解析 contactId | ❌ | OR-17 |
| self/他人 get-or-create | 幂等、键正确 | ❌ | OR-18 |
| sanitize | 去重/去 self/全 self | 部分 | OR-19 |
| 元数据 snippet/preview/subject | 拼接/首个可预览 | ❌ | OR-20 |
| auto-switch | 六分支 DB 集成 | ❌ | OR-21 |
| 拉黑保归档 | archive 保持 | ❌ | OR-22 |
| maybeRefresh 未变 | 不写 | ❌ | OR-23 |
| leaving-message | 相等才刷 | ❌ | OR-24 |
| 草稿-only 空会话 | 删除 | ❌ | OR-25 |
| 名称/头像重算 | photo/tile/group≤4 | ❌ | OR-26 |
| self id 切换 slot 门 | slot=-1 不写 | ❌ | OR-27 |
| 1:1 反查 | 群发不匹配 | 部分 | OR-28 |
| telephony uri 列表 | 跳过 NULL | ❌ | OR-29 |
| `SyncParticipant` 值语义 | unknown 列裁剪/往返 | ❌ | OR-30 |
| `SyncPhoneCodec` | 国别/格式/负值/Unicode/email | ❌ | OR-31 |
| `SyncMessageText` | 拼接/可预览 | ❌ | OR-32 |

### 3.7 端到端流程（跨引擎）

| 流程 | 期望 | 现有 | 新增 |
|---|---|---|---|
| 仓库发 SMS → 引擎 | 行 4 → transport → 1 | ✅ | E2E-01（2026-12-07,OutgoingPipelineE2ETest） |
| 仓库发 MMS → MMS 车道 | 占位 4 → sendMms → 1 | ✅ | E2E-02(2026-12-07 缺陷修复后解封;null-uri 首发跳过回写 + 终态回写) |
| 发送 → 回执处理器 | 5 → 1/7/8 | ✅ | E2E-03（引擎派发采样 5;三腿结算 + 台账清空） |
| MMS 通知接收 → 手动下载 → 100 | 101 → 102 → 100 | ✅ | E2E-04（真 ReceiveMmsUseCase;fake 仅 persist 桥/loadMms 投影/UI 读缝） |
| 启动残骸 + 队列 + 下载残骸 | heal + pokePending 收敛 | ✅ | E2E-05（QT-10 组合版;D 由仓库真实插入并报 subId） |
| sync 导入 → 回复 → 引擎发送 | 100 → 4 → 1 | ✅ | E2E-06（真 RoomSyncService;ioDispatcher=Default 见测试内注释） |

---

## 4. 分阶段实施计划（垂直切片）

> 每一阶段都按"一条测试 → 红 → 最小修复/实现 → 绿 → 模块测试 → 提交"推进。
> **禁止**先写完整批测试再统一实现；批量测试只会验证想象的行为。

### Phase 0：测试夹具与既有测试护栏（0.5 天）

- 新增 `core/data/src/test/.../queue/QueueEngineFixture.kt`：
  - `QueueEngineFixture`：独立 Room 库、`FakeClock`、`FakeSubscriptions`、
    `RecordingTrigger`（send/mms 两组）、`MemRetryCounter`（sms/mms 两本）、
    `RecordingNotifier`、`RecordingWindowSession`、`RecordingSmsTransport`、
    `ScriptedMmsChannels`；
  - seed helpers：`seedSms(status, subId, retryStart, received, recipient, text)`、
    `seedMmsSend(...)`、`seedDownload(status, auto/manual, retryStart, ...)`、
    `selfIdFor(subId)`；
  - `awaitStatus(id, expected)` / `awaitUntil(description, condition)`：墙钟超时 +
    `delay(1)`，失败消息带行 id/当前状态/已记录的外部调用。
- 不修改生产代码；把 `SendQueueEngineTest` / `MmsLaneEngineTest` 的本地 fake 收敛到
  夹具后，先跑现有 33 个测试确认零回归。
- 注意：`MmsLaneEngineTest` 的 `FakeChannels` 需要可脚本化 `updateSendingStatus`（QM-05）、
  `sendMms`/`downloadMms`、`deferredCalls`；把它移入夹具时保留这些钩子。建议的
  `ScriptedMmsChannels` 额外暴露 `sendRows`、`downloadRows`、`sendingStatusWrites`、
  `deferredCalls`、`updateSendingStatusResult` 五个可变脚本面。

### Phase 1：P0 风险闭环（1.5–2 天）

顺序（每步红→绿；**2026-11-03 已拍板 Q2-A：先 D7/D10/D9，再 D1/D3/D2**）：

1. **SI-03b（D10，P0）**：`nonSqliteFailure_closesBatchWindow_andNextSyncEnters`。
   制造 `scanBatch` 中的非 SQLite 异常；断言第一次 `sync` 返回 `failed=true`、双水位落盘、
   `isSyncing=false`，且第二次 `sync` 不再在 `startSyncBatch` 处重复抛。先写测试确认当前红
   （窗口泄漏/异常上抛），再按 Q3 落修复：`catch (e: Exception)` + 取消先重抛 +
   `closeBatchWindow()` + 双水位 + `complete()` + 日志。
2. **SI-03（D7）**：`duplicateRemoteUri_settlesAsSyncFailed`。同刻重复远端 uri 触发
   `check` 后按 Q3 统一失败语义结算（`failed=true`、双水位、单飞释放），不再向上抛。
3. **OR-16b（D9，P0）**：`concurrentGetOrCreate_sameThread_createsOneConversation`。
   两个并发协程在 `getExistingConversation` 与插入之间用 gate 制造交错；断言只产生
   一条会话（Q4 修复后）。修复：把 `ReceiveSmsUseCase` / `MmsPlaceholderWriter` /
   `insertSendingSmsRow` 的 get-or-create 段包进 `database.withTransaction`。
4. **QD-01（D1，P1）**：`missingChannels_leavesDownloadRowQueued_withoutSpinning`。
   生产不可达，但修复 1 行；用 `runTest(timeout=10.seconds)` + `finally` 取消引擎 scope。
5. **D3（P1，外部路径）**：`sendMessageToRecipients_explicitSubId_sendsOnThatSubscription`。
   推荐选项 (a)：`SyncConversationOrchestrator.kt:419` 把 `subId` 透传给 `sendMessage` 的
   `requestedSubId`；现有 `sendMessage` 测试全部用 `-1`，不受影响。选项 (b) 会改
   `getOrCreateConversation` 的默认 self，已被 `RoomSyncServiceLoopTest` /
   `RoomConversationRepositoryGetOrCreateTest` 锁定，不推荐。
6. **D2（P1，外部路径）**：`RoomMessageRepositoryTest.sendMessageToRecipients_pokesReturnedSubId`。
   在仓库层捕获**返回值**并 `queuePoke(returnedSubId)`；poke 入参会指向错误的 lane。
   注意：`queuePoke` 当前接的是 `pokeSendAndDownload`（双车道），对新建发送行无害，
   但会多启动一个下载消费协程；若在意，可另加 send-only 注入缝（见 §9-Q5）。
7. **QS-01/02/02b/03**：SMS 重发态与窗口边界。
8. **QM-01/02/03/04/05**：MMS 发送终态五分支。
9. **QT-01/02/03/04/05**：启动自愈完整裁决面。
10. **SO-01/02/03**：Sync 映射（通知态、出向态、SMS 兜底）。

### Phase 2：状态矩阵补齐（2–3 天）

- QS-04…QS-17（窗口基准、队头截断/接力、外部在途、无 self、未知 id、poke 合并、
  poke 不排 WM、enqueueDownload 扳机、请求字段、重发 telephony 丢失、多收件人紧急号、
  跨 sub 账本隔离、成功清零）。
- QM-06…QM-12（重发、通道缺位、protocol=2、effectiveUri、账本清零、SMS/MMS 混排）。
- QD-02…QD-13（manual 终态、账本、退避、串行/并行、无 self、103/105、FIFO、raw_status）。
- QT-06…QT-13（无残骸、sweep、pokeRecoverable、pokePending、启动组合）。
- QX-01…QX-04（8 态深度、双车道互不阻塞、通知序列）。

### Phase 3：Orchestration 写路径与编排语义（3–4 天）

- SO-04…SO-10（MMS 发件人、parts/截断/size/主题、SMS 出向、删除后元数据）。
- OR-03…OR-12（self 解析、无收件人、broadcast 隔离、forceMms、草稿、resend/redownload）。
- OR-13…OR-29（缓存、会话复用、参与者、sanitize、元数据、auto-switch、拉黑、leaving、
  空会话、名称/头像、self-id 门、1:1 反查、telephony uri）。
- OR-30…OR-32（纯模型/编解码/文本工具；纯 JUnit，最快）。

### Phase 4：端到端与启动组合（1–2 天）

**已实施（2026-12-07）**。驱动缝 `OutgoingPipelineDriver`（测试源集,:core:data）+
六条 E2E 在 `OutgoingPipelineE2ETest`,提交 d8897ab6 / a8862d0b / c7957701 /
90608542 / 382cf8a1:

- E2E-01 ✅ `repositorySendSms_engineDrainsToComplete`——行 4 → pokedSubIds →
  processPoke → transport 请求逐字段断言 → 1;telephony 先行(5→1)两次回写;
  snippet/latest_message_id 刷新;队列通知 show→clear。
- E2E-02 ✅ `repositorySendMms_engineMmsLaneCompletes`——仓库 MMS 占位行 uri=null
  (`insertSendingMmsRow` 无 telephony 腿),引擎 dispatchMms 的 telephony 先行跳过
  回写视为成功(旧 :395-403),`sendMms` 派发 → 终态按产出地址回写,box 两次写。
  **曾 @Ignore 登记生产缺陷**(2026-12-07 已修复):`updateSendingStatus` 的
  `uri != null && …` 把 null-uri 首发判 telephony-lost 落 8,与 dispatchMms/
  updateSendingStatus 两处 KDoc 及旧链锚矛盾;MmsLaneEngineTest 的 seed 行全带 uri,
  单测层未暴露,E2E-02 是第一条从仓库发起的真链路。修复 = null-uri/null-box 跳过
  并返回 true(QM-05 的 telephony-lost 腿是 gateway 返回 false 的脚本路径,不受影响);
  解封后 6/6 全绿。
- E2E-03 ✅ `engineDispatch_receiptProcessorSettles`——`beforeSend` 同步采样行 5
  (票面禁挂起闸门:runTest 虚拟时钟会烧穿 withTimeout);三腿独立 seed(status=5,
  retry_start=真实墙钟——结算器窗口用 System.currentTimeMillis,seed 默认 1000 会
  超窗把 7 推成 8):RESULT_OK→1、NO_SERVICE→7+退避扳机、RADIO_OFF→8+无扳机;
  每腿台账清空。
- E2E-04 ✅ `mmsNotification_redownload_downloadLaneCompletes`——**真 ReceiveMmsUseCase**
  (parse→dedup→persist→load→占位全链;fake 仅 PduPersisterBridge/loadMmsRecord 投影/
  UI 读缝,SyncAccess 等静态缝 testOverride 按纪律清理)→101;redownloadMms→102+
  pokedSubIds+通知两面刷新;processPokeDownload(生产 pokeSendAndDownload 下载半边)→
  legacy finalize 一次→100。
- E2E-05 ✅ `startupConvergesMixedResidue`——QT-10 的仓库组合版,新增覆盖:D 由仓库
  sendMessage 真实插入(非 seed)并经 queuePoke 报 subId;显式 restartProcess→
  processPendingMessages→processPoke 顺序;全库无在途残留(一条 SQL 计数)。
- E2E-06 ✅ `syncImport_thenReply_drain`——真 RoomSyncService 导入(100)→ 驱动缝仓库
  回复 4→1;snippet/latest_message_id/按时间戳最新 = 回复。**坑位登记**:
  RoomSyncService 的 ioDispatcher 在本测试形态(同 runTest 挂引擎 Unconfined 消费
  协程)必须传 `Dispatchers.Default`——默认 IO 会在 withTransaction 纯互等挂死
  (60s 无异常;RoomSyncEngineTest 无引擎协程不受影响)。

门禁记录:每批 `:core:data:testDebugUnitTest --tests "*OutgoingPipeline*"` +
`:core:data:detekt` exit 0 才提交;收官全量 `detekt` + `testDebugUnitTest
jacocoUnitTestVerification -PciSkipScreenshotTracks=true` 通过(2026-12-07)。

### Phase 5：P2 外围与极端输入（按需，不阻塞主线）

- FGS 窗口会话（`SendWindowSession` 的 window-open/timeout/start-rejected/stop），
  `RadioRecoveryMonitor` 回调与降级，`QueuePokeWorker` 缺省输入，Sync 16k 扫描上限，
  128 条删除分块，`applyBatch` 事务回滚，`m_size` 极端值。

**2026-12-07 首批落地（提交 8d97a440）**:
- FGS `SendWindowSession` 真实现 → 新建 `SendWindowSessionTest`(5 腿):open 握手前
  block 不执行/确认后透传结果、awaitOpened 超时 block 照跑("尽力窗口")、block 异常
  finally 收窗、tryStartForeground 服务意图入影子队列、异 subId 键控互不放行。
  启动被拒(IllegalStateException)与超时在 withWindow 同义处置,Robolectric 不复现
  系统级 FGS 启动限制,被拒腿经超时腿锁共同语义(测试 KDoc 已登记)。Shadow API:
  stop 观测 = `shadowOf(app).getNextStoppedService()`(ShadowApplication 无
  stoppedShadows 属性——实测踩过)。
- `QueuePokeWorker` 缺省输入 → `QueuePokeWorkerTest` 补 3 腿:空 data →
  DEFAULT_SUB_ID(-1) 走发送钩子;mms_lane 缺省 = 发送车道;钩子未接线仍 success。
- 其余 Phase 5 项已有覆盖/按需:`RadioRecoveryWorkerTest`(既有)、16k 上限
  (`batchProgression_splitsOnUpdateCap`)、applyBatch 回滚(SO-11)、128 分块与
  m_size(sync 路径恒写 0L 无消费方)——后两者登记为"暂无专项",触发条件是消费方出现。

---

## 5. 测试清单（可执行条目）

> "断言"列只写关键可观测项；每条测试仍需在实现时写明 Given/When/Then。
> 所有状态值用字面量（`4/5/6/7/1/8/9/100/101/102/103/104/105/106/107`）+ legacy 注释。

### 5.1 QueueEngine：SMS 发送

| ID | 优先级 | 测试名（建议） | Given / When / Then | 断言 |
|---|---|---|---|---|
| QS-01 | P0 | `retryAttempt_entersResending_preservesRetryStart_thenCompletes` | 行 7，retryStart=1000，transport 闸门 → `poke` | 在途时行 6；gateway 收到 RESENDING；放行后行 1；`retry_start` 仍 1000；账本 0 |
| QS-02 | P0 | `retryableFailureBeyondWindow_failsTerminal_evenWithinBudget` | 行 4，retryStart=now-20min（恰在界，`now-retryStart >= window`），transport FAILED_RETRY → `enqueue` | 行 8、seen=0、无 delayedPoke、transport 0 次（超窗在派发前裁决） |
| QS-02b | P0 | `retryableFailureJustInsideWindow_retries` | 行 4，retryStart=now-20min+1（界内侧 1ms），transport FAILED_RETRY → `enqueue` | 行 7；delayedPoke=`[5s]`；transport 1 次 |
| QS-03 | P0 | `zeroRetryStartSentinel_failsImmediately_withoutTransport` | 行 4，retryStart=0 → `enqueue` | 行 8；transport 0 次 |
| QS-04 | P0 | `windowBoundary_usesRetryStart_notReceived` | 行 A：received 很旧但 retryStart 新；行 B：received 新但 retryStart 旧；同 sub → `enqueue` | A 发送、B 转 8；顺序 `[A]` |
| QS-05 | P0 | `retryableFailure_stopsDrain_andLeavesNextRowQueued` | 两行同 sub；第一行 FAILED_RETRY，第二行 SENT 脚本 → `enqueue` | 第一行 7、第二行 4、transport 只 1 次；再次 `poke` 后两行按序完成 |
| QS-06 | P0 | `terminalFailure_continuesToNextRowImmediately` | 两行；第一行 FAILED_PERMANENT，第二行 SENT → `enqueue` | 第一行 8、第二行 1；transport 顺序 `[first, second]` |
| QS-07 | P0 | `externalInFlightRow_blocksDrain` | 行 5（外部在途）+ 行 4 → `poke` | 行 4 仍 4；transport 0 次 |
| QS-08 | P0 | `missingSelfParticipant_isNoOp` | 行 4，但无对应 sub 的 self 行 → `poke(subId)` | 行仍 4；transport 0；无延迟扳机 |
| QS-09 | P1 | `enqueueUnknownMessage_isNoOp` | `enqueue(999999)` | 无 `pokeNow`、无异常、无 transport |
| QS-10 | P1 | `duplicatePokesDuringInFlight_coalesceToOneSend` | transport 闸门；`enqueue` 后连续 `poke` 多次 | transport 1 次；行最终 1 |
| QS-11 | P1 | `poke_doesNotEnqueueWorkManager` | `poke(subId)` | `nowPokes` 为空；`delayedPokes` 为空 |
| QS-12 | P1 | `enqueueDownload_pokesMmsTriggerOnly` | 行 102 → `enqueueDownload` | `mmsNowPokes=[subId]`；`nowPokes` 为空；`pokeDownload` 不触发任一 trigger |
| QS-13 | P1 | `sendRequest_carriesRecipientTextServiceCenterAndDeliveryReport` | 会话含收件人、文本 part、service center；`deliveryReportsSource=true` → 发送 | 请求的 recipient/text/serviceCenter/subId/deliveryReportRequired 全对 |
| QS-14 | P1 | `telephonyLostOnRetry_failsWithoutTransport` | 行 7；gateway 更新失败 → `poke` | 行 8；transport 0；gateway 只 1 次更新尝试 |
| QS-15 | P1 | `emergencyRecipient_anyOfMultiple_failsAs9` | 会话 2 收件人，其一 "911"；retryable → `enqueue` | 行 9；无 delayedPoke |
| QS-16 | P1 | `successAfterRetry_resetsCounter` | 行 4 → FAILED_RETRY → 7；再 SENT → 1 | 账本 0；行 1 |
| QS-17 | P1 | `perSubRetryCounter_isIsolated` | sub1 失败、sub2 成功 → 两行分别处理 | sub1 账本 1；sub2 账本 0 |
| QS-18 | P2 | `observeQueueDepth_emitsReactiveSequence` | 收集 depth Flow；行 4→1 | 至少看到 1 后 0（若 Room Flow 时序不稳定则降级为 `first()` 断言） |

### 5.2 QueueEngine：MMS 发送

| ID | 优先级 | 测试名（建议） | Given / When / Then | 断言 |
|---|---|---|---|---|
| QM-01 | P0 | `permanentFailure_terminalsWithBoxFailed_andNotifies` | 行 4 MMS；脚本 FAILED_PERMANENT → `enqueue` | 行 8/seen=0；box FAILED；失败通知 1 次；无退避 |
| QM-02 | P0 | `retryableFailureOutsideWindow_terminals` | 行 4 MMS，retryStart 超窗；FAILED_RETRY → `enqueue` | 行 8；无 delayed/mms poke |
| QM-03 | P0 | `retryBudgetExhausted_terminals` | MMS 账本预置 max；FAILED_RETRY 窗口内 → `enqueue` | 行 8；无退避 |
| QM-04 | P0 | `emergencyRecipient_terminalsAs9` | 收件人 911；FAILED_RETRY 窗口内 → `enqueue` | 行 9；无退避 |
| QM-05 | P0 | `telephonyLost_skipsMmsSend` | `updateSendingStatus` 返回 false → `enqueue` | 行 8；`sentRows` 空 |
| QM-06 | P1 | `retryAttempt_entersResending_preservesRetryStart_thenCompletes` | 行 7 MMS；SENT → `poke` | 行 6→1；`retry_start` 不变；box SENT 两次 |
| QM-07 | P1 | `missingChannels_leavesMmsRowQueued_andBlocksSmsBehind` | `mms=null`；行 MMS 4 在前、SMS 4 在后 → `enqueue(mms)` | 两行都仍 4；transport 0；不崩溃 |
| QM-08 | P1 | `notificationProtocol_routesToMmsLane` | 行 protocol=2、status 4；SENT → `enqueue` | `sentRows=[id]`；行 1 |
| QM-09 | P1 | `effectiveTelephonyUri_usedForSettle` | `sendMms` 返回新 uri → `enqueue` | 最后一次 `updateSendingStatus` 的 uri = 新值 |
| QM-10 | P1 | `success_resetsOnlyMmsLedger` | MMS 账本预置 2；SENT → `enqueue`；再发 SMS 成功 | MMS 账本 0；SMS 账本不受影响 |
| QM-11 | P1 | `smsAndMmsInterleaved_dispatchInReceivedOrder` | 同 sub：MMS@1000、SMS@2000 → `enqueue(mms)` | `sentRows` 先 MMS；SMS transport 后到；两行 1 |
| QM-12 | P2 | `rawStatus_landsOnRetryAndTerminal` | 脚本 raw=503/0 | 7 行 raw=503；8 行 raw=0 |
| QM-13 | P2 | `mmsRetryCounterNull_fallsBackToSharedLedger` | `mmsRetryCounter=null`，SMS 账本预置 | MMS 退避读 SMS 账本（兼容缺省） |

### 5.3 QueueEngine：MMS 下载

| ID | 优先级 | 测试名（建议） | Given / When / Then | 断言 |
|---|---|---|---|---|
| QD-01 | P1 | `missingChannels_leavesDownloadRowQueued_withoutSpinning` | `mms=null`；行 104 → `enqueueDownload` | 行仍 104；无派发；测试用 `runTest(timeout=10.seconds)` + `finally` 取消引擎 scope，修复前预期超时红，修复后正常结束 |
| QD-02 | P0 | `manualNoRetry_terminals107_withoutDeferred` | 行 102；NO_RETRY → `enqueueDownload` | 行 107；deferred 空 |
| QD-03 | P0 | `manualManualRetry_terminals106_withoutDeferred` | 行 102；MANUAL_RETRY → `enqueueDownload` | 行 106；deferred 空 |
| QD-04 | P0 | `manualWindowExpired_terminals106_withoutDispatch` | 行 102，retryStart 超窗 | 行 106；`downloadedRows` 空；deferred 空 |
| QD-05 | P1 | `downloadSuccess_resetsMmsLedger` | MMS 账本预置 2；行 104 SENT → `enqueueDownload` | 行 100；账本 0 |
| QD-06 | P1 | `autoRetryBackoff_doublesPerMmsLedger` | 行 104；两次 AUTO_RETRY | 退避 `[5s,10s]`；账本 2 |
| QD-07 | P1 | `sameSubDownloads_areSerial` | 两行 104；第一行 download 闸门 | 第二行在 gate 前不派发；maxConcurrent=1 |
| QD-08 | P1 | `differentSubDownloads_runConcurrently` | 两 sub 各一行 104；双闸门 | maxConcurrent≥2 |
| QD-09 | P1 | `missingSelf_noDispatch` | 无 self 行 → `pokeDownload` | 无派发；行不变 |
| QD-10 | P1 | `pendingDownloadSubIdsIncludes103And105_butPeekSkipsThem` | 行 103/105 → `pokePending` | 不派发、不死循环；行不变（待 heal） |
| QD-11 | P1 | `downloads_pickOldestReceivedFirst` | 两行 104，received 1000/2000 | 派发顺序 `[first, second]` |
| QD-12 | P2 | `rawStatus_landsOnRetryAndTerminal` | 脚本 raw=502 | 104 行 raw=502；106 行 raw=502 |
| QD-13 | P2 | `autoTerminal106_sendsDeferred_manualDoesNot` | 104 MANUAL_RETRY vs 102 MANUAL_RETRY | 前者 deferred 1；后者 0 |

### 5.4 QueueEngine：启动/扳机/通知

| ID | 优先级 | 测试名（建议） | Given / When / Then | 断言 |
|---|---|---|---|---|
| QT-01 | P0 | `healStaleResending_toAwaitingRetry_andPokes` | 行 6 → `healOnStartup` | 行 7；账本 1；`nowPokes=[sub]` |
| QT-02 | P0 | `healStaleWithoutSelf_failsTerminal` | 行 5，self 行缺失（LEFT JOIN subId=null） | 行 8/seen=0；无 poke |
| QT-03 | P0 | `healBudgetBoundary_consumedPerRepairedRow` | max=2，预置 1；同 sub 两行 5 → heal | 第一行 7（账本 2）、第二行 8；poke 1 次 |
| QT-04 | P0 | `nonDefaultSmsApp_failsAllInFlight_andSkipsHeal` | gate=false；4/5/6/7 + 102/104 → heal | 4/5/6/7→8/seen=0；102/104 不变；sweep 1；无 poke |
| QT-05 | P0 | `healDownloadingGate_falseLeaves_trueTerminals` | 103/105；config false → heal；再 config true → heal | false：不变；true：106 |
| QT-06 | P1 | `healNoStaleRows_isNoOp_butSweeps` | 空库 → heal | 无 poke、无账本变化、sweep 1 |
| QT-07 | P1 | `pokeRecoverable_onlyPokesRecoverableSubs` | sub1 行 4、sub2 行 8、sub3 行 102 → `pokeRecoverable` | 钉住 D4 契约：期望 `nowPokes=[1]`（4/7 口径）；当前实现很可能含 3（查询含 102-105）→ 红后按用户裁定改 DAO 或改 KDoc |
| QT-08 | P1 | `pokeRecoverable_multipleRowsSameSub_pokesOnce` | sub1 两行 4 → `pokeRecoverable` | `nowPokes=[1]` |
| QT-09 | P1 | `pokePending_drainsBothLanes` | sub1 行 4 + 行 102；MMS 通道在位 → `pokePending` | SMS 发送 1；download 派发 1 |
| QT-10 | P0 | `startupComposite_healsAndDrainsAllResidue` | 行 5、4、103、104 → heal + pokePending | 5→7→1；4→1；103→106；104→100；通知最终清 |
| QT-11 | P2 | `nonDefaultSmsApp_noRows_noOp` | gate=false，空库 → heal | 无异常、无 poke |
| QT-12 | P2 | `healMmsStaleRows_usesSmsLedgerBudget` | 行 5 MMS；SMS 账本预置 | 账本 +1（登记为保守预算） |

### 5.5 Sync 批次循环与落库

| ID | 优先级 | 测试名（建议） | Given / When / Then | 断言 |
|---|---|---|---|---|
| SI-01 | P0 | `orphanAfterScan_discardsBatch_withoutWatermark` | 首次 `querySmsInWindow` 的 `beforeQuery` 中：`isBatchDirty(0)`（消费批次窗）+ `startSyncBatch(999)`；远端有行 → `sync` | `orphaned=true`；无新行；双水位不变；`isSyncing=false` |
| SI-02 | P0 | `cancellation_releasesSingleFlight_andKeepsWatermark` | 扫描闸门挂起；取消 job | `isSyncing=false`；水位不变；再 `sync` 成功 |
| SI-03 | P0 | `duplicateRemoteUri_settlesAsSyncFailed` | 同刻组两条同 uri 远端 → `sync` | 按 Q3 统一失败：`failed=true`、双水位落盘、`isSyncing=false`；不上抛 |
| SI-03b | P0 | `nonSqliteFailure_closesBatchWindow_andNextSyncEnters` | 制造 `scanBatch` 非 SQLite 异常 → 第一次 `sync`；再第二次 `sync` | 第一次：`failed=true`、双水位、`isSyncing=false`；第二次不再在 `startSyncBatch` 重复抛 |
| SI-04 | P1 | `firstIncremental_noWatermark_behavesAsFull` | lastSync=-1；`sync(full=false)` | 导入行；双水位都推进 |
| SI-05 | P1 | `observeInitialSyncPending_trueThenFalse` | 收集 Flow；首次 sync | true → false |
| SI-06 | P1 | `countQueryFailure_treatedAsSynchronized` | `countSmsInWindow` 抛异常；远端有行 | 同步完成、无无限批 |
| SI-07 | P1 | `duplicateLocalRows_sameTimestamp_deletedOnce` | 本地两行同 uri/ts；远端一条同 uri | 删 1、留 1；无新增 |
| SI-08 | P1 | `sameTimestampGroup_mixedLocalRemote` | 本地 2（含重复）+ 远端 2（含匹配） | 增删精确匹配组语义 |
| SI-08b | P1 | `sameTimestampSmsAndMms_smsFirst_bothImported` | 远端同 date 的 SMS+MMS，uri 不同 → sync | 归并顺序 SMS 先；两条都新增；无删除 |
| SO-01 | P0 | `mmsNotification_importsAs101Protocol2` | 远端 MMS m_type=130、msg_box=1 → sync | protocol=2；status=101；raw=responseStatus（`bugleStatus >= 100` 分支，见 `RoomSyncService.storeMms`） |
| SO-02 | P0 | `mmsOutgoing_mapsBoxToStatus` | msg_box=4/2/5 → sync | 8/1/1；raw=retrieveStatus（`bugleStatus < 100` 分支） |
| SO-03 | P0 | `smsMissingBodyAndAddress_fallbacks` | body=null、address="" → sync | text part ""；sender=unknown sender |
| SO-04 | P1 | `mmsGroupNoAddr_usesUnknownSender` | 线程多收件人、addr 空 → sync | sender=UNKNOWN_SENDER |
| SO-05 | P1 | `mmsOneToOne_senderIsThreadRecipient_notAddr` | 线程 1 收件人；addr 表有别的地址 | sender=收件人；addr 查询未调用 |
| SO-06 | P1 | `mmsParts_filterTypes_truncateText_andFillEmpty` | 2500 字 text/plain + image + smil + 空 part 集 | text 截 2000；image 保留；smil 跳过；空集补 empty part |
| SO-07 | P1 | `mmsSize_prefersMessageSize_elseContentLength` | m_size>0；m_size=0 含主题+文本 | 分别等于给定值/字节和 |
| SO-08 | P1 | `mmsSubject_decodesByCharset` | ISO-8859-1 存储 + sub_cs=106 | 解码后的字符串 |
| SO-09 | P1 | `smsOutgoing_usesSelfAsSender_andSentTimestamp` | type=SENT、date_sent 非空 | sender_id=self_id；sent_timestamp=date_sent |
| SO-10 | P1 | `deleteWithRemainingRows_refreshesConversationMetadata` | 会话两行；远端只剩一行 → sync | latest/snippet/sort 指向剩余行 |
| SO-11 | P2 | `applyBatchFailure_rollsBackWholeBatch` | 注入 part 插入失败 | 无半批行/会话 |
| SO-12 | P2 | `deleteChunksAt128` | 129 条本地独有 → sync | 全删；分块不报错 |

### 5.6 Orchestrator 写路径

| ID | 优先级 | 测试名（建议） | Given / When / Then | 断言 |
|---|---|---|---|---|
| OR-01 | P1 | `repositorySendMessageToRecipients_pokesReturnedSubId` | 仓库 + 假 `queuePoke`；收件人串 → `sendMessageToRecipients` | `queuePoke` 收到**返回的** subId；行 4 存在（仅外部路径，应用内不经过） |
| OR-01b | P1 | `repositorySendMessage_pokesReturnedSubId` | 仓库 + 假 `queuePoke`；`sendMessage` 正常路径 | `queuePoke` 收到 subId；行 4 存在（防止未来回归） |
| OR-02 | P1 | `sendMessageToRecipients_explicitSubId_sendsOnThatSubscription` | 系统默认 1、请求 2 → 发送 | 行 self_id 的 sub=2（仅外部路径；D3 红测试） |
| OR-03 | P0 | `sendMessage_selfResolution_branches` | 四种分支（显式/未绑定/会话缺失/已绑定） | 分别 2 / 系统默认 / null / 2 |
| OR-04 | P0 | `sendMessage_noRecipients_returnsNull` | 会话无参与者 → 发送 | 返回 null；无行 |
| OR-05 | P0 | `broadcastRecipientFailure_isolated` | 第 1 个收件人 thread 抛 IAE；第 2 个成功 | 镜像行 1；发送行 1；不中断 |
| OR-06 | P0 | `forceMms_emptySubject_writesPlaceholderAndDraft` | forceMms=true、subject=null → 发送 | protocol=1；status 4；时间戳取整；show_draft=1 |
| OR-07 | P0 | `writeDraft_writeAndClear` | 会话存在/不存在；body 非空/空 | 状态 3；清行/列；received=now；seen/read=0 |
| OR-08 | P1 | `writeDraft_orphanAttachmentsDestroyed` | 旧草稿有附件 uri | 回调收到 uri；旧草稿删除 |
| OR-09 | P1 | `deleteMessage_missingRow_noOp` | 不存在的 id → 删除 | 无异常；无 telephony 删 |
| OR-10 | P1 | `resendMms_roundsTimestamp_andReturnsSubId` | 状态 8 MMS → resend | 状态 4；retry_start 秒取整；返回 subId |
| OR-11 | P1 | `resendStatus9_notResendable` | 状态 9 → resend | 返回 null；状态不变 |
| OR-12 | P1 | `redownloadGates` | 101/106/100/107 + 次用户 | 仅 101/106 且非次用户 → 102；返回 subId |
| OR-13 | P1 | `getOrCreateConversation_cachesThreadAndRecipients` | 同 thread 两次；clearCache 后第三次 | gateway 调用 1/2 次；会话 id 相同 |
| OR-14 | P1 | `getThreadRecipients_unknownFallbackNotCached` | gateway 空两次 | 两次调用；均返回 unknown sender |
| OR-15 | P1 | `existingConversationByThread_reused` | 预置 sms_thread_id 会话 | 返回既有 id；不新建 |
| OR-16 | P1 | `duplicateThreadConversations_throw` | 两条同 sms_thread_id | `IllegalStateException`（锁当前防护） |
| OR-16b | P0 | `concurrentGetOrCreate_sameThread_createsOneConversation` | 两协程在 get-or-create 的 check/insert 之间用 gate 交错 | 只产生一条会话（Q4 事务修复后）；无后续 ISE |
| OR-17 | P1 | `participantInitializer_onlyForUnresolvedContactId` | contactId=-1 / 已解析 | 前者调用 1 次；后者 0 次 |
| OR-18 | P1 | `participantGetOrCreate_selfAndOther` | self/other 各两次 | 幂等；键正确；缓存命中 |
| OR-19 | P1 | `sanitizeRecipients_dedupeRemoveSelfKeepAllSelf` | 重复/含 self/全 self | 去重；群发去 self；全 self 保留 |
| OR-20 | P1 | `metadataRefresh_snippetPreviewSubject` | 多文本 part + 图像/音频/vcard | lineSeparator 拼接；首个可预览；subject |
| OR-21 | P1 | `metadataAutoSwitch_dbBranches` | 入向 + 活跃 self / slot=-1 / self 缺失 | 切换 / 不写 / 不切 |
| OR-22 | P1 | `metadataBlockedSender_keepsArchive` | 最新消息 sender blocked、keepArchived=false | archive_status=1 |
| OR-23 | P1 | `maybeRefresh_unchanged_doesNotWrite` | latest_message_id 已匹配，archive=1 | 不刷新；archive 仍 1 |
| OR-24 | P1 | `maybeRefreshForLeavingMessage_equalityGate` | latest==leaving / 不等 / id<0 | 刷新 / 不刷 / 刷 |
| OR-25 | P1 | `deleteConversationIfEmpty_draftOnly` | 仅草稿 / 有非草稿 | 删 / 留 |
| OR-26 | P1 | `updateConversationNameAvatar_variants` | 单人照片/tile、群发、>4 人 | 名称；icon photo/tile/g ≤4 |
| OR-27 | P1 | `updateConversationSelfId_slotGate` | slot=-1 / 0 | false 不写 / true 写 |
| OR-28 | P1 | `conversationFromOtherParticipantDestination_onlyOneToOne` | 1:1 / 群发 / 无行 | id / null / null |
| OR-29 | P1 | `conversationTelephonyMessageUris_skipsNull` | 三条含 NULL | 返回非空两条 |
| OR-30 | P1 | `syncParticipant_valueSemantics` | unknown sender、fromRow、displayName | 列裁剪；往返；回退 |
| OR-31 | P1 | `syncPhoneCodec_rules` | SIM/系统国别、短号、负值、Unicode、email | E164/原串/NATIONAL/INTERNATIONAL/-1/数字替换/地址提取 |
| OR-32 | P1 | `syncMessageText_joinAndPreviewable` | 多 part、uri part、空串、各 contentType | 拼接；跳过附件/空；预览类型集 |

### 5.7 端到端

| ID | 优先级 | 测试名（建议） | Given / When / Then | 断言 | 状态（2026-12-07） |
|---|---|---|---|---|---|
| E2E-01 | P0 | `repositorySendSms_engineDrainsToComplete` | 真 orchestrator + 真 Room + 引擎；`sendMessage` | 行 4；`queuePoke` 的 subId 驱动后 transport 收到正确请求；行 1；会话 snippet 更新 | ✅ |
| E2E-02 | P0 | `repositorySendMms_engineMmsLaneCompletes` | `forceMms=true` + 假 MMS 通道 | 占位 4→`sendMms`→1；box 写两次 | ✅(2026-12-07 updateSendingStatus null-uri 缺陷修复后解封) |
| E2E-03 | P0 | `engineDispatch_receiptProcessorSettles` | 引擎发到 5；`SendReceiptProcessor` 收齐回执 | 行 1/7/8；台账清空；退避扳机符合结局 | ✅ |
| E2E-04 | P0 | `mmsNotification_redownload_downloadLaneCompletes` | 接收用例写 101；`redownloadMms` → 102；下载成功 | 行 100；legacy finalize 1；通知刷新 | ✅ |
| E2E-05 | P0 | `startupConvergesMixedResidue` | 同 QT-10，但经仓库/引擎组合 | 所有行终态正确；无挂起 | ✅ |
| E2E-06 | P1 | `syncImport_thenReply_drain` | sync 导入远端 SMS（100）；仓库回复 | 新行 4→1；会话最新消息正确 | ✅ |

---

## 6. Fixtures 与确定性纪律

1. **DB**：每测试独立文件 `BugleDatabase.create(context, "q-${System.nanoTime()}")`，
   `@After` 关闭；测试名短（Windows MAX_PATH，见项目记忆）。
2. **协程**：引擎 scope = `testScope.backgroundScope + UnconfinedTestDispatcher(testScheduler)`；
   测试结束自动取消，防消费协程泄漏。Room 查询走真实执行器，等待用**墙钟**
   `awaitUntil(10_000) { ... }` + `delay(1)`；不能用 `runTest` 虚拟时间等 Room。
3. **时间**：队列用 `FakeClock` 注入；Sync 用 `MutableClock`。禁止用
   `System.currentTimeMillis()` 做窗口断言；回执处理器内部真实时钟只用于相对断言。
4. **Fakes 只在系统边界**：`SmsTransport`、`MmsTransport`/`MmsEngineChannels` 的协议段、
   `TelephonySmsGateway`、`QueueTrigger`、`QueueNotifier`、`FgsWindow/WindowSession`、
   `SubscriptionCatalog`、`QueueRetryCounter`、`EngineClock`。**不 fake**
   `SendQueueEngine`、`RoomSyncService`、`SyncConversationOrchestrator` 内部。
5. **MMS 通道**：引擎级测试用 `ScriptedMmsChannels`（继承 `MmsEngineChannels`，覆写
   `sendMms/downloadMms/updateSendingStatus/onDownloadSettledFailure/sendDeferredNotifyResp`），
   不跑 PDU；协议细节由 `MmsEngineChannelsTest` 负责。
6. **断言风格**：
   - 状态值用字面量 + legacy 注释（`4 // YET_TO_SEND`）；
   - 失败消息带上下文：`"row $id expected 7 but was ${statusOf(id)}; transport=${requests}"`；
   - 不调用 `MessageState.X.toLegacyValue()` 生成期望值（避免同义反复）；
   - 对顺序断言用精确列表；对并发断言用 `maxConcurrent` 不等式，不写"恰好 N 次调度"。
7. **反脆弱等待**：不要 `Thread.sleep(300)` 等异步；统一 `awaitUntil`。现有
   `pokeRecoverable_drainsRecoverableRows...` 的 `Thread.sleep(300)` 应随夹具迁移改为
   条件等待（无 self 行时 `pendingSubIds` 返回空，可直接等 `pokes.isEmpty()` 稳定）。
8. **超时保护**：可能死循环的测试（QD-01）用 `runTest(timeout = 10.seconds)` 包住，并在
   `finally` 取消引擎 scope；失败时先看是否卡在引擎 scope，再修生产代码。JUnit
   `@Test(timeout=…)` 只作兜底（它中断测试线程，但不会替引擎 scope 做结构化取消）。

---

## 7. TDD 执行协议与门禁

1. **一条切片一个循环**：写一条测试 → 只跑该测试（`--tests`）→ 红 → 最小修改 →
   绿 → 跑该模块测试 → 提交。禁止先批量写 10 条测试再实现。
2. **红必须是"行为红"**：断言失败/超时，而不是编译错误或 setup 崩溃。若测试因夹具
   问题红，先修夹具再继续。
3. **既有行为测试**：如果写出的测试直接绿，说明它是特征锁定（characterization）；
   记录"已由现有实现满足"，不为了制造红而改生产代码。
4. **每条提交范围**：一个切片或一组同族切片；提交信息写清"测试覆盖 + 修复/锁定"。
5. **门禁**：
   - 每阶段末：`./gradlew :core:data:test`（必要时加 `:core:domain:test`）；
   - 全量前：`./gradlew --stop` + 清理 Windows 文件锁（AGENTS.md Gotcha 6）；
   - 真机冒烟只在 Phase 1/3 结束后做（发送、快捷回复、双卡、MMS 下载）。
6. **不并行跑同一模块的 Robolectric 测试**：Room 临时文件 + Windows 锁会互相踩。

---

## 8. 验收标准

1. **状态转移覆盖**：§3 矩阵中每一行至少一个测试；不可达/legacy 行为明确标注"不测"
   并给出理由。
2. **公开面覆盖**：
   - `QueueEngine` 的 8 个方法各有至少 1 条直接测试；
   - `SyncService` 的 12 个方法（含 `isSyncing` 两个重载）各有至少 1 条直接测试；
   - `MessageRepository` 6 个方法、`ConversationRepository` 写族各有至少 1 条测试。
3. **风险闭环**：D1–D3 有红测试 + 修复 + 绿；D4–D8 有测试锁定或明确决策记录。
4. **确定性**：新增测试不依赖真实墙钟窗口、不依赖执行顺序、不 sleep 等异步；
   单模块全量测试连续跑 3 次稳定绿。
5. **可读性**：测试名描述行为（what），不描述私有方法（how）；失败消息能定位行/状态/
   外部调用。
6. **不引入实现耦合**：不 mock 被测量自身的协作者；不断言 private 方法；不通过
   "查询另一个内部表"替代公开接口（DB 状态是队列契约，例外已声明）。

---

## 9. 风险、决策点与工作量

### 风险

| 风险 | 缓解 |
|---|---|
| QD-01 修复前测试挂死 | `runTest(timeout)` + `finally` 取消引擎 scope；先修 `dispatchDownload` 返回值 |
| D2/D3 修复改变发送语义 | 先红测试 + 用户确认修复方案；D3 有 (a)/(b) 两个选项 |
| Sync orphan 预检分支不可达 | 只测 post-scan orphan；预检分支用 `isSyncing` 状态测试覆盖，文档登记"无公开注入点" |
| Robolectric + Room 真实执行器导致偶发超时 | 统一 `awaitUntil` 10s；失败信息带上下文；CI 重跑一次确认是否真红 |
| MMS 测试与 `db.close()` 竞态 | 引擎 scope 用 `backgroundScope`；MMS fake 不启真实 BackgroundWork（沿用 MmsLaneEngineTest 纪律） |
| 测试套件变慢 | P2 重负载（16k/128 分块）单独标签或夜跑；主套件只保留 P0/P1 |

### 决策记录（2026-11-03，全部按推荐拍板）

| # | 决策 | 结论 |
|---|---|---|
| Q1 | “Orchestration 引擎”范围 | `RoomSyncService` + `SyncConversationOrchestrator` + 接收侧 `ReceiveSmsUseCase`/`MmsPlaceholderWriter` 的落库交接；`MmsEngineChannels` 协议细节复用现有测试，不重测 |
| Q2 | Phase 1 优先级 | **重排**：D7/D10/D9 为 P0 先修；D1/D2/D3 降为 P1 |
| Q3 | D10 失败语义 | **转 `SyncResult.failed`**：非取消异常统一 `closeBatchWindow()` + 双水位 + `complete()`，返回 `failed=true`；更新 `SyncService.failed` 文档从“仅 SQLiteException”扩为“扫描/落库失败”；加日志（`RingLog`/`Log`），`SyncResult` 不加 cause 字段 |
| Q4 | D9 会话双行竞态 | **事务化 get-or-create**：`getOrCreateConversationFromRecipient` 改为 `suspend` + 内部 `database.withTransaction`（覆盖接收前置与广播扇出）；`MmsPlaceholderWriter` 的直调 `getOrCreateConversation` 单独包事务；不引 unique 索引/迁移 |
| Q5 | D1/D2/D3 | **D1 顺手修**（`dispatchDownload` 在 `channels == null` 时 `return false`）；**D3 先修**（`sendMessageToRecipients` 把 `subId` 透传为 `requestedSubId`）；**D2 后修**（仓库层 `queuePoke(returnedSubId)`） |
| Q6 | D4 `pokeRecoverable` 契约 | **新增独立 DAO 查询 `recoverableSubIds()` 只查 4/7**；`pendingSubIds` 保持启动 drain 的 4-7 + 102-105 口径 |
| Q7 | Phase 0 夹具 | **新夹具只服务新测试**；现有 33 条引擎测试不迁移，旧 fake 收敛留独立重构提交 |
| Q8 | D11 `EXTRA_SELF_ID` | **本轮只登记**，不改代码；若后续做外部路径再评估 |
| Q9 | 本轮交付 | **只交付方案 + 决策记录，不写测试**；P2 默认后置；用户确认后从 Phase 0–1 开始 |

> 实现细节登记（Phase 1 执行时按此落地，不再单独提问）：
> - Q3：`RoomSyncService.runBatchLoop` 的 `catch (_: SQLiteException)` 扩为
>   `catch (e: Exception)`，`CancellationException` 先重抛；catch 体保留
>   `closeBatchWindow()` + 双水位 + `complete()`，返回 `failed=true`，并记
>   `RingLog.log("SYNC", ...)`。
> - Q4：`getOrCreateConversationFromRecipient` 与三参 `getOrCreateConversation` 都在
>   方法内 `database.withTransaction`（只包 check-then-insert）；recipient 查询
>   （ContentResolver provider I/O）在事务外，`MmsPlaceholderWriter` 不再外层包事务。
>   telephony 调用（`insertSentMessage` / `insertInbox`）保持在事务外，避免长事务持锁。
> - Q5-D3：只改 `SyncConversationOrchestrator.kt` 的 `sendMessageToRecipients`
>   末行 `requestedSubId = subId`；不动 `getOrCreateConversation` 的默认 self
>   （D8 legacy 语义保留）。
> - Q5-D2：`RoomMessageRepository.sendMessageToRecipients` 捕获返回值；null 不 poke；
>   保留现有 `MessageRepository` 接口签名（`Unit`），不改五个测试 fake。
> - Q6：新 DAO 查询命名 `recoverableSubIds()`，扫描面 `message_status IN (4,7)`；
>   `pokeRecoverable` 改用它，`pokePending` 继续用 `pendingSubIds()`。

### 估算

| 阶段 | 内容 | 估算 |
|---|---|---:|
| Phase 0 | 夹具收敛 + 既有 33 测试护栏 | 0.5 天 |
| Phase 1 | P0/P1 风险闭环（D7/D10/D9 + D1/D2/D3 + 核心终态/启动/Sync） | 1.5–2 天 |
| Phase 2 | QueueEngine 状态矩阵补齐 | 2–3 天 |
| Phase 3 | Orchestration 写路径/编排语义 | 3–4 天 |
| Phase 4 | 端到端 | 1–2 天 |
| Phase 5 | P2 外围 | 按需 |

> 建议先只批准 Phase 0–1；Phase 1 绿后再确认是否继续 Phase 2–4。

---

## 10. 附录：与现有文档的锚点

- `core/domain/.../QueueEngine.kt`：状态机 KDoc、`QueueEngineLimits`、`QueueEngineConfig`。
- `core/data/.../queue/SendQueueEngine.kt`：`drain/dispatch/dispatchMms/dispatchDownload/healNow`。
- `core/data/.../queue/SendSettler.kt`：SMS 结算幂等与失败裁决。
- `core/data/.../queue/SendReceiptProcessor.kt`：回执聚合/结算。
- `core/data/.../RoomSyncService.kt`：批次循环/扫描/落库。
- `core/data/.../sync/SyncConversationOrchestrator.kt`：会话/参与者/发送/草稿/元数据/头像。
- `core/data/.../RoomMessageRepository.kt`：仓库扳机契约（D2）。
- `docs/tickets/s11-send-reliability-notifications.md`、`s9-write-paths.md`、
  `s12-legacy-db-closeout.md`：本方案各语义的 legacy 锚点。
- `AGENTS.md` Gotcha 6/7/8：Windows 文件锁、token provenance、SubcomposeLayout（本方案不涉 UI）。

---

## 11. 实施记录（2026-11-03，Phase 0–1）

**生产修复**

| ID | 文件 | 变更 |
|---|---|---|
| D10/D7 | `RoomSyncService.kt`、`SyncService.kt` | `runBatchLoop` 的 catch 从 `SQLiteException` 扩为 `Exception`（取消先重抛），统一 `closeBatchWindow` + 双水位 + `complete` + `RingLog`；`SyncResult.failed` 文档扩为“扫描/落库失败” |
| D9 | `SyncConversationOrchestrator.kt`、`ReceiveSmsUseCase.kt`、`MmsPlaceholderWriter.kt` | `getOrCreateConversationFromRecipient` 改为 `suspend` + 方法内事务；占位链的 `getOrCreateConversation` 包事务 |
| D1 | `SendQueueEngine.kt` | `dispatchDownload` 在 `mms == null` 时 `return false`，终止下载排水自旋 |
| D3 | `SyncConversationOrchestrator.kt` | `sendMessageToRecipients` 末行 `requestedSubId = subId` |
| D2 | `RoomMessageRepository.kt` | 捕获编排器返回的 subId 并 `queuePoke(returnedSubId)` |
| D4 | `QueueDao.kt`、`SendQueueEngine.kt` | 新增 `recoverableSubIds()`（4/7）；`pokeRecoverable` 改用它，`pendingSubIds` 口径不变 |

**新增测试（34 条，全部经 `:core:data:testDebugUnitTest` 绿）**

| 测试类 | 条数 | 覆盖 |
|---|---:|---|
| `SendQueueLaneStateTest` | 11 | QS-01/02/02b/03/04/05/06/07/08/14/16 |
| `MmsSendLaneStateTest` | 6 | QM-01/02/03/04/05/06 |
| `QueueStartupHealTest` | 5 | QT-01/02/03/04/05 |
| `QueueTriggerContractTest` | 3 | D4 扫描口径 + download-only 订阅不被唤醒 |
| `MmsDownloadLaneStateTest` | 1 | D1 自旋 |
| `RoomSyncFailureTest` | 2 | D10 / D7 |
| `RoomSyncMappingTest` | 3 | SO-01/02/03 |
| `SyncConversationConcurrencyTest` | 1 | D9 并发双行 |
| `SyncConversationOrchestratorSendTest` | 1 | D3 显式 subId |
| `RoomMessageRepositoryTest` | 1 | D2 poke 返回值 |
| `QueueEngineFixture.kt` | — | Phase 0 共享夹具（新测试专用，旧 33 条引擎测试未迁移） |

**验证**

- `:core:data:testDebugUnitTest` 全量绿（含既有 222 条）；`:app:testDebugUnitTest` 绿。
- D9/D3 做了“临时回退 → 红 → 恢复 → 绿”的红验证；D1 以通知刷新事件做了红验证；
  D10/D7 以失败结果与窗口关闭断言覆盖；D4 增补 `pokeRecoverable` 的引擎侧观测试
  （download-only 订阅不得被唤醒）。
- 待办：commit；Phase 2–4 未动（按 Q9-A 本轮只到 Phase 1）。
