# 18 — P2b 适配层:上游 `ConversationsRepository` + 域适配(任务)

Type: task
Status: claimed
Blocked by: —

## Question

把上游 `ConversationsRepository` 接口以本仓 `:core:domain` 重写实现,让移植层的
消息/元数据委托可以接回(不复制上游 600 行 ContentProvider/Cursor 实现)。

## Answer(进行中,2026-12-10)

### 落地

- `port/data/conversation/repository/ConversationsRepository.kt`:**活版本接口**
  (从 `port-hold` 原文件只留接口块,去掉 ContentResolver/ContentObserver/Cursor/
  DatabaseHelper/MmsUtils 等 legacy 实现依赖)。
- `ConversationsRepositoryAdapter`(internal,@Inject):
  - **元数据** = 本仓 title/options/participants/selfParticipants 四流 `combine`
    (不新增合并域接口);group/other/blocked/archived/sort 从这些流推导;
    `isSnoozed=false`、`composerAvailability=Editable`(底栏/通知面在排除或后续票)。
  - **消息窗口** = `ConversationWindowRepository.observeMessagesWindow` →
    逐行映射为兼容 DTO `ConversationMessageData`;聚类标志按相邻行
    (同发送方/同方向/同 self/≤60s)计算;附件→`MessagePartData`(partId/宽高/uri),
    文本→单文本 part;状态码 `MessageState.legacyValue`;动作可见性按本仓
    `MessageActions` 的旧语义(可转发/可复制/重发/下载)。
  - **动作**:删除/重发/下载 → `MessageRepository`;归档/删除/已读 →
    `ConversationRepository`;上游非挂起动作(fire-and-forget)用内部 IO scope 发射。
  - **显式降级**:置顶(`isPinned=false`,pin/unpin no-op)、标未读(no-op)、
    self 切换(no-op,SIM 选择器在排除面)、单条消息/消息详情(返回 null,详情屏未移植)。
- `port/di/PortRepositoryBindings.kt`:`@Binds @Singleton` 绑定到适配器。

### 验证

`:feature:conversation:compileDebugKotlin` **BUILD SUCCESSFUL**。

### 下一步

接回数据委托:先 `ConversationMessagesDelegate`(需补 AppSettingsRepository /
ConversationVCardMetadataRepository / ConversationAttachmentsRepository 的干净接口与
适配 + dispatcher 注入位),再 metadata/selection(需补
`CheckConversationActionRequirements`/`ArchiveConversation`/`UnarchiveConversation`
的域实现,替代 legacy `PhoneUtils`/action 链)。
