# 02: Provider APK 壳 + 主应用发现/绑定握手(Fake 引擎)

**阶段**:P1 · **主模块**:新建 `:rcs-provider`(应用)、`:core:rcs`(库)、`:core:domain`(接口)

**要建成的行为**:一台设备上装两个 APK,主应用的设置页出现「RCS Provider:已连接」;把 Provider
卸掉,同一位置变成"不可用",而主应用的短信功能一切照旧。**本票不接 Rust**——Provider 内部跑
`FakeRcsEngine`,把 IPC 全链先跑通。

**Blocked by**:01

**Status**: ready-for-agent

## 验收标准

- [ ] `:rcs-provider` 是可独立 `assembleDebug` 的应用模块,`applicationId` =
      `dev.bipinnatus.messaging.rcs.provider`,与主应用分属两个 APK。
- [ ] Provider 声明导出的 `RcsProviderService`,由 signature 级自定义权限保护,带
      `BIND_RCS_PROVIDER` action 的 intent-filter;`attach()` 发放 client token、`detach()` 回收,
      token 之后每次调用都携带。
- [ ] Provider 内部有 `RcsEngine` 接口与 `FakeRcsEngine` 实现(可脚本化:可要求 OTP、可注入
      入向消息、可返回指定 status),`RcsProviderService` 只做 AIDL 适配 + 调用方校验 + token 管理。
- [ ] 主应用侧 `:core:rcs` 实现三件深模块:`ProviderRegistry`(`PackageManager` 查询候选、
      排序、去重)、`ProviderTransport`(bind / attach / detach / 重绑 / 回调线程切换)、
      `RcsAvailability`(UNAVAILABLE / AVAILABLE / DEGRADED 状态机)。
- [ ] `RcsClient` 接口位于 `:core:domain`(用户裁定 2026-12-09),面为 `events: Flow<RcsEvent>`、
      `observeState(subId)`、`send`、`queryCapability`、`manageGroup`、`control`;
      `:core:rcs` 提供实现并做 Hilt 绑定;**feature 模块不依赖 `:core:rcs`**。
- [ ] 未安装 / 签名不符 / 权限不足 / 契约不兼容四种情形都落到 `UNAVAILABLE`,并可通过状态流
      观察;UI 侧据它决定是否显示 RCS 入口。
- [ ] 主应用 manifest **不申请任何 RCS 特权权限**(无 `READ_PRIVILEGED_PHONE_STATE`、
      无 `PERFORM_IMS_SINGLE_REGISTRATION`),有一条 grep 门禁把它锁住。
- [ ] 端到端可演示:装两个 APK → 状态 AVAILABLE 且显示 Provider 标签;`adb uninstall` 掉
      Provider → 状态转 UNAVAILABLE,主应用不崩。
