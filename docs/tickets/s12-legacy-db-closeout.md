# S12 票面:legacy db 残余面收口(2026-10-08 立案并实施)

目标:全仓扫描 legacy db 相关节码,把先前未迁移的调用路径全部迁入新世界
(`:core:data` Room 直写/仓库/编排器),兑现 `LegacyMmsOperations` 接口 KDoc 的
"DB 写路径统一时撤除 DB 面"承诺,并承接 S9 登记的"会话列表写族另案"。
ADR-0001 绞杀就此收官:生产代码对 bugle_db 的 legacy 触点只剩通知栈读库面(登记
S11 之后收尾)与 src/ 基建本体(稳定期务实清理)。

## 范围拍板(2026-10-08,用户)

- **A+B+C 全做**:A = 会话列表写族(S9 另案);B = MMS 接收缝 DB 半边;C = 设置页残余。
- **通知栈读库面不动,放 S11 后面做**(用户:S11 主要是可靠性增强,先不动这个)。
- src/ 基建(DatabaseHelper/DatabaseWrapper/BDO 壳)→ 稳定期务实清理(2026-10-03 既定)。

## 扫描结论(2026-10-08 全量盘点)

生产代码对 bugle_db 的 legacy 触点(BDO 直调 / `DataModel.get().getDatabase()` 直读):

| 族 | 位置 | 内容 |
|---|---|---|
| A | app/.../datamodel/LegacyConversationModule.kt | 6 方法 7 操作:归档/取消归档、会话删除(本地删+telephony 删线程+逐消息兜底+渠道删除)、标已读(telephony 回写+本地 READ/SEEN+通知)、聚焦/取消聚焦(DataModel 内存态)、拉黑/解拉黑(置位+联动归档+toast) |
| B | app/.../action/LegacyMmsOperationsImpl.kt | 占位行事务(insertMmsPlaceholderInTransaction)、失败收尾 DB 腿(readMessageData+refreshConversationMetadata)、selfNormalizedDestination(getOrCreateSelf)、onNewMessageInserted(SyncAccess 转发) |
| C | app/.../datamodel/DataStoreSettingsRepository.kt | querySelfRows 的 participants rawQuery 直读;setPhoneNumber → src/ParticipantRefresh.refreshSelfParticipants() |
| 不动 | src/MessageNotificationState.kt ×4 + BugleNotifications.kt:840 | 通知栈读库面(ConversationListItemData/BDO 直读)→ S11 之后收尾 |
| 不动 | src/ParticipantRefresh.kt + Factory.contactContentObserver | C 落地后零外部调用者,连同死线登记终局清理(BDO.getOrCreateParticipantInTransaction 内部仍引用,不可先删) |

## 回写

### A 族:会话列表写族 Room 直写收口(8e13e078)

- **编排器新增写族段**(SyncConversationOrchestrator;raw SQL 风格随文件,语义逐条锚 BDO
  行号):archiveConversation(:594-602)/deleteConversation(:456-516:MAX_VALUE 全删;否则
  ≤cutoff 删 + 草稿腿独立于 cutoff(b/20262204)+ 计数判空,空则删会话行)/
  markConversationMessagesRead(MarkAsReadAction 本地腿,(read!=1 OR seen!=1) 谓词保形)/
  setDestinationBlocked(:1646-1656)/conversationFromOtherParticipantDestination(:1660-1676)/
  conversationTelephonyMessageUris(兜底腿读取);threadIdForConversation 提 internal。
- **TelephonySmsGateway**:markThreadRead 补 MMS 腿(旧 updateSmsReadStatus 本就双表,
  X3 按票面只做 SMS 侧,此处收口;MMS date 秒 = 毫秒/1000)+ deleteTelephonyThread
  (MmsUtils.kt:754-764 移植,Threads URI 级联,cutoff 分流)。生产实现 + 4 测试 fake 同步。
- **MessagingNotifier.deleteConversationChannel**(MessagingNotifierImpl 承接
  NotificationsUtil.kt:60-64 旧腿;渠道 id = conversationId 原样,与 PeopleAndOptionsAccess
  创建约定同源——该渠道仍在岗,不是死腿)。
- **ConversationUiAccess.UiReads +2**:setFocusedConversation(DataModel:56-58 内存抑制态,
  非 DB)、showDestinationBlockedToast(BugleActionToasts 同文案;资源在 :app,经缝触达)。
  LegacyConversationUiReadsImpl 补实现。
- **RoomConversationRepository 六写方法直写**(withContext(IO),旧 DeleteConversationAction
  顺序零漂移):threadId → 本地删事务 → true 才静默通知 → telephony 删线程或逐消息兜底 →
  渠道删除;markRead = telephony 回写(MAX)→ 本地置位 → notifier.refreshAfterMarkRead
  (S4 现代通知面);拉黑 = 置位 → 反查/联动归档 → toast。
- **删除**:LegacyConversationOperations(domain)/LegacyConversationModule(:app)/
  FailingLegacyConversationOperations + RoomConversationRepositoryDelegationTest(测试)。
- **裁判**:新增 RoomConversationRepositoryLifecycleTest(真库直写行断言,补齐 legacy 时代
  **没有**特征裁判的 archive/delete/block 面;记录型 gateway/notifier/uiReads 捕获副作用)+
  读路径哨兵换血(FailingConversationWriteFakes 三件);SmokeCharacterizationTest 改造为
  真直写链(markRead 仍是唯一真实链裁判:telephony Sms+Mms 双写断言保留,构造经
  SmokeTestCoroutinesBridge 重写)。

### B 族:MMS 接收缝 DB 半边下沉(f14516bc)

- **新建 MmsPlaceholderWriter**(:core:data/mms;collaborator 同 MmsReceiveFinalizer):
  - `insertPlaceholder` = 旧 ReceiveMmsMessageAction :82-148 零漂移:网关**原始**收件人
    查询(不经编排器 unknown-sender 兜底缓存形态)→ 1:1 短路/addr 表 → unknown 兜底 →
    blocked → autoDownload = !blocked && allowAutoRetrieve → 会话 get-or-create
    (archived=blocked)→ 焦点/可观察读点 → 事务:参与者两行 + 消息行组装
    (104/101;protocol = 通知?2:1;rawStatus 照旧 <100 取 retrieveStatus;retry_start
    仅 auto = received)+ 部件行 → manual 分支:元数据刷新 + **无条件** self id 广播
    quirk + toast 载荷过桥。sync 脏标记不在此调(旧 :74-76 用例在 PDU 处理前直调)。
  - `settleDownloadFailure` = 失败收尾 DB 腿:auto 读占位行取 toast 载荷(旧 :356-360,
    读面在刷新前,行缺失同旧跳过)+ 会话元数据刷新(旧 :530-533,auto-switch 开不保归档)。
  - `selfNormalizedDestination` = getOrCreateSelf 副作用保留(orchestrator 参与者两步)。
- **共享化**:部件行装配(buildMmsPartRows)/文本拼接(joinedMmsMessageText)从
  MmsReceiveFinalizer 提为文件内 internal 顶层,占位行与最终落行消除双写。
- **LegacyMmsOperations 收窄**:删 selfNormalizedDestination/onNewMessageInserted/
  insertMmsPlaceholderInTransaction/onDownloadSettledFailure 四 DB 面;增 loadMmsRecord
  (loadMms 投影,FinalizedMmsRecord 复用)/allowMmsAutoRetrieve(偏好+漫游,原样留 :app)/
  onPlaceholderManualSettled(onMessageReceived toast + UPDATE_ALL)/
  onDownloadSettledFailureUi(两分支 toast + 106 时 UPDATE_ERRORS);finalizeDownloadedMms
  保持(C4 形态)。:app 适配器投影抽 projectLoadedMms 双腿共用。
- **编排改道**:ReceiveMmsUseCase 注入 writer(KDoc"事务语义在 legacy"改"在 :core:data");
  MmsEngineChannels 下载成功段的 SyncAccess 直连(:214 不再经缝)+ 失败腿两段式
  (writer DB 腿 → 缝 UI 腿);DataModule:mmsPlaceholderWriter 供给点 + 三处构造更新。
- **裁判**:新增 MmsPlaceholderWriterTest(101/104 行级断言、blocked 归档 + seen 并
  blocked、retry_start 仅 auto、settle 载荷/行缺失);ReceiveMmsUseCaseTest 换真 writer
  (占位行真实落库);两引擎测试 fake 收窄——**lane 测试 settle 记录即止**(引擎
  BackgroundWork 作用域异步跑真 DB 腿会与 tearDown 的 db.close() 竞态,真腿由
  MmsPlaceholderWriterTest/MmsEngineChannelsTest 在同步上下文裁判)。

### C 族:设置页残余收口(64937779)

- ConversationDao.settingsSelfRows(投影/无 DISTINCT/`sub_id <> -2` 哨兵照旧
  SettingsData.java:141-146)+ SettingsHubSelfRow + DataModule.conversationDao 供给点
  (:app 依赖面经 DAO 接口,不触 Room 超类型——BugleDatabase 直注入会因 room-runtime
  非 :app 可见而编译失败,DAO 注入是既定先例 debugDao/notificationDao 的路数)。
- DataStoreSettingsRepositoryImpl:注入 ConversationDao 替代 rawQuery;setPhoneNumber 的
  src/ParticipantRefresh.refreshSelfParticipants() → ParticipantRefreshAccess(现代栈
  单一入口;runCatching 兜底,无 Hilt 图的测试环境安全)。

## 登记差异(旧行为 → 新位置 → 原因)

1. **拉黑反查会话**:旧直查反规范化列 `other_participant_normalized_destination`(仅在
   fillParticipantData 单参与者分支写入,BDO:435-447)→ **该列不在 X1 Room 映射列集**,
   改走 conversation_participants ⋈ participants 的 join + `participant_count = 1`
   (保住旧列"仅 1:1 会话写入"语义;调用场景 = 拉黑列表行的 1:1 反查)。
2. **逐消息删兜底腿恒空表**:旧 deleteConversationMessagesFromTelephony 在本地删成功
   **之后**执行(原 DeleteConversationAction 同序)——此刻消息行已删,读取恒空,该腿
   实际 no-op(遗留怪状)。腿形状原样保留 + 测试锚注释;修复属行为变更另票。
3. **markThreadRead 补 MMS 腿**:旧 updateSmsReadStatus 本就双表,SMS-only 是 X3 的票面
   裁剪;S12 消费(会话级标已读)时收口(语义 = 修复历史裁剪,非新差异)。
4. **markRead 通知面**:旧 BugleNotifications.update(false, UPDATE_ALL) →
   notifier.refreshAfterMarkRead(S4 现代等价面:cancel 单会话通知 + 静默重建)。
5. **B 族失败收尾顺序**:旧 toast 先于元数据刷新(toast 为主线程 post,异步不可观测);
   新序 = DB 读载荷 → 刷新 → :app toast/错误通知。DB 读序保持(载荷在刷新前读)。
6. **不可解析会话 id 的早退**:旧空 id 走 LogUtil 噪音 + DB 空操作自然早退;新链
   toLongOrNull 早退(telephony/渠道腿同样不执行,与旧 false 早退同效;日志噪音不搬,
   T3.2 同理由)。
7. **删除腿的通知面**:旧 BugleNotifications.update(true, null, UPDATE_MESSAGES) →
   notifier.updateMessages(silent = true)(S4 现代等价面;A 族 KDoc"顺序零漂移"不含
   通知腿替换,与 markRead 的登记差异④同性质)。

## 验收门

- :core:data + :core:domain + :app + :feature:conversationlist + :feature:conversation
  testDebugUnitTest 全绿(每族提交前);全仓 testDebugUnitTest + test + assembleDebug
  终门通过(2026-10-08)。
- 裁判面增量:RoomConversationRepositoryLifecycleTest(archive/delete/block 直写行断言,
  其中 markRead 的真实链裁判仍在 :app SmokeCharacterizationTest)+ MmsPlaceholderWriterTest
  (占位/失败收尾行级)+ ConversationDaoTest settingsSelfRows 投影用例。

## 登记不排期

- **通知栈读库面**(MessageNotificationState ×4 处 getDatabase + BugleNotifications:840
  + ConversationListItemData.getExistingConversation):与 S11 通知语义重整强耦合,
  用户拍板 S11 之后收尾。
- **src/ParticipantRefresh.kt 本体 + Factory.contactContentObserver 死线**:C 落地后
  零外部调用者,但 BDO.getOrCreateParticipantInTransaction 内部仍引用
  (refreshParticipant 钩子)——随 src/ 基建归稳定期务实清理。
- **BDO 其余函数**:A/B 落地后生产调用仅剩通知栈一处(getSelfSubscriptionId)+
  src/ 内部互调;类级删除随通知栈收尾 + 终局清理。
- **打磨池(S12 复审 judgement call,不扣功能)**:①ConversationUiAccess.UiReads 自
  S12 增写面(setFocusedConversation/showDestinationBlockedToast)后名不副实,宜更名
  UiBoundary/UiAccess(涉 3 模块 ~15 处,机械更名另窗);②MmsPlaceholderWriter 与
  MmsReceiveFinalizer 的构造四元组(context/database/gateway/orchestratorFactory)在
  DataModule 与 3 处测试装配点重复,可提共享工厂。
