# S15 票面:Compose 组件规范修正(2026-10-25 立案)

目标(用户 2026-10-25 判定):Compose 组件写法不合规范处,按 Google 官方 android skills
(`compose-agent` v4.4 + `jetpack-compose-audit` v4.3,本地 `.agents/skills/`)重审并修正。

## 审查记录(2026-10-25)

- 范围::core:chatui 全部 8 文件 + feature 五模块代表文件 + :app 桥层;Glance/UI 测试
  为 coverage note 不评分。
- 规程偏离:跳过 compiler reports(Windows 文件锁),稳定性结论为
  "inferred from source — not verified against compiler reports",置信度降一级;后续可
  跑完整 audit(带 `--init-script` 报告)复核,登记不排期。
- 四类目定性分:Performance **7** / State Management **7** / Side Effects **8** /
  Composable API Quality **8**(Strong Skipping on 前提)。
- 正面确认(不动的既定设计 + 合规亮点):自实现 SubcomposeLayout 行、reveal-then-tap、
  DropdownMenu 无锚点、ChatAvatar.size 无默认值契约;ChatSwipeToReveal(offset lambda 化/
  rememberUpdatedState)、ChatListRow(modifier 转发+参数序)、ConversationListScreen
  (derivedStateOf/itemKey/LoadState 空态)、CameraTab(DisposableEffect 清理+stateSaver)、
  VM stateIn(WhileSubscribed(5s))。

## 任务(15 项发现分组)

- **T15.1 性能:ConversationScreen.kt:135-139** 组合体内派生 `selectedMessages`
  (filterIsInstance+map+filter)未 remember → 每次键击 draftText 变化对全量分页快照重跑
  过滤。修法:`remember(selectedIds, rows.itemSnapshotList.items) { … }`。
  〈developer.android.com/develop/ui/compose/performance/bestpractices〉
- **T15.2 状态:GalleryTab.kt:103-127** 图库增量分页状态(items/loading/endReached)以
  remember 持在组合 → 面板收起(COLLAPSED 不组合)或切页签即丢弃,重开重新全量查
  MediaStore、滚动位丢失。修法:状态提升到 VM/注入 state holder(GalleryRepository 已是
  注入缝)。〈…/state-hoisting〉
- **T15.3 仓库标准清扫(Gotcha 7 + 死代码)**:
  - 死代码块×2:ConversationScreen:340-362(ChatChipRow 整块,其上 :343 imePadding 挂点
    语义复核)、MediaPickerPanel:175-205(Surface shape/把手);ChatComposerBar:93-94
    注释行。git 已留底,直接删。
  - **MediaPickerPanel:207-212 ConfirmBar 守卫裁决**:54d6a52c"确认条常驻"为有意设计,
    故不恢复 `if (selected.isNotEmpty())`,而是删 :162 高度算式里"空选中=0dp"特例并同步
    KDoc——当前恒组合与算式不一致,半屏档位与实际布局差一个 confirmBarHeight(真布局错位)。
  - 裸 dp→令牌(MessagingSpacing/MessagingShapes 等):ChatComposerBar:112
    `RoundedCornerShape(50)`、ConversationScreen:272-273/:1013、ContactPickerScreen
    (7+ 处)、SettingsScreens:142/157、PeopleAndOptionsScreen:256-312、
    BlockedParticipantsScreen:132-150、CameraTab(12/16/24/52/64dp)、GalleryTab(2/4/16dp)、
    MessageActions:177(conversationlist 主屏已示范全令牌写法;designsystem 缺档先补档)。
  - 硬编码文案→stringResource:contentDescription "返回"/"更多选项"/"更多动作"
    (ConversationScreen、ContactPickerScreen:109、ConversationListScreen:601)、
    Text("Messaging")(ConversationListScreen:575)。
- **T15.4 typed state factory**:RecordAudioTab:133/148/256 `mutableStateOf(Long/0f/0)` →
  mutableLongStateOf/mutableFloatStateOf/mutableIntStateOf(仓内 PhotoViewerScreen:41-43
  已用对)。
- **T15.5 主题色**:RecordAudioTab:171 Canvas `Color.White` 压主题 surface →
  colorScheme/专用令牌;GalleryTab:208/215 缩略图 over-image White 补半透明 scrim。
- **T15.6 列表面**:ConversationScreen:280 items 补 `contentType`(message/separator/null
  占位分档);:191 分页空态/LoadState 分支(抄 conversationlist 同款)。
- **T15.7 低危登记**:ConversationScreen:324/:966 `System.currentTimeMillis()` 直接读组合
  (时间标签冻结到下次重组;既有产品行为)→ 下沉 state holder,随新 ③ 窗顺带
  (2026-10-25 Q11a:登记不修);Camera/RecordAudio 四处 collectAsState()(组合域控制器,
  低危折衷)→ 改 collectAsStateWithLifecycle 或注明理由,同窗处理。
- **T15.8 FQN→import 统一**:ConversationScreen(系统性,含 `Text as M3Text` 别名混用)、
  ContactPickerScreen:73-101、ConversationAccess:198-253。**与 s14-T14.3 触碰同文件,
  合并执行窗口**。

## 依赖与执行窗(2026-10-25 Q10 裁定 = 两批)

- **批1(立即,零等待)**:不含 ③-r2 文件的全部项——T15.2 GalleryTab 状态上提、
  T15.4 typed factory、T15.5 主题色(RecordAudioTab/GalleryTab)、T15.3 中
  SettingsScreens/PeopleAndOptions/BlockedParticipants/CameraTab/MessageActions 裸 dp
  与文案、ChatComposerBar:112 圆角。
- **批2(等新 ③ 规格交付后同窗)**:T15.1 selectedMessages、T15.6 contentType/空态、
  T15.3 中 ConversationScreen 死块+裸 dp、MediaPickerPanel 死代码+ConfirmBar 算式、
  T15.8 FQN 归一(与 s14-T14.3 并窗)——③-r2 已冻结重排(chatui-spec-replan Q5),
  窗口依赖从"③-r2 收口"改写为"新 ③ 规格交付"。
- T15.2 涉 mediapicker 状态面,与 s13 无依赖;T15.1/T15.6 与 s14 无依赖。

## 验收门

- 全仓 testDebugUnitTest + test + assembleDebug 绿(死块删除后 :app/:feature 编译门)。
- grep 门(--untracked):feature 模块新增裸 dp 零命中(存量清零);
  `mutableStateOf(0f)|mutableStateOf(0L)` 零命中;`Color.White` 仅存于 over-image/scrim 注释面。
- 真机冒烟:mediapicker 面板收起重开(分页状态保留)、录音页亮色主题、会话多选。

## 登记不排期

- jetpack-compose-audit 完整流程复核(compiler reports + SSM-on ceiling 数值表)。
- material-3 深审(theming/tokens 合规)——audit skill v1 不评分,如需另窗。
