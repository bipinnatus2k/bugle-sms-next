# 06: 配置 UX——OTP + ToS + 每订阅开关(假引擎可测)

**阶段**:P1 · **主模块**:`:core:rcs-contract`(追加)、`:feature:settings`、`:core:data`

**要建成的行为**:Provider 说"这张卡要 OTP",主应用弹出输入框,用户填完提交,Provider 继续配置
直到成功;需要统一条款(ToS)时主应用展示并记录同意;设置里能给每个订阅单独开关 RCS。整条链在
`FakeRcsEngine` 下就能测通,**不依赖 Rust**。

**Blocked by**:02

**Status**: ready-for-agent

## 验收标准

- [ ] 契约按前缀兼容规则**追加**方法(不插入、不重排):ToS 要求回调、提交 OTP、提交 ToS 同意;
      旧 Provider 缺这些方法时主应用降级为"该能力不可用"而不是绑定失败。
- [ ] 设置 hub 新增 RCS 入口,**仅当 Provider 可用时出现**;展示 Provider 标签、每个订阅的配置状态与
      注册状态。
- [ ] `onOtpRequired` → 主应用 OTP 输入 UI → `submitOtp(token, subId, otp)`;OTP 错误可重试并
      显示可读错误;OTP 值不写日志、不进 Room。
- [ ] ToS 提示 → 用户同意 → `submitTosConsent(...)`;拒绝则停在未配置态且可再次发起。
- [ ] 每订阅 RCS 开关:关闭 → `stopForSub` 且该订阅出向不再选 RCS;开启 → `startForSub` 并重新配置;
      开关状态持久化。
- [ ] 诊断入口:受限 intent 拉起 Provider 的 `ProviderSettingsActivity`(状态/ToS/诊断/OTP 入口),
      主应用只做跳转,不实现诊断页。
- [ ] 全链 Robolectric 测试驱动 `FakeRcsEngine`:未配置 → 要求 OTP → 提交 → 已配置 → 注册中 →
      已注册;ToS 分支单独一条。
