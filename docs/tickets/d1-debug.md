# D1 票面:调试系统——内部状态检查器 + 场景注入器(2026-10-02)

## 动机(用户)
真机验证不可控(收信/双卡/失败场景无法复现)且内部状态不可见(队列/通知面/DB);
S4 两次真机问题(复数崩溃、陈年失败通知)都暴露了这层缺失。

## 入口
设置 → 通用设置 → 溢出菜单"**调试工具**"(仅 `BuildConfig.DEBUG` 显示;:app 开启
buildConfig 生成)。`DebugActivity`(manifest 注册,exported=false,无 launcher)。

## 检查器(只读)
- **引擎在途队列**:状态 4/5/6/7 的消息(id/会话/状态名/重试时刻);
- **通知面**:未读数 / 失败数 / 传输模式 / 系统活动通知(tag:id 列表);
- **数据库三表**:会话(归档位/摘要)/ 消息(状态名/seen/read/telephony uri)/ 参与者(sub/名字/blocked);
- **环境**:活动订阅、MMS recipientLimit/maxMessageSize、传输模式。

## 注入器(可控)
- **注入接收短信**:构造 ContentValues(address/body/sub_id/date)→
  `ReceiveSmsUseCase.receive`——与 SmsDeliverReceiver 解析 PDU 后**完全同链**
  (telephony 落库 + bugle 事务 + auto-switch + 通知),零旁路;可在真机无信号/
  不插卡场景驱动完整接收路径(含通知/会话列表/聚焦抑制验证)。
- **强制消息状态**:消息 id + 目标状态(快捷 FAILED/AWAITING_RETRY/YET_TO_SEND/
  COMPLETE/INCOMING_COMPLETE)→ 直写 DB → Room 失效驱动引擎反应——用于验证
  重试、自愈(杀进程重启)、失败通知路径。

## 实现面
- :core:data `DebugDao`(表读 + forceMessageStatus)+ DataModule @Provides;
- :app `debug/DebugActivity`(EntryPoint:DAO/用例/MmsConfigStore/ActiveSubs/
  TransportModeStore)+ `DebugScreen`(单屏分区 LazyColumn,等宽字体行);
- 设置屏加 `showDebugTools/onOpenDebugTools` 参数(默认关)。

## 测试与验证
`debugDao_readsTables_andForcesStatus`(:core:data);全仓 `gradlew test` 全绿;APK 33.4MB。

## 后续候选(未做,票存)
- 应用内环形日志(LogUtil 事件流查看器);
- MMS 注入(PDU 构造)、时间偏移(重试窗口快进)、sync 状态/时间戳展示;
- ADB 广播驱动(自动化脚本入口)。

## 真机修复(2026-10-02,注入崩溃)
- **崩溃**:注入缺 `READ` 键 → `ReceiveSmsUseCase.kt:93` 的
  `getAsBoolean(Sms.Inbox.READ) || …` 对 null 拆箱 NPE(真实链路 legacy SmsReceiver
  恒预填 DATE/READ/SEEN,故从未触发;暴露该缝对最小键集不鲁棒)。
- **修复**:① 用例 `?: false` 防御(缺键 = 未读,合语义);② 注入器补齐旧预填面
  (READ=0/SEEN=0)。
- **教训(记忆)**:Java 互操作 `getAsBoolean` 返回平台类型,`||` 直接拆箱——所有
  ContentValues 消费缝对可选键必须 `?:` 兜底;调试注入器是暴露这类缝缺陷的探针。
