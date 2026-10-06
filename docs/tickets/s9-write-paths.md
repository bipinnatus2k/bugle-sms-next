# S9 票面:写路径收口(2026-10-06 立案)

目标::app 对 bugle_db 的遗留写路径经 Direct 直连体的调用清零,写侧完成 ADR-0001
绞杀——调用流收敛为 `:app` Action/Service → `:core:domain` UseCase → Repository
接口(`:core:domain` MessageRepository/ConversationRepository)→ `:core:data`
Room 实现 → bugle_db。用户拍板(2026-10-06):做,遵循 Clean Architecture,逐步推进。

来源:2026-10-06 架构评审(Spec 轴 #1"S6 收口目标未真正达成")+ grilling 会话 Q1。
前置:hygiene-boundaries 票完成(构建约定收口,避免 :core:data build 文件冲突)。

## 量级对账(2026-10-06 复核,BugleDatabaseOperations 调用点 31,与评审一致)

| 族 | 点数 | 位置 |
|---|---|---|
| 发送 | 19 | MessagingOpsDirect.kt:78-361(insertNewMessage 全链) |
| 草稿 | 1 | MessagingOpsDirect.kt:420(writeDraftMessage) |
| 删除 | 2 | MessagingOpsDirect.kt:434,437(deleteMessage) |
| 重发 | 3 | MessagingOpsDirect.kt:473,485,490(resendMessage) |
| 重下载 | 3 | MessagingOpsDirect.kt:513,522,529(redownloadMessage) |
| 会话创建 | 3 | ConversationOpsDirect.kt:61,63,72 |
| 接收 | 0 | ReceiveOpsDirect 已零调用点(S6 收口) |

同区间伴随调用(不计入 31,迁移时随族同翻):SyncAccess ×2、
QueueEngineAccess.pokeSendAndDownload(MessagingOpsDirect.kt:120)、
MmsUtils.insertSmsMessage ×2。

接缝已备:`:core:domain` MessageRepository.kt:67-107 已声明 sendMessage/saveDraft/
deleteMessage/resendMessage/redownloadMms 五方法;RoomMessageRepository.kt:29-49
现为纯委托桩(KDoc 自注"Phase 7 换实现");绑定点 DataModule.kt:409-411。
:app 直调面(委托层之外):NoConfirmationSmsSendService.kt:98/110、
NotificationReceiver.kt:44;src/ 侧 LaunchConversationData.kt:59。

## 任务分解(风险递增,逐步推进;每票独立提交 + 测试门)

**T3.0 特征测试盘点(先行,裁判就位)**
对 31 点补齐/核对特征测试,锁定四项 parity 语义:
1. 事务边界:insertNewMessageInTransaction / updateConversationMetadataInTransaction /
   updateDraftMessageData 的 CLEAR 语义三件套 → Room withTransaction 等价;
2. QueueEngineAccess.pokeSendAndDownload 扳机时序(MessagingOpsDirect.kt:120);
3. 通知刷新联动(写后 BugleNotifications 侧效应);
4. Room invalidation 触发(legacy 原始 SQL 与 Room 写同库,触发器等价性抽查)。

**T3.1 会话创建族(3 点)**
ConversationOpsDirect.kt:61-72 → ConversationRepository 真实现;随翻调用方
LegacyConversationModule.kt:212、LaunchConversationData.kt:59;完成后整文件删除
(该文件仅承载本族)。

**T3.2 发送后生命周期族(8 点)**
删除 2 + 重发 3 + 重下载 3(MessagingOpsDirect.kt:429-550):同型
"读态 → 单行状态翻转 → poke → 通知刷新",整体换 Room DAO update。

**T3.3 发送+草稿状态机(20 点,压轴)**
insertNewMessage 全链(:62-391,SMS broadcast/单发/MMS 占位三分支 + self 绑定 +
参与者规范化 + 清草稿)+ writeDraftMessage(:397-422)。共享事务三件套与
QueueEngine 扳机,最高风险;开工时若仍偏大,按 broadcast SMS/单发 SMS/MMS 再切。

**T3.4 :app 直调面翻转**
NoConfirmationSmsSendService.kt:98/110、NotificationReceiver.kt:44 → UseCase。

**T3.5 收尾**
删 MessagingOpsDirect.kt(551 行)+ LegacyMessagingOperationsImpl 委托层
(确认零残留后)+ DataModule.kt:409-411 重绑定真实现;本票与 roadmap 回写销账。

## 验收门(每票)

- 全仓测试绿(Robolectric 特征套件,当前基线 806);
- 对应操作族真机冒烟(用户手动;主机无虚拟化);
- 不新增 :app → DAO/BugleDatabaseOperations 直连(对照 T3.0 清单核对)。

## 回写

### T3.0 + T3.1(2026-10-06 完成)

**T3.0 裁判清单(四项 parity 语义的在案裁判)**:
1. **事务边界/多表写形态**:InsertNewMessageActionCharacterizationTest(662 行,
   发送族全链)+ SendMessageActionCharacterizationTest(411 行,SendChainTestSupport
   直调 BugleDatabaseOperations.getOrCreateConversation:205-237);
2. **QueueEngine 扳机**:SendMessageActionCharacterizationTest + SendQueueEngineTest;
3. **通知刷新**:MessagingNotifierImplTest;
4. **Room invalidation**:OwnershipHandoverTest(Room Flow vs legacy 写 parity);
   新增 RoomConversationRepositoryGetOrCreateTest(会话创建族专用裁判:行形状/
   幂等/sanitize 去重,4 例)。

**T3.1 会话创建族 ✓(3 点,ConversationOpsDirect 删除)**:
- **复用裁定**:S6 sync 移植体 SyncConversationOrchestrator 的私有 getOrCreateConversation
  (threadId, refSubId, archived, participants)就是旧 BDO.getOrCreateConversation 的忠实
  移植(事务自持由接收链验证过)——T3.1 不重写写机械,只补发送链**入口语义**差量:
  - SyncPhoneCodec.canonicalBySystemLocale(旧 getCanonicalBySystemLocale:恒走系统
    locale 国别,不用 SIM 国别)+ SyncParticipant.fromRawPhoneBySystemLocale
    (ParticipantData.getFromRawPhoneBySystemLocale:481-495;与 SimLocale 工厂共用
    rawPhoneParticipant 构造尾);
  - sanitizeConversationParticipants(旧 BDO.kt:98-135:normalizedDestination 去重 +
    群发去 self 除非全员 self);self 号码源 = ParticipantRefresher.normalizedSelfNumbers
    (旧 PhoneUtils.getNormalizedSelfNumbers:per-sub 覆盖偏好 + SubscriptionInfo 号码);
  - gateway.getOrCreateThreadId(recipients: List<String>)(旧 MmsUtils.getOrCreateThreadId
    多收件人形态;失败 -1 与单收件人抛 IAE 的接收链语义各自保形);
  - getOrCreateConversationFromRecipients(recipients):Long? 入口(事务包
    database.withTransaction,archived=false,threadId<0 → null)。
- **翻转面**:RoomConversationRepository.getOrCreateConversation 改
  withContext(IO) { orchestrator… }(:app 委托腿删除;IO 调度域保持);DataModule
  的 conversationRepository 供编排器单例(simCountrySource 提为共用私有);domain
  LegacyConversationOperations 删 getOrCreateConversation(:app LegacyConversationModule
  委托腿删);LaunchConversationData 直调体改 EntryPoint 取 ConversationRepository
  (runBlocking 于专用工作线程,主线程 post 时序保留)。
- **删除**:ConversationOpsDirect.kt(101 行整文件)。
- **测试涟漪**:TelephonySmsGateway 接口 +1 方法(getOrCreateThreadId 多收件人),
  4 个 fake 各补一行;RoomConversationRepository 构造 +1 参(ConversationDaoTest/
  ParticipantOptionsQueriesTest/DelegationTest 补惰性编排器);DelegationTest 删
  getOrCreateConversation 透传例(被新裁判测试取代)。
- **门**:assembleDebug 绿;:core:data + :app + :core:domain + :core:mms-protocol +
  :feature:conversation/conversationlist 单测全绿(含新裁判 4 例)。

(执行时逐条销账)
