# Phase 7 收尾记录(2026-10-01)

## 收敛状态
- 数据层/引擎/协议/UI 核心(列表+会话+发送含 MMS 附件)全部运行在新栈;通知/小部件/设置/选人等外围经委托缝或保留 legacy,**功能无缺失**(真机清单见下)。
- R8/minify:保持关闭至真机回归通过(规避混淆面首测叠加;开启属收尾后置项)。
- 残留 Action 残壳(SendMessageAction/DownloadMmsAction/Process*Action/ReceiveMmsMessageAction)按设计保留为 Parcelable 载体 + 升级防御,待外围翻转完成后随 :legacy 一并删除。

## 真机测试清单(用户执行)
0. **先重装修复后的构建**(commit `b1ca2fcb` 或更新):首版 APK 存在启动崩溃(`:app` 缺 Compose 编译器插件,已修),旧包需覆盖安装(`adb install -r`)。
1. 安装 `app-debug.apk`(modern/phase-5 分支产物);首启授权短信/联系人/通知权限。
2. 历史同步:首启 Sync 从 Telephony Provider 拉回全部历史(列表应有旧短信)。
3. SMS 收发:新会话/既有会话发送;飞行模式发送→失败通知;恢复网络→自动重试;杀进程→重发自愈。
4. 双 SIM:分别以两卡发送;SIM 切换 auto-switch。
5. MMS:带图片附件发送;接收 MMS(自动/手动下载)。
6. 列表:归档/删除/多选/草稿预览;会话页:进入自动已读、退出存草稿、重进恢复。
7. 通知:接收通知聚合、快捷回复、失败通知;小部件(legacy 形态)。
8. Class 0 / 分享进会话 / 通知快捷回复(RESPOND_VIA_MESSAGE)。

## 定义的剩余工作(legacy 删除前置)
- Compose 翻转:选人 chips(U3)、设置页含 MMS 传输开关(U5)、Share/Class0/RemoteInput/WidgetPick(U6)、Glance 小部件。
- 通知纯 Kotlin 重写(可选;legacy 形态经委托缝仍工作)。
- PDU 纯 Kotlin 重写(可选;Java 资产经门面工作)。
- :legacy 删除 + MessagingContentProvider/Provider 删除 + schema 重设计(Phase 2 回写的第二步)。
