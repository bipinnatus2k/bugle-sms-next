# 07: 原生地基——.so 交叉编译 + android-host 移植 + RustRcsEngine 骨架

**阶段**:P3 · **主模块**:`:rcs-provider`(cpp / jniLibs)

**要建成的行为**:Provider APK 里装得下真正的 Rust 协议栈,主应用 APK 里一个 RCS 原生库都没有;
Provider 的诊断页能报告"runtime 起来了"或"加载失败",而失败不会把 Provider 的绑定面拖死。

**Blocked by**:02

**Status**: ready-for-agent

## 验收标准

- [ ] 用 NDK(本机 27/28/30 在位)交叉编译 `librust_rcs_client.so`,至少 arm64-v8a;
      构建命令带 soname(`-Wl,-soname,librust_rcs_client.so`),产物可复现(脚本 + 版本记录)。
- [ ] 产物只进 `:rcs-provider`;有一条门禁证明**主应用 APK 的 `lib/` 无该 so**,Provider APK 有。
- [ ] 移植上游 android-host(JNI 层:runtime/client 创建、socket/TLS 桥、AKA 回调、async latch)
      进 Provider,包名改成 Provider 自己的;异步回调能回到 Kotlin。
- [ ] `RustRcsEngine` 实现 `RcsEngine`,把原生 state-change / message 回调映射成 Provider 内部
      状态;注册状态、配置状态各至少一条映射测试(不需要真网络)。
- [ ] 崩溃隔离:native panic / 加载失败不杀 Provider 进程的绑定面(建议 `android:process=":rcs"`
      独立进程);诊断页显示 native 加载结果与版本。
- [ ] 客户端消息 ID:出向消息的 ID 由主应用生成并透传给引擎(幂等前提),契约里不新增 ID 生成器。
- [ ] Apache-2.0 上游的 NOTICE/许可证登记进仓。
