# S11 发送链可靠性 + 通知语义重整(真机批注驱动)

> **2026-10-07 实施完成回写**:T11.1-T11.6 全部落地于 modern/s11-send-reliability(基线
> a8d3805e):30a166cf(T11.4)/ e8aa465b(T11.1)/ c08d0f02(T11.2)/ bb58ba52(T11.3)/
> 4ebb69ad(T11.5)/ 4f1bd990(T11.6)/ 5d62139f(schema 奇偶测试)/ 85322811(复审修复)。
> 全量套件绿;复审双轴(Standards+Spec)发现项全部处置(sync 导入合流重建、ADB 导出、
> §6.4 偏差登记、定向广播裁决——见正文登记)。**待用户真机冒烟**(验收门四项:飞行模式
> 三幕 / 非默认禁发 / 通知五项 / 环形日志取证)。
>
> 2026-10-07 立案。来源 = S10 后真机批注:①飞行模式 + 划掉任务卡后消息滞留/假"已发送"
> (点进去有短信、短信库显示已发送,实际未发出——未收到自动回复);②非默认短信应用时
> 队列静默滞留("队列丢失");③通知五项与预期不符(不每条强提醒/新顶旧/进 app 即清/
> 解锁前只显示数字/重启后应按未读重建)。诊断与拍板见文末;实施前置 = 本票评审通过。

## 范围对账(诊断结论,2026-10-07)

**发送链缺陷链**(代码定位,确定性从高到低):

| # | 缺陷 | 位置 | 对应观察 |
|---|---|---|---|
| 1 | telephony 行**插入时即 TYPE_SENT**(镜像先行,legacy insertSmsMessage 同型);结算前系统短信库永远"已发送" | `TelephonySmsGatewayImpl.insertSentMessage:89` | "短信数据库里显示发送了" |
| 2 | sentIntent 回执 receiver **运行期注册**——进程死亡后 armed 回执永久丢失(RESULT_OK 丢 = 实发未记账→重发致重复;RADIO_OFF 丢 = 行卡死不结算) | `PlatformSmsTransport.kt:156`(ContextCompat.registerReceiver) | 划卡后行卡在 SENDING,无失败徽标 → "看起来像发了" |
| 3 | 全仓**无无线电恢复扳机**:进程死后退避 poke 之外,飞行模式关闭不会唤醒队列 | (缺失;QueuePokeWorker 仅退避/发送 poke) | "再关闭飞行模式,队列等一会"仍不结算 |
| 4 | 非默认短信应用:queuePoke 有默认应用门,行插入后**无任何排水路径** | QueueEngineAccess:78-79(门在调用方) | 非默认"队列丢失" |
| 5 | RADIO_OFF → FAILURE_LEVEL_PERMANENT(outcomeOf else 分支)——**legacy SendResult.setHighestFailureLevel 同型、被 PlatformSmsTransportTest:243 锁定,不动**;但由此终态 FAILED 的行在无线电恢复后同样无扳机续发(用户只能手动重发) | PlatformSmsTransport.kt:258-273 | 与 #3 合并处理 |

**通知缺陷**(对照用户规格"有哪些通知未读,app 首次启动时就该显示,直到用户点进
conversation 或手动已读"):

| # | 缺陷 | 位置 | 修复方向 |
|---|---|---|---|
| 6 | 通知存活条件 = `seen = 0`;而"列表进入 = seen"(S4)→ 进 app 全清 | NotificationDao:26 + refreshAfterMarkAllSeen:cancelAll | 存活条件改 `read = 0`(进会话 markConversationRead 置 read);摘列表级 cancelAll |
| 7 | `setOnlyAlertOnce(true)` → 同会话第二条起静默更新 | MessagingNotifierImpl:280 | 去掉,每条强提醒 |
| 8 | 启动/同步导入后未按未读重建(updateMessages 仅接收/已读事件触发) | 调用点核查 | 启动 + 同步完成 → updateMessages(false, null) |
| 9 | 解锁前收短信解锁后只显示数字(汇总)——**根因未取证**(Direct Boot/锁屏 publicVersion/同步时序候选),不盲修 | — | 登记 open-issues,依赖 T11.4 环形日志取证 |

## 拍板记录(2026-10-07,用户)

| 问 | 拍板 |
|---|---|
| Q1 发送链推进方式 | **结构性修复 + D1 环形日志**(证据链已够,修后靠日志验证;不先取证再修) |
| Q2 非默认短信应用语义 | **回归 legacy 禁发**(非默认时发送入口禁用/提示,legacy ConversationInputManager 同语义;已滞留行一次性显式置 FAILED) |
| Q3 通知清除语义 | 用户直接给定规格:进 conversation 或手动已读才清;列表进入不清;每条强提醒;启动按未读重建(见 #6-8) |

## 任务分解

**T11.1 发送回执 manifest 化(结算与进程解耦;缺陷 #2)**
- 新增 manifest 声明 receiver(`exported=false`,:core:data 自带 manifest 合并):sentIntent
  Intent 保持 **action + setPackage 定向隐式**形态(实施裁决,S11 复审登记:票面原拟"显式
  component"会把广播独占给 manifest receiver,进程内 transport 的运行期快路径 receiver
  将收不到回执、引擎 deferred 等待退化为超时;setPackage 定向广播属 Android O+ 豁免面,
  manifest receiver 可收、进程死亡可拉活,两路并行正是本设计的前提)。
- 回执结算改为**持久化、幂等、不依赖引擎存活**:receiver 按 `smsMessageUri` 聚合 per-part resultCode(新表 `send_receipts(message_uri, part_id, code)` 或 queue_messages 聚合列,实施时择一),收齐即按 outcomeOf 同款裁决**直接结算**(bugle 行 + telephony updateSmsSendingStatus)+ 重试计数;引擎 dispatch 的挂起等待改为观察同一结算(DB 行/flow),前台快路径可保留 deferred 但**以 DB 结算为准**(双路径不得双写)。
- 幂等门:重复回执/重启后迟到回执(实发 RESULT_OK 迟到)不得二次结算、不得对已 COMPLETE 行重发。
- 特征测试:进程死亡模拟(receiver 直调)下 RADIO_OFF 结算 FAILED + telephony 回写;迟到 RESULT_OK 幂等。

**T11.2 无线电恢复扳机(缺陷 #3/#5 的续发半边)**
- 进程存活期:telephony `PhoneStateListener`/`ServiceState` 变更 + 连接回调 → 有 AWAITING_RETRY/可重试行时 poke(旧 listen_service_state 的对应物,锚点核查 legacy 是否有同款)。
- 进程死亡兜底:WorkManager periodic(≥15min,仅当库内存在 7/4 态行时有效作业)→ poke;rebuild 后 heal/扳机链在日志中可验证。
- FAILED 行不自动复活(legacy 终态语义),依赖 #1 的诚实失败 + 手动重发。
- **W1b §6.4 偏差登记(S11/T11.3)**:非默认清算(failAllInFlight)无 telephony 回写——
  非默认应用无 telephony 写权限,可写面只剩 bugle 库,回写不可行而非遗漏(引擎 healNow
  KDoc 同注)。

**T11.3 非默认短信应用禁发(拍板 Q2)**
- 输入面:ConversationScreen ComposeBar/发送按钮按 `isDefaultSmsApp` 禁用 + 提示文案(legacy sendEnabledPreferences 语义;入口挂现有 DataStore/Settings 快照或 PhoneUtils 直查,实施时择一)。
- 数据面:`sendMessage` 入口(orchestrator)非默认早退不落行(推荐,避免产生新滞留);启动清算:heal 对已滞留 4/5/6/7 行在非默认态一次性置 FAILED(带日志)。
- NoConfirmationSmsSendService 直发面同样门控(与旧 queueActions 门同位)。

**T11.4 D1 环形日志(s8 #8 销账载体)**
- 环形文件缓冲(N×K 段,超出滚动),tag 白名单:发送状态机每步(dispatch/settle/回执/扳机/heal/FGS 窗口)、通知重建、非默认门。
- 导出:DebugActivity 一键打包(现有 D1 面板扩展)+ ADB 广播触发。
- 网络不引第三方,自研 ≤200 行量级。

**T11.5 通知语义重整(拍板 Q3;#6-8)**
- NotificationDao.unreadMessages:`seen = 0` → `read = 0`(列同步改);failedMessages 不动。
- 摘 `refreshAfterMarkAllSeen` 的 cancelAll(列表进入不清通知);`refreshAfterMarkRead`(进会话)保留——恰好承载"点进 conversation 清该会话通知"。
- 去 setOnlyAlertOnce(:280)。
- 启动/同步完成触发 `updateMessages(false, null)`:挂接点 = DataModel 初始化完成 + SyncConversationOrchestrator 导入路径(与接收路径同调用面),核查既有调用点后补齐。
- isFocused 抑制(会话前台不响)保留;快捷回复/细节不动。
- **复审补遗(2026-10-07,用户三裁决,258ddb6b)**:
  ① 列表见过 conversation = 已示(S4 的 seen 链已有)——全部已示的会话静默重发,不重复
  强提醒;未读状态与通知存活不变(read 锚不动);
  ② 接收超 3 天的未读不再强提醒(ALERT_MAX_AGE_MS;陈年导入不弹,通知本体保留);
  ③ 通知头部时间 = 最新一条接收时间(setWhen;MessagingStyle 逐条时间本就取
  receivedTimestamp)。提醒门 = 纯函数 hasAlertableMessage(会话粒度,MessagingStyle
  单通知的平台形态)。O+ 通道化后 defaults 不可观测,posting 测试断言在场性/时间戳/
  channelId,门语义单测锁定。
  **真机复测修正(e2523d6a)**:①的"不再弹"实现成了静默重发(错误)——用户规格 =
  根本不显示:unreadMessages 加 cutoffMillis(接收 ≥ now−3d,常量
  NotificationDao.NOTIFICATION_MAX_AGE_MS),陈年未读不进行集;①的静默承载层错误
  ——O+ 上 setDefaults 被忽略,响铃/横幅由渠道决定:改双渠道(响铃
  MESSAGES_CHANNEL_ID 照旧 / 静默 MESSAGES_CHANNEL_SILENT_ID = DEFAULT 无声,
  shade 原位更新),postConversationNotification 按 silent 选渠道。
  **二轮真机残余(7cf121e1)**:"每次进 app/进 conversation 频繁强弹 n条新消息,内容
  通知反而不弹"——①汇总通知挂 HIGH 渠道,每次全量重建重发必横幅+响铃:汇总 = 被动
  计数器恒走静默渠道(响铃语义只属于单会话内容通知);②进会话的已读刷新
  (markConversationRead 尾部 update(false, UPDATE_ALL))使全量重建把其余未读会话
  cancel+repost 以响铃渠道重新出场:已读转换 = 清理语义,改 silent=true(提醒只属于
  新消息接收路径)。

**T11.6 解锁前"显示数字"登记(#9)**
- open-issues.md 开 ISSUE 条目(现象 + 候选根因 + 依赖 T11.4 取证);不实施。

## 依赖与顺序

```
T11.4 环形日志 ──(先行,取证载体)──→ T11.1 回执 manifest 化 ──→ T11.2 恢复扳机
T11.3 非默认禁发(独立)                    T11.5 通知语义(独立,可并行)
```

## 验收门

- 单测:回执聚合结算(含进程死亡模拟/迟到回执幂等)、扳机触发、非默认门、通知查询 read 语义。
- 全量套件绿。
- 真机冒烟(用户):①飞行模式三幕(发送→划卡→关飞行)——期望失败徽标或自动续发,短信库不再假"已发送"(结算后回写);②非默认禁发;③通知:多条逐条提醒、进 app 不清、进会话/手动已读清、重启按未读重建;④环形日志 ADB 导出可读。
