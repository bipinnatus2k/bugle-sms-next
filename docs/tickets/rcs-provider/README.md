# RCS Provider 双 APK —— 票面索引

**状态:ready-for-agent(15 票已落盘,2026-12-09)。**
**实施进度(2026-12-09)**:P0–P2 + 06 已完成(01 `d2b11a83` / 02 `8c95ba8a` /
03 `cc9d3a33` / 04 `d4513536` / 05 `caee02fa` / 06 同批次);**07(原生地基)是下一个
可开工票**,08 起需要真机与特权预装环境,09+ 需要双机互通,10/11/12/15 依赖真机链路,
13/14 等 11 裁定。
来源 = 2026-12-09 用户提交的双 APK 架构方案(主应用 = SMS/MMS + 会话 UI + Room + RPC 客户端;
Provider APK = Rust 协议栈 + provisioning + AKA + SIP/MSRP)。本目录是该方案的 tracer-bullet
切票结果,按 `to-tickets` 形态一票一文件。

## 已落定的四条裁定(2026-12-09 烤问)

1. **范围**:全部 P0–P5 都切成票(15 票);后续可停在任一里程碑,条件票在探针后决策。
2. **粒度**:15 票,每票一个可演示行为;07(原生地基)最大,必要时再拆。
3. **契约兼容 = 前缀兼容 + 版本协商**:旧 Provider 的方法名序列是新侧的前缀即放行,能力取
   `min(contractVersion)` 交集;只有插入/删除/重排才拒绑。现在的全等摘要在追加任何方法时会把
   两个 APK 判成不兼容,与 P5「Provider 独立升级」冲突,由 **01** 改掉。
4. **`RcsClient` 接口落 `:core:domain`**(照 `MmsTransport` 先例:接口在 domain、实现在
   `:core:mms-protocol`);`:core:rcs` 只放实现(ProviderRegistry / Transport / Router /
   Availability);feature 不依赖 `:core:rcs`。

## 落盘位置说明

按 `to-tickets` 默认应写 `.scratch/<slug>/issues/`;本仓的票面传统是 `docs/tickets/`(已提交
45 份票面,AGENTS.md 有登记),`.scratch/` 也不在 `.gitignore` 里。故本目录取仓内约定,保持
skill 的「一票一文件 + Blocked by + 验收清单」形态。

## 实测事实(2026-12-09,写票时的探针结论)

1. **`:core:rcs-contract` 已落地**(`fff88145`):`IRcsProvider` 10 方法、`IRcsProviderCallback`
   5 个 oneway 回调、5 个 Parcelable、布局摘要 + 追加锁测试。**P0 收口已完成(01)**:
   前缀兼容握手替代全等摘要、`RcsCallerVerifier` 三重信任校验、consumer R8 rules、ADR-0007。
2. **上游 Rust FFI 没有能力查询**(`librust_rcs_client.h` 无 OPTIONS/capability 函数),也没有
   typing / reaction 函数 → 04 的 `queryCapability` 只能实现成本地策略 + 结果学习缓存;
   12/13/14 的条件性由 **11** 探针裁定。
3. **Provider 必须特权预装**:AKA 走 `TelephonyManager.getIccAuthentication(APPTYPE_USIM,
   AUTHTYPE_EAP_AKA, challenge)`(RustyRcs `native-lib.cpp`,函数 `platform_perform_aka`),
   需要 `MODIFY_PHONE_STATE`(signature|privileged)。后装 APK 拿不到 → 与主应用同签名 + ROM
   预装是可行形态;主应用侧"零特权权限"是硬门。
4. **没有预编译 `.so`**:RustyRcs 的 `cpp/libs/<abi>/rust_rcs/` 只有头文件,`target/` 只有 host;
   本机 NDK 27/28/30 在位 → 交叉编译是 **07** 的独立工作量。
5. 上游 licenses 均 Apache-2.0(`rust-rcs-client` / `rust-rcs-core` / RustyRcs)。
6. Room 现 v7 → **03** 升 v8;`:core:rcs` 与 `:rcs-provider` 的 P1 壳已落地(02):
   `RcsProviderService` + `FakeRcsEngine` + `:core:rcs` 三件套 + domain `RcsClient`,
   两 APK 可各自 `assembleDebug`,端到端在 `RcsProviderE2ETest`(Robolectric)里跑通。

## 依赖图

```
01 contract
└─ 02 provider shell + bind (fake engine)
   ├─ 03 inbound + Room v8 + ack
   │  └─ 04 outbound + status + fallback
   │     └─ 05 resilience ───────────┐
   ├─ 06 provisioning UX (OTP/ToS)   │
   └─ 07 native foundation          │
      └─ 08 device config/register  │
         └─ 09 device 1:1 text      │
            ├─ 10 HTTP file transfer│
            │  └─ 11 capability probe
            │     ├─ 13 group (cond.)
            │     └─ 14 typing/reaction (cond.)
            ├─ 12 chatbot
            └─ 15 independent release
```

## 阶段映射

| 阶段 | 票 | 里程碑(可停点) |
|---|---|---|
| P0 | 01 | 契约与信任模型冻结 |
| P1 | 02, 06 | 假 Provider 跑通 IPC + 配置 UX |
| P2 | 03, 04, 05 | 主应用数据面:入向落库、出向回落、韧性 |
| P3 | 07, 08, 09 | Rust 接入 + 真机配置/注册 + 真机 1:1 文本 |
| P4 | 10, 11, 12, 13, 14 | 文件 + 能力探针 + chatbot + 条件票 |
| P5 | 15 | 独立发布 + 兼容矩阵 |

## 如何推进(frontier)

任何 Blocked by 全绿的票即可开工。纯线性前端:01 → 02 → 03 → 04 → 05。06 与 07 在 02 之后
可并行;09 之后 10/12/15 可并行。**13/14 在 11 出矩阵前不要开工**——当前证据指向
"typing/reaction 需要改上游 Rust",群组需要先确认 `recipient_type_group` 与
multi-conference v1 到底覆盖不覆盖群聊生命周期。

## 票面列表

- [01 契约收口](01-contract-closeout.md)
- [02 Provider 壳 + 发现/绑定](02-provider-shell-and-bind.md)
- [03 入向端到端](03-inbound-end-to-end.md)
- [04 出向 + 状态 + 回落](04-outbound-status-fallback.md)
- [05 韧性 + 降级](05-resilience-and-degradation.md)
- [06 配置 UX](06-provisioning-ux.md)
- [07 原生地基](07-native-foundation.md)
- [08 真机配置 + 注册](08-device-provisioning-registration.md)
- [09 真机 1:1 文本](09-device-one-to-one-text.md)
- [10 HTTP 文件传输](10-http-file-transfer.md)
- [11 能力探针](11-capability-probe.md)
- [12 Chatbot](12-chatbot.md)
- [13 群组(条件)](13-group.md)
- [14 typing/reaction(条件)](14-typing-reaction.md)
- [15 独立发布](15-independent-release.md)
