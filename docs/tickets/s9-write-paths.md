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

### T3.2 发送后生命周期族 ✓(8 点:删 2 + 重发 3 + 重下载 3)

**复用裁定(同 T3.1 路数)**:sync 移植体已备空会话删除
(deleteConversationIfEmptyInTransaction)与会话元数据刷新
(refreshConversationMetadataInTransaction / maybeRefresh*)——删除腿不重写,只补
生命周期入口差量。新增于 SyncConversationOrchestrator(写机械同体):
- readLifecycleRow(旧 readMessage 的本面列:conversation_id/message_status/
  message_protocol/sms_message_uri/self_id;isMms = protocol ∈ {MMS, PUSH},
  旧 getIsMms :314-317);
- selfSubscriptionId(旧 BDO.getSelfSubscriptionId :928-937,self 行缺失 = 默认订阅);
- deleteMessage(事务内删行(parts 外键级联)→ 空会话级联删或元数据刷新
  (auto-switch 关、不保归档)→ 事务后按 sms_message_uri telephony 删行;通知刷新
  旧直连体无此腿,列表刷新由 Room 失效承载);
- resendMessage(仅 OUTGOING_FAILED(8)态 → YET_TO_SEND(4)+ retry_start=now,
  MMS 取整秒;返回 poke 所需 subId,门与扳机在调用方);
- redownloadMms(仅 DOWNLOAD_FAILED(106)/YET_TO_MANUAL_DOWNLOAD(101)态 →
  RETRYING_MANUAL_DOWNLOAD(102);次用户门 = isSecondaryUser 注入
  (UserManager.isSystemUser 反例,旧 OsUtil.isSecondaryUser)));
- 状态常量 4/8/101/102/106 以 file-private const 登记(MessageData.kt:610-624 锚)。

**翻转面**:RoomMessageRepository.deleteMessage/resendMessage/redownloadMms 改核心
直写(IO 调度域保持);重下载的通知刷新 = notifier.updateMessages + updateErrors 两面
重建(旧 BugleNotifications.update(false, UPDATE_ALL) 的 core 侧等价,成功失败都刷以清
heads-up);重发/重下载的扳机经注入的 queuePoke lambda(DataModule 侧 = 默认短信应用门
(Telephony.Sms.getDefaultSmsPackage)+ QueueEngineAccess.pokeSendAndDownload,与旧
queueActions 同位)。gateway +1 方法 deleteTelephonyMessage(旧 MmsUtils.deleteMessage:
771-774,4 fake 各补一行)。

**裁判**:新增 RoomMessageLifecycleTest(6 例:重发翻转+subId 解析/重发门槛 noop/
重下载翻转/删行保会话/末消息级联删会话/telephony uri 删前行捕获)。工程坑:fixture 的
last_insert_rowid() 跨 Room 连接语义不可靠,insert() 返回值直取。

**门**:全仓 testDebugUnitTest + test 全绿(后台全量门通过后回填);assembleDebug 绿。

### T3.3 开工注记(2026-10-06,T3.2 收口时的调查沉淀)

- **可复用面**:`updateConversationMetadataInTransaction`(T3.1 会话创建已在用)、
  snippet/preview 装配(addSnippetTextAndPreviewToContentValues)、
  selfSubscriptionId/readLifecycleRow(T3.2);
- **须独立移植面**:insertNewMessageInTransaction(发送态消息落库与接收态语义不同:
  状态机初值 YET_TO_SEND/SENDING、双库事务、conversation 不存在时的**另一分支**——
  发送链会话已由 T3.1 保证存在,但 insertNewMessage 的 getExistingConversation 缺席分支
  仍须保形)、清草稿三态(writeDraftMessageData 的 CLEAR 语义,T3.3 与草稿族同票)、
  broadcast SMS 的限流/分帧腿、MMS 占位写(插入前 ParticipantData 组装);
- **扳机面**:insertNewMessage 全链尾部 QueueEngineAccess.pokeSendAndDownload 已由
  T3.2 的 queuePoke 注入形态覆盖(默认短信应用门同位);
- **切分预案**:仍偏大时按 broadcast SMS / 单发 SMS / MMS 占位三票切,草稿族
  (writeDraftMessage,1 点)随单发 SMS 走。

### T3.3 发送+草稿状态机 ✓(20 点)

**实现**(SyncConversationOrchestrator 发送链段,全部按开工注记的复用/独立划分):
- `sendMessage`:self 绑定(旧 getSelf :127-167,requestedSubId 优先/会话 self/unbound →
  默认订阅)→ recipients(旧 getRecipientsForConversation)→ 分流(判据 = 附件空且主题空
  且非 forceMms,覆盖 VM 附件驱动与 REQUIRES_MMS 直传两条旧路径)→ SMS(broadcast
  镜像行 status=COMPLETE @ts+1 + 逐收件人 1:1 发送行[单收件人线程 + 会话 get-or-create,
  异常隔离跳过该收件人;源会话元数据只对 1:1 刷新,旧 :324-329])→ 清草稿(无保留);
  MMS 占位行(protocol=1+subject+text/附件 parts @ts 取整秒)→ 清草稿(占位行按 uri
  承接附件,孤儿回收);
- `sendMessageToRecipients`(旧四参入口 + createMessage :170-212):收件人规范化(SIM
  国别)→ sanitize → threadId → 会话 get-or-create → self → sendMessage;
- `writeDraft`(旧 :397-422):会话缺失 abort;孤儿附件回收 → 删旧草稿行(级联)→
  body 非空写草稿行(DRAFT(3),received=now,seen/read=0)+ 文本部件 → 草稿
  snippet/preview + current_self_id 刷新(空文本 = CLEAR 等价);
- 消息行/部件行按 Room 映射列集(**participant_id 已被 X1 死列清理剪除,legacy INSERT
  列集不适用**);telephony 行经 gateway.insertSentMessage(引擎车道同源);清草稿孤儿
  文件回收经注入 deleteOrphanAttachments(旧 MessagePartData.destroySync);脏标记经注入
  onNewMessageInserted(旧 SyncAccess.onNewMessageInserted)。

**翻转面**:RoomMessageRepository 五方法全部核心直写(构造去掉 legacy/dao);domain
LegacyMessagingOperations 接口整体删除(五方法全翻) + :app LegacyMessagingModule 删除。

**裁判**:RoomMessageSendTest 5 例接管退役 harness 的语义锁(单发翻转/广播镜像+逐收件人
会话/MMS 占位+清草稿有内容分支/草稿写与空清/升级遗留孤儿附件回收)。

### T3.4 :app 直调面翻转 ✓

- NoConfirmationSmsSendService:EntryPoint 取 MessageRepository;recipients 腿 →
  sendMessageToRecipients;conversation 腿 → sendMessage(forceMms = REQUIRES_MMS;
  runBlocking 于 IntentService 工作线程,主线程零等待);
- NotificationReceiver:重下载 → redownloadMms(旧单发执行器形态保留)。

### T3.5 收尾 ✓

- **MessagingOpsDirect.kt(551 行)整文件删除**——:app 对 BugleDatabaseOperations 的
  Direct 直连清零(31/31 点);
- legacy 发送 harness 退役(InsertNewMessageActionCharacterizationTest 662L +
  SendMessageActionCharacterizationTest 411L + SendChainTestSupport——语义锁已迁移至
  RoomMessageSendTest/GetOrCreateTest/LifecycleTest 三裁判);
- BugleNotifications/NoConfirmationSmsSendService 注释指针更新。

**门**:全仓 testDebugUnitTest + test 全绿(5m46s);assembleDebug 绿。

**S9 范围外遗留(登记)**:会话列表写族(归档/取消归档/会话删除/已读/聚焦/拉黑)仍经
LegacyConversationOperations 委托 :app(LegacyConversationModule → BDO)——不在本票 31
点口径内,若收口另案(量级约 6 方法,机械与 T3.2/T3.3 同构)。

(执行时逐条销账)
