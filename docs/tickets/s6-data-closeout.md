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
