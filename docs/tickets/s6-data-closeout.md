# S6 票面:数据收口(2026-10-03)

目标:旧栈在 bugle_db 上的**全部活跃写路径**清零,S7b 删除后对账/收发不再有任何 legacy 依赖。
范围 = 用户拍板的"宽数据收口"四件 + D1 增量。前置依赖:无。
**本票为上会话评估的"S6'"(sync orchestration port,票据从未落盘)的正式超集**,并按
2026-10-03 拍板扩入接收落库事务自持、auto-switch Self 下沉、送达报告收口。

## 任务分解

**C1 Sync 特征测试扩充(先行,裁判就位)**
扩 `SyncManagerCharacterizationTest`(现仅基础链):删除收敛(系统侧删信 → bugle 行清除)、
脏窗口重扫(`isBatchDirty`)、全量同步节流(`delayUntilFullSync`)、首启历史批量、
重复插入幂等、`onNewMessageInserted` 水位推进。每条锚定旧码行号。

**C2 RoomSyncService.applyBatch 完整移植**
现状态机/批次扫描已完整(`RoomSyncService.kt`,Mutex 单飞),`applyBatch` 是占位。
逐条对齐 `SyncMessagesAction`/`SyncMessageBatch`:getOrCreateConversation(含 threadId)、
participant get-or-create、消息+parts 插入、conversation 去规范化元数据刷新
(`updateConversationMetadataInTransaction` 的 sync 分支)。PDU 落镜像侧走既有
`PduPersisterBridge`。`DataModule` 补 `SyncService @Provides`。

**C3 Sync 链切换与删除**
`DataModelImpl.onApplicationCreated:221`(immediateSync)与 `onActivityResume`
(updateSyncObserver)改道新 SyncService;确认无人引用后删 `SyncManager`/
`SyncMessagesAction`/`SyncCursorPair`/`SyncMessageBatch` 残体。

**C4 接收落库事务自持 + auto-switch Self 下沉**
`ReceiveSmsUseCase`/`ReceiveMmsUseCase` 内的 `LegacySmsReceiveModule.*InTransaction`
委托改为新栈 DAO 事务:participant get-or-create、会话 get-or-create、消息+parts 插入、
conversation 元数据重算,**双写时序保持特征测试锁定不动**。
auto-switch Self 抽为 domain 纯函数(输入:incoming subId / 会话当前 self / 活动订阅集,
输出:是否切换)——`core:domain` 单测;这是该语义最后一次建模机会窗口(KDoc 已登记)。

**C5 ParticipantRefresh 移植**
联系人变更观察 → 新栈批量刷新(姓名/头像/拉黑态);self 行刷新
(`refreshSelfParticipants`);`DefaultSmsSubscriptionChangeReceiver` 与
`OnSubscriptionsChangedListener` 接新栈。**SIM 热插拔实时刷新非缺口**:先前已分析结案
——legacy `OnSubscriptionsChangedListener → refreshSelfParticipants` 经写监听桥驱动
Room Flow,SIM chips 实时更新已在工作;本任务把它**移植为新栈实现**并以真机插拔卡验证。

**C6 送达报告收口**
每卡 `delivery_reports` 偏好 → SettingsRepository → `SmsSendRequest.deliveryReportRequired`
(现恒 false,引擎不读偏好);`PlatformSmsTransport` 的 DELIVERED 回执由新处理器消费
(对齐 `ProcessDeliveryReportAction` + `MmsUtils.getSmsMessageFromDeliveryReport` 的
CDMA 3gpp2 状态归一化)→ `TelephonySmsGatewayImpl.updateSmsDeliveryStatus`(已就绪)
+ bugle 状态推进 DELIVERED。特征测试锚定归一化表。
*注:本项推翻 PlatformSmsTransport.kt:110 "回执消费归删除票"的旧计划(S6 收口拍板)。*

**D1 增量**:调试页环境区加 Sync 状态(水位时间戳/isSyncing/lastFullSync)。

## 刻意不做
PDU 纯 Kotlin 重写(既定不做);通知 Kotlin 重写(S4 已收口)。

## 验收
全仓 `gradlew test` 绿(C1 新增 + 既有 289 条零改);
**真机清单**:首启历史同步(D1 水位可见);系统短信应用删一条 → 收敛;换 SIM → 参与者/self
即时刷新;开启送达报告 → 对端确认后消息状态 SENT→DELIVERED;收发回归(发送/接收/重试)。

## C2 实施勘记(2026-10-03,实施中回写)

**1. 发现 X4 备胎的数据丢失隐患(本票修复)**:`SyncDao` 本地过滤 `sms_message_uri
NOT NULL` 在旧库同时命中 SMS 与 MMS 行(MMS 也存 `content://mms/N` 到该列,
DatabaseMessages.MmsMessage.load :364 → MessageData.smsMessageUri),而 X4 远端只查 SMS
→ 接线后首个增量同步会把全部本地 MMS 行判"本地独有"删除。C2 必须含 MMS 合并扫描
(远端 = SMS∪MMS 按 date DESC 归并,SyncCursorPair.RemoteCursorsIterator 同型)。
**2. 旧本地投影只取 5 列**(_id, received_timestamp, sms_message_uri, protocol,
conversation_id;SyncCursorPair.java:337-350)——同时间戳组按 uri 判等,跨协议无碰撞。
**3. applyBatch 完整编排 = 移植 SyncMessageBatch + 其依赖的 BugleDatabaseOperations 编排**
(Kotlin + Room DAO,供 C4 接收路径复用):getOrCreateConversation(threadId→recipients→
participants→找 sms_thread_id→建会话含 default self);getOrCreateParticipant(缓存键:
SELF(subId) 或 normalized_destination;self 按 sub_id 查、他人按 normalized+sub_id(-2) 查);
createConversation 列组(:353-362);deleteConversationIfEmpty(非草稿 LIMIT 1);
refreshConversationMetadata(最新非草稿消息→snippet/preview/sort/auto-switch);
auto-switch 规则(:603-645):仅入向、message self 活跃(slot≠-1)、subId≠-1、
与会话有效 subId 不同才切。**登记差异**:创建参与者时的内联联系人刷新
(ParticipantRefresh.refreshParticipant)延后到 C5 的刷新机制;auto-switch 后的
UI 广播省略(现代 UI 走 Room Flow 自动刷新)。
**4. MMS 列名陷阱**:Telephony.Mms.SUBJECT_CHARSET = **sub_cs**(非 sub_charset)——
FakeTelephonyProvider 建表曾踩坑,网关实现注意。
**5. 测试策略**:C1 的 SyncLoop 场景在 :core:data 用 RoomSyncService.sync() 复刻
(DataStore 水位 + 行级断言);FakeTelephonyProvider 复制一份到 :core:data 测试源集。
