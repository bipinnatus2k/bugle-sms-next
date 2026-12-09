# 15 — 执行记录:上游代码落地与编译收敛(P0/P1)

Type: task
Status: claimed
Blocked by: —

## Question

按 05/06/10/11/12/13/14 的裁定,在 worktree `ticket/conversation-port` 内把上游
conversation 页主体落地:能复用的直接复用,排除底栏/媒体选择器/相机/SIM 选择器。

## Answer(进行中,2026-12-10)

### 落地方案

- **包岛**:`feature/conversation/src/main/kotlin/dev/bipinnatus/messaging/feature/conversation/port/`,
  上游 `com.android.messaging.` 机械改写为 `dev.bipinnatus.messaging.feature.conversation.port.`;
  资源引用 `R.string/plurals/dimen/array` 统一 `port_` 前缀,避免与本仓既有键冲突。
- **资源**:从参照 `res/values` 抽取所需条目并入 feature `res`(128 strings + 11 plurals +
  1 dimen + 1 string-array,含 zh-rCN;`<resources>` 已补 `xmlns:xliff`)。
- **依赖**:catalog 新增 `kotlinx-collections-immutable 0.5.2`;feature 模块加
  serialization 插件 + `kotlinx-serialization-core` + `androidx-compose-ui-tooling-preview`。
- **搬入(202 文件)**:`data/conversation/model`(21)、`ui/common`、`ui/core`、
  `ui/conversation/{messages,metadata,links,attachment,common}` 的 UI/model/mapper 层、
  `screen/model`、`composer/model`、`audio/model`、`preview/`、`ui/subscription/mapper`、
  photoviewer/contact/vcard 模型、`ConversationTestTags`、`data/satellite/model`、
  `di/core/Qualifiers`。
- **兼容层(替代 legacy 深链)**:`port/datamodel/data/{ConversationMessageData,MessagePartData,
  MessageData,ParticipantData,ConversationParticipantsData}`、
  `port/datamodel/MediaScratchFileProvider`、
  `port/util/{ContentType,LogUtil,OsUtil,AvatarUriUtil,AccessibilityUtil,UiUtils,
  MediaMetadataRetrieverWrapper,UriUtil,PortAppContext,YouTubeUtil(java)}`、
  `port/sms/{MmsSmsUtils,MmsSubjectSanitizer}`。
  上游 `ConversationMessageData`/`MessagePartData` 是 2,520 行 legacy Java(依赖
  DatabaseHelper/MmsUtils/MediaScratchFileProvider),按 UI 实际读取面重建为 ~100 行 DTO。
- **parking(不参与编译,待 seam 适配)**:`feature/conversation/port-hold/`
  - `ui/conversation/screen/`(Scaffold/Content/Route/Effects/Dialogs/ViewModel 等 17 文件)
  - `ui/conversation/{messages,metadata,links}/delegate`(数据委托,待接适配层)
  - `ui/conversation/focus`、`ui/subscription/{delegate,component}`(SIM 选择器,排除面)
  - `ui/common/components/composer`、`ui/common/components/attachment/AttachmentPreviewLauncher`
  - `ui/conversation/entry/model`(NewChat 外围屏)
  - `domain/conversation/usecase/{action,participant,draft(impls)}`(legacy action/新会话流)
  - `data/**/repository` 接口(待写 over `:core:domain` 的实现后再接回)
  - `data/conversation/event`、`data/appsettings/{model(AppSettings/AppBooleanPref),repository}`

### 编译状态

- P0 模型层(25 文件 + 兼容 DTO)首个 `:feature:conversation:compileDebugKotlin` **BUILD SUCCESSFUL**。
- **port 岛全量编译 BUILD SUCCESSFUL**(2026-12-10):messages/metadata/links/attachment 的
  UI + model + mapper + preview + `ui.common` + `ui.core` + 兼容层共 200+ 文件,在本仓
  Kotlin 2.4.20 / BOM 2026.09.00 / material3 1.4.0 下通过;仅剩既有旧屏的 deprecation 警告。
- 尚未接回:数据委托(delegate)、`screen/` 骨架、仓储接口实现(均在 `port-hold/`)。

### 下一步

1. 收敛剩余编译错误(模型字段类型、上游 preview 依赖、m3 API 参数)。
2. 适配层:`ConversationsRepository`/`ConversationsMetadata` 等接口 over `:core:domain`:
   - 13 票域扩域(`MessageAttachment` 宽高/partId、`Message` mmsSubject/size/expiry、
     批量删除、`messageStreamIndex`);
   - 14 票窗口查询 `observeMessagesWindow` + `:core:data` 双查询。
3. seam:把 `port-hold/screen` 接回,`Scaffold(bottomBar)` 换本仓 `ChatComposerBar` +
   `MediaPickerPanelSlot`;媒体选择器/相机/SIM 选择器保持本仓实现。
4. 装配:`ConversationScreenBindings` 接新 VM/屏幕;`PortAppContext.initialize` 在 :app 启动调用。
5. 门禁:每步 `./gradlew --stop` 后 `:feature:conversation:compileDebugKotlin` /
   `:feature:conversation:test` / `detekt`。
