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

## 明确后置(不属本票,应用稳定后)
R8/minify 开启;schema 重设计(可选)。两者等真机长跑无回归再排期。
