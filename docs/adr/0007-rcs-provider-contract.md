# ADR 0007: RCS Provider 双 APK 契约与信任模型

- **状态**: 已接受(2026-12-09)
- **上下文票面**: `docs/tickets/rcs-provider/01-contract-closeout.md`
- **实现**: `:core:rcs-contract`(`fff88145` 起,本 ADR 记录其演进规则)

## 背景

RCS 协议栈(Rust,`getIccAuthentication` AKA)必须以**特权预装**应用的身份运行,而 SMS/MMS
主应用要求"零特权权限"。两者无法合并为一个 APK,因此拆成两个独立 APK:

- 主应用(`dev.bipinnatus.messaging`):会话 UI、Room、SMS/MMS、RCS 客户端侧;
- Provider(`dev.bipinnatus.messaging.rcs.provider`):Rust 协议栈、provisioning、AKA、SIP/MSRP。

两者之间唯一的编译期/运行期接口是 `:core:rcs-contract` 里的版本化 AIDL 面。本 ADR 冻结该面
的演进规则与信任模型。

## 决策

### 1. 只追加(append-only)

`IRcsProvider` 与 `IRcsProviderCallback` 的方法**只能追加在末尾**。AIDL 事务号按声明顺序
分配,插入/删除/重排会让两个 APK 对同一事务号解释不同——这是静默的线上错误,不是编译错误。

- 参数变化 = 新增方法(旧方法保留、语义冻结),不得原地改签名。
- **唯一的预发布豁免**(2026-12-09,记录在案):`canServeSub` 在 v1 尚未发布任何构建时补上
  漏掉的 `token` 参数;方法名序列不变、未占用新事务号,两个 APK 同批构建。发布 v1 之后
  不再允许此类原地修改,参数变化一律走新增方法。
- 冻结序列放在生产源集 `RcsContractLayout.PROVIDER_LAYOUT` / `CALLBACK_LAYOUT`,CI 测试对
  `Stub` 生成字段断言;追加时同步扩列并 `RcsContract.VERSION++`(v2 = 06 的 OTP/ToS 面)。

### 2. 兼容模型 = 前缀兼容 + 版本协商

握手时双方交换各自的方法名序列(`IRcsProvider.getContractLayout()`)。一个侧序列是另一侧的
前缀即放行,协商能力 = 较短序列(交集);`contractVersion` 取双方 `min`。只有插入/删除/重排
才拒绑。

旧的全等 SHA-256 摘要已废止:它在追加任何方法时把两个 APK 判成不兼容,与"Provider 独立升级"
(P5)直接冲突。

### 3. 回调全部 `oneway`

`IRcsProviderCallback` 整体声明为 `oneway`:Provider 的回调不得阻塞其内部协议线程,也不得
因主应用死亡而卡住。主应用侧 `RcsCallbackRouter` 负责切到自己的线程并合并事件。

### 4. 大对象不过 Binder

文件消息一律走 `ParcelFileDescriptor` / URI grant,禁止把文件内容塞进 `byte[]` 跨进程。
Binder 事务缓冲(约 1MB,全进程共享)是硬约束。

### 5. `attach()` token 生命周期

- Provider 在 `attach(callback, desiredVersion)` 内完成三重调用方校验,通过后发放随机 token;
- 之后每次调用携带 token,Provider 每次校验其存在性与绑定的 callback;
- `detach(token)` 回收;Provider 进程重启/客户端死亡时 token 一律失效(内存态,不持久化);
- 未 attach 的调用返回 `REASON_NOT_ATTACHED`,不抛异常。

### 6. 信任模型:三重校验 + 同签名

Provider 在发放 token 前逐项校验(`RcsCallerVerifier`):

1. 调用 uid 解析出的包名在**闭集 allowlist**(`RcsContract.MAIN_APP_PACKAGES`);
2. 调用方持有 signature 级 `BIND_RCS_PROVIDER` 权限;
3. 调用方签名证书与 Provider 自身证书一致。

任一不符返回 `null`(不发放 token),且不留任何副作用。主应用也**不申请**任何 RCS 特权权限
(`READ_PRIVILEGED_PHONE_STATE` / `PERFORM_IMS_SINGLE_REGISTRATION` 等),由 grep 门禁固化。

### 7. Provider 必须特权预装(前提,非本仓可控)

AKA 走 `TelephonyManager.getIccAuthentication(APPTYPE_USIM, AUTHTYPE_EAP_AKA, challenge)`,
需要 `MODIFY_PHONE_STATE`(signature|privileged)。后装 APK 拿不到该权限。因此 Provider 的
可行形态是**与主应用同签名 + ROM 预装**;它不能从应用商店独立安装(独立"升级"仍可行,见 P5)。

## 后果

- 任何契约追加都必须:改 AIDL 末尾 → 扩冻结列表 → bump `VERSION` → 更新 11 的能力矩阵;
- 混淆构建必须应用 `core/rcs-contract/proguard-rules.pro`(consumer rules,两 APK 自动继承),
  否则布局反射在 R8 后失效;
- 主应用与 Provider 的签名配置视为发布门禁的一部分(P5 矩阵实测 N-1 两向兼容)。
