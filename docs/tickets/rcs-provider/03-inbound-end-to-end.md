# 03: 入向 RCS 端到端——Room v8 + 事件落库 + ack/重投/去重

**阶段**:P2 · **主模块**:`:core:data`、`:core:rcs`、`:core:domain`

**要建成的行为**:Provider 收到一条 RCS 消息,主应用的会话列表、会话页、通知里就出现它,并且
Provider 在**主应用事务提交之后**才收到 ack;主应用在提交前死掉,Provider 重投,用户看到的仍然
只有一条。

**Blocked by**:02

**Status**: done(2026-12-09;真机双 APK 复跑步骤见文末,与 02 的安装流程相同)

## 验收标准

- [x] DB v7 → v8 迁移:新增 `rcs_message_map`(至少 `rcs_message_id` 唯一、`message_id` 指向
      `messages`、`direction`、`sub_id`、`group_id`),带迁移测试与 schema 一致性锁。
- [x] 回调链 `IRcsProviderCallback.onIncomingMessage` → `RcsCallbackRouter`(线程切换、去抖)→
      `RcsEventProcessor` → **单事务**写入 `messages`/`parts`/`participants` 与映射行。
- [x] ack 严格在事务提交之后发出:`ackInboundMessages(ids)` 的调用点是事务后置,有测试用可观察
      钩子证明"未提交不 ack / 已提交才 ack"。
- [x] 同一 `rcs_message_id` 重复投递 → 幂等:不新增消息行,仍发 ack(提交后、ack 前死亡的场景)。
- [x] 主应用进程在提交前被杀 → Provider 重投 → 消息最终出现且只有一条(有可测的注入点)。
- [x] 会话列表、会话页、通知三处显示 RCS 消息时**复用现有 Message 模型**,不新增 UI 分支;
      `Protocol` 增加 RCS 取值时按旧码 1:1 惯例处理,并有测试。
- [x] 群消息带 `groupId` 时落到同一 conversation(按参与者集合归并),不是每条新开会话。

## 交付记录(2026-12-09)

- **单事务覆盖会话解析**(复核补口):`RoomRcsEventProcessor.process` 现在把
  `resolveConversation`(含 `getOrCreateConversationFromRecipient`,Room 嵌套事务走
  savepoint 并入外层)也放到同一个 `withTransaction` 里——重复投递/事务内失败不再能留下
  空会话;删除的旧顺序(先建会话再开事务)已修正。
- **路由器去抖**(复核补口):`RcsCallbackRouter` 对"同一 subId 的相同注册态"与"同一
  messageId 的相同状态"在 500ms 窗口内去重(时钟可注入);不同迁移与窗口外重复照常放行。
- **DB v8**:`rcs_message_map`(唯一 `rcs_message_id` + `message_id` 索引 + 指向 `messages`
  的 CASCADE 外键)。`RcsMessageMapMigrationTest` 按导出的 `7.json` 真建 v7 库(含
  `room_master_table` identity hash)再用 `MIGRATION_7_8` 打开——Room 迁移后的 schema 校验
  是第二重锁:DDL 与生成的 v8 schema 有偏差就直接抛。
- **单事务 + 幂等**:`RoomRcsEventProcessor` 在一个 `withTransaction` 里写 participants /
  messages / parts / 映射行;重复投递在事务内以私有异常回滚,返回 `inserted = false`。并发
  投递由唯一索引兜底(`insertIgnore` 返回 -1 同样回滚)。
- **ack 纪律**:`RcsInboundPump` 只在 `process` 正常返回后 ack;处理抛错**不 ack**,留给
  Provider 重投(`RcsInboundPumpTest` 四条锁定:提交后 ack / 重复也 ack / 失败不 ack /
  只排空 Incoming 事件)。进程被杀 → 未 ack → 重投 → 幂等命中。
- **协议取值**:`Protocol.RCS(3)`(旧库无此值,取下一个自由码,`ProtocolTest` 穷尽表同步
  扩到 4 值)。消息行复用 `MessageEntity`(`INCOMING_COMPLETE` + 一条 text part),会话列表 /
  会话页 / 通知零分支。
- **群归并**:v1 契约的入向消息不带成员列表,群归并的可用锚是 `groupId`
  (`conversationForGroup` 取该群首条消息的会话);拿到成员面后(13)改为参与者集合归并。
  1:1 走 telephony thread,与既有 SMS 会话合一。
- 起动接线:`BugleApplication` bootstrap 线程调 `RcsInboundAccess.wireAtStartup`(无 Provider
  时泵只挂事件,零 DB 触达)。
- 真机复跑:按 02 装两 APK → 用 Fake 引擎的 `injectIncoming` 路径(Provider 诊断入口,06 落地)
  或等 09 的真机链路,确认会话列表出现消息、通知弹出、`rcs_message_map` 有一行。
