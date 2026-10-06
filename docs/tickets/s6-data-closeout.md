# S6 票面:数据收口(2026-10-03)

目标:旧栈在 bugle_db 上的**全部活跃写路径**清零,S7b 删除后对账/收发不再有任何 legacy 依赖。
范围 = 用户拍板的"宽数据收口"四件 + D1 增量。前置依赖:无。

**2026-10-06 评审核实与立案修正**:本票 C1-C6 实际收口的是 sync/接收/参与者/送达报告
四族写路径;发送/草稿/删除/重发/重下载/会话创建六族仍经 :app 直连体
(MessagingOpsDirect/ConversationOpsDirect)调 BugleDatabaseOperations 原始 SQL 直写
bugle_db(31 调用点),"全部活跃写路径清零"目标未达成。该剩余量转 **S9 票**立案
(docs/tickets/s9-write-paths.md,用户拍板:做,遵循 Clean Architecture,逐步推进),
本票其余回写不受影响。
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

## C4 完成回写(2026-10-03)

**落地清单**:core/domain 新增 `SelfIdAutoSwitch`(auto-switch 六分支纯函数,单一事实源,
六分支单测 SelfIdAutoSwitchTest 锁定);`SyncConversationOrchestrator` 扩展——
getOrCreateConversation 收口显式参与者形态 + `getOrCreateConversationFromRecipient`
(接收链专用,BugleDatabaseOperations.java:187-193 语义)、`isBlockedDestination`
(normalized+sub_id=-2,:299-323)、`updateConversationMetadataInTransaction` 增
sms_service_center 列(:528-530)并 open 给接收链、五参 `maybeRefresh…ForLeavingMessage`
(:1227-1250,返回是否刷新)、auto-switch 判定改调 domain 函数、`participantInitializer`
钩子(插入前对未解析壳跑刷新,:1599-1602 —— C2 登记差异 1 的接收侧就此闭合);
SyncParticipant 增 contact_destination 只读字段 + copy + isContactIdResolved;
`participant/ParticipantRefresher.kt`(行级刷新切片:self → telephony 号码(
buglesub_<subId> 覆盖优先)+ SubscriptionInfo 槽位/色/名 + CP2 Profile → 联系人匹配
(PhoneLookup/EmailLookup/StructName,无匹配 → CONTACT_ID_NOT_FOUND);C5 再扩批量面);
网关增 `getOrCreateThreadId`(MmsSmsUtils.Threads.getOrCreateThreadId 等价,失败抛
IllegalArgumentException 同旧);`di/ConversationUiAccess`(最小静态缝,SyncAccess 模式:
焦点/可观察读点 + self id 广播,实现由 :app LegacyConversationUiReadsImpl 委托 DataModel/
UIIntents);**短信接收自持**:ReceiveSmsUseCase 重写(每次 receive 新建编排器;构建发件人 →
SyncAccess 记时刻 → thread → blocked → 会话 → focus/observable → read/seen 判定 →
telephony insert → Room 事务:参与者两行(含 SubscriptionInfo 回填)→ INCOMING_COMPLETE
消息 + text part → 元数据刷新(smsc/keepArchived=blocked/auto-switch=true)→ **无条件**
self id 广播(quirk 原样)→ 接收 toast;runBlocking 收口);**彩信接收自持**:
`mms/MmsReceiveFinalizer.kt`(finalizeDownloadedMms 的落库半边 :443-511:参与者两行 →
发件人解析(1:1 短路/addr 表/unknown)→ blocked → 会话 → **mRead=focused、
mSeen=observable**(可见性语义锁死)→ createMmsMessage 等价组装(rawStatus=resp_st 旧实现
原样)→ 覆写占位行(@Update 全列 + 删旧部件重插)→ 会话迁移记账(删空/五参按需刷新)→
最终刷新;SyncAccess.onNewMessageInserted(:484-485)随迁),LegacyMmsOperationsImpl 保留
telephony 面(删通知行/loadMms/READ 回写)+ 载荷映射 + toast(复用
LegacySmsReceiveOperationsImpl 的无障碍实现);LegacySmsReceiveOperations 收窄为
notifyReceiveHandled + toastMessageReceived(ResolvedIncomingConversation/
LegacySenderHandle/IncomingSmsBugleWrite 退役)。

**登记差异(旧行号 → 新位置 → 原因)**:
1. resolveIncomingConversation/insertIncomingSmsInTransaction 委托面 → 收窄接口 +
   ReceiveSmsUseCase 内联 → 落库链自持(本票主体);legacy BugleDatabaseOperations 原方法
   保留(service/发送链仍用)。
2. 会话创建的独立事务(getOrCreateConversation 内 begin/endTransaction)→ 并入接收 Room
   单事务(会话+参与者+消息+元数据原子提交)→ 崩溃一致性严格更优;特征测试不可观测
   (两阶段同步执行)。
3. 参与者插入前的刷新(BugleDatabaseOperations.java:1599-1602)→ participantInitializer
   钩子 + ParticipantRefresher → C2 差异闭合;**sync 链的钩子注入归 C5**(保持 C2 形态,
   避免本票翻动同步行为)。
4. BugleActionToasts.onMessageReceived 的 toast(事务内 :158-159)→ 接口收窄为
   toastMessageReceived(conversationId, senderDisplayName, messageText),实现 = :app 端
   BugleActionToasts.java:84-107 原样搬移(LegacySmsReceiveOperationsImpl)→ :core:data
   无资源/无障碍依赖;MMS finalize 的 auto toast 同一实现(单一事实源)。
5. updateSizesForImageParts(ProcessDownloadedMmsAction.java:482)→ 不移植 → 只改内存尺寸,
   parts 表无尺寸列,落库无差。
6. mms.mRead/mSeen 赋值在 PDU 内存对象上(:475-476)→ 不改对象,值直接进 MessageEntity 的
   seen/read 列 → 等价(该对象其余字段经 FinalizedMmsRecord 纯数据过桥)。
7. MmsUtils.loadMms 的 loadMedia=true(部件文件尺寸/类型修正)→ 留在 :app 适配器(Java
   资产原样),载荷携修正后值 → 无差(C2 登记差异 6 的"文件取文不做"只属于 sync 链;
   接收链经 legacy 装载保持完整)。
8. finalize 的 telephony mms 行 sub_id 经 getSubIdFromTelephony 负值→默认映射(旧
   load :365)→ 原样保留(:app loadMms 产物自带映射后的值;与 C2 差异 5 的 raw 透传不同
   面,接收链遵旧)。

**测试**:ReceiveSmsMessageActionCharacterizationTest **5/5 零改全绿**(从 legacy action
打新实现:SubscriptionInfo 槽位回填、auto-switch + 无条件广播 quirk、read/seen、telephony
列、通知——全部机判通过);SelfIdAutoSwitchTest 9 条(六分支 + 未绑定会话按系统默认比较 +
契约值);ReceiveSmsUseCaseTest 机械重排(fake 记录断言 → 同语义 Room 行断言;blocked 场景
改为预置拉黑参与者行——真实链的 blocked 输入来自 participants 表;isSecondaryUser 参数化
保住 fake 驱动),7/7;测试 fake 补 getOrCreateThreadId 三处(SyncTestSupport/
MmsLaneEngineTest/SendQueueEngineTest,机械);全仓 :app + :core:data + :core:domain 绿,
src/** 零改动。

## C5 完成回写(2026-10-03)

**落地清单**:`participant/ParticipantRefreshService.kt`(旧 ParticipantRefresh 批量面移植,
下称 旧:行号):`refreshParticipants(mode)`(旧 :197-287:权限门 READ_CONTACTS+READ_PHONE_STATE
(:211-214)→ FULL 开场复位变更标记(:216-220)→ FULL/SELF_ONLY 先刷 self 名册(:222-224)
→ 逐参与者行级刷新(委托 C4 的 ParticipantRefresher)+ 行更新(旧 updateParticipant :560-586:
self 额外写 normalized/display + 七刷新列)→ 单参与者异常不中断循环(:262-267)→ 变更参与者
的会话名/头像重算(旧 refreshConversationsForParticipants :1684-1695));`refreshSelfParticipantList`
(旧 :330-381:新订阅按 CREATE_SELF_PARTICIPANT_SQL 形态建行(DatabaseHelper.java:455-458)、
槽位/色/名回写(默认订阅额外映射默认 self :353-357)、非活跃 self 复位(:370-373)、
refreshConversationSelfIds(:675-694:持非活跃 self 的会话回退默认 self,默认行缺失按
getOrCreateSelf 语义补建));变更标记 DataStore 化(MessagingDataStore 增
participant_refresh_needed 布尔键:observer 置位 + FULL 开场复位;进程内存镜像保热路径
零盘读);`di/ParticipantRefreshAccess.kt`(SyncAccess 模式静态缝:refreshParticipantsIfNeeded
(refreshParticipantsIfNeeded 的 CAS 防重 + ContactContentObserver 注册语义整体移植,
Phone.CONTENT_URI observe descendents,首注册即置位强制进程首刷)+ refreshSelfParticipants);
编排器补 `updateConversationNameAndAvatarInTransaction`(旧 :771-805)与
`updateConversationSelfIdInTransaction`(旧 :811-820)两块 internal 落库面(会话名/头像重算
与 self id 切换的单一事实源)。**C2 登记差异 1 全量闭合**:DataModule 的 sync 编排器工厂
与接收链工厂共享同一 ParticipantRefresher 实例(refreshParticipant 作 participantInitializer
注入),sync/接收两条链创建参与者时的内联刷新与旧 getOrCreateParticipantInTransaction
(:1599-1602)对齐;**批量刷新语义**(编排器建参与者后不逐个补刷,而由批量刷新跑)——理由:
批量面与旧刷新的三模式(FULL/INCREMENTAL/SELF_ONLY)一一对应,且观察者驱动的"联系人有变"
天然是批面语义;单参刷新只在插入瞬间做(= 旧 :1599-1602 的内联语义),两相结合即完整闭环。

**接线(4 处,均为单行翻转)**:DefaultSmsSubscriptionChangeReceiver(:34)→
ParticipantRefreshAccess.refreshSelfParticipants;DataModelImpl.onActivityResume(:201 附近)
→ refreshParticipantsIfNeeded(mContext);DataModelImpl.onApplicationCreated 的
OnSubscriptionsChangedListener(:234)→ refreshSelfParticipants(mContext)(MmsConfig.loadAsync
与 createConnectivityUtilForEachActiveSubscription 副作用原样保留);PerSubscriptionSettingsActivity
(:184)与 EnterSelfPhoneNumberDialog(:81)两处 UI 触发点同款翻转(票面未列,同为
refreshSelfParticipants 语义,留旧会产生双实现分叉,故一并收编)。

**登记差异(旧行号 → 新位置 → 原因)**:
1. 刷新尾部的 provider 播发(notifyAllParticipantsChanged/notifyAllMessagesChanged :282-286、
   逐会话 notify 三连 :666-668/:712-714)与逐会话 conversation_self_id_change 本地广播(:668)
   → 不移植 → 新栈直写 Room,失效追踪器自动驱动 Compose Flow(C2 差异 2 同一裁决)。
2. 无活动订阅时的 "NOT IN ()" SQL 语法错(旧 :370-373 空集边界)→ 空集跳过复位语句 →
   崩溃面消除;该边界 = 无活跃订阅,订阅上线时名册刷新会重新回写(行为增强)。
3. 旧逐参与者独立事务(updateParticipant :578-585)与逐会话独立事务(refreshConversation
   :1703-1710)→ 并入刷新单事务 → 原子性更优,行级异常兜底语义不变(循环内 catch)。
4. ContactContentObserver 内存标记(mContactChanged)→ 内存镜像 + DataStore 持久化腿 →
   进程在"置位→刷新"之间死亡时下次启动仍能补刷(旧内存标记做不到,行为增强);热路径
   (onActivityResume 主线程)只读内存镜像,零盘读。
5. refreshParticipantsIfNeeded 的单线程执行器(:145)→ 协程 scope(SupervisorJob+IO)+
   AtomicBoolean CAS(:96 的 sFullRefreshScheduled 同型)。

**测试**:participant/ParticipantRefreshServiceTest 5 条(假 CP2 = FakeContactsProvider,
ContentProviderController 注册模式照 FakeTelephonyProvider;全量:匹配落列/无匹配
NOT_FOUND/contact_destination 补列/会话名重算;增量:仅未解析行;self 名册:新订阅建行/槽位
色名回写/默认订阅映射/非活跃复位/会话 self id 回退;DataStore 标记 FULL 复位;权限门整体跳过)
+ FakeTelephonyGateway 复用。**Windows 勘记**:Robolectric per-test dataDir 路径 = tmp 目录 +
测试类_方法名,dataDir+databases+库名总长逼近 Windows MAX_PATH(260)——本测试类方法名长,
长库名直接 SQLITE_CANTOPEN,库名取两字符短名规避(后续长名测试类沿用此纪律)。

**全仓收尾**:./gradlew test 绿(app 100 + core 416 + feature 90;含 C4/C5 新增);
src/** 改动仅 5 处单行翻转(receiver/DataModelImpl x2/两处 UI 触发点),legacy
ParticipantRefresh.java 原文保留(其 refreshParticipant 仍服务 legacy 发送/同步链的
getOrCreateParticipantInTransaction 内联面;Factory 的 ContactContentObserver 装配随之
休眠——旧 refreshParticipantsIfNeeded 已无调用方,不删避免牵动 Factory 接口)。

## C6+D1 完成回写(2026-10-03)

**C6 落地清单**:
- **偏好接线**:`SendQueueEngine` 新构造参数 `deliveryReportsSource: (subId: Int) -> Boolean`
  (默认恒 false = 旧 `delivery_reports_pref_default`,既有引擎测试零改),`dispatch` 组装
  `SmsSendRequest` 时喂入 `deliveryReportRequired`(旧发送链 MmsUtils.isDeliveryReportRequired
  的引擎对应物);DataModule.sendQueueEngine 注入 `SettingsRepository`,窄源 = runBlocking 桥
  `settings.getSubscriptionSettings(subId).deliveryReports`(引擎消费协程在 Dispatchers.IO,
  主线程不触达;与旧 BugleSubscriptionPrefs 同步读同语义)。
- **DELIVERED 消费**:新建 `queue/DeliveryReportProcessor.kt`(+ `DeliveryReportSink`
  fun interface):`process(messageUri, resultCode, subId, format)`——
  ①`normalizeTelephonyStatus`(SendStatusReceiver.java:86-110 的 CDMA "3gpp2" 归一化表逐行
  移植:errorClass=0+statusCode=0x02→COMPLETE/否则 PENDING;=2→PENDING;=3→FAILED;
  其余→PENDING;非 3gpp2 原样透传)②`gateway.updateSmsDeliveryStatus`(telephony
  STATUS+DATE_SENT,X3 已就绪面)③bugle 行回写(`QueueDao.findDeliveryReportRow` 判空早退
  + `markDeliveryReportStatus`,状态 = 单一事实源 `bugleStatusForSms(true, SENT, status)`——
  COMPLETE→DELIVERED(2)/PENDING→COMPLETE(1)/FAILED 族→FAILED(8);**sent_timestamp 微秒**
  (旧 ProcessDeliveryReportAction.java:85-86 `MILLISECONDS.toMicros` 1:1 复刻;与发送路径的
  毫秒双制并存是旧库既有 quirk,登记差异 3)④归一化为 FAILED → 走既有 `SendFailureNotifier`
  (旧 Action 不触发通知刷新,新栈通知面靠该扳机,S4 语义;登记差异 2)⑤Room 失效自动刷新
  (旧 notifyMessagesChanged 的现代对应物,C2/C4 同裁决)。DataModule 组装 sink:single-flight
  `deliveryReportScope`(SupervisorJob+IO)接 `DeliveryReportProcessor`(onReceive 在主线程,
  双回写甩 IO fire-and-forget)。
- **PlatformSmsTransport**:构造参数 `deliveryReportSink`(默认 no-op 保测试零改);
  SentStatusReceiver 的 DELIVERED 分支改交 sink(resultCode = 平台
  `intent.send(ctx, TP-Status, ...)` 回填的原始状态字节,"format" extra 随行;**不碰 sent
  闸**,deliveryIntent 与 sentIntent 相互独立,SmsSender 同型);两处"记录即弃/归删除票"旧
  注释与类 KDoc 全部更新为收口现状(ADR-0002 后果节已修正归属)。
- **测试**:新建 `DeliveryReportProcessorTest` 10 条(Robolectric + 真 BugleDatabase +
  真 TelephonySmsGatewayImpl 跑在 FakeTelephonyProvider 上,环境复刻 RoomSyncServiceLoopTest):
  归一化表逐行(GSM 透传/CDMA errorClass 0/2/3/default 各 statusCode)×5 + 双回写
  (DELIVERED→telephony status/date_sent + bugle 2/微秒;FAILED→8+通知;CDMA 两腿;PENDING
  把 DELIVERED 打回 COMPLETE 的无守卫 quirk 原样;bugle 行已删仅 telephony 侧;telephony 行
  缺失 bugle 照收)×5。PlatformSmsTransportTest 增 2 条(deliveryIntents 形态 + "收到即交
  sink、sent 闸不受扰" + 默认 no-op 无害);SendQueueEngineTest 增 1 条(双卡 per-sub 偏好
  随请求:sub1=true/sub2=false);既有断言零改(request() 助手仅加缺省参数)。

**D1 落地清单**:DebugScreen 环境区新增"Sync 状态"卡片(DebugCard 同款分区)——新增
`syncStatus: suspend () -> String` 参数,refresh() 的 withContext(IO) 内异步加载(主线程
零 DataStore 读);DebugActivity 实现:SyncService 经 `SyncAccess.syncService`(MessagingCore
EntryPoint 既有 accessor,零接口改动)取 `isSyncing()` + `hasFirstSyncCompleted()`(挂起面,
不走 SyncAccess 的 runBlocking 快路径);水位经 DebugEntryPoint 新 accessor
`messagingDataStore()` 读 `MessagingDataStore.getLastSyncTimestamp/getLastFullSyncTimestamp`
(键 last_sync_time_millis/last_full_sync_time_millis,X3 原样;-1 哨兵显示"从未同步",
其余本地时区格式化)。

**登记差异(旧 → 新 → 原因)**:
1. 回执载体:旧经 PDU 解析取状态(`SmsMessage.createFromPdu(pdu, format).getStatus()`,
   MmsUtils.java:1113-1117)→ 新取 resultCode——平台对 delivery PendingIntent 的回填即
   `send(ctx, TP-Status, ...)`(AOSP SMSDispatcher.handleStatusReport),与 PDU 内 status
   同值;引擎路径 DELIVERED PendingIntent 本栈自建,无需再解析 PDU。"format" extra 随
   sink 参数传递(旧读自同一 intent)。
2. 失败通知:旧 ProcessDeliveryReportAction 失败映射后只写库 + notify provider,不触发
   错误通知 → 新栈归一化为 FAILED 时调 SendFailureNotifier(S4 失败通知的扳机缝,
   与引擎发送终态失败同语义;行为增强:失败即时可见)。
3. sent_timestamp 单位:旧 :85-86 写微秒(MILLISECONDS.toMicros),而发送路径
   (SendMessageAction.markMessageSent/新栈 QueueDao.markComplete)写毫秒——旧库两制本就
   并存(旧 UI 按 millis 直读,送达后时间显示漂移为旧有 quirk),1:1 复刻不修正,是否统一
   归后续收口票。
4. sink 处理时序:旧链 DELIVERED intent 由 manifest 接收器转 ActionService 工作线程串行
   落库 → 新 sink 在主线程 onReceive 内甩独立 IO 协程 fire-and-forget(单份失败不连坐);
   多份回执到达次序即派发次序,与旧 ActionService 排队等价。
5. bugle 读回断言:旧 `Assert.isTrue(smsMessageUri.equals(messageData.getSmsMessageUri()))`
   (读回即查 uri 列的同值断言)→ 省略(按 uri 查回的行恒等,不可为假)。

**测试**:全仓 `./gradlew test` 绿零失败:app 50×2 变体 + core:data 148×2 变体
(DeliveryReportProcessorTest 10 + PlatformSmsTransport 7→9 + SendQueueEngine 18→19)+
core:domain 42 + core:mms-protocol 52×2 变体 + feature 90(debug+release 合计);
新增合计 13 用例,既有断言零改。src/** 零改动。

**真机待验**(票面验收清单余项):开启送达报告 → 对端确认后消息状态 SENT→DELIVERED
(现由 DeliveryReportProcessor 收口);首启历史同步(D1 水位卡片可见 last_sync/
last_full_sync);系统短信应用删一条 → 收敛;换 SIM → 参与者/self 即时刷新;
收发回归(发送/接收/重试)。

## 评审收口回写(2026-10-03,code-review 两轴)

**Standards 轴硬违规(已修)**:① RoomSyncService 私有 bugleStatusForSms 副本 + 7 个
telephony 契约常量与 C3 上收的 core/domain SmsStatusMapping 重复 → 删副本改调 domain 单源;
② DataModule 中 participantRefresher 被两个 @Provides 各建一次(与刷新服务 KDoc"单一实现"
相悖)+ simCountry lambda 重复 → Refresher 升格 @Provides @Singleton 共享注入,simCountry
抽模块级 helper。修正后全仓 test 绿。
**Standards 判断性项(登记不修)**:哨兵 -1 五处各自声明(域语义不同:订阅哨兵/槽位哨兵/
传输缺省,合并属过度抽象);FakeTelephonyProvider 双份(票面刻意,C7 收口票合并);
RoomSyncService+Orchestrator 1200 行多因变更(移植锚注充分,S7 拆分);颜色常量名
PARTICIPATION_/SUBSCRIPTION_ 前缀不一致(C7 顺手)。
**Spec 轴**:C1 测试退役超出票面原文授权但语义已由 Room 侧镜像接棒(已在 C3 回写登记);
C5 多翻 2 个 UI 触发点、C6 FAILED 走 SendFailureNotifier 均为登记过的行为增强;
CDMA 归一化"平台回填即 TP-Status"假设与 runBlocking 事务线程模型 → 记入真机清单关注项。

## 真机反馈修复(2026-10-03 晚):首启白屏 + 注入无通知

**症状 2(注入无通知)根因 = 列表"停在最新"标志无复位**:S4-fix3 的 Compose 接线只有
置位腿(`derivedStateOf { firstVisibleItemIndex == 0 }` 一进列表即 true),legacy
`ConversationListFragment.onPause`(:262-266)的复位腿在翻转时丢失——标志滞留 true 后,
通知守卫 `isNewMessageObservable` 恒真,D1 注入(乃至任何离开列表后的真消息)都被判
"可观察"而吞掉通知、seen 置 1。**修复**:ConversationListScreen 顶层
`DisposableEffect + LifecycleEventObserver`,宿主 ON_PAUSE → onScrolledToNewestChanged(false)
(与旧 onPause 复位同时机;ON_PAUSE 而非 ON_STOP,对齐对话框主题半遮时旧码也复位)。

**症状 1(首启白屏十几秒)根因 = 首同步占位文案缺失**:legacy `updateEmptyListUi`
(:351-368)三分支的第一分支——空态且 `!getHasFirstSyncCompleted()` →
`conversation_list_first_sync_text`("正在加载对话…")——在 U1 翻转时被票面登记为
"首同步文案不可表达,略"。首启大历史量下,全量同步持续期间空态被误读为白屏。
**修复**:SyncService 新增 `observeInitialSyncPending(): Flow<Boolean>`(last_sync_time
哨兵的 DataStore 活流;RoomSyncService 实现 + 两测试替身补齐),VM 合流进
UiState.initialSyncPending,EmptyList 三分支文案(en/zh 字符串对齐 legacy)。
同步本身的耗时(大历史量首启十几秒量级)与 legacy 相当;若真机复测仍觉过慢,
下一刀是给 scanBatch 双查询加 LIMIT(批内有界工作),已在本节登记待测。

两个替身补丁笔误一枚(插入点落进多行 sync 重载内),已修正;全仓 test 绿。

## 真机根因修复(2026-10-03 深夜):参与者无号码 + 首启加载慢

用户推翻"白屏=缺占位文案"的判断并给出硬证据:调试页新注入条目的参与者在 legacy 构建下
有号码信息,新栈下没有。追查确认根因:

**根因 = 订阅查询丢失 subId 归一化**(ParticipantRefresher,两处 + DataModule 一处):
legacy 侧一切订阅查询经 `PhoneUtils.get(subId)`——**subId=-1(默认)会解析为系统默认
SMS 订阅**(PhoneUtils.java:193-198);移植版把 -1 原样传给
`getActiveSubscriptionInfo(-1)` → 恒 null。连锁:① `canonicalForSelf(-1)` 落到
"无订阅"腿返回空串 → self 行 normalized/send/display 被**刷成空串**(调试页显示 "?"
的根因;`refreshFromSelfProfile` 号码段对空 normalized 行无条件覆盖);② 号码规范化
退回系统 locale 而 non-E164 原样串也给显示面带来差异。**修复**:两处订阅查询 +
DataModule 国别 lambda 均按 `codec.effectiveSubId`/`SmsManager.getDefaultSmsSubscriptionId`
归一(默认 -1 → 系统 SMS 默认订阅);另加**防御腿**——canonicalForSelf 空串时不清空
既有非空号码(登记为行为增强:旧码经归一化不会走到此面)。回归测试
`selfRefreshKeepsExistingNumberWhenSubscriptionInfoMissing`(subId=42 独立行,免撞
schema 自带的 -1 默认行)锁定。既有测试被我脚本误波及的 3 处 `-1→42` 已还原。

**首启加载慢的判定更新**:用户实证 legacy 同库秒级——占用十几秒不是同步窗口语义,
而是上面同一根因的次生面(self 行被清空 → 每次同步/接收的 get-or-create 命中不了
既有 participant、反复走"创建+刷新"路径,加上首启全量同步的逐批事务放大)。本修复
落地后需真机复测加载时长;若仍慢,再上 scanBatch LIMIT(前节已登记)。

**D1**:DebugParticipantRow + participants() 查询补 `send_destination` 列,显示串
fullName ?: display ?: normalized ?: send 兜底(裸 send_destination 行不再显示 "?")。

**测试注记**:全仓 release 轮 `SendQueueEngineTest.temporaryFailure_retriesWithDoublingBackoff`
抖一次(expected [(5000,1)] was []),与 b1-fixes.md 登记的已知 flake 同型,隔离重跑绿。
全仓 test 通过。

## 真机 ROUND-3(2026-10-03 深夜):"对端变卡1号码"排查

用户反馈:通知恢复后,注入的对端参与者显示为卡1号码。排查过程与结论:
- **全链复现测试**(ParticipantIntegrityReproTest,保留为正式回归):生产同款装配
  (卡1订阅 ShadowSubscriptionManager、国别源接 SubscriptionManager、权限、真
  TelephonySmsGatewayImpl + FakeTelephonyProvider、接收→FULL 刷新)——**participants
  表全链无污染**:对端行(normalized=E164、send=原串)在接收后与 FULL 刷新后均保持
  自身号码;self(-1) 行正确获得卡1号码。断言陷阱一枚:send 列是**原串**(legacy
  toContentValues 语义),normalized 才是 E164。
- 排除面:lookupUriFor/LOOKUP_PROJECTION 与旧 ContactUtil 同构;getParticipantsForConversation
  只取挂接行(self 不在);fillParticipantData 单参与者分支取 participants[0]=对端。
- **判定**:核心写路径无"对端→卡1"覆写;真机现象大概率出在 (a) 用户通讯录 CP2 的真实
  匹配(refreshFromContacts 的 sendDestination 覆写腿:matchingDestination 来自
  PhoneLookup 返回行的 NUMBER),或 (b) 修复前被 wipe 的历史行在新栈刷新后的混合状态,
  或 (c) 用户界面所见为会话标题/气泡而非 participants 行。**已把 D1 参与者面板升级为
  完整列显示(norm/send/disp/name/contactId)**,待用户下一轮提供对端行的精确数据定位。
- D1:participants() 查询 + 行模型补 contact_id;DebugScreen 行渲染改全列。
- 测试注记:全仓 test 绿(Windows 文件锁一次,mms-protocol intermediates 清除后过)。

## 真机 ROUND-4(2026-10-04):"参与者三行污染 + 注入行缺失"判定为显示截断

用户多轮卸载重装/清数据后的关键数据:参与者面板前三行 sub=-1(卡1号)/sub=4(卡1号)/
sub=2(卡2号),其后为正常 sub=-2 历史联系人;注入后"没有新参与者行"。

**判定:**
1. **前三行不是污染,是正确的 self 行组**:sub=4/2 是 telephony 侧持久分配的真实订阅
   id(清 app 数据不变);历史同步为每张用过的卡建 self 行(legacy storeSms 同语义),
   ROUND-2 归一化修复后各自显示本卡号码 = 预期行为。sub=-1 默认行显示默认卡(卡1)号。
2. **"注入行缺失" = D1 显示截断**:通知正常 ⇒ 消息行入库 ⇒ 参与者事务必然成功 ⇒ 对端
   行已插入;而 DebugDao.participants() 是 `ORDER BY _id` 升序 + DebugScreen take(40) ——
   历史同步后参与者超 40 行,**新注入行(最大 _id)永远在截断线外**,self 行(最小 _id)
   永远在前。与复现测试(行确实插入)完全自洽。
3. **修复**:participants() 改 `ORDER BY _id DESC LIMIT 40`(最近优先,新行在前)+
   participantsCount();面板标题显示"共 N,显示最近 40,新行在前"。
4. 遗留观察项:若用户在修复版上仍见"对端行显示卡1号码",用全列显示(norm/send/disp/
   name/contactId)读出对端行精确数据再定位(ROUND-3 的候选路径不变)。

## 真机 ROUND-5(2026-10-04):"新行插到最早短信前面"两世界逻辑核对

用户假说:新短信插入逻辑搞错,新行排在最老短信之前。逐链核对新旧两世界(结论:语义
逐位一致,插入无位置概念,顺序完全由 ORDER BY 决定):

**插入(时间戳写入)**:
- 旧:ReceiveSmsMessageAction.java:117→MessageData.createReceivedSmsMessage(读
  ContentValues 的 Sms.DATE;SmsReceiver.java:127 由 PDU 时间填);
- 新:ReceiveSmsUseCase.kt:117(`getAsLong(Sms.DATE) ?: 0L`)→ MessageEntity
  .receivedTimestamp(:180);D1 注入器 DebugActivity.java:65 `DATE = currentTimeMillis()`。

**排序(读取/显示)**:
- 旧:ConversationMessageData.java:791-794 `ORDER BY received_timestamp DESC` →
  ConversationData.java:246 `new ReversedCursor(rawData)` 翻成 ASC → legacy RecyclerView
  正常布局(最老顶/最新底);
- 新:ConversationDao.kt:70 同款 DESC → RoomConversationRepository.kt:68 rows.mapNotNull
  保序 → ConversationViewModel.kt:37-39 直喂(B1 修复后无翻转)→
  ConversationScreen.kt:139 `reverseLayout = true`(index 0 停靠底部 = 最新在底)。
  自 B1(8ef842f1)后该链未被任何切片触碰(git log 核对)。

**判定**:两世界一致,正确时间戳的新消息必然落底。若真机仍见"新行在最老短信之前",
唯一可能是该行 received_timestamp 小于历史行(排序键错)。已把 D1 消息区加 ts 显示
(排序键可见化),待用户对照注入行与历史行的 ts 定位。participants 面板 ROUND-4 的
"新行在前"同理按 _id(创建序)而非时间。

## 真机 ROUND-6(2026-10-04):批内落库序差异分析(用户假说核对)

用户假说:旧世界 sync 批内 MMS 按 telephony _id 升序落库(到达序,旧→新),新世界按归并
时间位落库(新→旧),导致 full sync 后 _id 时序方向不一致,新插入条目与历史 _id 顺序相反。

**事实核对(用户引用属实)**:
- 旧:SyncMessagesAction.java:239-243(LongSparseArray 按 telephony _id 升序装包)+
  SyncMessageBatch.java:84-91(先 SMS 块后 MMS 块);SyncCursorPair.saveMessageToAdd
  append 键 = mms.getId()(:613-628)。
- 新:RoomSyncService.kt:613-620(单归并列表按 scan 顺序落库)。

**关键校正**:旧世界的 _id 同样**不是**时序保证——
1. SMS 块按 scan 序落库 = **时间新→旧**(两世界相同!);
2. 批次窗口自新向旧推进(upperBound 递减),后批(更老窗口)拿更大 _id——两世界相同;
3. 旧世界 _id 全序 = [SMS 块:新→旧][MMS 块:旧→新] 交错于各批次,新→旧仅对 MMS 块成立。

**影响判定(功能性 _id 消费方排查)**:
- 聊天流:received_timestamp DESC(ConversationDao.kt:70 / ConversationMessageData.java:791);
- 会话列表:sort_timestamp DESC;
- 队列 FIFO:旧 ProcessPendingMessagesAction.java:355 `ORDER BY received_timestamp ASC` =
  新 QueueDao.kt:118 `ORDER BY received_timestamp ASC, _id ASC`(后者 _id 仅同刻并列的
  确定性决胜,两世界 FIFO 语义一致);下载车道 :239 同款;
- 去重:uri 比对;latest_message_id:received_timestamp DESC LIMIT 1;
- **ORDER BY _id 的唯一消费方 = D1 调试面板(装饰性)**。
结论:批内落库序差异**无功能影响**,不恢复旧 MMS 块序(合并扫描的语义优势保留);
用户观察到的现象须以 D1 ts 数据定位(ROUND-5 已给排序键可见化)。

## 用户裁定记录(2026-10-04)

- **失败通知 3 天年龄上限由用户手动禁用**(MessagingNotifierImpl.kt,排查 ISSUE-001 期间
  需要观察任意年龄的失败通知)——自用应用,用户的调试便利即产品需求;注释已对齐现实并
  标注恢复方式。ROUND-5 提交(e9164148)将该编辑随 git add -A 带入,属流程疏失:
  **此后提交前必须先 git diff 审视工作树,用户的手工编辑要么单独确认入账、要么排除**。
- 用户对批内落库序的假说核对结论见 ROUND-6(无功能影响,不恢复旧 MMS 块序)。
