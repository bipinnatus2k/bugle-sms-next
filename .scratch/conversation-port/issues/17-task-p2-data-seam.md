# 17 — P2 数据缝:域扩域 + 窗口查询(任务)

Type: task
Status: claimed
Blocked by: —

## Question

按 13/14 票裁定落数据缝:扩域 `Message`/`MessageAttachment`、批量删除与点查索引、
窗口查询 `observeMessagesWindow` + `:core:data` 双查询;让移植层的消息/元数据委托
可以接回。

## Answer(2026-12-10)

### :core:domain

- `Message` 增 `mmsSubject` / `mmsSizeBytes` / `mmsExpiry`(默认 null;旧列已有,
  会话页上游 mapper 需要)。
- `MessageAttachment` 增 `partId` / `width` / `height`(默认 null;`-1` 哨兵在映射层归一)。
- `MessageRepository` 增:
  - `deleteMessages(Collection<String>)`:缺省逐条循环(语义等价),Room 实现后续
    可覆盖为单事务;
  - `messageStreamIndex(conversationId, messageId): Int?`:缺省 null(fake 友好)。
- 新增 `MessageWindow.kt`:`MessageWindowRequest.{Newest, Around}`、
  `MessageWindow{messages, hasOlder, hasNewer, latestMessage}`(旧→新;证明值语义)。
- 新增 `ConversationWindowRepository`(独立接口,避免给所有 `ConversationRepository`
  fake 增加成员):`observeMessagesWindow(conversationId, requests)`。

### :core:data

- `MessageMapper.toMessage`:补 MMS 主题/大小/过期(0 过期 → null)。
- `MessageStreamMapper.toMessage`:附件补 `partId`/`width`/`height`(-1 → null)。
- `ConversationDao` 增 6 条查询(全部复用三处同源谓词:非草稿 + 垃圾/分析排除 +
  `(received_timestamp, _id)` 全序):
  - `observeNewestMessageRows(conversationId, limit)`
  - `observeMessageRowsUpTo(...)`(Around 的锚及更早)
  - `observeMessageRowsNewerThan(...)`(Around 的锚之后)
  - `readMessageStreamOrderRow(conversationId, messageId)`(点查序键)
  - `countNewerMessageRows(...)`(行位 = 更新行数)
- `RoomConversationRepository` 实现 `ConversationWindowRepository`:
  `requests.flatMapLatest { … }`;`size + 1` 多取一行证明 `hasOlder/hasNewer`;
  返回旧→新;窗口未覆盖最新时 `latestMessage` = 当前最新。
- `RoomMessageRepository` 增 `dao` 依赖并实现 `messageStreamIndex`(点查 + COUNT)。
- `DataModule`:`RoomConversationRepository` 改为具体类型供给 + 两个接口绑定
  (`ConversationRepository` / `ConversationWindowRepository` 同一单例);
  `messageRepository` 注入 `ConversationDao`。

### 测试

- `ConversationDaoTest` 新增 `messageWindow_newestAndAround_proveEdges_andLatestMessage`:
  Newest 的 `hasOlder`、Around 两侧覆盖/边缘证明、`latestMessage`、点查序键 + 行位。
- 更新既有附件断言(新增 `partId`);更新三处 `RoomMessageRepository` 构造
  (`RoomMessageLifecycleTest` / `RoomMessageRepositoryTest` / `OutgoingPipelineDriver`)。

### 验证

`:core:data:test` + `:core:domain:test`(见提交记录)。

### 遗留

- `deleteMessages` 目前沿用缺省逐条循环;单事务批量删除(旧选择态一次删多条的原子性)
  列为后续小优化(需编排器 batch 入口)。
- 窗口读的第二条读路径与首载握手(P2 接入 screen 时用 `ConvEntryPerf` 同款计时校验)。
