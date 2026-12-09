# 04: 出向 RCS + 状态回执 + 能力策略 + SMS/MMS 回落

**阶段**:P2 · **主模块**:`:core:domain`、`:core:data`、`:core:rcs`

**要建成的行为**:用户在会话里发一条文本,如果 Provider 可用且该订阅已注册,它作为 RCS 发出并
在送达后变成"已送达";如果 Provider 不可用、未注册或发送被拒,同一条消息**自动走 SMS 一次**,
用户不会看到重复或丢失。

**Blocked by**:03

**Status**: done(2026-12-09;真机双 APK 复跑按 02/03 的安装流程)

## 验收标准

- [x] `RcsSendCoordinator` 插在 `MessageRepository` 与传输之间:落行 → 判定是否走 RCS(Provider
      可用 + 该 sub 已注册 + 目的地策略)→ 调用 `RcsClient.send` → 按结果推进状态机。沿用
      DB 即队列的既有形态(`QueueEngine`),RCS dispatch 作为新分支,**不新增内存队列**。
- [x] `onMessageStatus` 的 SENT / DELIVERED / DISPLAYED 映射到现有 `MessageState`;
      FAILED 落 `OUTGOING_FAILED` 且可手动重发。
- [x] **回落只发生一次**:Provider 不可用 / 未注册 / 调用抛异常 → 同一请求走 SMS/MMS,
      不重复入库、不双发;有单测锁"只回落一次"。
- [x] 未知 reason code 与 `null` 返回值一律按**失败**处理,不解释成网络拒绝;有单测。
- [x] `queryCapability(destination)` 落地为**本地策略 + 结果学习缓存**:Rust FFI 没有能力查询
      接口(见索引页实测事实),未知目的地 = 先尝试 RCS、失败后记忆并回落;缓存有失效策略。
- [x] 进程死亡后出向队列可恢复:重启后未完成的 RCS 发送要么续发要么转 FAILED,不留永久
      SENDING 行(复用现有启动自愈语义)。

## 交付记录(2026-12-09)

- **默认订阅不排除**(复核补口):请求 `subId = -1`("系统默认")时,协调器从会话
  `current_self_id` 解析真实订阅(新会话该值仍是默认 self 时,回退
  `SmsManager.getDefaultSmsSubscriptionId()`),再用解析出的 subId 判定资格/落行/poke——
  单卡默认路径不会被 `subId >= 0` 门挡掉。
- **握手后自动启动订阅**(复核补口):`RcsClientImpl.connectFirstAvailable` 成功后按
  `RcsActiveSubscriptions`(图内 = `SubscriptionManager` 活动订阅)对**开关开启**的订阅发
  `startForSub`,重连/重装后注册自动恢复,不再等用户进设置页。
- **两条腿**:
  1. 质检门在落行前(`RcsSendCoordinator`):纯文本 + 默认短信应用 + Provider 可用 +
     该 sub 已注册 + 目的地未被学习缓存标记不支持 → 以 RCS 协议落行(DB 即队列,
     `OUTGOING_YET_TO_SEND` + `rcs_message_map` 出向行);任何一条不满足 → 原样走既有
     SMS/MMS 路径,因此缓存命中"记忆并回落"不会产生第二行。
  2. 车道在 `SendQueueEngine.drain`:`protocol == 3` 分行独立派发(`dispatchRcs`);
     接受即 COMPLETE;被拒/异常 → `fallbackToSms` 把行改回 SMS 协议 + 插 telephony
     行,下一轮迭代由既有 SMS 车道发送。回落前置检查协议仍是 RCS(单测抓到的缺陷:
     先前实现先插 telephony 行再被守卫 UPDATE 拒绝,会留下重复 telephony 行)。
- **状态回执**:`RoomRcsStatusProcessor` 经 `RcsInboundPump` 的 Status 分支落地
  (SENT→OUTGOING_COMPLETE / DELIVERED+DISPLAYED→OUTGOING_DELIVERED /
  FAILED→OUTGOING_FAILED);`UPDATE … WHERE message_protocol = 3` 保证回落后的行不被
  迟到的 RCS 回执覆盖。手动重发复用既有 `resendMessage`(协议无关)。
- **能力缓存**:`RcsCapabilityCache`(24h TTL,可注入时钟);只有目的地级失败
  (UNSUPPORTED / INTERNAL)会写入,NOT_ATTACHED/NOT_REGISTERED 是传输/订阅事实、不记忆;
  接受即清除。契约追加常量 `REASON_UNSUPPORTED = 4`(只加常量,方法布局不变)。
- **进程死亡**:RCS 行与 SMS 行同表,`healOnStartup` 的 SENDING 残骸清算自动覆盖
  (预算内 → AWAITING_RETRY 续发,超预算 → FAILED),无新增自愈路径。
- **工具坑登记**:`detekt --auto-correct` 会把未触碰文件整体重排(本票实测 63 个文件,
  并在 `ParticipantRefreshService` 新造一条行宽违例);按头号 gotcha 回滚全部无关文件后
  只保留两处手工修复。`DataModule` 因新增装配越过 LargeClass/LongMethod 门,已把
  u12/04 装配拆到独立 `RcsOutboundModule`,并把引擎内重复的 `DeliveryReportProcessor`
  换成图内单例。
