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

## C2 完成回写(2026-10-03,实施完成)

**落地清单**:domain 网关 MMS 读面 5 方法(queryMmsInWindow/countMmsInWindow/queryMmsParts/
queryMmsSenderAddress/getRecipientsByThread,TelephonySmsGateway.kt + Impl);
`sync/SyncConversationOrchestrator.kt`(ThreadInfoCache 等价物 + 参与者/会话 get-or-create +
删空会话 + maybeRefresh 元数据 + auto-switch,行号锚点齐);`sync/SyncMmsText.kt`
(CharacterSets 表 + getDecodedString/getStringBytes 移植);RoomSyncService 扫描改 SMS+MMS
按 date DESC 归并(RemoteCursorsIterator 的 `>=` 同刻 SMS 优先)、isWindowSynchronized 远端
计数 = SMS+MMS、applyBatch 全编排(SyncMessageBatch 顺序:①SMS ②MMS ③删会话记账 ④分批
128 删 ⑤updateConversations);SyncResult 增 mmsAdded;MessageEntity 的 mms_expiry/
sms_message_size 改 Long(旧 bindLong 全值,INTEGER 亲和 schema 不变);DataModule 补
SyncService @Provides(orchestratorFactory 注入 SubscriptionManager SIM 国别源)。

**登记差异(旧行号 → 新位置 → 原因)**:
1. 参与者创建的内联联系人刷新(BugleDatabaseOperations.java:1599-1602)→ 不做 → C5 刷新
   机制接管(票面勘记 3 拍板)。
2. auto-switch 后 UI 广播(:553-554)→ 不做 → 现代 UI 走 Room Flow(勘记 3)。
3. 会话名更新后 Widget 广播(:803-804)→ 不做 → S4 已由 Glance 接管。
4. ThreadInfoCache 的 customization(库升级恢复归档,SyncMessageBatch.java:147-148)→ 恒无
   → 现代栈无该恢复面;归档恢复经 keepArchived=isArchived(cache) 保留等价路径。
5. telephony sub_id 的负值→默认订阅映射(getEffectiveIncomingSubIdFromSystem,
   PhoneUtils.java:252-263;SmsMessage.load:160/MmsMessage.load:365 应用)→ 原始透传
   (与 X4 已锁定的 SMS 读面一致;单卡/默认场景等价,真机差异随订阅面票处理)。
6. MMS 文本部件从文件取文(DatabaseMessages.MmsPart.loadText :619-647 开流读 data)与
   消息尺寸的文件部件计入 → 不做(text 列嵌入值;部件 text 列为空的文本部件按空处理,
   差异对 text/plain 主流路径无影响)。
7. rethrowSQLiteConstraintExceptionWithDetails(SyncMessageBatch.java:281-317,b/18375758
   诊断)→ 不移植(诊断性增强,FK 约束由 Room 侧真正启用,x1-report)。
8. getOrCreateParticipant 的 run 级缓存替代旧进程级 sNormalizedPhoneNumberToParticipantIdCache
   (只读语义下行为等价)。
9. MMS 落库 rawStatus 按 MmsUtils.java:1514-1515 的旧实现原样(出向取 retr_st/入向取
   resp_st,与其 KDoc 相反)——1:1 复刻,是否"修正"归后续收口票。

**测试**:core:data 新增 RoomSyncServiceLoopTest(C1 六场景 + MMS 全编排/列断言、MMS 本地行
不误删回归、无部件补 empty part、群发 addr 发件人解析);FakeTelephonyProvider 副本至
:core:data 测试源集(只增 part/addr 两表与路由,不改 C1 原件)。全仓绿:core 386 +
app 62(含 C1 SyncLoopCharacterizationTest 6/6),src/** 零改动。

## C3 完成回写(2026-10-03)

- **SyncAccess 落地**(core/data/di/SyncAccess.kt,模式照 QueueEngineAccess):sync(5s 退避)/
  immediateSync/onNewMessageInserted/updateSyncObserver(观察者注册语义整体移植至
  TelephonySyncObserver:非默认短信或副用户才监听;default 包名判定换
  `Telephony.Sms.getDefaultSmsPackage`,副用户判定换 `UserManager.isSystemUser`)/
  hasFirstSyncCompleted(bootstrap 预热 + 触发后回填缓存,休眠 legacy UI 面免 DataStore
  主线程读)/resetLastSyncTimestamps;`wireSyncAtStartup` 挂入 wireQueueInfrastructureAtStartup
  第 5 步(缓存预热)。
- **改道 5 个 Java 调用点 + 3 个 Kotlin 委托缝**:DataModelImpl(:193/:199/:221 + 删
  字段/构造/getter)、DataModel 接口(删 getSyncManager)、InsertNewMessageAction
  (:299/:355 水位喂点)、ConversationListData(:200 first-sync 标志)、
  LegacySmsReceiveModule(:64)、LegacyMmsOperationsImpl(:114/:237)。
- **删除**:SyncManager.java、SyncMessagesAction.java、SyncCursorPair.java、
  SyncMessageBatch.java;测试退役 SyncLoopCharacterizationTest/SyncManagerCharacterizationTest
  (语义已由 :core:data RoomSyncServiceLoopTest/RoomSyncServiceStateTest 镜像接棒),
  PendingQueueSyncTestBase 的 syncManager() helper 移除。
- **bugleStatusForSms 上收 core/domain**(SmsStatusMapping.kt,@file:JvmName 供 Java 静态
  调用):ProcessDeliveryReportAction(过渡期)与 RoomSyncService 共用单一事实源。
- **测试设施**:CharacterizationTestRule 全量安装 RecordingSyncService 替身
  (SyncAccessTestDouble;无 Hilt 图,与 QueueEngineAccess.testOverride 同纪律;安装点在
  setUp 最前——Room create 回调可先于工厂注册触达 onCreateTables 水位复位)。
- 全仓 :app + :core:data + :core:domain 测试绿。
