# S13 票面:legacy db + datamodel 迁移终局(2026-10-25 立案)

目标:兑现"数据库及 datamodel 迁移直到符合 clean architecture"(用户 2026-10-25 判定)。
S12 收官后生产代码对 bugle_db 的触点只剩通知栈读库面,但 src/com/android/messaging/ 下
仍留 **73 个 legacy Kotlin 文件**,其中一批从未单列分析(只挂在 s7b"未尽事项"的伞形
随批清算下,宿主=Factory 删除)。本票把 src/ 残余按依赖方向分五阶段清到零,每阶段
都有现代替身,或核实"无需替身"。

## 立案依据(2026-10-25 用户点名 + 全量盘点)

用户点名四处未登记残余,盘点证实全部是"只剩 legacy 互引用的死网":

| 文件 | 行数 | 职责 | 消费方(实测) |
|---|---|---|---|
| datamodel/BoundCursorLoader.kt | 47 | CursorLoader 子类 + bindingId 标记 | 仅 CursorQueryData.createBoundCursorLoader |
| datamodel/CursorQueryData.kt | 75 | CP2 查询参数袋(Loader 工厂 + 同步查询) | 仅 ContactUtil(互锁死网) |
| datamodel/binding/ 三件(BindableData/Binding/BindingBase) | 256 | UI↔数据绑定壳(bindingId 校验防错窗回调) | 仅 :app LaunchConversationActivity:52;其数据源 LaunchConversationData 已改走 Hilt EntryPoint→:core:domain,**binding 只剩身份校验壳** |
| util/ContactUtil.kt | 477 | CP2 联系人查询常量袋(Phone/Email/Self/StructuredName) | ParticipantRefresh.kt:38(死线文件)+ ConversationListItemData:457 仅 isEnterpriseContactId 一行判断;core/data 同名实现的提及全是溯源注释 |

关键盘点结论(:feature/:core 侧 git grep 实测):

- 现代侧对 DataModel/Factory 单例消费为 **0**(反向缝只经 Hilt EntryPoint)。
- BDO(1812 行)生产调用仅剩 MessageNotificationState:824 一处;:feature/:core 零依赖。
- 联系人查询现代替身已就位:ContactsContractContactRepository + ParticipantRefresher
  (URI/投影同款移植)——ContactUtil/CursorQueryData/BoundCursorLoader 属**纯删**。
- binding 现代侧**无对应物也不需要**(Compose 状态持有);收口=改造最后宿主
  LaunchConversationActivity。

## 残余全景(73 kt 按族,2026-10-25)

| 族 | 文件数 | 现代消费方 | 阶段 |
|---|---|---|---|
| Factory/DataModel 缝 | 4 | :app 约 60 调用点(receivers/UIIntents/LaunchConversation/ReceiveOpsDirect) | ③ |
| DB 基建(DatabaseHelper/Wrapper/UpgradeHelper/BDO) | 4 | BugleApplication 引导(LegacyDatabaseBridge);BDO 仅 MNS:824 | ②③ |
| binding + Loader/Query + ContactUtil | 6 | 仅 LaunchConversationActivity | ① |
| data 八件(MessageData/ParticipantData/CLID/MessagePartData…) | 8 | :app UIIntents/ShareIntent/Forward/Legacy*Mms*Module;ConversationMessageData/ConversationParticipantsData 仅 MNS(死网) | ②③ |
| 通知族(BugleNotifications/NotificationState/MNS/BugleActionToasts) | 4 | :app LegacyMmsOperationsImpl(UPDATE_ALL)、NotificationReceiver:71、Boot/ClassZero | ②③ |
| ParticipantRefresh | 1 | 零外部调用者(s12 在案死线) | ① |
| sms 七件(MmsUtils/DatabaseMessages/MmsConfig/Apns/Carrier…) | 7 | :app LegacyMms*/SmsReceiver + PduPersister.java(MmsSmsUtils) | ④ |
| util 36 件 | 36 | 一半有 :app 真实消费(LogUtil 16/UriUtil 7/PhoneUtils 9/ImageUtils/NotificationsUtil/BuglePrefs 5);纯互锁:Dates/NotificationPlayer/TextUtil/EmailAddress/GifTranscoder/VersionUtil/Prefs 三件/BugleGservicesKeys/DebugUtils/MediaUtil 两件 | ③④ |
| FileProvider 三件 | 3 | manifest :319-325 在岗(MmsSender/外部读者) | 登记不排期(外部契约) |
| MemoryCacheManager | 1 | 仅 FactoryImpl+TestFactory | ③ |

注:UserLoader/BoundCursorLoader/CursorQueryData/binding **不触 bugle_db**(ContactUtil 查
CP2)——读库面载体是 DatabaseWrapper+BDO+CLID,不是这三件。

## 阶段 DAG

```
① 叶子批(点名四处,无前置)──┐
② 通知栈读库面(S11 已完成,前置满足)─┤
③ Factory/DataModel 缝消亡(依赖①②)─┤
④ P8 PDU(用户 IDE 手转;与②③并行)─┤
⑤ 视图 SQL 纯 Room 化(独立)────────┴──→ src/ 清零 + 生产 bugle_db 触点清零
```

### ① 叶子批(可立即开工,不动 bugle_db)

1. 前置小改:ConversationListItemData:457 的 `isEnterpriseContactId` 判断改用
   `ContactsContract` 直判(剥掉对 ContactUtil 的唯一真实依赖);核实行为等价
   (ContactsContract.isEnterpriseContactId 语义)。
2. 删 BoundCursorLoader → CursorQueryData → ContactUtil(依赖序,三个一把梭);
   ParticipantRefresh.kt 死线同批(s12 登记在案;BDO.getOrCreateParticipantInTransaction
   内部引用其钩子——需先把该钩子置空或同窗处理,以 git grep 复核为准)。
3. binding 三件 + LaunchConversationActivity 改造:宿主改持
   LaunchConversationData(EntryPoint 直取),删 Binding<LaunchConversationData> 身份校验
   层;**SENDTO 入口路径需真机冒烟**(外部 intent 直入,是唯一行为面)。

### ② 通知栈读库面(S12"登记不排期"转正;S11 已完成,用户原前置满足)

- 读:MNS ×4 处 `getDatabase()`(:583/648/783/1065)+ CLID.getExistingConversation(:823→
  :472)+ BDO.getSelfSubscriptionId(:824)。**订正(2026-10-27 测绘)**:CLID:472 的真实
  替身 = `ConversationDao.observeConversationOptionsRow`(:218-220,`SELECT * FROM
  conversation_list_view WHERE _id = :conversationId`,同视图同键,Flow 无行发 null;裁定
  (b));:73 原写的 `SyncConversationOrchestrator:1129` 是按 sms_thread_id 查会话 id
  (旧 BDO.getExistingConversation:257 的收口),与 CLID 的"按会话 id 查元数据行"同形
  不同义,**禁止错配**。BDO.getSelfSubscriptionId → orchestrator:893(selfSubscriptionId,
  已有)。读库面现代替身(S4/S11)已在岗生产,②无需新读接线。
- 写:**订正(2026-10-27 测绘)+ 裁定 (a) 忠实移植**:BugleNotifications:843
  markMessagesSeenInDatabase 的 SEEN-only 写(`UPDATE messages SET seen=1 WHERE seen!=1`,
  全局 + 单会话两形态)在现有现代侧**没有**对应物——:74 原写的
  ConversationDao.markConversationMessagesRead 实为 orchestrator:1044 的
  `markConversationMessagesRead`(read=1+seen=1 单会话,MarkAsReadAction 体;用它顶替会
  置 read=1 → read 锚下通知被清,违反 S11/T11.5"列表进入不清",并复燃 a8a547d1 刚消除的
  进面读库双发)。②落地 = :core:data 新增 SEEN-only op
  (orchestrator.markAllMessagesSeen / markConversationMessagesSeen),
  RoomConversationRepository 以 withTransaction 包裹暴露 + notifier.refreshAfterMarkAllSeen
  尾腿(旧 :863);ding 第二腿(resetLastMessageDing)有意不移植(唯一读者链 =
  legacy 音频腿 updateBuilderAudioVibrate,BugleNotifications.kt 外零消费,2026-10-27
  测绘)。
- NotificationReceiver 的 ACTION_RESET_NOTIFICATIONS 分支(:58-74)随 ② 删除(选项 (ii)
  按 low 复核措辞写死):唯一生产者 = legacy 通知 deleteIntent(MNS getClearIntent :153 /
  checkFailedMessages :1170),随 ② 内删消亡;现代通知器不设 deleteIntent(MessagingNotifierImpl
  仅 setAutoCancel,S11 锚 = read,swipe dismiss 无回写面),分支为产内零可达死路。
  **不是**"保留至③"——若保留,markMessagesAsSeen/markAllMessagesAsSeen 仍有调用方而
  markMessagesSeenInDatabase 体(:843 getDatabase)须删,(c) 门与编译两头碰壁。
  redownload 分支(:47-56)按在岗例外存留。
- 收口后 MNS/NotificationState/CLID/BDO/DatabaseWrapper/DatabaseHelper 的存留依赖重新
  复盘,为 ③ 定边界。**通知链真机冒烟为硬门**。

### ③ Factory/DataModel 缝消亡(s7b 遗留的 L4)

- Factory/FactoryImpl/DataModel/DataModelImpl 四件退场,:app 约 60 调用点
  (receivers/UIIntentsImpl/LaunchConversationData/ReceiveOpsDirect/LegacyMms* 等)改
  Hilt 注入或 EntryPoint 直取仓库;与 s14(VM 入图)协同——接收器/服务走 EntryPoint
  保留面,UI 面走 @HiltViewModel。
- 随批:util Prefs 三件/MediaUtil 两件/MemoryCacheManager/Dates/NotificationPlayer/
  TextUtil/EmailAddress/GifTranscoder/VersionUtil/BugleGservicesKeys/DebugUtils(纯互锁
  util);BugleNotifications 的缝转发器角色终结(其存留面在 ② 后重判)。
- data 八件中仅 MNS 用的 ConversationMessageData/ConversationParticipantsData 随 ②;
  其余随 :app 意图桥改造逐个退场。
- s10 的 D 类 TODO(~34 处 legacy AOSP 注释)落在被删文件里的部分**随文件自动销账**,
  余下另窗审修。

### ④ P8 PDU 转换(既定约定:用户 IDE 手转,仓内跟进)

- app/src/main/java 8 件(PduPersister 族)+ :core:mmslib 24 件;完成后解锁
  MmsSmsUtils/UriUtil/LogUtil/Assert/DatabaseMessages 的 :app 钉子(util 清理)。

### ⑤ 视图 SQL 纯 Room 化

- ConversationImagePartsView + CLID.getConversationListViewSql → Room @DatabaseView
  单源(DatabaseHelper:632-633 建视图腿退役);SchemaParityTest 同步改判。

## 终态验收(clean architecture 达成定义)

- 生产代码对 bugle_db 触点 = **0**(DatabaseHelper/Wrapper/BDO 删除;SchemaParityTest
  若仍需 legacy DDL 对照,迁 :core:data 测试源集并注明)。
- src/com/android/messaging/ 目录删除(settings.gradle include、LegacyDatabaseBridge、
  LegacyFailureNotifierModule 等接线同步清理);s7b L5"全仓 .java 为零"验收随之达成
  (app 8 Java 随 ④)。
- 依赖方向终态::feature → :core:domain → :core:data,无逆向。

## 验收门(每阶段)

- 触碰模块 testDebugUnitTest 全绿 + 全仓 test + assembleDebug 终门。
- 阶段 grep 零命中门(--untracked 惯例):①后
  `git grep -nE "BoundCursorLoader|CursorQueryData|ContactUtil|Binding<" -- ':!docs'`
  零命中;②后生产代码 `getDatabase()` 零命中——**(c) 口径注(2026-10-27 裁定 + 验收门
  第 1 轮收窄)**:白名单 = DatabaseHelper 定义(:58)+ BDO 体内辅助(:1697/:1743,随③
  删 BDO 归零);DataModel 抽象/DataModelImpl 纯委托覆盖/DatabaseWrapper 裸连接取数函数
  的同名定义随 ② 退役(取数唯一通道 = DatabaseHelper 单例同一 wrapper,unwrap 改名),
  测试源集同迁(门只扫生产,拼接退役后测试改走同一缝);③后
  `DataModel.get()`/`Factory.get()` 生产零命中;⑤后 `getConversationListViewSql` 零命中。
- 每阶段真机冒烟:①SENDTO 直入会话;②通知链(收到/已读/删除);③启动 + 收发;
  ⑤会话图片列。

## 推进裁定(2026-10-25 grilling Q8 = A:分窗)

- **①叶子批立即开工**(死网拆除,唯一行为面 = SENDTO 直入会话,冒烟一项);
  **②通知栈读库面紧随**(用户原拍板"S11 之后",S11 已完成、前置满足;全票风险最高,
  单独冒烟);③④⑤ 排后。
- 每窗独立提交 + 触碰模块 testDebugUnitTest 全绿 + 全仓 test + assembleDebug + 真机
  冒烟通过后才开下一窗。

## 复核记录(2026-10-27,全项目架构复审 code-review)

复审期间对本案断言做了当日实测,登记三件:

- **BDO 生产调用面复核——立案时「仅剩 MNS:824 一处」当日仍成立**:全仓非测试代码
  `git grep -n "BugleDatabaseOperations\." -- src app | grep -v "src/test\|BugleDatabaseOperations.kt"`
  仅命中 `MessageNotificationState.kt:824`(`BugleDatabaseOperations.getSelfSubscriptionId(db,`)
  一处。:core/:feature 侧全部 `BugleDatabaseOperations` 字样逐条核对均为 KDoc 溯源行号锚,
  非代码依赖(ReceiveSmsUseCase/RoomSyncService/各 DAO 与 mapper 等);②切线后 BDO 即达
  归零可删。
- **死 import 一枚(③消亡时随缝层带走,或③开工前顺手删)**:
  `app/src/main/kotlin/com/android/messaging/datamodel/LegacyMmsModule.kt:12`
  `import com.android.messaging.datamodel.BugleDatabaseOperations` 全文件零调用点
  (Z2 加法文件的残留;`git grep -n "BugleDatabaseOperations" -- <该文件>` 仅 import 行命中)。
- **①落地复核(2026-10-25 当日,删除与改造分两笔)**:死网七件删除见 `262d8eba`
  (BoundCursorLoader/CursorQueryData/ParticipantRefresh/binding 三件/ContactUtil,
  -1529 行),改造收口见 `0238941a`(LaunchConversationActivity 剥 binding + CLID
  isEnterprise 直判 + BDO 钩子置空 + Factory/TestFactory 随动);五处路径当日实测不存在。
  复审同时确认 datamodel 现存 **23 kt / 10,362 行 / 0 Java**,分族活性与本票阶段归属一致
  (通知族→②、Factory 缝 + data 八件→③、视图 SQL→⑤;PDU→④ 在 :app/:core:mmslib,
  不计入 datamodel)。

## ② 实施记录(2026-10-27 切线;会话裁定 (a)(b)(c) + low 复核三件照办)

- **前置步 = 特征测试重锚**:ReceiveSmsTestHarness 注册现代通知器
  (MessagingNotifierImpl,同 MessagingNotifierImplTest:52 构造),teardown 复位 null;
  包装 = 单线程顺序执行器 + clear() 排空 + 残腿 try/catch——UPDATE_ALL 的消息/失败两腿
  是并发 GlobalScope fire-and-forget(LegacyNotifierBridge),测试只等消息腿可见产出,
  失败腿在 rule 拆库后触库会以 uncaught 毒化下一个 runTest 测试(UncaughtExceptionsBeforeTest,
  全模块实测)。通知断言表面以实跑核定:**EXTRA_MESSAGES 的逐消息 "text" bundle 单独即绿**
  (probe 实测),EXTRA_TEXT 保留为 compat 回退;固定 2025 时间戳改为测试启动时刻——现代面
  3 天时效(NOTIFICATION_MAX_AGE_MS)会把陈年 fixture 剪出行集。
- **SEEN-only op 落点**::core:data SyncConversationOrchestrator 新增
  markAllMessagesSeen(全局)/ markConversationMessagesSeen(单会话),SQL/谓词逐点对照
  BugleNotifications.kt:840-865(read 列不动 = 移植红线);RoomConversationRepository
  withTransaction 包裹 + notifier.refreshAfterMarkAllSeen 尾腿;domain ConversationRepository
  双形暴露。测试 = RoomConversationRepositoryLifecycleTest 四件(全局/会话限定/零行仍刷新
  + 不可解析早退/paging source invalid 失效腿),与 markReadFlagsAndNotifies 的 read+seen
  链显式区分。
- **:app 接线**:AppNavHost 滚到最新回调改经 ScrolledToNewestSeen(EntryPoint 直取
  ConversationRepository + 单发执行器 runBlocking,旧 :842 同纪律;testOverride 供无 Hilt
  冒烟);NotificationReceiver 按 (ii) 删 ACTION_RESET_NOTIFICATIONS 分支(理由见 §② 订正)。
- **②内删清单**:MessageNotificationState.kt、NotificationState.kt(唯一子类/唯一消费者
  = MNS,映射枚举外按"存留面 git grep 逐符号核定"元规则补删,同 notifyEmergencySmsFailed
  处置)、ConversationMessageData.kt、ConversationParticipantsData.kt(票面 :88 自证,
  git grep 全仓消费仅 MNS + KDoc 溯源锚)、BugleNotifications legacy 构建链(update legacy
  分支、createMessageNotification、processAndSend、doNotify、cancel 族、
  updateBuilderAudioVibrate、ding 腿、format 助手、notifyEmergencySmsFailed(零调用者,
  low 复核)、isWearCompanionAppInstalled、buildNotificationTag 族)、
  markMessagesSeenInDatabase + markAllMessagesAsSeen/markMessagesAsSeen 壳。存留面 =
  转发壳 + UPDATE_* 契约常量 + playClassZeroNotification(ClassZeroActivity)+ 重下载
  intent 契约常量(NotificationReceiver)。CLID:472 getExistingConversation 变零调用死函数
  按 (c) 口径留 ③(门口径不受影响)。
- **(c) 门核对(2026-10-27 实跑)**:`grep -rn "DataModel.get().getDatabase()" -- src app/src`
  生产面恰余 BDO:1697/:1743,与裁定的 ② 后存留一致;基建自引用(DataModelImpl:59/:63、
  DatabaseHelper:58、DatabaseWrapper:352)为 ③ 缝层。测试源集(OwnershipHandover/
  SmokeCharacterization/特征测试 harness 等 23 处)不受 ② 门影响。
- **测试面勘记**:Robolectric 的 per-test 临时目录嵌入测试类+方法名,75 字符长方法名在
  Windows 触发 MAX_PATH 的 SQLITE_CANTOPEN(首开即炸,与写路径无关;2026-10-27 实测
  三连红、同名改短即绿)——SEEN-only 测试方法名从短( markSeenZeroRowUpdateStillRefreshes)。
- **验收门第 1 轮返工(2026-10-27,白名单收窄)**:门裁定生产 src 的 `getDatabase` 拼接
  白名单仅 DatabaseHelper 定义 + BDO 体内辅助(均随③删除),DataModel 抽象/DataModelImpl
  纯委托覆盖/DatabaseWrapper 裸连接取数函数四处定义须随 ② 退役。行为等价落法:DataModelImpl
  的覆盖本就是纯委托(`mDatabaseHelper.getDatabase()`),故取数唯一通道直接落 DatabaseHelper
  单例(internal → public,同一 wrapper、同一非主线程断言);DatabaseWrapper 裸连接取数
  改名 `unwrap()`(BDO 体内 14 处事务断言 + OwnershipHandoverTest 2 处裸连接互证随改名
  迁移);DataModel/DataModelImpl 删抽象与覆盖(构造期 DatabaseHelper 单例解析原样保留,
  TestFactory :70 的时序契约不变);测试源集 25 处拼接同迁(门只扫生产,迁移为编译必需),
  测试内重复 runOffMainThread 嵌套死锁面规避(直呼单例,不再经 rule 二次派发)。

## ② 完成记录(2026-10-27 切线收官;代码提交 d663fbac)

### 切线逐点(旧面 → 新实现,含活性)

| 旧面(切线前活性) | 新实现 |
|---|---|
| MNS:583 scanFirstNames 直读 participants ⋃ conversation_participants(生产 dormant/测试在岗) | 无替身(现代面无 first-name 去重需求:MessagingStyle 逐条 sender 名)——随 MNS 全文件删 |
| MNS:648 buildConversationPageForWearable(全仓零调用,死码) | 无替身(Wear 分束已登记不迁移)——纯删 |
| MNS:783 createConversationInfoList 读未读行(生产 dormant/测试在岗) | NotificationDao.unreadMessages(:38,read 锚 + 3 天 cutoff)——切线前已在岗生产,零新接线 |
| MNS:823 → CLID:472 getExistingConversation 一次读(随链 dormant) | ConversationDao.observeConversationOptionsRow(:218-220,同视图同键,裁定 b)——切线前已在岗(S7a P4 同读点) |
| MNS:824 → BDO.getSelfSubscriptionId | SyncConversationOrchestrator.selfSubscriptionId(:894,在岗) |
| MNS:1065 checkFailedMessages(生产/测试均 dormant) | NotificationDao.failedMessages(:50)+ MessagingNotifierImpl.updateErrors(:121,在岗) |
| BugleNotifications:840-865 markMessagesSeenInDatabase(SEEN-only 写 + update 尾腿) | SyncConversationOrchestrator.markAllMessagesSeen / markConversationMessagesSeen(新增,裁定 a)+ RoomConversationRepository withTransaction + notifier.refreshAfterMarkAllSeen 尾腿;ding 腿有意不移植(唯一读者 = legacy 音频腿,文件外零消费) |
| AppNavHost:127-128 → BugleNotifications.markAllMessagesAsSeen | ScrolledToNewestSeen(EntryPoint 直取 ConversationRepository 单发执行器承载,testOverride 冒烟缝) |
| NotificationReceiver:58-74 ACTION_RESET_NOTIFICATIONS 分支(生产者仅 MNS deleteIntent,随链消亡) | 删(选项 ii,产内零可达死路);redownload 分支按在岗例外存留 |
| BugleNotifications legacy 构建链 + notifyEmergencySmsFailed(零调用者)+ NotificationState(唯一子类/消费者 = MNS)+ ConversationMessageData/ConversationParticipantsData(仅 MNS 消费) | 全删(元规则:存留面 git grep 逐符号核定) |

### 各验收门实测(含轮次)

- **模块测试门(本窗自跑)**:`cmd /c gradlew.bat :app:testDebugUnitTest --console=plain`
  全模块 BUILD SUCCESSFUL / 0 failing(轮内两红回环已修复入实施记录:UncaughtExceptions
  BeforeTest ×2 = GlobalScope 失败腿拆库后毒化下一个 runTest;FactoryImpl.register 断言 =
  同 sandbox 残留单例);`:core:data:testDebugUnitTest` 全绿(SEEN-only 四件 +
  markReadFlagsAndNotifies + ParticipantOptionsQueriesTest 既有锁);`:feature:conversation
  :testDebugUnitTest` 全绿(a8a547d1 去重裁判在内);contactpicker/conversation/
  conversationlist/core:data `compileDebugUnitTestKotlin` 全绿(12 处 fake 补桩编译门)。
- **grep 零调用点门(两轮)**:第 1 轮打回——生产 src 的 `getDatabase` 拼接白名单外 4 处
  定义(DataModel.kt:49 / DataModelImpl.kt:59/:63 / DatabaseWrapper.kt:352,见实施记录
  返工条目);第 2 轮实跑过:`grep -rn "getDatabase" src --include="*.kt" --include="*.java"`
  白名单(DatabaseHelper.kt + BugleDatabaseOperations.kt)外零命中——含注释 token 清理
  (非白名单文件的 KDoc 亦不落拼接);`grep -rn "BugleDatabaseOperations" src app/src/main`
  BDO 文件外零命中(此前唯一调用点 MNS:824 已随链消亡);`grep -rn
  "DataModel.get().getDatabase()" src app/src`(排 src/test)生产零命中。
- **全仓 test + assembleDebug 终门**:编排侧执行(本窗分工外不自跑、不执行 git 操作);
  代码提交 d663fbac 收编本窗全部改动(哈希由编排侧提供,本窗未自验)。
- **通知链真机冒烟**:未执行(见遗留硬门)。

### 收口后存留依赖复盘(为 ③ 定边界;本窗实跑 grep/ls)

- **MNS / NotificationState / ConversationMessageData / ConversationParticipantsData**:
  文件已删(`ls` 四件 not found),全仓零符号消费(残余字样全为 KDoc 溯源锚)——③ 无此四件残余。
- **CLID**:存留。生产消费 = DatabaseHelper:634(getConversationListViewSql,⑤ 视图 SQL
  收口时随迁)+ BDO:222/:799/:831(generateConversationName/hasAnyEnterpriseContact,随
  BDO ③ 同亡)+ 自身 getExistingConversation(:472,零生产调用点——grep 仅命中定义与
  BDO 体内同名的另一函数 :216/:257,同形不同义);测试源集零引用。③ 删 CLID 一并清。
- **BDO**:存留(裁定 c)。生产调用点 BDO 文件外 = 0;体内 getConversationsForParticipants
  /refreshConversation(:1697/:1743,现直呼 DatabaseHelper 单例)随 ③ 删 BDO 归零;测试
  源集特征裁判(QueueEngineTestHarness.readMessage 等)随 ③ 改造为仓储面。
- **DatabaseWrapper**:存留。unwrap()(原 :352 改名)生产消费 = BDO 体内 14 处事务断言,
  ③ 随 BDO 消亡后仅剩测试互证面(OwnershipHandoverTest)。
- **DatabaseHelper**:存留,且已成为 bugle_db 取数**唯一通道**(getDatabase :58 public;
  生产消费 = BDO:1697/:1743,③ 归零)。体内 DataModel.get().onCreateTables(:837)与
  sHelperInstance 反射重置面(CharacterizationTestRule)属 ③ 缝层。
- **DataModel/DataModelImpl**:取数缝已退役;余 13 处 `DataModel.get()` 生产调用点
  (8 文件:LegacySmsReceiveModule ×4、BugleActionToasts ×3、BugleActivityUtil /
  LaunchConversationActivity / AppNavHost(setConversationListScrolledToNewest 焦点态)/
  DebugActivity / MessagingNotifierImpl(dataModelOrNull 降级)/ DatabaseHelper(:837)各 1)
  = ③ Factory/DataModel 缝消亡的逐点清单(与票面 §③ "receivers/UIIntents/LaunchConversation/
  ReceiveOpsDirect/LegacyMms*" 清单可对账)。

### 遗留硬门

**通知链真机冒烟待用户**(票据 §② 与验收门节的硬门:收到弹通知 / 进会话已读清 / 列表
进入不清 / 删除会话清渠道)——宿主无模拟器,本窗与编排侧均未执行,② 视为
"代码面收官、冒烟悬置";冒烟通过前不开 ③(票面推进裁定)。
2026-10-29 用户真机冒烟:未发现明显异常,② 硬门通过,按推进裁定开 ③ 窗。
