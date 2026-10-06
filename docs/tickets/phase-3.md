# Phase 3 票务图 — 收发队列引擎(SMS 侧)

Spec:ADR-0002(DB 即队列 + WM 扳机 + 协程引擎按 subId 串行 + FGS 窗口 shortService/dataSync + 队列常驻通知不可作开关 + 硬超时 + 启动自愈)、ADR-0001(Action 方法体 → UseCase 委托的绞杀缝)、Phase 2 回写的接线阻塞项、W1d/W1b 锁定语义与"队列黑洞"修正决策、X4 结构性差异确认。
MMS(PDU/MmsTransport/CarrierConfig)属 Phase 4——本阶段交换路径必须让 MMS 分支继续走 legacy 本体。

**src/ 豁免策略(票面申报制,与 0a/2 不同)**:Y3/Y4 的本质就是修改 src 中被替换的 Action 方法体;豁免文件逐票列出;任何豁免修改以"特征测试全绿(允许按 ADR-0002 文档化修正更新的测试,逐条登记)"为验收门。

## 任务图

```
Y1 Hilt 接线 + 所有权收尾(awaitHandle/屏障/死参数/X4 确认) ─┐
Y2 引擎核心(串行/超时/FGS/通知/自愈/黑洞修正) ──────────────┴─ Y3 发送链翻转(SMS;MMS 留 legacy)─┬─ Y4 接收链翻转+自愈接线
                                                                                              └─ V 全绿+两轴评审+回写
```

| 票 | 内容 | 验收 |
|---|---|---|
| Y1 | :core:data/:core:domain 接 Hilt(@Provides BugleDatabase/DataStore/桥);DatabaseHelper 兜底分支改 awaitHandle 并删除(Phase 2 阻塞项①);bootstrap 确定性屏障(阻塞项②);BugleDatabase.create 死参数处置(登记③);X4 两项结构性差异与队列黑洞修正**正式确认**(写入 ADR-0002 附录段落) | 全部测试绿;兜底分支消失;ADR-0002 有确认记录 |
| Y2 | 引擎核心:domain 接口(QueueEngine/FgsWindow/QueueNotifier/EngineClock);:core:data SendQueueEngine——按 subId 串行、硬超时(常量移植+配置)、状态机(YET_TO_SEND→SENDING→SENT/FAILED/AWAITING_RETRY,重试窗口按 retry_start_timestamp)、自愈扫描(Fixup 语义+无 AWAITING_RETRY 缺陷修正为可配置)、**就绪判定按订阅有效性而非 slot(黑洞修正)**;FGS 短窗口实现(shortService≥34/dataSync 26-33)+ 队列常驻通知(渠道化、仅 pending 非空时显示);WorkManager expedited 扳机(带网络约束) | 引擎测试绿(串行/超时/重试/自愈/就绪判定/通知状态);全仓不回归 |
| Y3 | 发送链翻转:InsertNewMessageAction/ProcessPendingMessagesAction/SendMessageAction 的 **SMS 分支**方法体改为委托引擎(打包参数);MMS 分支原样保留(注明 Phase 4);NoConfirmationSmsSendService 路径同步委托 | 特征测试绿(黑洞类测试按 ADR-0002 更新并登记);快失败/多段/回执语义等价 |
| Y4 | 接收链翻转:SmsReceiver.deliverSmsMessages → ReceiveSmsMessageAction SMS 分支委托引擎入库用例(双写/通知/自切换语义复刻 W1c 锁定);自愈接线(引擎启动扫描替代 FixupAction 的调度点,FixupAction 本体保留) | 特征测试绿;CLASS_0/双 SIM 语义等价 |
| V | 全绿 + 两轴评审 + 修复 + 回写 | 全绿 |

## 实施回写(2026-10-01,票实一致化)

五票全部实施并合并;合并分支 `modern/phase-3` 上 assembleDebug + 全部测试(app 47 + core:data 79 + core:domain 29 = **155 条**)全绿。**发送与接收的 SMS 路径已翻转到新引擎/用例;MMS 分支全部原样保留并锚定 Phase 4。**

### 翻转后的数据流(现状)

- 发送:UI → InsertNewMessageAction(未动)→ ProcessPendingMessagesAction.queueActions **SMS 分支 → engine.enqueue**(MMS 留旧路)→ SendQueueEngine(每 subId 串行、超窗→FAILED 先于就绪判定、硬超时按平台分档 165s/5min)→ PlatformSmsTransport(SmsManager 协程封装,回执挂起恢复,锚定 SmsSender/MmsUtils 行号)。
- 接收:SmsReceiver.deliverSmsMessages → ReceiveSmsMessageAction **SMS 分支 → ReceiveSmsAccess.receiveSms 用例**(委托 legacy BugleDatabaseOperations 事务方法零漂移,过渡态注明 Phase 5 撤;MMS 留旧路)→ 通知照旧。
- 自愈:启动四步接线 = 桥交棒 → 挂 WM poke 钩子 → engine.healOnStartup(取代 Fixup 启动调度点;FixupAction 本体保留)→ pokePendingSubIds 补发扳机(Y3 竞态收口)。

### 测试改动登记(裁判纪律执行记录)

- Y3:8 条(6 条翻转改测引擎路径 + 2 条 ADR-0002 黑洞修正);Y4:接收 5 条**断言零改**保持绿(harness 机械适配)+ 新增用例单测 6 条。
- 过程中修复引擎缺陷 3 处(MMS 行误派发、FGS 启动异常炸排水协程、接收用例自身测试缺陷),均"修引擎/修用例,不改裁判断言"。

### 评审处置

- **必须修已落地**:①drain 超窗裁决**前移到就绪判定之前**(订阅永久消失的行按重发窗口老化到 FAILED——消除无限滞留+通知常亮;KDoc 同步改写);②FGS 窗口会话去重(两类逐行同形→单一 SendWindowSession,类型分档归 SendWindowService.onStartCommand);③死变量、DataModelImpl 注释顺序勘误。
- **登记不动**:SendMessageAction SMS 空转分支残留 SENDING 行由 healOnStartup 启动清算(运行期无残留源,Phase 4 删);两 Access 接缝模板重复(第三份出现时抽 generic);ReceiveSmsAccess.useCase 实为内部使用(评审误报,保留)。
- **票面勘误**:Y2 票面"带网络约束"系笔误沿自 ADR 草案——SMS 不依赖数据网络,扳机 NOT_REQUIRED 才正确(测试已锁定);Phase 4 MMS 下载扳机才带网络约束(将更新 ADR-0002 措辞)。
- **Phase 4 交接**:MMS 接收现状 = MmsWapPushDeliverReceiver→ReceiveMmsMessageAction 全 legacy;引擎 heal 的 DOWNLOADING 冻结位与协议守卫已备;SendMessageAction 残壳与 FixupAction 待删除票。

### 真机验收待办(积累中,一次性执行)

模拟器不可用(宿主无虚拟化)。以下待用户在有加速的机器验证:①Phase 0a APK 首装;②**Phase 3 后双 SIM 收发全链路**(含队列通知、离线队列、杀进程自愈)——本阶段改动运行时行为最多,风险最集中。

> **2026-10-07 回写(S10/T10.7)**:用户拍板批注 FGS 行为**真机已自测**(grilling Q8:
> "需要规划,我已测试")——本待办的队列/FGS 运行时行为验证就地关账;用户未附异常
> 报告,视为无遗留问题。
