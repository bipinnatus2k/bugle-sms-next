# 02: Provider APK 壳 + 主应用发现/绑定握手(Fake 引擎)

**阶段**:P1 · **主模块**:新建 `:rcs-provider`(应用)、`:core:rcs`(库)、`:core:domain`(接口)

**要建成的行为**:一台设备上装两个 APK,主应用的设置页出现「RCS Provider:已连接」;把 Provider
卸掉,同一位置变成"不可用",而主应用的短信功能一切照旧。**本票不接 Rust**——Provider 内部跑
`FakeRcsEngine`,把 IPC 全链先跑通。

**Blocked by**:01

**Status**: done(2026-12-09;端到端为 Robolectric 双端实测,真机双 APK 步骤见文末)

## 验收标准

- [x] `:rcs-provider` 是可独立 `assembleDebug` 的应用模块,`applicationId` =
      `dev.bipinnatus.messaging.rcs.provider`,与主应用分属两个 APK。
- [x] Provider 声明导出的 `RcsProviderService`,由 signature 级自定义权限保护,带
      `BIND_RCS_PROVIDER` action 的 intent-filter;`attach()` 发放 client token、`detach()` 回收,
      token 之后每次调用都携带。
- [x] Provider 内部有 `RcsEngine` 接口与 `FakeRcsEngine` 实现(可脚本化:可要求 OTP、可注入
      入向消息、可返回指定 status),`RcsProviderService` 只做 AIDL 适配 + 调用方校验 + token 管理。
- [x] 主应用侧 `:core:rcs` 实现三件深模块:`ProviderRegistry`(`PackageManager` 查询候选、
      排序、去重)、`ProviderTransport`(bind / attach / detach / 重绑 / 回调线程切换)、
      `RcsAvailability`(UNAVAILABLE / AVAILABLE / DEGRADED 状态机)。
- [x] `RcsClient` 接口位于 `:core:domain`(用户裁定 2026-12-09),面为 `events: Flow<RcsEvent>`、
      `observeState(subId)`、`send`、`queryCapability`、`manageGroup`、`control`;
      `:core:rcs` 提供实现并做 Hilt 绑定;**feature 模块不依赖 `:core:rcs`**。
- [x] 未安装 / 签名不符 / 权限不足 / 契约不兼容四种情形都落到 `UNAVAILABLE`,并可通过状态流
      观察;UI 侧据它决定是否显示 RCS 入口。
- [x] 主应用 manifest **不申请任何 RCS 特权权限**(无 `READ_PRIVILEGED_PHONE_STATE`、
      无 `PERFORM_IMS_SINGLE_REGISTRATION`),有一条 grep 门禁把它锁住。
- [x] 端到端可演示:装两个 APK → 状态 AVAILABLE 且显示 Provider 标签;`adb uninstall` 掉
      Provider → 状态转 UNAVAILABLE,主应用不崩。

## 交付记录(2026-12-09)

- **签名门是双向的**(复核补口):Provider 侧 `RcsCallerVerifier` 校验调用方(01),主应用侧
  `ProviderRegistry` 也按"与本 APK 同签名"给候选打 `trusted` 标记(证书工具共享为
  `RcsSignatureTrust`);只有异签候选时 `ProviderTransport` 落
  `UNAVAILABLE(SIGNATURE_MISMATCH)`,异签包**不会被绑定**;证书读不到时 fail-closed。
  (`ProviderRegistryTest`/`ProviderTransportTest` 各一条)。
- **发现面可解析性**(复核补口):Provider 的 service intent-filter 必须带
  `android.intent.category.DEFAULT`,否则 `MATCH_DEFAULT_ONLY` 查询在真机上返回空
  (Robolectric 测试直接注入 ResolveInfo,看不到);`RcsProviderManifestGateTest` 读真
  manifest 锁住;同一门也锁 `ProviderSettingsActivity` 的 DEFAULT(隐式 startActivity)。
- **契约预发布修正**:`IRcsProvider.canServeSub` 在 `fff88145` 里漏了 `token` 参数,与"attach
  之后每次调用携带 token"冲突。两个 APK 都未发布过,按 v1 未冻结处理:补参数、不 bump
  `VERSION`(方法名序列不变,`RcsContractLayoutTest` 仍绿)。若已有外部构建,必须按"参数变化 =
  新增方法"走 `canServeSubWithToken`。
- 信任链在真实 `Binder.getCallingUid()` 上跑:Provider service 的 `callerCheckFactory` 是测试
  缝,生产走 `RcsCallerVerifier`(01 的 5 条测试锁住四分支)。
- 设置 hub 增加最小 RCS 状态行(`SettingsHubRow.Rcs`):仅 `AVAILABLE`/`DEGRADED` 时出现,
  显示 Provider 自报标签与 `contract vN`/`Degraded`;06 再扩成配置入口/每订阅开关。
- 端到端测试 `RcsProviderE2ETest` 在一个 JVM 里真实装配两 APK 的代码路径(Provider service
  binder + 主应用 registry/transport/client,只有进程边界是 Robolectric):install → AVAILABLE
  + 标签 → 每订阅 start → REGISTERED → 模拟卸载 → UNAVAILABLE(NOT_INSTALLED)。
- 真机双 APK 步骤:`./gradlew :app:assembleDebug :rcs-provider:assembleDebug`;两次
  `adb install -r`;打开设置确认 RCS 行;`adb uninstall dev.bipinnatus.messaging.rcs.provider`
  后重开设置,行消失且短信功能不受影响。
