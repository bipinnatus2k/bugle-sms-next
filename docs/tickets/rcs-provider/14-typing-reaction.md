# 14: typing + reaction(条件票——当前 FFI 无 API)

**阶段**:P4 · **主模块**:`:rcs-provider`(可能含上游 Rust 改动)、`:core:rcs-contract`(追加)

**要建成的行为**:对方正在输入时主应用会话页有指示;消息可加/收 reaction 并展示。**当前
`librust_rcs_client.h` 没有任何 typing 或 reaction 函数**(实测 2026-12-09),因此本票大概率
需要改上游或另找协议实现;是否开工由 11 裁定。

**Blocked by**:11

**Status**: blocked(待 11 裁定;预期"需改 Rust")

## 验收标准

- [ ] 若 11 裁定"需改 Rust":明确写清改动落在 `rust-rcs-client` 的哪个模块、是否有上游接受路径、
      版本如何钉;否则本票关闭并记账。
- [ ] 契约**追加** typing 与 reaction 面(发送 + 回调),按前缀兼容;旧 Provider 缺方法时静默降级
      (不显示指示、不显示 reaction)。
- [ ] typing:会话页在对方输入时显示指示,超时自动消失,不阻塞发送。
- [ ] reaction:对消息加 reaction、接收并展示(不改变消息正文/状态);重复/撤销幂等。
- [ ] 真机验证(如实现):两机互测;矩阵记账。
