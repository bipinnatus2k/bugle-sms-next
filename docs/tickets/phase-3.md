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
