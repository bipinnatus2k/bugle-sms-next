# 03 — 数据缝:参照数据/领域契约 → 本仓 `:core:domain`(研究)

Type: research
Status: resolved
Blocked by: —

## Question

参照页的 ViewModel 与 10 个委托吃的是它自己的 `data.conversation.*` 仓储与 `domain.*` use case;
本仓会话页吃的是 `:core:domain` 的 `ConversationRepository` / `MessageRepository` /
`SpamboxRepository`(+ `Message`/`Participant`/`Draft`/`Part`/`MessageState`/`ConversationOptions` 等)。
请产出可执行的**适配器设计**,回答:

1. **窗口化 vs paging**:参照 `ConversationMessagesDelegate` 用请求/响应窗口
   (`ConversationMessagesWindow`/`Position`/`getConversationMessages`),本仓仓储暴露
   `Flow<PagingData<Message>>`。选哪条路?(a) 在 feature 侧把 PagingData 折成参照窗口模型;
   (b) 给 `:core:domain` 增补窗口化查询接口;(c) 改写委托改用 paging。给出推荐与代价。
2. **模型缝隙**:参照 `ConversationMessageUiModel` / `ConversationMetadataUiState` /
   `ConversationMessagesUiState` 的字段逐项对照本仓 `Message`/`Participant`/`MessageState`/
   `ConversationOptions`:哪些同义、哪些可推导、哪些本仓**不存在**(如 subject、satellite、
   per-message read receipts、发送状态文本、附件宽高/缩略图、vCard 元数据、群聊 sender 信息、
   MMS 下载态)。缺失项给出降级/删除/本仓补数据的建议。
3. **动作面**:参照 `ConversationsRepository` 的 `deleteMessages/downloadMessage/resendMessage/
   archive/unarchive/deleteConversation/markConversationRead/setConversationSelfId`、
   draft 仓储的 save/commit、附件仓储的保存/scratch 文件、订阅仓储的 resolveMaxMessageSize/
   resolveAttachmentLimit 等,逐项标注本仓对应物(有/无/部分)。
4. **适配器形状**:建议一个(或分层几个)seam 接口 + 映射层,列出类型清单与放置位置
   (`:feature:conversation` 内部 vs `:core:*`),以及测试 fake 策略。
5. 本仓**没有**的能力(录音、相机、vCard 详情、message details、satellite、default-SMS role)
   在适配层如何暴露为 `Unsupported`/no-op,避免把参照功能硬塞进域接口。

## Answer

核心结构事实:页面主体由 **5 个吃数据的委托**装配(消息窗口、选择动作、元数据、链接、
焦点),不是 VM 直接取数。数据缝只需要服务这 5 个。

### 1. 仓储/use case 映射(节选,完整表见研究原文)

| 参照调用 | 本仓对应 | 判定 |
|---|---|---|
| `getConversationMessages(id, Flow<WindowRequest>) → Flow<ConversationMessagesWindow>` | `observeMessagesPaged(id): Flow<PagingData<Message>>` | **PARTIAL**(只有 paging,无窗口) |
| `getMessagePosition(id, messageId)` | `readMessageStreamOrder(id)` 全量快照 + `jumpRowIndexForMessage` | **PARTIAL**(O(N),无点查) |
| `getConversationMetadata(id)` 单行投影 | `observeConversationTitle/Options/Participants/SelfSubscriptions` 扇出 | **PARTIAL**(无合并投影;`isSnoozed`/`composerAvailability` 缺) |
| `deleteMessages(Collection)` | `deleteMessage(id)` 逐条 | **PARTIAL**(无批量事务) |
| `downloadMessage` / `resendMessage` | `redownloadMms` / `resendMessage` | OK |
| `archive/unarchive/deleteConversation/setDestinationBlocked` | 同名接口 | OK |
| `pinConversation` / `setConversationSelfId` / `saveAttachmentsToMediaStore` | 无 | **MISSING** |
| `AppSettingsRepository.getLinkOpeningMode/isYouTubeLinkPreviewsEnabled` | `SettingsRepository` 无 | **MISSING**(小) |
| `ResolveAudioDurationMillis` | 无(需 Android,域是纯 JVM) | **MISSING**,落 feature |
| `CheckConversationActionRequirements` | `DefaultSmsAppGate` 布尔 | **PARTIAL** |

### 2. 模型缝(节选)

- `Message` 缺:`parts` 维度(width/height/partId/caption/duration)、`mmsSubject`、
  `mmsSizeBytes`/`mmsExpiry`、sender 展示字段(displayName/avatar/lookupKey)、
  `canClusterWithPrevious/Next`(参照由 ±1 游标行算出)。
- `Participant.contactId` 把 `-1/-2` 归 null,丢失"未解析 vs 未找到"区分。
- 元数据:`isSnoozed` 缺;`composerAvailability` 只能映射成
  `Editable` / `Unavailable(DEFAULT_SMS_ROLE)`;订阅标签只有 Named,无 slot fallback。
- Draft:缺 `subjectText`、`selfParticipantId`;附件缺 caption/duration/displayName。
- 窗口:`MessageStreamOrder` 与参照 `ConversationMessagePosition` 同形(排序键一致);
  `hasOlder/hasNewer` 可用 paging 的 prev/next key 近似;`latestMessage` 无对应。

### 3. 窗口 vs paging(三选一)

- **(a) feature 侧把 PagingData 折成窗口模型**:不动域;但无法真持固定窗口,
  `hasNewer` 横幅/`latestMessage` 语义对不上,留下第二套模型长期维护。成本 M。
- **(b) 给 `:core:domain` 增补窗口查询 + `:core:data` 双 DAO 查询**:1:1 保真、点查便宜;
  但要复制三处排除谓词(垃圾/草稿/状态),重引入"进场载 500 行"成本,
  与 `firstLoadPresented` 首载握手冲突。成本 L、风险高。
- **(c) 改写消息委托走 paging(推荐)**:保留委托接口/`ConversationMessagesUiState`,
  把 `loadOlder/Newer/Newest` 收敛为 paging 自动加载,`loadMessage` 走
   `readMessageStreamOrder` 索引 + `scrollToItem`(本仓已有并已测),丢掉
  `windowStates/windowRequests/growWindow/restore` 状态机(约 600 行不必搬)。
  代价:失去参照的"上方有新消息"横幅与 `latestMessage` 新到检测(本仓今天也没有)。

**推荐 (c)**:本仓已承诺 paging + 已有跳转机制 + 首载握手按 paging 调优;照搬窗口等于
并行第二条读路径。另建议补两个小域接口:`deleteMessages(batch)` 与
`messageStreamIndex(conversationId, messageId)`(COUNT 点查,替代全量快照)。

### 4. 适配器形状

- `:core:domain`(纯 JVM)只加真正跨 feature 的:`MessageRepository.deleteMessages(batch)`、
  点查索引、`SettingsRepository` 的链接打开模式/YouTube 预览开关、可选合并元数据投影。
- `:feature:conversation`:`ConversationMessagesDelegate`(paging 背板)、
  `ConversationMessageUiModelMapper`(Message+邻居→UiModel)、元数据/选择/链接/焦点委托、
  Android 侧 resolver(音频时长、MediaStore 保存)。
- 测试:共享 `FakeConversationRepository`/`FakeMessageRepository` + 既有
  `PagingTestHelpers`,替代每个测试内联 3 接口 fake。
- 缺能力处置:录音/相机/vCard 详情/消息详情/satellite/默认短信角色请求/主题(subject)/
  置顶 → Drop 或 Unsupported no-op;保存附件与链接开关 → 补域操作。

### 5. 待裁决策(已拆票)

- 13 票:消息模型形状(扩域 `Message` vs feature 侧 join)。
- 14 票:窗口保真 vs paging 的 UX 取舍((b) vs (c))。
- 合并元数据投影、Draft subject/selfId、批量删除/点查成本 → 并入 13/14 的裁定范围。
