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


## 明确后置(不属本票,应用稳定后)
R8/minify 开启;schema 重设计(可选)。两者等真机长跑无回归再排期。
