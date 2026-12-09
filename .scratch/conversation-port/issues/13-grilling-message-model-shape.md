# 13 — 消息模型形状:扩域 `Message` vs feature 侧 join(烤问)

Type: grilling
Status: resolved
Blocked by: 03

## Question

参照 UI 模型的字段密度远高于本仓 `Message`:

- 缺 `parts` 维度(width/height/partId/caption/duration)、`mmsSubject`、`mmsSizeBytes`/`mmsExpiry`、
  sender 展示字段(displayName/avatar/lookupKey)、`canClusterWithPrevious/Next`。
- `Participant.contactId` 把 `-1/-2` 归 null,丢"未解析 vs 未找到"。
- Draft 缺 `subjectText`、`selfParticipantId`;附件缺 caption/duration/displayName。

两条路:

- **A(推荐)** **扩域**:给 `:core:domain` 的 `Message` 增加 `parts`(或扩 `MessageAttachment`)、
  `mmsSubject/mmsSizeBytes/mmsExpiry`,给 `Participant` 保留原始 contactId 语义,给 `Draft`
  补 subject/selfId。代价:域接口/映射/12 处测试 fake 全部要跟,覆盖率门禁重跑;
  收益:映射单点、VM/委托几乎照参照写。
- **B** **feature 侧 join**:`Message` 保持薄模型,消息行渲染时 join participants /
  self-participants / 音频时长解析器;字段推导集中在 `ConversationMessageUiModelMapper`。
  代价:每条消息页 3 条额外流 + 映射复杂;收益:域零改动。
- **C** 混合:只扩 `parts`(渲染必需)+ `mmsSubject`,其余 join。

同时裁定:是否加 `deleteMessages(batch)` 与 `messageStreamIndex` 点查(替代全量快照跳转);
是否加合并元数据投影 `observeConversationMetadata`。

## Answer

**落定(按用户 2026-12-09/10 裁定「全部按上游设计、能复用就复用」):选 A(扩域,最小必要)。**

上游 UI 模型/mapper 字段密度高,靠 feature 侧临时 join 会逼着改写上游 mapper = 重新造轮子。
因此把上游 mapper 真正需要的字段补进 `:core:domain`,其余仍在适配层组装:

1. **`Message`/`MessageAttachment` 扩域**:
   - `MessageAttachment` 增 `partId`、`width`、`height`(来自 `part` 表,已有列,当前映射丢弃)。
   - `Message` 增 `mmsSubject`、`mmsSizeBytes`、`mmsExpiry`(`MessageEntity` 已有列,未入域)。
   - 文本 part 与附件 part 的区分由 `contentType` 承担,不新增 `parts` 列表类型。
2. **`MessageRepository` 增**:
   - `deleteMessages(Collection<String>)`(单事务批量,替代逐条循环);
   - `messageStreamIndex(conversationId, messageId): Int?`(点查 COUNT,替代全量
     `readMessageStreamOrder` 快照,喂上游 `getMessagePosition`)。
3. **窗口查询**:见 14 票(`observeMessagesWindow`)。
4. **不做**:合并元数据投影(适配层用现有 title/options/participants/selfSubscriptions 组合);
   `Participant.contactId` 语义不改(适配层按需查 `ContactRepository`);
   Draft subject/selfId 不扩域(底栏保留本仓,上游 draft 委托不移植)。
5. **代价**:域接口/映射 + 12 处测试 fake 要跟,覆盖率门禁重跑;这是保真的必要成本。
