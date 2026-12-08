# 05: 韧性——Provider 死亡/安装更新删除/无 Provider 降级

**阶段**:P2 · **主模块**:`:core:rcs`、`:app`(receiver)

**要建成的行为**:Provider 进程被杀、被升级、被卸载,主应用都不崩、不卡、不丢历史;没有 Provider
的机器上,主应用与今天完全一样。

**Blocked by**:02, 04

**Status**: done(2026-12-09;真机复跑按 02/03 流程 + 卸载/重装步骤见文末)

## 验收标准

- [x] Provider 进程被杀:主 UI 无 ANR、无崩溃;RCS dispatch 停止;按指数退避重连(退避序列
      可注入时钟,有测试);重连成功恢复 RCS 发送。
- [x] 重连窗口内的发送回落 SMS/MMS(与 04 的回落路径同一条,不另写一套)。
- [x] 安装 / 更新 / 替换 / 卸载四个包事件触发重新发现与握手:安装 → 绑定;升级 → 重新握手
      并核对契约版本;卸载 → 立即 UNAVAILABLE。
- [x] Provider 卸载后**已有 RCS 历史仍可阅读**(消息在主应用库里,有测试或演示步骤)。
- [x] 绑定失败、服务端异常、`DeadObjectException` 不冒泡成崩溃,统一转 UNAVAILABLE 并重试。
- [x] 无 Provider 时:不显示不可用的 RCS 设置入口、不申请特权权限、发送只走 SMS/MMS
      (这一条是主应用侧的硬门,与 02 的权限门禁互补)。

## 交付记录(2026-12-09)

- **退避重连**:`RcsReconnectPolicy`(1s/2s/4s/8s/30s/60s,序列可注入)+
  `RcsReconnectLoop`(单飞循环,成功即 reset,`NOT_INSTALLED` 即停)。`RcsClientImpl`
  观察 availability,出现 `DEAD_OBJECT` 即启动;主动 `disconnect()` 不动 availability,
  不会误触发。4 条循环/策略测试(含虚拟时间推进)+ 1 条"DeadObject → 退避 → 恢复"。
- **包事件**:`RcsProviderPackageReceiver`(manifest 注册 PACKAGE_ADDED/REMOVED/
  REPLACED/CHANGED + `package:` scheme,按 `RcsContract.PROVIDER_PACKAGE` 过滤)→
  `RcsLifecycleAccess` → `RcsProviderLifecycle`:卸载 = 立即 disconnect + UNAVAILABLE
  (NOT_INSTALLED);安装/升级/组件变化 = disconnect + 重新握手(布局与版本重算,旧
  Provider 自然落 DEGRADED)。EXTRA_REPLACING 的 REMOVED 忽略,由 REPLACED 收口。
  测试覆盖 install → remove → reinstall 三段。
- **降级同一条路径**:重连窗口内 Provider 不可用 → 04 的 coordinator 判定失败 →
  既有 SMS/MMS 路径,没有第二套回落机制。
- **历史可读**:消息行在主应用库,`ConversationDao`/通知查询无协议过滤;卸载只影响
  Provider 连接。演示步骤:02 装两 APK → 让 Fake 引擎注入一条入向(或真机 09 后)→
  卸载 Provider → 会话页/列表仍显示该消息。
- **无 Provider 硬门**:设置 hub 的 RCS 行只在 AVAILABLE/DEGRADED 出现(VM 测试锁);
  发送资格判定失败即走 SMS;特权权限 grep 门禁(02)保持。
- **异常面**:`ProviderTransport.call` 把 DeadObject/RemoteException/握手失败统一转
  UNAVAILABLE(02/04 的测试),重连循环负责重试;任何路径不向 UI 抛异常。
