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
  :472)→ NotificationDao/RoomConversationRepository/SyncConversationOrchestrator:1129
  现代实现(已有);BDO.getSelfSubscriptionId(:824)→ orchestrator:893(已有)。
- 写:BugleNotifications:843 markMessagesSeenInDatabase → ConversationDao
  .markConversationMessagesRead(S12 A 族已就位)。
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
  零命中;②后生产代码 `getDatabase()` 零命中;③后 `DataModel.get()`/`Factory.get()`
  生产零命中;⑤后 `getConversationListViewSql` 零命中。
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
