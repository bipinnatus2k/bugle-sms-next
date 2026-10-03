# S7a 票面:删除前置翻转 + 偏好迁移(2026-10-03)

目标:清空 S7b 删除清单上的全部"还在岗的 legacy 面"。前置依赖:无硬依赖,与 S6/U4 并行;
**是 S7b 的前置**。

## 任务分解

**P1 PermissionCheck Compose 化**:守卫重定向逻辑(OsUtil 权限检查 → 需授权页 → 回跳)
保留,面 Compose 化;唯一由 `UiUtils.redirectToPermissionCheckIfNeeded` 调用,接缝同既有
`*Access` 模式。

**P2 归档列表去 Activity 化**:入口从 `UIIntentsImpl.launchArchivedConversationsActivity`
改为 **Nav3 入栈**(补上 `ArchivedConversationListKey` 缺失的调用点——审计确认已注册
无入栈);删 manifest 条目与 legacy Activity(归档无 intent-filter,无外部拉起需求)。

**P3 BlockedParticipants Compose 化**:拉黑列表 + 解拉黑;数据走既有仓库面,操作经
`UpdateDestinationBlocked` 委托缝(转正后随 S7b 删 Action)。

**P4 PeopleAndOptions 整屏翻转**:通知开关/置顶/拉黑/归档/每卡选项 + **加参与者流**
(ContactPickerFragment 的 PICK_MORE/MAX 模式,s2-contactpicker.md:28 挂账补齐,
复用 `:feature:contactpicker` 自写 chips)。

**P5 License 屏**:纯文本,最简 Compose 化(内容清单保留)。

**P6 BuglePrefs 三件套 → DataStore 全量迁移**
`BugleApplicationPrefs`/`BugleSubscriptionPrefs`/`BugleWidgetPrefs` → `MessagingDataStore`:
键位对照表 + **首启一次性迁移**(legacy xml 值搬入,版本号标记防重跑)+ 每卡实例;
`bugle_widgets` 一并迁入,S5 的 `GlanceConversationWidget` 读点同步切换(进程内可读);
`LegacySettingsRepository` 退役,`SettingsRepository` 直连 DataStore。
**通知铃声维持渠道制不回退**(既定刻意差异,迁移时确认不恢复 per-pref 细粒度)。

## 验收
零漂移往返测试(既有模式)+ P6 迁移测试(预置旧 xml 值 → DataStore 读取一致,重复
启动不重迁);全仓绿。
**真机清单**:五屏全操作;通知/每卡设置改动生效;旧安装覆盖升级后偏好无丢失
(重点:SIM 偏好、送达报告开关、widget 绑定不丢);归档入口进出;加参与者全流程。

## P1-P5 完成回写(2026-10-03)

### P1 PermissionCheck Compose 化(归属 :app)
- **翻转**:屏小、无仓库依赖 → 放 :app(照 VCardDetail/ClassZero 小屏先例,不并入
  :feature:settings、不建新模块)。Activity 壳 + manifest 不动(无 intent-filter,唯一
  入口 UiUtils.redirectToPermissionCheckIfNeeded 重定向);`Activity` → `ComponentActivity`
  (view-tree lifecycle,s3b ClassZero 同款重写理由)。守卫逻辑逐行保留:
  redirectToPermissionCheckIfNeeded / tryRequestPermission(250ms 自动拒绝判定)/ 回跳;
  `tryRequestPermission` private→public 供桥回调(src/ 豁免申报)。
- **展示面**:`PermissionCheckScreen`(`:app` `ui/PermissionCheckAccess.kt`),信息结构照搬
  `res/layout/permission_check_activity`:宣传语 + "操作步骤"提示(旧 `invisible` 占位语义
  → `alpha` 0f)+ 守卫插图 + 退出/继续/去设置三按钮;"自动拒绝"态由
  `newAutoDeniedState()` 桥状态驱动(继续按钮 GONE、去设置 + 步骤提示 VISIBLE,与旧
  View 翻转一致);布局文件留盘至 S7b。
- 测试:`:app` PermissionCheckScreenSmokeTest 2(初始态渲染 + 点击;自动拒绝态按钮互换)。

### P2 归档列表去 Activity 化
- **删**:`ArchivedConversationListActivity.java`、manifest 条目(无 intent-filter,无外部
  拉起,ADR-0004 浏览型页面归 Nav3)、`UIIntents(.Impl).launchArchivedConversationsActivity`
  ——全仓无调用残留(仅注释锚)。
- **入栈点**(缺的调用点补上):
  1. `ConversationListActivity.onActionBarArchived` → `AppNavHostKt.openArchivedDestination()`
     (Java 够不到组合内返回栈 → `AppNavDestination.pushArchived` 组合期挂载桥,含重复入栈
     守卫,S3b 的 Java→Kotlin 桥纪律);
  2. `AppNavHost` 内 `ConversationListScreen.onOpenArchived` 改 `backStack.add(...)`。
- **entry 完整性**:`ConversationListEntries` 的 `ArchivedConversationListKey` 已完整渲染
  (ARCHIVE 模式 VM bind、无新建 FAB、多选三操作),无需补;宿主 ActionBar 标题随栈顶
  在 archived_list_title / app_name 间切换(不出栈即复位;标题串用 :feature 自持的
  `archived_list_title`,与旧 `archived_activity_title` 同值,S7b 删 :legacy res 后由此承接)。
- **休眠标注**(不删,归 S7b):`ConversationListFragment.createArchivedConversationListFragment`
  (唯一调用者已删,无运行时路径)、`ConversationListData.WHERE_ARCHIVED`(仅存于休眠
  Fragment 路径,归档读走 Room Flow)。

### P3 BlockedParticipants Compose 化(归属 :feature:conversationlist)
- `BlockedParticipantsScreen` + `@HiltViewModel BlockedParticipantsViewModel`;数据 =
  `ConversationRepository.observeBlockedParticipants`(`participants WHERE blocked = 1`,
  无排序,锚 BlockedParticipantsData.java:63-66);解拉黑 = 整行点击即解(无确认对话框,
  锚 BlockedParticipantListItemView.java:39)。
- **操作走委托缝(单一模式,不直连)**:新 `LegacyConversationOperations.setDestinationBlocked`
  → `:app` `LegacyConversationOperationsImpl` → 旧 `UpdateDestinationBlockedAction` +
  `BugleActionToasts.makeUpdateDestinationBlockedActionListener` toast 监听器(单例图内
  applicationContext,Toast 等价);列表行会话 id 传 null(旧 ParticipantListItemData.unblock
  同形,action 体自行按目的地反查会话并联动取消归档)。
- 宿主 `BlockedParticipantsActivity` → `@AndroidEntryPoint` 壳,hiltViewModel 组合期解析;
  ActionBar 隐藏(Compose TopAppBar 接管),home-as-back 随 ActionBar 注释休眠。
- **空态自动关屏**(旧 onBlockedParticipantsCursorUpdated :98-103 finish 语义)= VM 暴露
  `loaded` 标志 + 屏 `onEmptyList` 出参(Room 流首个发射即查询结果,loaded 门防首帧误关;
  VM 不持宿主)。

### P4 PeopleAndOptions 整屏翻转(:feature:conversation 新屏 + :app 桥,最重)
- **数据面**(:core:domain + :core:data):`ConversationRepository` 增
  `observeConversationParticipants`(排除 self,锚 getParticipantListExcludingSelf)、
  `observeBlockedParticipants`、`observeConversationOptions`(会话元数据行 = 
  conversation_list_view 行,含归档态 + 删除 cutoff 用 sort_timestamp)、
  `setDestinationBlocked`;`Participant` 域补 `sendDestination`/`profilePhotoUri` 列;
  `ConversationOptions` 值类型。
- **屏**:`PeopleAndOptionsScreen` + `PeopleAndOptionsViewModel`(普通 VM + 工厂,避免
  K2 嵌套 lambda 限制);两分区排布照旧(常规 / 此对话的参与者);参与者行 =
  ContactAvatar 头像 / 名 + 号码副行 / 拉黑徽标(取数锚 ParticipantListItemData.java:46-52);
  操作行:通知(旧 SETTING_NOTIFICATION 原样——建会话通知渠道组/渠道后跳系统应用通知
  设置)、拉黑/解拉黑(仅一对一对方;拉黑带确认对话框,确认后
  setResult(FINISH_RESULT_CODE)+finish,旧 :142-161)、加参与者(见下)、归档/取消归档、
  删除(确认对话框;cutoff = 元数据行 sort_timestamp,行缺失回退当前时刻,锚
  ConversationData.java:624-632)。**全部经既有委托缝** LegacyConversationOperations。
  **票面核实**:提示的"per-conversation notification enabled prefs 键"在旧码中不存在——
  旧 SETTING_NOTIFICATION 即渠道制 + 系统设置跳转,无 per-pref 写路径(零漂移天然成立)。
- **加参与者流**(s2-contactpicker.md:28 挂账补齐):屏内"添加更多参与者"行 → 同一
  ComposeView **就地重设**为加参与者模式 `ContactPickerScreen`(`initialChips` 预载既有
  参与者 chips 可移除;`title`/`confirmText` 参数化,旧 add_more/confirm_participants 文案)
  → 确认 = `getOrCreateConversation`(既有 + 新选**全量**:合并集 threadId 不同 → 建新群发
  会话返回新 id,未变更幂等返回原 id;上限判定含预载 chips)→ 新会话经 UIIntents 拉起
  (CLEAR_TOP)后关本屏。**最小路径**:未建新缝,复用既有 getOrCreateConversation 落库语义
  (GetOrCreateConversationAction.java:95-121 的合并建会话形态)。
- **宿主**:`PeopleAndOptionsActivity` onCreate 翻转(旧 Fragment 绑定注释休眠;旧
  onOptionsItemSelected home-as-back 注释休眠);manifest 不动(parentActivityName=
  ConversationActivity 保留)。
- **入口**:ConversationScreen 溢出菜单补 People & options 行,`ConversationAccess` 两个
  绑定点接线 `UIIntents.launchPeopleAndOptionsActivity`(旧 ConversationFragment
  .java:766-769 原样;participantsLoaded 禁用门未迁移,见刻意差异)。
- 测试:VM 5 + 冒烟 2(:feature:conversation)、加参与者 2(:feature:contactpicker)、
  :core:data ParticipantOptionsQueriesTest 4 + 委托透传 1。

### P5 License 屏(归属 :app)
- `LicenseActivity`:`Activity` → `ComponentActivity`;WebView → `LicenseScreen` 纯文本
  (`LicenseAccess.kt` 的 parseLicenseSections 解析 assets/licenses.html 固定 h3+pre 节,
  titleMedium 标题 + 等宽正文 + 节间分隔线);内容**原样引用** assets/licenses.html(旧
  LICENSE_URL 同源),无字符串搬迁;**manifest 原样**(exported=true 可被外部拉起,保持
  Activity 边界,Theme.Holo.Light.Dialog 不动)。
- 测试:`:app` LicenseParseTest 3(节序/实体还原/真资产 5 节)。

### 收尾数据
- 新增测试 25 条(P1 2 + P3 4 + P4 11 + P5 3 + :core:data 5);既有 fake 补
  ConversationRepository 新成员 4 个,**既有断言零改**。
- 全仓 `gradlew test` 绿:682 条(debug + release 变体合计),0 失败 0 错误。

### 工程坑(:app = application 模块的 Robolectric 本地测试)
1. **test-lib manifest 不并入**:application 模块的本地测试 APK(apk_for_local_test)按
   AGP 现行为打包**生产** merged manifest——ui-test-manifest 的空宿主 Activity 与
   test sourceSet manifest 均不并入(:feature 库模块的 unitTest manifest 会并入,故库内
   Compose 冒烟不受影响)→ createComposeRule 报 Unable to resolve activity。解法:
   PermissionCheckScreenSmokeTest 用 RuleChain 外置规则在 compose 规则前
   `shadowOf(PM).addActivityIfNotPresent` 运行时补登记宿主(测试文件内注释申报)。
2. **Factory 静态毒化重演(S1 教训)**:冒烟测试必须 `@Config(application=
   CharacterizationTestApplication)`——默认真 BugleApplication.onCreate 抢注 Factory
   单例后,**同 sandbox 后续全部 characterization 测试**在 Factory.setInstance 断言处
   连坐失败(本票实测 47 条连坐)。
3. Windows 文件锁:单类迭代 + `--tests` 过滤;收尾全量一次过,未动 build/intermediates。

### 刻意差异(工单申报)
1. 参与者行长按复制号码(CopyContactDetailDialog)未迁移——归 UI 打磨票。
2. 加参与者沿 S2 既有刻意差异(确认时一次建完,无 hybrid 中间建会话;无正文预填;
   搜索仅 DEFAULT directory)。
3. ConversationScreen 的 People & options 菜单行不带旧 participantsLoaded 禁用门
   (参与者未装载也可进屏,数据由 Room Flow 到达即刷新)。
4. 归档目的地 ActionBar 标题改读 :feature 自持 archived_list_title(同值,为 S7b 删
   :legacy res 预接线);:app 归档入口走 Java→组合回调桥而非删 Activity 直开。
5. :app 冒烟测试运行时补登记 Compose 宿主 Activity(工程坑 1)。

### 遗留(归 S7b 删除清单)
- 休眠待删:ConversationListFragment(含归档工厂)、ConversationListData.WHERE_ARCHIVED
  注释、BlockedParticipantsFragment/BlockedParticipantsData、PeopleAndOptionsFragment/
  PeopleAndOptionsData/PeopleOptionsItemData/ParticipantListItemData 相关面、
  res/layout(permission_check_activity、blocked_participants_activity、
  people_and_options_activity、license_activity)。
- UpdateDestinationBlockedAction 转正观察:P3/P4 唯一调用方已收口到委托缝,S7b 删 Action
  时仅动 LegacyConversationOperationsImpl 一处。

## P6 完成回写(2026-10-04,主代理直做——子代理配额耗尽,2026-10-01 先例)

### 消费方清点结论(实施前全量 grep)
**在岗 legacy 读写点(迁移后保留,读路径靠镜像保活)**:
- `MmsUtils.groupMmsEnabled / allowMmsAutoRetrieve(+roaming) / isDeliveryReportRequired`
  (sms/MmsUtils.java:617-631/:1077-1090/:2110-2121,每卡 4 键;MMS 收发决策仍在岗);
- `WidgetConversationProvider` 5 处 `getConversationIdPref`(小部件绑定,legacy provider
  共存至 S7b);
- `BugleNotifications` LATEST_NOTIFICATION_MESSAGE_TIMESTAMP/Wear 分组键(通知时间戳,
  BootAndPackageReplacedReceiver 也在读);
- `ProcessPendingMessagesAction` getNextRetry/setRetry(legacy 重试账本;引擎侧已有
  SubscriptionDataStore 新账本);
- `BugleApplication.maybeHandleSharedPrefsUpgrade`(SHARED_PREFERENCES_VERSION);
- `PhoneUtils:671` self 号码缓存、`MediaPickerData`(休眠面)、`ComposeMessageView`(休眠)。
**处置**:有现代读者的 8 键迁 DataStore(见对照表);legacy 独占键**不迁**,随其读者
S7b 消亡(通知时间戳/重试计数/媒体选择器索引/版本号/self 号码缓存/Wear 分组)。

### 键位对照表(S7a/P6)
| # | 键(旧值原样) | 旧位置 | 新位置 | 处置 |
|---|---|---|---|---|
| 1 | send_sound | bugle.xml | MessagingDataStore KEY_SEND_SOUND | 迁移 + DataStore 真相 + legacy 镜像 |
| 2 | swipe_right_deletes_conversation | bugle.xml | KEY_SWIPE_DELETE | 同上 |
| 3 | buglesub_group_messaging | buglesub_<id>.xml | SubscriptionDataStore KEY_GROUP_MMS | 同上(每卡) |
| 4 | buglesub_auto_retrieve_mms | 同上 | KEY_AUTO_RETRIEVE_MMS | 同上 |
| 5 | buglesub_auto_retrieve_mms_when_roaming | 同上 | KEY_AUTO_RETRIEVE_MMS_WHEN_ROAMING | 同上 |
| 6 | buglesub_delivery_reports | 同上 | KEY_DELIVERY_REPORTS | 同上(C6 引擎源同库真相) |
| 7 | buglesub_mms_phone_number | 同上 | KEY_PHONE_NUMBER(null=清除语义保留) | 同上 |
| 8 | conversation_id<appWidgetId> | bugle_widgets.xml | widget_conversation_id_<id> | 迁移 + 双写(WidgetPick 写点;Glance 切 DataStore,legacy provider 镜像保活) |

### 实现
- `PrefsMigrator`(app):版本键守门(prefs_migration_version=1),runBlocking 于
  initializeSync 顶部(一次性微小 IO;确定性优先);每卡按 shared_prefs 目录枚举
  buglesub_*.xml;`migrate(context, store)` 重载供测试注入一次性具名库;
- `DataStoreSettingsRepositoryImpl`(app,接替 LegacySettingsRepository):DataStore 真相
  + **写路径镜像回 legacy**(在岗读点保活,反向零漂移);self-rows/transport/号码清除
  语义逐行保留;`LegacySettingsRepository.kt` 删除,绑定换 DataStoreSettingsModule;
- **小部件双写**:WidgetPick 的 Kotlin 桥(onPick)在 saveConversationidPref 之后
  runBlocking 写 DataStore(先于 rebuildWidget,保 onUpdate 可见);Glance 读点切
  MessagingDataStore(WidgetsEntryPoint +messagingDataStore accessor,feature:widgets
  +:core:data 依赖);**登记**:legacy provider 的删绑定点(deleteConversationIdPref 调用
  方)不镜像——小部件被删时 DataStore 残留无消费者,无害;
- feature:widgets +implementation(:core:data)(MessagingDataStore 类型进编译面)。

### 测试
- `PrefsMigratorTest`(3):三段迁移 + 资源缺省落库 + 幂等(同库重跑版本门拦截)+
  无文件安全;**测试隔离坑**:MessagingDataStore/SubscriptionDataStore companion 实例
  缓存与 androidx per-file 单实例锁都跨测试存活 → 迁移器加 store 注入重载,测试用
  `createNamed`(唯一文件名)+ 唯一 subId/widgetId;
- `DataStoreSettingsRepositoryPrefsTest`(6,接替 LegacySettingsRepositoryPrefsTest,
  语义 1:1 反转):DataStore 真相 + legacy 镜像双侧断言、号码清除语义、transport 往返;
- 全仓 `gradlew test` 绿(文件锁 --stop 清理后)。

### 差异登记
1. 通知铃声维持渠道制(既定,未恢复 per-pref 键读取);
2. legacy 删绑定点不镜像(上文);
3. SHARED_PREFERENCES_VERSION 升级链(legacy)保留原样——其管理的 legacy 键随读者消亡;
4. 迁移在主线程同步执行(首启 <50ms,换确定性);后续若实测可见,可挪 initializeAsync
   + 就绪门,票据挂起。

## 真机反馈修正(2026-10-04):拉黑列表"无法跳转" = 旧空态 finish 语义

用户报告屏蔽联系人页无法进入。静态链核查全通(菜单 id→onActionBarBlockedParticipants→
launch→@AndroidEntryPoint 壳→hiltViewModel→Room Flow),最吻合的机制是旧语义"空列表即
finish"(BlockedParticipantsFragment:98-103 被 P3 原样保留)——无拉黑行时点进去秒退,
被感知为"跳转失败"。

**修正**:弃用空态自动关屏,改显式空页(标题 + "暂无屏蔽的联系人" + 返回);
`onEmptyList` 出参删除(屏/桥/冒烟测试同步);en/zh 空文案新增。
**登记差异**:与旧 finish 语义偏离(刻意,可诊断性优先)。
**自诊断指引**:改后仍见空页 = 当前确无拉黑行;若确定拉黑过人仍见空页 = 数据路径 bug
(对照 D1 participants 面板的 blocked 列),另报。
