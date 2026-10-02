# 0002 - 收发执行引擎:DB 即队列 + WorkManager 触发 + 前台服务窗口 + 启动自愈

状态: 已接受 (2026-09-30)

## 背景

旧引擎 = Action 两阶段执行(JobIntentService + worker 线程阻塞等待回执)+ AlarmManager 分钟级重试 + WAKE_LOCK,可靠性建立在三层结构上:① `messages` 表状态列即队列真相源;② 进程保活只是"尽力";③ 进程死亡后启动扫描修复(FixupMessageStatusOnStartup / ProcessPendingMessages)。JobIntentService 与 Alarm 方案均已废弃,需要现代等价物。约束:可靠性大于一切;国产 ROM 后台杀进程激进,WorkManager 在其上基本后台不可用。

## 决定

继承三层结构,仅重写第②层:

1. **队列真相源不变**:Room 消息表状态列即队列;内存只允许存在"正在执行"的瞬态。
2. **调度**:WorkManager 任务作为"把队列引擎拉起来"的扳机;引擎本体是进程内协程调度器,**按 subId 分串行队列**(保持旧版按 self 排队与双卡隔离语义)。分钟级重试用 WM 一次性延迟任务,不再使用精确闹钟。扳机约束按车道区分(V 评审修订,见文末修订节):
   - **SMS 发送扳机**:expedited 一次性任务,网络约束 **NOT_REQUIRED**(短信走 radio,不依赖数据网),不要求充电;
   - **MMS 下载扳机**:普通一次性任务(非 expedited——下载不在 FGS 配额语义内)+ **NETWORK_CONNECTED** 约束(MMS 走数据网络;网络未通任务挂起、通网自动执行,替代旧 ConnectivityListener register 路径)。
3. **执行窗口**:实际调用 telephony 前升起前台服务——API 34+ 用 `shortService` 类型(≤3 分钟不可续),API 26–33 用 `dataSync` 类型;全部收发带**硬超时**(默认值从旧版常量移植并配置化),超时按旧语义落 `AWAITING_RETRY`。
4. **队列常驻通知(温和 ii 版)**:仅当存在未完成 Pending Message 时显示低重要性常驻通知,队列清空即撤。**该通知不作为可关闭的功能开关**——国产 ROM 上关掉它等于放弃前台服务可见性;取而代之,在用户关闭通知渠道时应用内提示其改为"静默/最小化"而非禁用,保证功能不受影响。
5. **自愈兜底不变**:启动时扫描卡在发送/下载中且超时的消息,按重试预算转 `AWAITING_RETRY` 或 `FAILED`(旧 Fixup 语义)。

## 考虑过的替代方案

- **纯 WorkManager**:expedited 配额受限、弹性调度不可控、国产 ROM 后台直接失效。否决。
- **应用全程常驻前台服务**:体验差(常驻通知与耗电),且无必要。否决(仅保留其"队列非空"温和变体)。

## 后果

- `shortService` 不可续期 ⇒ 必须显式超时预算;慢回执场景从"无限等待"变为"超时重试",这是**行为增强**(旧版 `wait()` 无界是隐患),需在特征测试中锁定等价或更优。
- MMS 的 HTTP 由平台 `SmsManager` 进程外代发(或 ADR-0003 的兜底通道),应用只在等待回执的短窗口内持 FGS。
- 送达报告(delivery report)消费属引擎职责(2026-10-03 S6 收口拍板):`PlatformSmsTransport` 的 DELIVERED 回执由引擎侧处理器消费(CDMA 归一化语义对齐旧 `ProcessDeliveryReportAction`),状态推进 DELIVERED,每卡 `delivery_reports` 偏好接线进 `SmsSendRequest`;修正 PlatformSmsTransport.kt:110"回执消费归删除票"的旧登记,避免开启偏好的用户状态停在 SENT。

## Phase 3 确认(2026-10-01)

Y1 票面要求对 Phase 1/2 期间发现的三项结构性事项作出正式裁决记录,本节即该确认;实现落点与测试证据见 `migration-notes/phase3/y1-report.md`。

1. **队列黑洞修正——引擎就绪判定按订阅有效性,而非 `sim_slot_id`**(W1d 惊讶 1 的正式裁决)。旧 `findNextMessageToSend` 经 `ParticipantData.isActiveSubscription()` 按 `sim_slot_id != INVALID_SLOT_ID` 判定 self 是否可发:默认 self 行(slot = -1)以及一切尚未被参与者刷新写入 slot 的行都是"队列黑洞"——其 YET_TO_SEND 消息被直接判 FAILED、永不发送。新引擎(Y2 实现)的就绪判定改为**订阅有效性**:self 的 `sub_id` 出现在 SubscriptionManager 的活动订阅列表中即视为可发,slot 列仅作展示信息。理由:可发性的本质是"该订阅此刻存在且可用",slot 是设备侧插卡位置的偶有属性(热插拔/换槽会漂移),用它当门卫既误杀(未刷新/无 slot 的有效订阅)又语义错位。
2. **Sync 引擎(备胎,X4 交付)的两项结构性差异维持确认**:a) **失败关窗**——旧 SyncManager 失败路径(SYNC_FAILED)不复位批次窗口,同进程下一次 `startSyncBatch` 直接 AssertionError、同步楔死到进程重启;新引擎同进程常驻,failed 终局显式关闭批次窗口,后续同步可用。b) **orphan 释放互斥维持**——单飞令牌(Mutex tryLock)在 orphan 终局必须释放(orphan 路径不关窗——窗口已属外部抢占者,但令牌必须归还;X4 已按此实现并有 try/finally 兜底)。两项均维持 X4 报告登记的形态,不回退为旧语义。
3. **Fixup 自愈缺陷修正(进 Y2 实现)**:旧 FixupMessageStatusOnStartup 对卡在 SENDING/RESENDING、AUTO/MANUAL_DOWNLOADING 的消息只有终态 FAILED 路径(OUTGOING_FAILED/INCOMING_DOWNLOAD_FAILED),**没有 AWAITING_RETRY 转出**——崩在半路的消息一律终态化、只能靠用户手动重发。修正:超窗(超过硬超时预算)的在途消息转 `AWAITING_RETRY`(按 `retry_start_timestamp` 的重试窗口语义),重试预算耗尽才落 FAILED;与决定第 3/5 条的硬超时+重试窗口一致。该修正是行为增强,由 Y2 的自愈扫描实现并在特征测试中按"等价或更优"登记。

## Phase 4 修订(V 评审,2026-09-30)

决定第 2 条原文写作"WorkManager expedited 任务(带网络约束)"——对 SMS 与 MMS 一刀切,与实现不符且措辞自相矛盾(SMS 依赖 radio 而非数据网,挂 NETWORK 约束会在无数据网时错失扳机;MMS 下载反而不能走 expedited 配额)。本节兑现 Z2 落地时"ADR 措辞在本票更新"的承诺(QueuePokeWorker KDoc 所指),决定第 2 条正文已按车道拆分改写:**SMS 发送扳机 = expedited + NOT_REQUIRED;MMS 下载扳机 = 普通一次性任务 + NETWORK_CONNECTED**。实现侧对应 `QueuePokeWorker.buildRequest` / `buildMmsRequest`(core/data/.../queue/QueuePokeWorker.kt),行为自 Z2 起即如此,本次仅补齐决策记录,无行为变更。
