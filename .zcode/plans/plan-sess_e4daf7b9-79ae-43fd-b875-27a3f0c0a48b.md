# Legacy DB 残余面迁移（S12 票：绞杀收官）

固定点 = 当前 HEAD `a8d3805e`。每族独立提交 + 测试门；提交用显式文件路径，**绕开工作区未提交的 RingLog 改动**（BugleApplication.kt、DebugScreen.kt、core/data/.../debug/RingLog.kt 一律不碰不提交）。

## A 族：会话列表写族收口（S9 登记另案的承接）

1. `SyncConversationOrchestrator` 新增「会话列表写族」段（raw SQL 风格随文件，语义锚 BDO 行号）：archiveConversation / deleteConversation（withTransaction 照 BDO:456-516：MAX_VALUE 全删；否则 ≤cutoff 删 + 草稿(3)删 + 计数判空；空则删会话行）/ markConversationMessagesRead / setDestinationBlocked / conversationFromOtherParticipantDestination / conversationTelephonyMessageUris；threadIdForConversation 提为 internal。
2. `TelephonySmsGateway`（接口+生产实现+4 fake）+2：deleteTelephonyThread（MmsUtils:754 移植）、updateSmsReadStatus（MmsUtils:350-377 移植）。
3. `MessagingNotifier` +1：deleteConversationChannel（渠道 id = conversationId 原样，同 PeopleAndOptionsAccess 约定）；MessagingNotifierImpl 实现。
4. `ConversationUiAccess.UiReads` +2：setFocusedConversation、showDestinationBlockedToast；:app LegacyConversationUiReadsImpl 补实现。
5. `RoomConversationRepository` 翻转：构造去 legacy、加 notifier+uiReads；六方法直写（withContext(IO)）：归档/取消、deleteConversations（逐条保序：threadId→本地删→silent 通知→telephony 删线程或逐消息兜底→渠道删除）、markRead（telephony 回写→本地置位→refreshAfterMarkRead）、聚焦、拉黑（置位→反查/联动归档→toast）。
6. 删除：core/domain LegacyConversationOperations、:app LegacyConversationModule、测试 FailingLegacyConversationOperations；相关 KDoc 去旧指针。
7. 测试：DelegationTest 委托腿→直写行断言裁判（照 RoomMessageLifecycleTest 模式）；ConversationDaoTest/GetOrCreateTest/ParticipantOptionsQueriesTest 构造参更新；SmokeCharacterizationTest+桥改构造 orchestrator+gateway 真链；feature 层 fake 不动。

## B 族：MMS 接收缝 DB 半边下沉

1. 新建 `core/data/mms/MmsPlaceholderWriter`（collaborator 同 MmsReceiveFinalizer）：insertPlaceholder（旧 ReceiveMmsMessageAction:82-148 零漂移：收件人→发件人解析→blocked→autoDownload→会话 get-or-create(archived=blocked)→focused/observable（read=focused、seen=observable||blocked）→事务：参与者两行+MessageEntity（104/101、protocol=通知?2:1、rawStatus 照旧、retry_start 仅 auto=received）→部件行（共享过滤）→SyncAccess 脏标记→manual 元数据刷新+无条件 self-id 广播→回传 row+manual toast 载荷）；settleDownloadFailure（读行取 toast 载荷+元数据刷新）。部件过滤/文本拼接 helper 从 MmsReceiveFinalizer 提 internal 共享。
2. LegacyMmsOperations 收窄：删 selfNormalizedDestination/onNewMessageInserted/insertMmsPlaceholderInTransaction/onDownloadSettledFailure；留 selfCanonicalNumber/prepareImagePart/finalizeDownloadedMms；增 loadMmsRecord（loadMms 投影复用 FinalizedMmsRecord）、allowMmsAutoRetrieve（:app 偏好读）、onPlaceholderManualSettled（manual toast+BugleNotifications）、onDownloadSettledFailureUi（toast+UPDATE_ERRORS）。Impl 相应收窄。
3. ReceiveMmsUseCase 改编排（writer 注入，KDoc 更新）；MmsEngineChannels 失败腿两段式；DataModule 供给点更新。
4. 测试：ReceiveMmsUseCaseTest fake 收窄+真 writer（内存库）；MmsEngineChannelsTest/MmsLaneEngineTest fake 更新；新增 MmsPlaceholderWriterTest（auto/manual/blocked/失败收尾）。

## C 族：设置页残余

- ConversationDao +1 suspend 查询（participants WHERE sub_id <> -2，投影照旧）；DataStoreSettingsRepositoryImpl 注入 BugleDatabase，querySelfRows 改 DAO；setPhoneNumber → ParticipantRefreshAccess.refreshSelfParticipants(context)。legacy ParticipantRefresh 本体与 Factory.contactContentObserver 死线不删（BDO 内部仍引用），票据登记终局清理。

## 验收门与收尾

1. 每族提交前跑受影响模块测试；最终 assembleDebug + 全仓 test（Windows 文件锁重试惯例）。
2. 票据 docs/tickets/s12-legacy-db-closeout.md + remaining-roadmap.md 回写（登记：通知栈读库面→S11 之后收尾（用户拍板）；legacy ParticipantRefresh+Factory 死线→终局）。
3. 提交切分：A / B / C / 票据 四个提交（gpgsign=false，显式文件路径）。
4. code-review 双轴复审（固定点 a8d3805e...HEAD），聚合报告。

## 风险与零漂移锚

- deleteConversation 的 cutoff/草稿/级联语义最高危 → 行断言裁判 + BDO 行号锚 KDoc。
- placeholder 的 seen 并 blocked、retry_start 仅 auto 两处差异显式进 KDoc+断言。
- markRead 通知面换 notifier.refreshAfterMarkRead（S4 现代等价面）。
- 聚焦/toast 经 UiReads 最小缝（非 DB），票据登记理由。