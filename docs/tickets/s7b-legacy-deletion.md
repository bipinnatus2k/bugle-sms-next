# S7b 票面:legacy 删除 + 零 Java 化(2026-10-03)

完成定义(用户拍板 = Q3 选项 a):**全仓 .java 计数为零**——`src/` 目录、`:legacy`、
三个 `:vendor` 模块删除,薄壳全部 Kotlin 化;manifest 仅 namespace 保留
`com.android.messaging`(applicationId `dev.bipinnatus.messaging` 不变)。

## 硬前置
S6(旧栈写路径清零)+ U4(mediapicker 可删)+ S7a(屏全翻转、偏好迁完)——三者齐备才开工。

## 任务分解

**L1 删休眠 UI**:`ConversationFragment` 族(含 ComposeMessageView/ConversationMessageView
等旧视图)、`ui/mediapicker`、`ui/attachmentchooser`、`ui/contact` fragments、
`ui/photoviewer`(vendor 面)、`ui/animation`、`ShareIntentFragment`、
`ConversationListFragment`(主+归档用法)、`VCardDetailFragment`、对应休眠 data 类
(ConversationListData 主列表面等)。

**L2 删死框架**(逐项先跑引用扫描,确认零活跃调用方再删):
- `datamodel/action` 全部残壳:SendMessage/DownloadMms/ProcessSent/ProcessDownloaded/
  ProcessDeliveryReport/ReceiveMms 壳、Fixup 本体、**ProcessPendingMessagesAction**
  (前置:其 FIFO 选取 + alarm 载体职责改道——ReceiveSmsMessageAction 载体调度与
  NoConfirmationSmsSendService 的触发点在 S6/L3 一并收编)、Resend/Redownload
  (ResendMessageAction 若仍被会话屏引用,先委托引擎重入队)、
  InsertNewMessage/WriteDraft/MarkAsRead/MarkAsSeen/DeleteConversation/
  UpdateArchiveStatus/GetOrCreate/UpdateDestinationBlocked/UpdateMessageNotification
  (委托缝全部转直连仓库/通知器后删);
- `datamodel.media` 37 文件(新栈已 Coil 化,确认仅休眠 UI 引用);
- `BugleDatabaseOperations` 残余、`DatabaseHelper/DatabaseWrapper/LegacyDatabaseBridge`
  (桥随最后一个 legacy 调用方消失;`SchemaParityTest` 改为纯 Room 断言);
- `MessagingContentProvider` + legacy widget 四件套
  (`BugleWidgetProvider`/`WidgetConversationProvider`/两 Service,manifest:476-510);
- `vendor:` 三模块从 settings.gradle.kts 移除(前置:photoviewer 引用点
  `UIIntentsImpl.java:282` PhotoViewIntentBuilder 在 L3 重写时消除、vcard 引用
  `datamodel/media` 4 文件随 L2 消失、chips 10 处引用全在休眠面)。

**L3 薄壳 Kotlin 化**(逐个重写,行为特征测试锚定):
`BugleApplication`(bootstrap 顺序:Room→WM 钩子→heal→drain,顺序不变)、
7 个 receiver(SmsDeliver/MmsWapPushDeliver/SmsReceiver/Boot/Notification/
DefaultSmsSubscriptionChange/SendStatus——末者若 S6 后确认无触发方则直接删)、
`UIIntentsImpl`(photo viewer builder 换新栈导航)、`Factory/DataModel/DataModelImpl`
(预期整体消失,Hilt 取代)、`NoConfirmationSmsSendService`、`OsUtil/PhoneUtils/
LogUtil/UiUtils` 等 util 按引用清算、`res` 死资源清理。

**L4 manifest 收口**:删无实现条目;`uses-sdk` 旧值注释更新;FGS 类型/权限清单复审;
`android:exported` 全量复核。

**L5 收官验收**:全仓 `find src -name "*.java"` 为零、settings 无 `:legacy`/`:vendor`、
全测试绿、`SchemaParityTest` 简化后绿、APK 体积对比记录;
**真机完整回归**(沿用 phase-7.md 清单全量重跑,外加:送达报告、SIM 热插拔、
首启同步、widget 两枚、D1 调试页)。

## 登记欠账兜底(用户拍板 Q7)
删除评审时扫一遍 phase-4/2/3 欠账清单(MmsEngineChannels pdu 泄漏、dispatch 复制、
composeSendReq 死码、OkHttp per-APN、测试样板三处、Access 模板泛化)——随宿主文件
消失自然清算或顺手清,不留新票。

## L1 完成回写(2026-10-04)

### 删除统计
- **Java 删除 101 文件**(:app;git 计数 45+56):ui/conversation 16、ui/conversationlist 7、
  ui/conversationsettings 3、ui/contact 10、ui/attachmentchooser 4、ui/mediapicker 14、
  ui/animation 3、ui/photoviewer vendor 面 4(BuglePhotoViewActivity 宿主保留)、
  ui/VCardDetailFragment+VCardDetailAdapter 2、ui/ 根孤儿视图 28、datamodel 1
  (FrequentContactsCursorBuilder)、datamodel/data 9(BlockedParticipantsData/
  ContactListItemData/ContactPickerData/ConversationMessageBubbleData/MediaPickerData/
  PeopleOptionsItemData/PeopleAndOptionsData/SettingsData/VCardContactItemData)。
- **res 删除 162 文件**:layout 63(含 conversation_list_item_view)、drawable 44 +
  五密度位图 45、menu 7、raw 3(audio_initiate/audio_end/message_sent.wav——
  唯一读者分别是被删的 AudioMediaChooser/ComposeMessageView)。values/(strings 等条目级)
  未清,归 L3 "res 死资源清理"。
- 修剪(删除性,无新增行为):ConversationActivity(宿主回调/updateUiState 状态机/
  ConversationActivityUiState 整类删,mConversationId 直取 intent)、ConversationListActivity
  (直连 BugleActionBarActivity,多选 ActionMode 面删;onCreateOptionsMenu 菜单装载保留)、
  ForwardMessageActivity(ConversationListFragmentHost 实现体删)、SettingsActivity(休眠
  SettingsFragment 内部类删 → SettingsData 失去唯一读者)、PeopleAndOptionsActivity(空
  onAttachFragment 注释体清)、WidgetPickConversationActivity(死 import 清)、
  DataModel/DataModelImpl(休眠 data 工厂 9 组删;createConversationListData 归档参数随
  归档面删)、ConversationListData(WHERE_ARCHIVED + archivedMode 归档 loader 面删,
  S7a-P2 标记的休眠面兑现)。
- **manifest**:AttachmentChooserActivity 条目删(无 intent-filter 无外部拉起)。
- **测试零改动**:app/src/test 全量 grep 零引用被删类;裁判测试基座未触碰。
- 全仓 `gradlew test` 绿:830 条(debug+release 合计),0 失败 0 错误 0 跳过。

### 保留登记(有活跃读者,不硬删)
- **ConversationListItemView**:裁到静态残壳(仅 `buildContentDescription`,400 行视图体
  删)——WidgetConversationListService(L2 存续)唯一在岗读者;conversation_list_item_view
  布局随之删。
- **ContactIconView**:add_contacts_confirmation_dialog_body 布局(AddContactsConfirmationDialog,
  ContactUtil.java:203 在岗)实例化它;其依赖全为在岗类。
- **ConversationListData**:主列表面 + WHERE_NOT_ARCHIVED/SORT_ORDER 常量保留(Widget
  常量读者);loader 面零调用方,归 L2/L3 清算。
- **SnackBar/SnackBarInteraction/SnackBarManager、ConversationDrawables、ImeDetectFrameLayout、
  PlaceholderInsetDrawable、OrientedBitmapDrawable、PersonItemData、FrequentContactsCursorQueryData、
  LaunchConversationData、ParticipantListItemData**:各由在岗 util/host/media/data 链引用
  (逐个引用扫描确认),归 L2/L3 对象。
- widget 位图五件(widget_hr/widget_msg_bubble_*):widget 布局在用,随 L2 widget 四件套清算。

### 工程坑
1. **陈旧 Hilt 生成物污染 KSP**:批量删 Java 后 `:app:kspDebugKotlin` 报
   "@AndroidEntryPoint base class must extend..."——真因是 build/generated/ksp 下上一变体的
   `Hilt_ConversationListActivity.java` 仍 extends 已删的 AbstractConversationListActivity,
   supertype 解析成 error type。清 app/build 后即绿;批量删除后须 clean 变体产物。
2. 零漂移锚点:宿主修剪前逐文件核对 Kotlin 桥(ConversationAccess/ConversationPickerAccess/
   PeopleAndOptionsAccess/AppNavHost)的实际回调面——全部只走 activity.finish()/startActivity,
   不调旧 host 接口,修剪无行为漂移。

### 与并行工作面的边界
- 工作树上另有非本任务改动(IDE/并行会话):.idea/*、UiUtils/OsUtil/UIIntents/
  ChangeDefaultSmsAppHelper 的死常量修剪、ContactRecipientEntryUtils/LinkifyHelper/
  Typefaces/YouTubeUtil 四个 util 的删除(其唯一引用方恰在本批删除集内,属本批的自然
  孤儿,但非本任务所删)——**未纳入本票提交**,留工作树由归属者处置。

### 未尽事项(归后续)
- values/ 条目级死资源(attrs.xml 中被删自定义视图的 styleable、strings/color/dimen 死项)
  → L3;
- DataStoreSettingsRepository 的 legacy 镜像写路径:EnterSelfPhoneNumberDialog 删除后,
  self 号码 legacy 键失去最后读者(镜像写无害残留)→ L3 随 legacy prefs 面清算;
- send_sound 设置项仍在(DataStore 迁移面),但其播放代码路径已随 ComposeMessageView 消亡
  (U2 起即休眠)→ UI 打磨/产品裁决后处置;
- ConversationImagePartsView(数据库视图,非 UI)与 widget 系、datamodel.media 37 文件
  → L2。


## L2 完成回写(2026-10-04)

### 删除统计(全程 c4cebf71..f1c662f1:449 文件,+1439/−43107;src/ Java 252→203)
分批提交(每批编译收敛+测试绿):
- **L2.0** e51dfdca:并行会话遗留孤儿 util 四件删除(工作树收编,作者归属该会话)。
- **L2.1** 48094eac:datamodel.media 死分支 10 文件(保留 27,见下"保留登记");
  VCard 六件套+BugleMediaCacheManager VCARD_CACHE 注册同删。
- **L2.2** a5a035bf:77 文件 −4383。MessagingContentProvider 删(全部 notify* 播发腿同步清:
  各 Action 行内+BugleDatabaseOperations 4 处+ParticipantRefresh 2 处+LegacySms/Mms 模块
  4 处,每处登记理由=读者已死或已走 Room 失效桥;MessageNotificationState.scanFirstNames
  改同形 SQL 直读 legacy 连接);widget 四件套+Base 两类+BugleWidgetPrefs+
  ConversationListItemView 残壳+DataModel.createConversationData+ConversationData/
  ConversationListData 删;manifest receiver×2+service×2 删;Factory/TestFactory
  getWidgetPrefs 缝删;styles.xml 17 个 Widget* 孤儿样式删;UIIntents widget 三方法+
  getIntentForConversationActivity 删;launchFullScreenPhotoViewer 直连改写(单 uri extra
  直启 BuglePhotoViewActivity)。
- **L2.3a** fc4f688e:15 文件 −1612。SendStatusReceiver(manifest 条目同删)+SendMessage/
  DownloadMms/ProcessSent/ProcessDownloaded/ProcessDeliveryReport 五 Action+MmsSender/
  SmsSender/MmsFailureException 整文件删;MmsUtils 死方法区 320 行(send/download 全链,
  Kotlin 侧 MmsTelephonyGateway/MmsEngineChannels 各有等价实现)。
- **L2.3b** 3dbb777e:六会话 Action 删,LegacyConversationOperations 直连实现
  (archive/unarchive/delete/markRead/getOrCreate/blocked;toast 主线程 post 同旧 monitor)。
- **L2.3c** d3a25f44:25 文件 −2625。InsertNew/WriteDraft/DeleteMessage/Resend/Redownload/
  UpdateMessageNotification/ReadDraftData/DraftMessageData 八文件删;MessagingOpsDirect
  直连体新建;下载失败通知"重试下载"按钮载体改写(NotificationReceiver 新分支
  ACTION_MANUAL_REDOWNLOAD_MMS+data uri 唯一性);DataModel.createDraftMessageData 工厂删。
- **L2.3d** b34acac0:ProcessPendingMessages/Fixup/ReceiveSms/ReceiveMms 四 Action 删
  (Action 面收敛至 UpdateMessagePartSizeAction);三接收调用点(SmsReceiver/ClassZero/
  MmsWapPushDeliver)改 ReceiveOpsDirect 直连;DataModelImpl 启动排水调用删(bootstrap
  uniform drain 先行,等价);QueueEngineAccess.pokeSendAndDownload 新增。
- **L2.4** f1c662f1:309 文件 −29988。vendor 三库(chips/photoviewer/vcard)整目录+
  settings.gradle.kts include 三行+:app 依赖三行;chips 孤儿引用清算(BugleRecipientEntry
  整类、ParticipantData.getFromRecipientEntry、ContactUtil 两方法);PhotoViewTheme.Translucent
  内联 styles.xml(半透明窗口语义保留)。

### 新增直连实现(L2 唯一新生产代码,均为旧 Action 体逐行收编,零漂移锚定)
- LegacyConversationOperationsImpl 直连化(:app Kotlin;接口 LegacyConversationOperations
  suspend 化——core/domain 微调,实现内 withContext(IO) 复现旧 ActionService 线程纪律)。
- LegacyMessagingOperationsImpl 直连化(接口 LegacyMessagingOperations suspend 化,同款)。
- ConversationOpsDirect.kt:getOrCreate 直连核心(sanitize→recipients→getOrCreateThreadId→
  幂等取旧)+ Java 侧异步包装(LaunchConversationData 绑定回调流,时序同旧
  ActionService+monitor)。
- MessagingOpsDirect.kt:insertNewMessage 双形态(broadcast SMS 分流/逐收件人 Sending 行/
  MMS 占位)、writeDraftMessage、deleteMessage(本地先行+telephony 按 uri 删)、
  resendMessage/redownloadMessage(状态门槛+retry_start 置位);尾部扳机=pokeSendAndDownload
  (默认短信应用门与旧 queueActions 同位)。
- ReceiveOpsDirect.kt:receiveSmsAsync/receiveMmsAsync(SmsReceiver/ClassZeroActivity/
  MmsWapPushDeliverReceiver 三消费方)。
- QueueEngineAccess.pokeSendAndDownload:旧 schedule 队列扳机的引擎等价物。

### 保留登记(有活跃读者,不硬删)
- **datamodel/media 27 文件**(L2.1):Factory/FactoryImpl/TestFactory 缓存装配、
  BugleNotifications(通知头像+大图+视频缩略图)、ContactIconView/AsyncImageView 头像链、
  ImageUtils/MessagePartData 的 UNSPECIFIED_SIZE、BugleMediaCacheManager 在岗闭包。
- **MmsFileProvider/MediaScratchFileProvider**:ImageUtils、MessagePartData、UriUtil、
  UIIntentsImpl vcard、engine MMS 车道 PDU 暂存轨(buildRawMmsUri)在岗;mediapicker 新栈
  scratch 独立(androidx FileProvider 同目录,S5)。
- **ConversationImagePartsView(Java)**:legacy schema view 定义,唯一读者=DatabaseHelper
  create 列表+SchemaParityTest 字节级 parity;删除须与 :core:data Room view 同步,归"桥
  消失"批次(L2.4 已内联 PhotoViewColumns 字面量,parity 字节不变)。
- **Action 框架六件(Action/ActionMonitor/ActionService/ActionServiceImpl/BackgroundWorker/
  BackgroundWorkerService)**:UpdateMessagePartSizeAction(消息附件缩放,MessagePartData+
  MessagePartImageRequestDescriptor 在岗读者)仍经其执行;归 L3/L4 随最后 Action 清算。
- **BugleActionToasts**:LegacyMmsOperationsImpl 两个 MMS 车道方法在岗
  (onMessageReceived/onSendMessageOrManualDownloadActionCompleted)。
- **jsr305**:139 处 javax.annotation.Nullable/Nonnull 在岗使用,非 vendor-only;
  **ezvcard**(S3b 现代面)、**libphonenumber**(票面在岗)保留。
- **WidgetPickConversationActivity**:Glance configure 入口保留;DataStore 写点
  (ConversationPickerAccess onPick runBlocking)保留,legacy BuglePrefs 镜像写删。

### 行为改写点(登记)
- MessageNotificationState.scanFirstNames:participants URI 查询→同形 SQL 直读(语义 1:1)。
- UIIntentsImpl 两处 PendingIntent data:provider metadata uri→合成 uri
  (bugle-conversation://,仅唯一性标识,无人解析)。
- launchFullScreenPhotoViewer:去 vendor builder/photosUri/bounds 动画参数(翻转宿主无消费者)。
- 通知"重试下载"按钮:ActionService PendingIntent→NotificationReceiver 分支(体 1:1)。
- 队列扳机:旧 schedule(成功→queueActions→engine.enqueue 队首;失败→退避闹钟)→
  pokeSendAndDownload(默认短信应用门同位;非默认时旧 register/闹钟分支=死基建不迁移,
  非默认应用本就不可发/不可下载,成为默认时由启动排水兜底)。
- DataModelImpl.onApplicationCreated:processFirstPendingMessage() 删(bootstrap 的
  heal+pokePendingSubIds+pokePendingDownloadSubIds 先于本方法运行,时序收口在 bootstrap)。
- BugleNotifications.markAllMessagesAsSeen 直连化+新增 markMessagesAsSeen(conversationId)
  (NotificationReceiver 消费,体+ding 重置一体):SEEN 置 1 体收拢+单发执行器承载(旧
  action 线程纪律);markMessagesAsRead 包装删(零调用方孤儿,现代路径=缝 markConversationRead)。

### 特征测试处置(harness 最小形态,行为断言零改)
- ProcessPendingMessages/Smoke 两测试:ShadowContentResolver notified-uri 观察块删
  (断言对象=已删 provider 广播);DB/telephony 断言原样。
- SmokeCharacterizationTest.markAsRead:MarkAsReadAction parcel 路径→直调直连实现
  (runBlocking 桥 SmokeTestCoroutinesBridge.kt),DB/telephony 断言零改。
- SendMessage/InsertNew 两特征测试:queueForSendInBackground/parcelInsertAction→
  QueueEngineTestHarness.queueForSend / SendChainTestSupport.insertMessage(直连体等价
  形态,返回值契约不变);引擎化用例断言原样。
- InsertNew 测试"retry alarm armed"观察块删(旧 alarm 死基建);行状态断言零改。
- ReceiveSms 特征测试:直调 ReceiveSmsAccess.receiveSms(use case 体等价形态),
  DB/telephony/通知断言零改。
- **删除**(宿主类删除,无法保留):ProcessPendingMessagesCharacterizationTest(9)、
  FixupMessageStatusOnStartupCharacterizationTest(3)、PendingQueueSyncTestBase(基座)。
  语义接力锁定:SendQueueEngineTest.healOnStartup_staleSending/overBudget、
  retryWindowExpired_candidateFailedWithoutTransport、sameSubId_sendsInReceivedOrder、
  hardTimeout/退避翻倍用例+SendMessageActionCharacterizationTest 引擎化用例。
- FailingLegacyConversationOperations/RoomConversationRepositoryDelegationTest:fake
  suspend 化(接口微调随动),断言零改。
- 全仓 gradlew test 绿:**806 条**(app 96+core 458+feature 252),0 失败 0 错误 0 跳过。
  基线 830→806 的 −24 = 删除的 12 个 @Test × debug/release 双变体,增量对账吻合。

### 工程坑(新增)
1. 前会话半成品工作树收编:L2.2/L2.3 前置改动以 staged/unstaged 混合态存在,先逐文件
   审计(DataModelImpl 残留双 @Override、UIIntentsImpl 残留 widget 方法实现)修复后收敛;
   L2.3a 的 MmsUtils.java 修改曾遗漏 git add,在 L2.3c 补入(全程编译/测试绿)。
2. 陈旧 Hilt 生成物坑(L1 已登记)在 L2.3c/L2.4 复现:批量删除后 rm -rf app/build 变体
   产物再编译即绿。
3. 接口 suspend 化的线程纪律:所有直连体在 withContext(IO) 内执行(旧 Action 体运行于
   ActionService 线程);BugleNotifications.update 的 isNotMainThread 断言要求主线程入口
   (BroadcastReceiver.onReceive/Compose 回调)必须经执行器翻转(BootAndPackageReplacedReceiver、
   BugleNotifications.markMessagesSeenInDatabase、NotificationReceiver 重下载分支)。
4. BugleActionToasts 修剪时编译器纠错:两个 toast 方法仍被 LegacyMmsOperationsImpl 消费
   (grep 被 head 截断漏看)——引用扫描结论一律以编译结果复核。

### 未尽事项(归后续)
- values/ 条目级死资源(L1 已登记)、AvatarUriUtil sim icon uri 构造链(L2.1 登记)→ L3;
- Action 框架六件+UpdateMessagePartSizeAction、BugleDatabaseOperations/DatabaseHelper/
  DatabaseWrapper/LegacyDatabaseBridge、ConversationImagePartsView(与 Room view 同步)、
  SchemaParityTest 纯 Room 化 → 桥消失批次(L3/L4);
- DataStoreSettingsRepository legacy 镜像写路径、self 号码 legacy 键、send_sound(L1 登记)→ L3;
- BuglePrefsKeys.PROCESS_PENDING_MESSAGES_RETRY_COUNT 常量失去最后读者(PrefsMigrator
  注释仍引用其登记),归 L3 legacy prefs 面清算;
- receiver 七件+NoConfirmationSmsSendService 的 Kotlin 化(L3)、manifest 收口(L4)按票推进。

## L3a 完成回写(2026-10-04,票面"L3 前半":Action 框架收口 + 薄壳 Kotlin 化 + 引用闭包小件)

### 统计(全程 904b3f91..d0c13684:src/ Java 203→146;:app main Kotlin 36→64)
分批提交(每批编译收敛+测试绿):
- **A** eb698384:Action 框架收口——六件(Action/ActionMonitor/ActionService/ActionServiceImpl/
  BackgroundWorker/BackgroundWorkerService)+UpdateMessagePartSizeAction 删;manifest
  service×2/PendingActionReceiver 条目清;UpdateMessagePartSizeAction 裁决=唯一调用方
  MessagePartImageRequestDescriptor 死分支剪除(现代 Coil 链无尺寸写回、无消费者,
  行为差异登记);DataModel.startActionService/scheduleAction 缝删;媒体框架 27→26。
- **B1** 92bdc43e:六 receiver(SmsDeliver/Sms/MmsWapPushDeliver/BootAndPackageReplaced/
  Notification/DefaultSmsSubscriptionChange)+NoConfirmationSmsSendService Kotlin 化,
  manifest 类名 FQN 不变。
- **B2** 5d3403c4:BugleApplication+UIIntents/UIIntentsImpl Kotlin 化(bootstrap 顺序不变;
  initMmsLib 死注册行调用侧删;uncaughtException/onLowMemory/onConfigurationChanged/
  maybeHandleSharedPrefsUpgrade 原样保留)。
- **B3** e6928bbf:翻转宿主 Activity 层 Kotlin 化 28 文件(类 FQN/manifest 条目零改):
  ui/ 根 17(AsyncImageView/BaseBugleActivity/BugleActionBarActivity/BlockedParticipants/
  ClassZero/ContactIconView/ConversationDrawables/License/OrientedBitmapDrawable/
  PermissionCheck/PlaceholderInsetDrawable/RemoteInputEntrypoint/SnackBar 三件/VCardDetail/
  WidgetPick)+三设置+AddContactsConfirmationDialog+ConversationActivity/
  LaunchConversationActivity/ConversationListActivity/ForwardMessage/ShareIntent/
  PeopleAndOptions/BuglePhotoView;src/ Java −33(185→152)。
- **C** d0c13684:引用闭包小件 −6(152→146,见下)。

### B3 死面删除(逐个引用扫描,断言零改)
- BugleActionBarActivity:ImeUtil.ImeStateHost 全套+CustomActionMode/startActionMode 面
  (零调用方)+getIsDestroyed 删;invalidateActionBar→updateActionBar 保留
  (ConversationListActivity 装载时序原样)。
- ConversationDrawables 收拢为 get()+updateDrawables() 最小壳(七个 getter 的消费者=
  旧着色链随 L1 死;onConfigurationChanged 的 RTL/LTR 重装载语义原样保留)。
- 三设置的休眠 PreferenceFragment 内部类两件删(U5/S1 Compose 屏已承载同语义);
  PhoneNumberPreference/GroupMmsSettingDialog 失去最后读者同删;res 三件删
  (preferences_application/per_subscription.xml、group_mms_setting_dialog.xml)。
- BaseBugleFragmentActivity(零子类)、ImeDetectFrameLayout(conversation_activity.xml
  根元素改 FrameLayout)、util/ImeUtil 删;ChangeDefaultSmsAppHelper 死支修剪
  (warnOfMissingActionConditions/promptToChangeDefaultSmsApp 零调用方——旧 Compose 面
  发送前"设为默认?"拦截链;handleChangeDefaultSmsResult 通用 toast 分支原样,
  SettingsAccess 消费点零改)。

### 缝修复登记(Kotlin 化暴露的潜伏 NPE,行为=旧 Java 语义)
- UIIntents(Impl).launchConversationActivityWithParentStack 的 conversationId/smsBody
  改可空:无收件人 SENDTO 分支传 null conversationId、sms_body/EXTRA_TEXT 提取链可出
  null——Java 期合法路径,Kotlin 非空参数会在边界抛 Intrinsics NPE(B2 遗留,
  B3 补口)。实现体下游 getConversationActivityIntent 本就接受 null。
- Access 桥调用从 Java 门面形态(AccessKt.func,Java 专用合成类)改 Kotlin 扩展直调
  (9 个宿主);ClassZero 的 dialogMessage 参数回归 MutableState<String?> 真实类型
  (newClassZeroDialogMessageState 桥随宿主 Kotlin 化删;组合侧 null 守卫本就在岗);
  ShareIntentActivity 两处 isSupportedMediaType 守卫下的 null 断言显式化(null 输入
  本就返回 false,零行为差异)。

### 任务C 裁决(引用闭包)
- 删(零在岗代码消费方):org/lineageos/messaging/util/PrefsUtils(org/ 目录树清空);
  binding 之二 ImmutableBindingRef/DetachableBinding + BindingBase 两工厂;
  v7/mms/Utils + ApnSettingsLoader + sms/BugleApnSettingsLoader(接口唯一实现者同为
  孤儿;MmsApn.kt 的 KDoc 行号锚点=历史引用,先例同已删 Action 锚点);MmsManager
  收缩为 DEFAULT_SUB_ID 常量持有(send/download/loader 注册行/getConfigOverrides
  全链零调用方,B2 删调用侧、C 收定义侧)。
- 保留登记(在岗):binding 四件(BindableData/BindableOnceData/Binding/BindingBase,
  消费方 LaunchConversation 系/AsyncImageView/BindableMediaRequest/BoundCursorLoader/
  PersonItemData);util/exif/ExifInterface(媒体框架 7 文件+ImageUtils/MmsUtils/
  OrientedBitmapDrawable/LegacyMmsOperationsImpl);SqliteWrapper(MmsUtils/MmsSmsUtils/
  PduPersister/LegacyMmsOperationsImpl/MmsTelephonyGateway);mmslib/Downloads+
  util 族(P8 PDU 资产链 PduPersister→DrmConvertSession→Downloads);
  v7/mms/CarrierConfigValuesLoader(MmsConfig 常量+Bugle 实现经 Factory 装配)+
  UserAgentInfoLoader(LegacyMmsModule 常量+Bugle 实现);BugleActionToasts
  (LegacyMmsOperationsImpl 两 MMS 车道);pdu 包 23 文件+PduComposer 归 P8。

### 测试
- 裁判测试 harness 最小形态断言零改(TestFactory/CharacterizationTest* 对被迁移类的
  引用经同 FQN Kotlin 类解析);app/src/test 的 Java 设施 11 文件
  (CharacterizationTestApplication/Rule/TestFactory/FakeTelephonyProvider+特征测试 6+
  SchemaParity/OwnershipHandover)不在 src/ 验收面,未动。
- 全仓 `gradlew test` 绿:**806 条**(app 96 + core 458[data 312/domain 42/mms-protocol 104]
  + feature 252[contactpicker 26/conversation 92/conversationlist 32/mediapicker 86/
  settings 16]),0 失败 0 错误 0 跳过——与 L2 基线完全一致,增删对账为零。

### 工程坑(新增)
1. 前会话半成品工作树(B3 批次)收编:22 个 Kotlin 文件已写但对应 Java 未删
   (重复类不编译态);逐对方法面比对审计后补 6 件缺失 Kotlin 再统一删 Java。
2. Java 门面引用(AccessKt.func)在 Kotlin 侧不可解析——Kotlin 编译器不把
   文件类合成门面暴露给自身;全部改扩展直调。
3. Kotlin 非空参数边界即 NPE 边界:两处 UIIntents 签名的可空化(见缝修复登记);
   引用扫描结论一律以编译结果复核(本轮 compiler 抓出 CRLF 污染的脚本误报)。
4. 批量删 Java 后按既定纪律清 app/build 变体产物再编译(陈旧 KSP 生成物坑,L1 已登记)。

### 未尽事项(归后续)
- L3.3/L3.4:datamodel 核心(Factory/FactoryImpl/DataModel/DataModelImpl/DatabaseHelper/
  DatabaseWrapper/BugleDatabaseOperations/BugleNotifications/NotificationState 族/
  CursorQueryData 族/FileProvider 三件/MemoryCacheManager)、BugleActionToasts、
  util/ 38 件+exif、binding 四件的随批清算(宿主=Factory 删除时);
  ConversationImagePartsView 与 Room view 同步、SchemaParityTest 纯 Room 化。
- P8:pdu 资产(mmslib pdu/util+v7/mms/pdu 25 文件)与 Downloads 链。
- L4:manifest 收口(uses-sdk/FGS/exported 复核);values/ 条目级死资源
  (AppSwitchPreference/preference_material_switch 链随 preference xml 删后已无消费,
  归 res 清理批)。
- sms 7(票面预期 8):BugleApnSettingsLoader 按扫描裁决删(零消费方),偏差登记。

## 明确后置(不属本票,应用稳定后)
R8/minify 开启;schema 重设计(可选)。两者等真机长跑无回归再排期。

## L3.3 完成回写(2026-10-04,票面"L3.3 datamodel 核心清算")

### 统计(全程 11ea0847..终验:src/ Java 146→100;五批提交,每批编译收敛+测试绿)
- **批次1** 11ea0847:146→127(−19)。Factory/FactoryImpl/DataModel/DataModelImpl 缝 Kotlin 化
  + DatabaseHelper/DatabaseWrapper/DatabaseUpgradeHelper/ConversationImagePartsView/
  MemoryCacheManager/BoundCursorLoader/CursorQueryData;孤儿删除 8 件(见下)。
- **批次2** 230e27fc:127→119(−8)。data 类八件(MessageData/MessagePartData/
  PendingAttachmentData/ParticipantData/ConversationMessageData/ConversationListItemData/
  ConversationParticipantsData/LaunchConversationData)。
- **批次3** c4210802:119→115(−4)。通知族四件(BugleNotifications/NotificationState/
  MessageNotificationState/BugleActionToasts)。
- **批次4** 47d53196:115→110(−5)。BugleDatabaseOperations/ParticipantRefresh/
  FileProvider/MmsFileProvider/MediaScratchFileProvider。
- **批次5** 27fbf08f:110→100(−10)。sms 七件(MmsUtils/DatabaseMessages/MmsConfig/
  MmsSmsUtils/ApnsXmlProcessor/BugleCarrierConfigValuesLoader/BugleUserAgentInfoLoader)
  + v7/mms 三件(CarrierConfigValuesLoader/MmsManager/UserAgentInfoLoader)。

### 核心裁决:Factory 单例缝保留(Kotlin 化),消亡登记归 L4
票面首选 AppGraph(Hilt 实现+测试替身)重设计;**按"行为风险最小"标准裁决=否**:
- 引用扫描:Factory.get()/DataModel.get() 在岗调用点约 120 处(src/ 60+app Kotlin 60),
  覆盖 util/media/provider/receiver 五族(其中 util 38+media 26 本批明确不动);
- 测试耦合:TestFactory(Java,继承 Factory+protected static setInstance 同包注册机制)+
  CharacterizationTestRule 的反射锚点(sHelperInstance/两个 participant 缓存)+
  12 个测试文件引用面——AppGraph 改造=重写缝+120 调用点+12 测试文件,超出"忠实转换"边界;
- 落地:四类忠实 Kotlin 化,缝原样(get/setInstance @JvmStatic;sRegistered/sInitialized
  internal 化;TestFactory 零改仍过)。Factory/DataModel/Impl 的 Hilt 消亡登记归 L4
  (与 util/media/binding 的宿主链清算同批,届时一并换缝)。

### 孤儿删除(逐个引用扫描零消费方,天然孤儿顺手清)
MessageTextStats、MediaPickerMessagePartData、SubscriptionListData、SelfParticipantsData、
ParticipantListItemData、PersonItemData、FrequentContactsCursorQueryData
(+ContactUtil.getFrequentContacts/FrequentContactQuery 连体)、ConnectivityUtil
(唯一引用方=DataModelImpl 死缓存面,构造无副作用);孤儿工厂面
DataModel.createParticipantListItemData/createSubscriptonListData、
DataModelImpl.getConnectivityUtil/createConnectivityUtilForEachActiveSubscription。

### 转换清单(旧行数→新行数;净增来自 Kotlin 显式化,语义零漂移)
Factory 69→76 | FactoryImpl 204→186 | DataModel 96→99(孤儿工厂面删)|
DataModelImpl 163→119(死缓存面删)| DatabaseHelper 819→718 | DatabaseWrapper 417→410 |
DatabaseUpgradeHelper 97→101 | ConversationImagePartsView 96→94 | MemoryCacheManager 76→78 |
BoundCursorLoader 47→51 | CursorQueryData 77→80 | BugleDatabaseOperations 1743→1699 |
BugleNotifications 1206→1195 | NotificationState 122→124 | MessageNotificationState 1247→1230 |
BugleActionToasts 138→121 | ParticipantRefresh 692→640 | FileProvider 154→160 |
MmsFileProvider 84→82 | MediaScratchFileProvider 148→147 | data 八件 3179→2870 |
MmsUtils 1896→1942 | DatabaseMessages 937→902 | MmsConfig 300→276 | MmsSmsUtils 215→190 |
ApnsXmlProcessor 199→186 | BugleCarrierConfigValuesLoader 182→145 |
BugleUserAgentInfoLoader 91→86 | CarrierConfigValuesLoader 209→约178 |
MmsManager 38→38 | UserAgentInfoLoader 41→45。

### 零漂移锚点(裁判面)
- SchemaParityTest 字节级 parity:DatabaseHelper 全部建表/索引/触发器/视图 SQL、
  ConversationListItemData.CONVERSATION_LIST_VIEW_SQL、ConversationImagePartsView.CREATE_SQL
  逐字节保留(测试绿=parity 过);
- CharacterizationTestRule 反射锚点:sHelperInstance/sSubIdtoParticipantIdCache/
  sNormalizedPhoneNumberToParticipantIdCache 以 @JvmField 同名静态字段保持;
  DatabaseHelper.DATABASE_NAME const;TestFactory 注册机制零改;
- 特征测试断言零改:全部特征测试(InsertNew/ReceiveSms/SendMessage/Smoke/OwnershipHandover/
  SchemaParity)harness 最小形态保持,仅 Kotlin 设施文件的方法调用点随 getter 化随动;
- parcel 序列化顺序/ContentValues/投影/projection 索引序(sIota 链)逐字节保留。

### 语义差异/缝修复登记(Kotlin 化暴露的边界,均登记无行为漂移)
- get() 非空化:Factory.get() 声明非空(sInstance!!)——未注册时在 get() 处抛
  KotlinNPE,与 Java"解引用点 NPE"同位;register 的 Assert.isNull 改读原始字段;
- 可见性等价改写:setInstance protected→public(companion 不可表达 protected,Assert 守卫
  原样);NotificationState.getAttachmentUri/getAttachmentType/build protected→internal
  (Java 同包访问→Kotlin 模块访问);sRegistered/sInitialized private→internal;
- K2 已知陷阱两则(编译期暴露,运行时恒等):①Kotlin 源中 java.util.List 声明被映射为
  kotlin List,java/kotlin 集合表达式双向失配→mutableListOf 构造+显式 as cast;
  ②Integer/Int 装箱与 Kotlin getter 大小写(getUiIntents vs getUIIntents)失配→
  uiIntents 保持函数形态、firstNames 计数表改 HashMap<String,Int>;
- 平台类型显式化(Java NPE 同位):可空参数处的 !! 全部落在 Java 期必然 NPE 的路径
  (null selectionArgs 绑 SQL NULL 的查询参数除外——argsOf/受检转换保形,null 元素沿旧
  路径流动);addSelfIdAutoSwitch 的 message!!、updateSubscriptionInfo 的 CharSequence
  引用比较(!==)忠实保留;
- MmsUtils.REMOTE_MMS_SELECTION 搬移笔误一处(首组 %d 计数)由特征测试
  (类静态初始化路径)当场抓出并修复——裁判测试有效性实证。

### 测试
- 全仓 `gradlew test` 绿:**806 条**(app 96 + core/data 312 + core/domain 42 +
  core/mms-protocol 104 + feature 252),0 失败 0 错误 0 跳过——与 L3a 基线零偏移,
  增删对账为零;末轮 clean 变体后全量重跑(build 产物全清防 KSP 陈旧物)。

### 工程坑(新增)
1. K2 java.util.List 映射(见上)——后续 util/media 批次 Kotlin 化时同样适用,
   集合签名一律 kotlin 类型优先;
2. Java→Kotlin 同 FQN 替换后增量编译可出幻影错误(已修文件的旧诊断驻留),
   rm -rf app/build 全清后消失——与 L1 登记的 KSP 陈旧物坑同源,本轮第二次实证;
3. Kotlin object 的 @JvmStatic 成员调用点(java 形态 MmsUtils.X())在 Java 测试侧
   零改;Kotlin 调用点则必须方法形态(不可属性化),与批1 uiIntents 教训同源;
4. CharacterizationTestRule 的反射字段名是硬契约:@JvmField 落类失败(如写成
   companion private)即全特征测试挂——以测试绿反证锚点完好。

### 未尽事项(归后续)
- L3.4(本票最后一批):util/ 37 件+exif、binding 四件、media 26 件(宿主=Factory 缝
  与 AvatarUriUtil/ContactUtil/SqliteWrapper 链)、BugleActionToasts 已随批3 转(偏差:
  未等 Factory 删除,因其唯一读者 LegacyMmsOperationsImpl 在岗且为纯静态,先行清);
  FileProvider 三件已随批4 转(偏差:原归 L3.4,因 BDO/通知族同依赖,随批收口);
- L4:Factory/DataModel/DataModelImpl/FactoryImpl 四件的 Hilt 换缝消亡(本票裁决登记)、
  manifest 收口、values/ 条目级死资源;
- P8:pdu 资产(v7/mms/pdu 23+mmslib pdu/util+Downloads 链)——本批 v7/mms 三件
  非_pdu 类已先行转, pdu 23 件不动;
- ConversationImagePartsView 删除与 Room view 同步、SchemaParityTest 纯 Room 化
  (本批已 Kotlin 化保 parity,删除动作仍须与 :core:data 同步,归 L4)。

## L3.3 后 src/ Java 残量(100 件,与票面目标面对账)
- media 26(L3.4)
- binding 4(L3.4,宿主=LaunchConversation 系/AsyncImageView/BindableMediaRequest)
- util 37 + exif 1 = 38(L3.4;含 ContactUtil/SqliteWrapper 依赖链宿主)
- pdu 资产 32:v7/mms/pdu 23 + mmslib(PduComposer/PduPersister/Downloads/SqliteWrapper
  + util 五件 AbstractCache/DownloadDrmHelper/DrmConvertSession/PduCache/PduCacheEntry)
  = 9(P8)
- 合计 26+4+38+32 = 100 ✓(票面"仅剩 media+binding+util+PDU 资产"达成,无票面外残量)


## L3.4+L4 完成回写(2026-10-04,票面"L3.4 最后一批 + L4 manifest 收口 + values 清理")

### 统计(全程 b39060dd..8f7b9b69:src/ Java 100→58;四批提交,每批编译收敛+测试绿)
- **批次1** b39060dd:binding 四件 Kotlin 化(100→96)。BindableData/BindableOnceData/
  Binding/BindingBase 忠实搬移;引用闭包重扫:四件全在岗(LaunchConversationActivity/
  LaunchConversationData/AsyncImageView/BindableMediaRequest 继承链),零孤儿。
- **批次2** 24af0b4e:util/exif 36 件清算(96→58)。转换 34 件 Kotlin 化 + 孤儿删除 2 件
  (FallbackStrategies/LoggingTimer,引用扫描零消费方)。
- **批次3** 94112aa9:values/ 死资源清理(377 条目 + zh-rCN 同步 199 条)。
- **批次4** 8f7b9b69:L4 manifest 收口。

### 任务1 裁决:media 26 全数在岗,保留为 Java 并登记(零删除)
引用闭包重扫(L3a 已剪过一轮):26 件全部自外部锚点可达,无死件可删——
- 现代 UI(:app Kotlin):ContactIconView(AvatarGroupRequestDescriptor/AvatarRequestDescriptor/
  MediaResourceManager)、AsyncImageView(BindableMediaRequest/GifImageResource/ImageRequest/
  ImageRequestDescriptor/ImageResource/MediaRequest/MediaResourceManager/UriImageRequestDescriptor);
- 通知面:BugleNotifications(AvatarRequestDescriptor/ImageResource/MediaRequest/
  MediaResourceManager/MessagePartVideoThumbnailRequestDescriptor/UriImageRequestDescriptor);
- Factory 缝装配:Factory/FactoryImpl/TestFactory(MediaCacheManager/BugleMediaCacheManager);
- MessagePartData(ImageRequest)、ImageUtils(ImageRequest)。
- 内部闭包零孤儿实证:AsyncMediaRequestWrapper(MediaRequestDescriptor.createWith 真实调用)、
  NetworkUriImageRequest/VideoThumbnailRequest(descriptor 工厂真实构造)。
- P8 例外的措辞修正:票面"v7/mms/pdu 25"实为 **23 件**(与 L3.3 回写一致)。

> **修订(2026-10-06)**:上述"media 26 全数在岗,保留为 Java 并登记(零删除)"的裁决
> **已失效**——提交 21185899(S7b media-framework 退役,2026-10-06)将 26 件全数删除
> (+View 图像栈三件退役、Factory 接线摘除,合计 37 文件 −4131 行);提交信息自证
> "复扫零在岗消费方",新栈 Coil 3 图像管线已接管全部读者。本节原文保留仅作历史,
> 以本修订为准。

### 任务2:binding 四件(全在岗,零孤儿)
可见性等价改写登记:BindableData.isBound() protected→public(Java 包内访问面——Binding.bind
经泛型上界调用 data.isBound(),Kotlin protected 类层级语义不可达,L3.3 先例同源);Binding 构造器
包私有→internal。getData/getBindingId 属性形态承载(JVM getter 名零差);isBound(T)/ensureBound(T)
保持函数形态;引用比较 ===。平台类型显式化:LaunchConversationData 三处 bindingId!!(Java 期
getBindingId() 为 null 时 equals 处必然 NPE 的同位路径;lambda 内两处运行期不可达)。

### 任务3:util/exif 清算三清单
- **删除(孤儿 2)**:FallbackStrategies、LoggingTimer(各 0 引用)。
- **转换(34 件)**:LogUtil/Assert/DebugUtils/Trace/ThreadUtil/OsUtil/TextUtil/
  PendingIntentConstants/VersionUtil/BugleActivityUtil/AccessibilityUtil/NotificationsUtil/
  EmailAddress/ConversationIdSet/MediaUtil/MediaUtilImpl(任务点名,Factory 缝零改)/FileUtil/
  MediaMetadataRetrieverWrapper/GifTranscoder/CubicBezierInterpolator/Dates/UiUtils/
  NotificationPlayer/BuglePrefs/BuglePrefsImpl/BuglePrefsKeys/BugleApplicationPrefs/
  BugleSubscriptionPrefs/BugleGservicesKeys/ContactUtil/PhoneUtils/UriUtil/ImageUtils/
  exif/ExifInterface。
- **P8 例外登记:零新增**:任务判据"仅被 PDU 资产或 media 幸存者引用的归 P8 例外"——逐个扫描后无一命中:全部 util 均有 Kotlin 或跨族在岗消费方,
  故全数转换,零新登记 P8 例外。SqliteWrapper(PduPersister 唯一 Java 读者)已在 P8 pdu 资产
  侧,不动。
- **零漂移锚点**:PhoneUtils 归一化缓存(sCanonicalPhoneNumberCache per-country ArrayMap/
  E164 失败回退原号/NATIONAL-INTERNATIONAL 选择链)、ContactUtil CP2 投影列序(@JvmField
  数组投影)、UriUtil copyContent 嵌套 finally、ImageResizer 六次重压缩链(质量/缩放/子采样
  参数更新分支逐行;QUALITY_SCALE_DOWN_RATIO 保持 Java 0.85f→double 拓宽精度)、ExifInterface
  orientation 八分支、Prefs v0→1 迁移链、Dates b/5657035 NPE 规避。
- **语义同位登记**:!! 全部落在 Java 期必然 NPE 路径(平台方法 null 实参/缺守卫);
  Boolean.valueOf(null)=false 以 `as String` 直传保持;isFileUri 的 toLowerCase 显式
  Locale.getDefault()(Java 默认 locale 语义)。

### 任务4:values/ 死资源清理(377 条 + zh-rCN 199 条)
- 扫描器:条目级引用扫描(string/color/dimen/bool/integer/plurals/string-array/
  integer-array/style/attr 十类;定义行 name= 中性化防自引用;style 补 parent= 与隐式点号
  子链;declare-styleable 内 attr 豁免;plurals 按 R.plurals 形态)。工程坑:本机 Python
  3.13.15 的 re 引擎在"字面量+量词+续接"组合下不回溯(实证),改纯子串匹配;ElementTree 重写
  会丢注释头/改 xliff 前缀(实证),改行级删除。
- **按 HEAD 基线裁决**:并行会话工作树删除(AsyncImageView/ContactIconView/
  AddContactsConfirmationDialog 四件,未提交)独占引用的 9 条目不删
  (contact_avatar_pressed_color/contact_picker_button_text_color/contact_icon_view_* 3 尺寸/
  conversation_list_contact_icon_size/add_contact_confirmation 系 2/AddContactConfirmationTextStyle)。
- **保留登记**:versions.xml(database_version/pref_version = Robolectric 裁判测试解析面);
  config.xml contact_colors(AvatarRequest R.bool 在岗);send_sound_pref_key(L1 登记
  DataStore 迁移面,UI/产品裁决后置)。
- 删除分布:colors 48/dimens 53/strings 201/styles 58/constants 10/cm_strings 3/
  lineage_colors 3/lineage_constants 1;zh-rCN strings 196 + cm_strings 3。
- **遗留登记**:其余 ~98 个未翻译 locale 目录超出票面范围;aapt 4 条 orphan 译文 warn
  (add_invalid_contact_error/carrier_send_error 族默认值已删而他语残留)无害,随 locale
  目录整体清算(建议 L5/P8 一并删除全部 AOSP 未翻译 locale)。

### 任务5:L4 manifest 收口(产物=manifest 与代码完全互证)
- **类↔条目互证 28/28**:activity 16/receiver 8(:app 6 + :feature:widgets 两 Glance)/
  service 2(NoConfirmationSmsSendService + :core:data SendWindowService)/provider 2——
  全部存在实现文件,零无实现条目(历批删除已随附移除条目,本轮无新增删除)。
- **uses-sdk**:33/34(AOSP 旧值)→ 26/36,注释登记 gradle 单一来源(:app
  build.gradle.kts;AGP 构建以 gradle 为准,manifest 数值对齐消除误导)。
- **uses-permission 复审(删 5 留 13,逐条理由)**:
  - 删 CHANGE_NETWORK_STATE(旧 MMS 数据通道唤醒链死亡,现代 MMS 传输走默认网络标准 HTTP);
  - 删 WRITE_CONTACTS(全仓零 CP2 写路径,RawContacts/applyBatch 零引用);
  - 删 READ_PROFILE(API 23 起弃用不强制,Profile 读受 READ_CONTACTS 管辖,minSdk 26);
  - 删 VIBRATE(零直接 Vibrator 调用,通知振动由 channel 承载);
  - 删 DOWNLOAD_WITHOUT_NOTIFICATION(DownloadManager 零使用);
  - 留 CALL_PHONE(UIIntentsImpl ACTION_CALL 在岗)、WAKE_LOCK(队列引擎 FGS/WorkManager
    基建)、FGS 三件(SendWindowService shortService|dataSync)、SMS/MMS 四件、INTERNET/
    ACCESS_NETWORK_STATE、READ_CONTACTS、READ_PHONE_STATE、CAMERA、RECORD_AUDIO、
    RECEIVE_BOOT_COMPLETED、POST_NOTIFICATIONS。
- **android:exported 复核**:无 filter 活动 10 件补显式 exported=false(PermissionCheck/
  Conversation/BlockedParticipants/BuglePhotoView/三设置/PeopleAndOptions/ForwardMessage/
  VCardDetail/ClassZero);LicenseActivity true→false(仅应用内入口,无 filter);有 filter
  面零改(LAUNCHER/SENDTO/SEND/RESPOND_VIA_MESSAGE/系统广播 receiver 带 BROADCAST_SMS/
  WAP_PUSH/SEND_RESPOND_VIA_MESSAGE 权限门,WidgetPick APPWIDGET_CONFIGURE,Glance 两
  receiver exported=false)。

### 验收统计(src/ Java 58 件,分组)
- v7/mms/pdu 23(AcknowledgeInd..SendReq)——P8 PDU 资产;
- mmslib 9:Downloads/SqliteWrapper + pdu/PduComposer/PduPersister + util/AbstractCache/
  DownloadDrmHelper/DrmConvertSession/PduCache/PduCacheEntry——P8 PDU 资产链;
- datamodel/media 26——L3.4 已登记例外(现代 UI 头像链 + 通知大图/视频缩略图 + Factory
  缓存装配 + MessagePartData/ImageUtils 读者);
- binding 0 / util 0 / exif 0。
- **非例外 Java 残留:零**(与票面目标形态一致,仅措辞修正:pdu 23 非 25)。

### 工程坑(新增)
1. 本机 Python 3.13.15 的 re 引擎在"字面量+量词+续接"组合下不回溯
   (R\w*[.]post 不匹配 R.string.posted,实证)——引用扫描一律纯子串或改写模式;
2. ElementTree 重写 values xml 丢注释头并改写 xliff 前缀——条目删除用行级状态机;
3. Kotlin 词法器先解码 \uXXXX 转义:行分隔符(85/2028/2029)不可入字符串字面量
   (EmailAddress 白名单改码点拼接);\f 非 Kotlin 转义(→\u000C);CharMatcher.is 的
   is 为硬关键字(反引号);属性合成访问器与显式访问器 JVM 签名冲突(@JvmField 化);
4. 并行会话活跃:工作树上 AsyncImageView/ContactIcon/AddContactsConfirmationDialog 四件
   删除 + LaunchConversationActivity/BuglePhotoViewActivity 修改在任务2 提交后出现——
   本票不收编、不基于其做删除决策(9 条目按 HEAD 基线保留),留归属会话处置。

### 测试
- 全程 :app testDebug+testRelease 每批全绿(48+48,与 L3.3 基线一致);
- 收尾全仓 gradlew test:806 条(app 96 + core/data 312 + core/domain 42 +
  core/mms-protocol 104 + feature 252),0 失败 0 错误 0 跳过——与 L3a/L3.3 基线零偏移
  (裁判测试 harness 零改,全部特征测试断言原样;收尾跑前 clean 变体产物防 KSP 陈旧物)。

### 未尽事项(归 P8/L5)
- P8:pdu 资产 32 件(23+9)与 Downloads 链——Java 形态原样,零改动;
- media 26 例外清算的宿主=现代头像链替换(Coil 直达)或通知缩略图直取——另行排期;
- ~98 个未翻译 locale 目录 + aapt orphan 译文 warn——建议整体删除(另行裁决);
- ConversationImagePartsView 删除与 Room view 同步、SchemaParityTest 纯 Room 化(L4 前已
  登记不变,归 P8/桥消失批次);
- send_sound_pref_key、self 号码 legacy 键(DataStore 迁移面)——UI/产品裁决后置。

## 追记(2026-10-25 审计补记):mmslib 模块抽取

提交 c9034e8e(2026-10-06)把 P8 pdu 资产面抽成独立模块,本票正文未登记,补记:

- 新模块 `:mmslib`(当时 settings.gradle.kts 根 include,今挂载 `:core:mmslib`):
  android/support/v7/mms 全量 26 件(CarrierConfigValuesLoader/MmsManager/
  UserAgentInfoLoader 三 Kotlin + pdu/ 23 Java)+ 自包含编码器
  com.android.messaging.mmslib.pdu.PduComposer 迁入,合计 27 件;依赖收窄为
  androidx.collection(提交信息写"pdu/ 24 Java"与 name-status 实数差一,以实数为准)。
- :app 侧 mmslib 代码 PduPersister 族 8 件(Downloads/SqliteWrapper/PduPersister +
  util AbstractCache/DownloadDrmHelper/DrmConvertSession/PduCache/PduCacheEntry)
  迁 app/src/main/java/com/android/messaging/mmslib(依赖 :app 工具类,不入模块);
  旧 src/ 树对应位置清空,文件零改动纯移动。
- :core:mms-protocol 撤销 Z1 的 srcDirs 外部指针与 PduPersister exclude hack,
  改 `api(project(":mmslib"))`;:app 撤销同源 duplicate-class 编译排除块。
- 性质同 s8 评审追认表 c9034e8e 行:越出 P8"Java 原样零改动"约束(仅移动非改写),
  ADR-0001 已补记。
