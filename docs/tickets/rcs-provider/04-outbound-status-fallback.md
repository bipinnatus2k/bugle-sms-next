# 04: 出向 RCS + 状态回执 + 能力策略 + SMS/MMS 回落

**阶段**:P2 · **主模块**:`:core:domain`、`:core:data`、`:core:rcs`

**要建成的行为**:用户在会话里发一条文本,如果 Provider 可用且该订阅已注册,它作为 RCS 发出并
在送达后变成"已送达";如果 Provider 不可用、未注册或发送被拒,同一条消息**自动走 SMS 一次**,
用户不会看到重复或丢失。

**Blocked by**:03

**Status**: ready-for-agent

## 验收标准

- [ ] `RcsSendCoordinator` 插在 `MessageRepository` 与传输之间:落行 → 判定是否走 RCS(Provider
      可用 + 该 sub 已注册 + 目的地策略)→ 调用 `RcsClient.send` → 按结果推进状态机。沿用
      DB 即队列的既有形态(`QueueEngine`),RCS dispatch 作为新分支,**不新增内存队列**。
- [ ] `onMessageStatus` 的 SENT / DELIVERED / DISPLAYED 映射到现有 `MessageState`;
      FAILED 落 `OUTGOING_FAILED` 且可手动重发。
- [ ] **回落只发生一次**:Provider 不可用 / 未注册 / 调用抛异常 → 同一请求走 SMS/MMS,
      不重复入库、不双发;有单测锁"只回落一次"。
- [ ] 未知 reason code 与 `null` 返回值一律按**失败**处理,不解释成网络拒绝;有单测。
- [ ] `queryCapability(destination)` 落地为**本地策略 + 结果学习缓存**:Rust FFI 没有能力查询
      接口(见索引页实测事实),未知目的地 = 先尝试 RCS、失败后记忆并回落;缓存有失效策略。
- [ ] 进程死亡后出向队列可恢复:重启后未完成的 RCS 发送要么续发要么转 FAILED,不留永久
      SENDING 行(复用现有启动自愈语义)。
