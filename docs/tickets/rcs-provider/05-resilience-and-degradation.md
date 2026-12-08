# 05: 韧性——Provider 死亡/安装更新删除/无 Provider 降级

**阶段**:P2 · **主模块**:`:core:rcs`、`:app`(receiver)

**要建成的行为**:Provider 进程被杀、被升级、被卸载,主应用都不崩、不卡、不丢历史;没有 Provider
的机器上,主应用与今天完全一样。

**Blocked by**:02, 04

**Status**: ready-for-agent

## 验收标准

- [ ] Provider 进程被杀:主 UI 无 ANR、无崩溃;RCS dispatch 停止;按指数退避重连(退避序列
      可注入时钟,有测试);重连成功恢复 RCS 发送。
- [ ] 重连窗口内的发送回落 SMS/MMS(与 04 的回落路径同一条,不另写一套)。
- [ ] 安装 / 更新 / 替换 / 卸载四个包事件触发重新发现与握手:安装 → 绑定;升级 → 重新握手
      并核对契约版本;卸载 → 立即 UNAVAILABLE。
- [ ] Provider 卸载后**已有 RCS 历史仍可阅读**(消息在主应用库里,有测试或演示步骤)。
- [ ] 绑定失败、服务端异常、`DeadObjectException` 不冒泡成崩溃,统一转 UNAVAILABLE 并重试。
- [ ] 无 Provider 时:不显示不可用的 RCS 设置入口、不申请特权权限、发送只走 SMS/MMS
      (这一条是主应用侧的硬门,与 02 的权限门禁互补)。
