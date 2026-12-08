# 01: 契约收口——信任校验 + R8 keep + 冻结布局 + 演进 ADR

**阶段**:P0 · **主模块**:`:core:rcs-contract`(+ `docs/adr/`)

**要建成的行为**:两个独立 APK 之间的唯一接缝变成**可验证的**接缝——第三方应用绑不上 Provider、
契约漂移在 CI 阶段就红、release 混淆后绑定面仍然活着。行为面:一个非白名单应用尝试 bind
被拒绝且不留副作用;开发者插入/重排一个 AIDL 方法,构建期测试立即失败。

**Blocked by**:无(可立即开工;`fff88145` 已落 AIDL 面与布局摘要,本票是它的收口)

**Status**: done(2026-12-09;R8 的混淆后复算按票面允许的降级路径记账,见文末)

## 验收标准

- [x] **信任校验**:Provider 侧对 caller 做三重校验——signature 级自定义权限、包名 allowlist、
      签名摘要比对;任一不符返回 null/异常且不发放 token。有 Robolectric 单测覆盖四个分支
      (权限不足 / 包名不在表 / 签名不符 / 全通过)。
- [x] **冻结布局**:AIDL 方法名序列的冻结值放在**生产源集**的常量里(不是测试文件里),CI 测试
      对冻结值断言;插入、删除、重排任一方法 → 红。现在 `RcsContractLayoutTest` 锁的清单与
      实现同处一个提交即可一起改,等于没有锁。
- [x] **兼容模型 = 前缀兼容 + 版本协商**(用户裁定 2026-12-09):握手时取双方方法名序列,旧侧
      序列是新侧前缀即放行,能力取 `min(contractVersion)` 交集;只有插入/删除/重排才拒绑。
      全等摘要的旧行为被替换,有单测覆盖"旧 Provider + 新主应用"与"新 Provider + 旧主应用"两向。
- [x] **R8 keep**:两 APK 共享一份 keep 规则,覆盖 AIDL `Stub`/`Stub.Proxy`、`TRANSACTION_*`
      字段、各 Parcelable 的 `CREATOR`;minify 构建后能复算出与冻结值一致的布局序列(至少一个
      release 变体的验证路径,不满足则退化为 debug 验证 + 文档记账)。
- [x] **演进 ADR**:记录只追加规则、参数变化必须新增方法、回调全 `oneway`、文件走
      `ParcelFileDescriptor`/URI grant 不用大 `byte[]`、`attach()` token 生命周期、前缀兼容模型、
      签名信任模型、以及 Provider 必须特权预装这一前提(见索引页"实测事实")。
- [x] **零业务依赖**:`:core:rcs-contract` 只依赖 android + parcelize;纳入
      `hygiene-boundaries` 的模块边界门禁。

## 交付记录(2026-12-09)

- `RcsCallerVerifier`(contract 模块内,02 的 Provider service 直接使用):uid → 包名解析 →
  allowlist / signature 权限 / 与本 APK 同签名三重门;四分支 + 未知 uid 共 5 条 Robolectric。
  本仓此前**没有任何自动化边界门禁**,故 `RcsContractBoundaryTest` 同时承担两件事:读模块
  `build.gradle.kts` 断言无 `project(...)` 依赖,读 `proguard-rules.pro` 断言 keep 覆盖
  `TRANSACTION_*` / `CREATOR` 且 consumer 规则已接线(文件存在但没接线同样红)。
- 兼容模型:布局在线上编码为 `provider=a,b;callback=c,d`,`RcsContractLayout.negotiate` 只接受
  前缀关系;空/静默序列 fail-closed。`localDigest()` 删除,不留双轨。
- R8 验证路径(降级记账):`:app` 的 release 目前 `isMinifyEnabled = false`,没有可复算的混淆
  产物;keep 规则以 consumerProguardFiles 下发,门禁锁的是"规则文件 + 接线",混淆后复算留到
  15(独立发布 / release 门禁)在打开 R8 时执行。
