# S14 票面::app DI/桥接层规整——Access 分流 + hiltViewModel 迁移(2026-10-25 立案)

目标(用户 2026-10-25 两项判定):①XXAccess 家族职能不明确,应当分流;②EntryPoint
注入大部分用在构建 ViewModel 上,应迁移到更专业的 `hiltViewModel()`。

## 盘点结论(2026-10-25)

### Access 家族(15 文件,:app 侧是重灾区)

| 文件 | 行数 | 职能混杂度 |
|---|---|---|
| app/.../ui/ConversationAccess.kt | 254 | **四职能**:①EntryPoint 定义(:48-54);②两个绑定函数装屏(:71-121、:129-192);③MediaPickerPanelSlot 实现内嵌×2(:106-117、:167-183)+面板三态映射扩展(:56-68);④三个意图桥助手 startDial/startAddContact/startForward(:194-254,含 legacy MessageData 组装 :237-253) |
| app/.../ui/ConversationPickerAccess.kt | 135 | EntryPoint + 3 绑定(转发/分享/小部件);widget 分支内嵌 DataStore 写 + runBlocking(:88-100) |
| app/.../ui/SettingsAccess.kt | 43 | **死壳**(c0d8bfb2 后只剩 8 个未用 import + 空行) |
| app/.../ui/PeopleAndOptionsAccess.kt | 68 | 仅 KDoc + EntryPoint 接口;实际绑定在 PeopleAndOptionsActivity |
| 其余(PermissionCheckAccess/PhotoViewerAccess/ClassZeroAccess) | — | 纯 Composable/意图分流,无 DI,不混杂 |
| app/.../datamodel/NotifierAccess.kt | 55 | bootstrap 接线(notifier + 启动重建),职责单一,保留 |
| :core:data 六件(QueueEngine/Sync/ParticipantRefresh/ConversationUi/ReceiveSms/ReceiveMms) | — | 统一"object + @Volatile testOverride + EntryPointAccessors 回退"三段式,职责单一,保留 |
| feature/widgets WidgetsAccess.kt | 34 | Glance 取仓库,保留 |

### EntryPoint(12 接口)分类

- **(i) 构造 ViewModel(迁移目标)**:ConversationAccess(:78-83 ConversationViewModel;
  :136-137/:143-145 ContactPicker+ConversationViewModel)、ConversationPickerAccess
  (:44-51,3 绑定共用)、PeopleAndOptionsActivity:66-79(+回调内 ContactPickerViewModel
  :103-107)。手工 factory:ConversationViewModel:264-272 / PeopleAndOptionsViewModel:
  116-121 / ContactPickerViewModel:164-171 / ConversationPickerScreen:45。共 4 个 VM
  无 @HiltViewModel、约 8 处手搓实例化。
- **(ii) 系统入口/引导(合法保留)**:NoConfirmationSmsSendService:147、NotificationReceiver:78、
  SendReceiptReceiver:84、BugleApplication:103、NotifierAccess、DebugActivity、
  WidgetsAccess×2、src/LaunchConversationData:51。
- **(iii) 缝/孤儿**:MessagingCoreEntryPoint + core:data 六 Access(保留);
  **SettingsAccessEntryPoint(di/settings/SettingsDI.kt:13-15)全仓唯一引用即定义处——孤儿**。

### 前例与过时文档

- **c0d8bfb2(2026-10-20)已证明本工具链(AGP 9.4.1/Kotlin 2.4.20/BOM 2026.09)组合内
  hiltViewModel() 成立**:settings 三屏 @AndroidEntryPoint + 组合内 hiltViewModel,提交
  信息明言"K2 IR 的'VM 在组合外构造'绕道随 hiltViewModel 一并撤除"。
- 现有 @HiltViewModel 五个(SettingsHub/GeneralSettings/PerSubscriptionSettings(assisted
  先例)/ConversationList/BlockedParticipants),调用点全走
  `androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel`。
- AGENTS.md 三处失实待同步:①Gotcha 5/构建表"Hilt only :app"与 9 个模块 apply
  messaging.hilt、4 个 feature 有 @HiltViewModel 的现实相悖;②测试怪癖"K2 IR limitation"
  条目已过时(ConversationAccess.kt:75-83 注释还引用旧版本号"Kotlin 2.1.21");③槽位示例
  (MediaPickerPanelSlot 已扩 7 参;mediaPickerPanelSlot val 已被 7e9b1929 内联删除)。

## 任务

- **T14.1 清死壳**:删 SettingsAccess.kt + SettingsAccessEntryPoint 孤儿(零行为)。
- **T14.2 四 VM 入图**:ConversationViewModel / ContactPickerViewModel /
  ConversationPickerViewModel / PeopleAndOptionsViewModel → @HiltViewModel;conversationId
  类参数走 @AssistedInject + @AssistedFactory(**对齐 PerSubscriptionSettingsViewModel
  先例**);宿主 Activity(ConversationActivity/ForwardMessageActivity/ShareIntentActivity/
  WidgetPickConversationActivity/PeopleAndOptionsActivity)补 @AndroidEntryPoint +
  组合内 hiltViewModel()(settings 三屏为模板,manifest 不动)。撤 ConversationAccess
  手搓构造与过时 K2 注释。
- **T14.3 ConversationAccess 分流**(254 行按职能拆;**2026-10-25 Q9 裁定:按内部函数
  职能进一步拆散,各函数自行选择拆到新文件或并入既有文件,原 Access 文件删除**——
  不保留 ConversationAccess.kt 壳):
  - 意图桥 startDial/startAddContact/startForward(:194-254)→ 独立文件(如
    ConversationIntents.kt);legacy MessageData 组装(:237-253)顺势评估能否直走现代栈。
  - slot 实现×2 去重:审计发现同一段约 17 行 MediaPick↔MediaPickerItem + expansion 映射
    lambda 逐字两份 → 恢复单一私有 val/fun,两处调用;落点随拆散自定。
  - 绑定函数与 EntryPoint 收窄(EntryPoint 只喂 VM 图参数,VM 构造交 Hilt);绑定函数
    落点随拆散自定。
- **T14.4 ConversationPickerAccess**:widget 分支内嵌 DataStore 写 + runBlocking(:88-100)
  上提(出组合/出绑定层;落点与 WidgetsAccess/ConversationWidgetBindings 契约对齐)。
- **T14.5 ConversationUiAccess 拆散**(**2026-10-25 Q9 裁定:不做 UiBoundary 更名**,
  按内部函数职能拆分——读面/写面各归其位:函数自行选择拆到新 domain 契约文件或并入
  既有接口,原 ConversationUiAccess.kt 删除;object+testOverride 三段式随拆分落到对应
  新缝;涉 3 模块 ~17 处生产引用改绑:LegacySmsReceiveModule×5、
  RoomConversationRepository×3、DataModule×2、QueueEngineAccess×2 等)。
- **T14.6 AGENTS.md 同步**:修订 Gotcha 5/构建表为"feature 允许 @HiltViewModel +
  hiltViewModel();EntryPoint 保留给 receiver/service/引导面";K2 限制条目标注
  已过时(c0d8bfb2 反证)并指向新惯例;更新槽位示例(7 参 + 内联现状)。

## 验收门

- 全仓 testDebugUnitTest + test + assembleDebug 绿。
- grep 门:`@HiltViewModel` 计数 +4;:app UI 桥层(ConversationAccess/PickerAccess/
  PeopleAndOptions)`ViewModel(` 手工构造零命中;`SettingsAccess` 全仓零命中;
  `ConversationUiAccess` 零命中(T14.5 拆散落位)。
- 真机冒烟:会话打开/发送、转发/分享、新建会话选人、People&Options、小部件选会话。

## 登记不排期

- :core:data 六 Access 三段式(testOverride)与 8 处系统入口 EntryPoint 是合法形态,
  本票不动;其收口随 S13 ③(Factory 缝消亡)自然重判。
