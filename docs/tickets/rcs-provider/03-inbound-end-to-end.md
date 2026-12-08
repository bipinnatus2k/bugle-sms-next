# 03: 入向 RCS 端到端——Room v8 + 事件落库 + ack/重投/去重

**阶段**:P2 · **主模块**:`:core:data`、`:core:rcs`、`:core:domain`

**要建成的行为**:Provider 收到一条 RCS 消息,主应用的会话列表、会话页、通知里就出现它,并且
Provider 在**主应用事务提交之后**才收到 ack;主应用在提交前死掉,Provider 重投,用户看到的仍然
只有一条。

**Blocked by**:02

**Status**: ready-for-agent

## 验收标准

- [ ] DB v7 → v8 迁移:新增 `rcs_message_map`(至少 `rcs_message_id` 唯一、`message_id` 指向
      `messages`、`direction`、`sub_id`、`group_id`),带迁移测试与 schema 一致性锁。
- [ ] 回调链 `IRcsProviderCallback.onIncomingMessage` → `RcsCallbackRouter`(线程切换、去抖)→
      `RcsEventProcessor` → **单事务**写入 `messages`/`parts`/`participants` 与映射行。
- [ ] ack 严格在事务提交之后发出:`ackInboundMessages(ids)` 的调用点是事务后置,有测试用可观察
      钩子证明"未提交不 ack / 已提交才 ack"。
- [ ] 同一 `rcs_message_id` 重复投递 → 幂等:不新增消息行,仍发 ack(提交后、ack 前死亡的场景)。
- [ ] 主应用进程在提交前被杀 → Provider 重投 → 消息最终出现且只有一条(有可测的注入点)。
- [ ] 会话列表、会话页、通知三处显示 RCS 消息时**复用现有 Message 模型**,不新增 UI 分支;
      `Protocol` 增加 RCS 取值时按旧码 1:1 惯例处理,并有测试。
- [ ] 群消息带 `groupId` 时落到同一 conversation(按参与者集合归并),不是每条新开会话。
