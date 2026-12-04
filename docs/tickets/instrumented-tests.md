# Instrumented 测试最小集(instrumented-tests)

- 状态:**暂缓**(2026-12-04 用户裁定:本轮只做 JVM/Robolectric 测试轨;本票为后续独立票)
- 前置:`.github/workflows/build.yml` 三 job 稳定跑绿(见
  [`docs/tickets/quality-gates.md`](quality-gates.md))。

## 为什么暂缓

- 本机无虚拟化(host 不可用),每次运行只能依赖 CI 模拟器(约 45 分钟级成本)。
- 用户 2026-12-04 裁定:两个项目 UI 设计不同,instrumented 的 UI 流程对齐不在范围内。
- Robolectric 已覆盖绝大多数非 UI 行为;只有 native / 真机语义需要设备。

## 拟纳入(按价值排序)

1. **`GifTranscoderTest`** — `jni/GifTranscoder.cpp` + `System.loadLibrary("giftranscode")`
   无法在 Robolectric 加宿主机 .so;它是 MMS 发送压缩的活跃代码(非待删 legacy)。
   对齐 GrapheneOS `app/src/androidTest/.../GifTranscoderTest.kt` 形态:真实 GIF → 转码 →
   校验输出可解码/尺寸。
2. **DB 打开/迁移 smoke** — 真 SQLite 上验证 `BugleDatabase` v7 打开、legacy 触发器、
   WAL/foreign_keys pragma;Robolectric 的 SQLite 影子与真机行为有差。
3. **冷启动 smoke** — `PermissionCheckActivity` / 默认短信角色入口在真机拉起。

## 形态

- 目录:`app/src/androidTest/`(首个 androidTest 源集)。
- CI:`reactivecircus/android-emulator-runner`(KVM、API 37、x86_64、缓存 AVD 快照),
  独立 job `instrumented-tests`,不阻塞现有三 job 的落地。
- 覆盖率(可选):GrapheneOS 用 `jacocoAndroidTestVerification`(55/40);本票暂不引入,
  先确保行为断言稳定。

## 不做

- 不移植 GrapheneOS 的 48 个 UI androidTest——UI 设计不同。
- 不为 legacy 待删代码写设备测试。
