# 12: Chatbot / RBM

**阶段**:P4 · **主模块**:`:rcs-provider`、`:core:rcs-contract`(追加)、主应用会话 UI

**要建成的行为**:用户在 RCS 里找到一个 chatbot(或打开一个已知 chatbot 会话),能搜索、看详情、
收发消息;失败时降级为"该会话不可用"而不是崩溃。

**Blocked by**:09

**Status**: ready-for-agent

## 验收标准

- [ ] 契约**追加** chatbot 面:搜索(query/分页)、详情(retrieve info)、以 `recipient_type_chatbot`
      发送;旧 Provider 缺方法时降级。
- [ ] 搜索 → 结果列表(名称/头像/描述可选)→ 打开会话;无结果/无网络有可读状态。
- [ ] chatbot 会话收发走与 1:1 相同的消息落库路径(03/04),不新建一套存储。
- [ ] 失败面:搜索超时、详情 404、发送被拒都按失败处理,不进 `OUTGOING_SENDING` 僵死。
- [ ] 真机验证:至少一个运营商 chatbot 的搜索 + 收发;矩阵记账。
