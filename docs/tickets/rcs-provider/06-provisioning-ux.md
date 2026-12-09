# 06: 配置 UX——OTP + ToS + 每订阅开关(假引擎可测)

**阶段**:P1 · **主模块**:`:core:rcs-contract`(追加)、`:feature:settings`、`:core:data`

**要建成的行为**:Provider 说"这张卡要 OTP",主应用弹出输入框,用户填完提交,Provider 继续配置
直到成功;需要统一条款(ToS)时主应用展示并记录同意;设置里能给每个订阅单独开关 RCS。整条链在
`FakeRcsEngine` 下就能测通,**不依赖 Rust**。

**Blocked by**:02

**Status**: done(2026-12-09;全链为 Robolectric 双端实测,真机步骤按 08 的注册链路)

## 验收标准

- [x] 契约按前缀兼容规则**追加**方法(不插入、不重排):ToS 要求回调、提交 OTP、提交 ToS 同意;
      旧 Provider 缺这些方法时主应用降级为"该能力不可用"而不是绑定失败。
- [x] 设置 hub 新增 RCS 入口,**仅当 Provider 可用时出现**;展示 Provider 标签、每个订阅的配置状态与
      注册状态。
- [x] `onOtpRequired` → 主应用 OTP 输入 UI → `submitOtp(token, subId, otp)`;OTP 错误可重试并
      显示可读错误;OTP 值不写日志、不进 Room。
- [x] ToS 提示 → 用户同意 → `submitTosConsent(...)`;拒绝则停在未配置态且可再次发起。
- [x] 每订阅 RCS 开关:关闭 → `stopForSub` 且该订阅出向不再选 RCS;开启 → `startForSub` 并重新配置;
      开关状态持久化。
- [x] 诊断入口:受限 intent 拉起 Provider 的 `ProviderSettingsActivity`(状态/ToS/诊断/OTP 入口),
      主应用只做跳转,不实现诊断页。
- [x] 全链 Robolectric 测试驱动 `FakeRcsEngine`:未配置 → 要求 OTP → 提交 → 已配置 → 注册中 →
      已注册;ToS 分支单独一条。

## 交付记录(2026-12-09)

- **契约 v2(纯追加)**:`IRcsProvider` 末尾追加 `submitOtp` / `submitTosConsent`,
  `IRcsProviderCallback` 末尾追加 `onTosRequired`;`RcsContract.VERSION = 2`,
  冻结列表更名 `PROVIDER_LAYOUT`/`CALLBACK_LAYOUT` 并扩列。`RcsProviderCaps.contractVersion`
  自动变 2;v1 Provider 经前缀协商被接受,`RcsState.provisioningSupported=false`,
  设置页显示"该能力不可用",OTP/ToS 命令返回 `RcsControlResult.Unsupported`(不触 IPC)。
  契约测试构造 v3 假布局证明"旧侧是新侧前缀"仍成立。
- **OTP**:Provider 侧 `onOtpRequired` → 路由器 → 事件 → 每订阅 VM 弹框;提交走
  `control(SubmitOtp)` → 服务端 `engine.submitOtp`。错误码 `REASON_INVALID_OTP=5` →
  `RcsSendFailure.INVALID_OTP`;对话框保留可重试并显示可读文案;OTP 只存在对话框状态。
- **ToS**:`onTosRequired(subId, tosId)` → 对话框;拒绝 → engine 回 NOT_PROVISIONED、
  仍可再次发起;接受 → CONFIGURED + 注册。`FakeRcsEngine` 脚本化两条分支。
- **每订阅开关**:`RcsSubscriptionSwitchStore`(domain)+ `SubscriptionDataStore` 新键
  `buglesub_rcs_enabled`(默认开,:core:data 实现);coordinator 资格判定读开关,关闭即
  不再选 RCS;切换时发 `StopSubscription`/`StartSubscription` 并持久化。VM/UI/持久化
  均有测试(写入序列 + 命令序列)。
- **诊断入口**:Provider manifest 声明 `ProviderSettingsActivity`(exported 但由
  `BIND_RCS_PROVIDER` signature 权限保护)+ `ACTION_PROVIDER_SETTINGS`;
  主应用 hub 行点击经 `RcsLifecycleAccess.openProviderSettings` 跳转(未安装时静默 false)。
- **E2E**:`RcsProvisioningE2ETest` 用真 service binder + FakeRcsEngine 跑完整 OTP 链
  (含错误重试)与 ToS 链(拒绝→接受);`FakeRcsEngine.completeProvisioning` 现在发出
  REGISTERING → REGISTERED 两跳,"注册中"状态真实可达。
- **v1 Provider 仍可开关**(复核补口):`startForSub`/`stopForSub` 是 v1 方法,设置页的
  RCS 开关不再受 `provisioningSupported` 门控(只有 OTP/ToS 显示"该能力不可用")。
- **OTP 错误文案**:对话框显示 Provider 回传的可读 `reason`(为空时回退本地
  `rcs_otp_invalid`),错误可重试。
- **诊断页内容**:当前 `ProviderSettingsActivity` 只显示名称 + 契约版本 + 引擎占位;
  真状态/ToS/诊断/OTP 入口随 07/08(原生栈与后端)补齐——06 只负责"受限 intent 可拉起、
  主应用不实现诊断页"。
- **UI 结构**:RCS 小节 + 两个对话框抽到 `RcsProvisioningUi.kt`(回调上提,不转发 VM),
  避免 `SettingsScreens.kt` 触 TooManyFunctions/CyclomaticComplexity 门。
