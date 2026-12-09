# 16 — 兼容层审计:本仓既有迁移接口的复用(任务)

Type: task
Status: resolved
Blocked by: —

## Question

用户指出:本仓也是从 AOSP Messaging 迁移而来,移植层的兼容实现应先对照本仓/历史里
对应接口——逻辑一致直接复用,逻辑不同则完善本仓接口,确实没有才保留兼容层。

## Answer(2026-12-10)

### 逐项审计结果

| 兼容实现 | 本仓对应物 | 处理 |
|---|---|---|
| `MessageData.BUGLE_STATUS_*` 常量 | `:core:domain MessageState`(1:1 收录旧码 1-9/100-107,`legacyValue`) | **改用 `MessageState`**:常量值改为 `MessageState.*.legacyValue`,仅 `UNKNOWN=0` 留在兼容对象内;数值零重复 |
| `util/AvatarUriUtil` | `:core:domain avatarTilesOf`(同一 `messaging://avatar/…` 协议的唯一解析器,含 `m`/`%` 解码) | **改用 `avatarTilesOf`**,`AvatarUriUtil.kt` **删除**;`ResolveAvatarUriImpl` 改为取首 tile 的 `photoUri`(群组 `g` 串与上游唯一差异:取首成员照片而非 null,该用例只服务单参与者) |
| `util/OsUtil.isSecondaryUser` | `:core:data` `ReceiveSmsUseCase`/`DataModule` 的 `UserManager.isSystemUser != true` | **对齐实现**:用 `PortAppContext` + `UserManager` 取反;feature 不能依赖 `:core:data`,故保留 compat 对象但逻辑一致 |
| `util/ContentType` 五个谓词 | `:core:mmslib android.support.v7.mms.pdu.ContentType` 同逻辑(`ContentType.java:92-134`),`:core:mms-protocol` 已在用 | **提升为 `:core:domain ContentTypes`**(纯 JVM,避免把 legacy mmslib 拉进 UI 依赖面);port `ContentType` 变门面委托,调用点零改动;新增 `ContentTypesTest` 锁判定表 |
| `ConversationMessageData`/`MessagePartData`/`ParticipantData`/`ConversationParticipantsData` DTO | `:core:domain Message`/`Part`/`Participant` | **保留 DTO(适配层 view model)**:上游 mapper 的字段名与非空类型(`width: Int` vs `Part.width: Int?`、`contentUri: Uri?` vs `Part.uri: String?`)不是 drop-in;DTO 是上游 UI 契约的投影,由适配层从域模型装配。后续可选:把 `MessagePartData` 换成 `Part`+扩展(需改上游 mapper 10 处) |
| `util/LogUtil` | 本仓各模块直接用 `android.util.Log`,无共享包装 | 保留(薄包装,与平台日志一致) |
| `util/UiUtils.showToastAtBottom` | 无共享等价物 | 保留(后续可随"公共 UI 工具"票下沉) |
| `util/YouTubeUtil` | 无等价物(legacy 已删) | 保留(直接复制上游 Java,仅依赖 `Uri`/`TextUtils`) |
| `sms/MmsSmsUtils.isPhoneNumber` | 本仓只有 `PhoneNumberUtils.isEmergencyNumber` | 保留(实现与上游一致:`Patterns.PHONE` + 星号短号) |
| `sms/MmsSubjectSanitizer` | 无等价物 | 保留(资源 `port_empty_subject_strings` 已合并) |
| `datamodel/MediaScratchFileProvider.isMediaScratchSpaceUri` | `:feature:mediapicker MediaScratchFiles` 是等价物,但 feature→feature 依赖被禁止 | 保留 compat;后续可下沉 `:core` 共享 |
| `util/MediaMetadataRetrieverWrapper` + `UriUtil.getMediaDurationMs` | `:core:mms-protocol MmsMediaDurationSource` 是同类接缝(实现在 :app) | 保留 compat:UI 侧按 uri 取时长,imbuing 发送侧接缝(需 subId/contentType)不适用 |
| `di/core/Qualifiers` | 本仓无 `@Qualifier` 标注(用默认参数/直接 `Dispatchers`) | 保留(移植委托的 Hilt 构造注入需要) |
| `util/PortAppContext` | 无共享 app-context holder(feature 不能依赖 `:app`) | 保留;由 `:app` 启动时 `PortAppContext.initialize(this)` |

### 验证

`:core:domain:test`(新增 `ContentTypesTest`)+ `:feature:conversation:compileDebugKotlin`
(见执行票 15 的当前状态段)。
