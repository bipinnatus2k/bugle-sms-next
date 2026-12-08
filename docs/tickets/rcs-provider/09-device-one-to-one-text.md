# 09: 真机 1:1 RCS 文本收发 + IMDN 状态

**阶段**:P3 · **主模块**:`:rcs-provider` + 既有收发路径

**要建成的行为**:两台真机(或一台 + 真实 RCS 对端)之间发一条文本,对端收到;对端回一条,主应用
会话里出现;送达/已读状态随 IMDN 回执更新。

**Blocked by**:08, 03, 04

**Status**: ready-for-agent

## 验收标准

- [ ] 出向:`sendText` → `rcs_client_send_message`(CPM standalone),对端真机收到;主应用状态
      从 SENDING 推进到 COMPLETE。
- [ ] 入向:对端回复 → `onIncomingMessage` → 03 的事务/ack 链 → 会话显示正确方向、时间、发送者。
- [ ] IMDN:delivered / displayed 回执更新消息状态;真机验证哪些回执引擎能给出,给不出的在票面
      记录为能力缺口(转 11 探针)。
- [ ] 出向失败(网络断、对端不支持、超时)→ 状态 FAILED 且可重发;按 04 的策略可回落 SMS。
- [ ] 长跑与重启:进程被杀后重新注册;未 ack 的消息重投不重复(与 03 同一断言在真机复核)。
- [ ] 真机矩阵记账(运营商 / 机型 / 多订阅 / 结果),作为 P4/P5 的基线。
