# Phase 4 票务图 — MMS 协议与引擎接入

Spec:ADR-0003(MmsTransport 双轨:平台主、自建 HTTP 兜底,失败自动降级+手动开关;PDU 编解码保留为资产)、Y4 报告 §10 交接清单、CONTEXT.md(Carrier Config/MMS Notification)。
**PDU 策略修正(票面申报)**:mmslib(Java)的 PduComposer/PduParser/PduPersister 与 pdu 包**原样保留为资产**,新建 `:core:mms-protocol` 模块以 Kotlin 门面包之;纯 Kotlin 重写降级为可选清理(登记,不做)——绞杀原则:先等价翻转,资产重写不阻塞主线。

src/ 豁免策略同 Phase 3(申报制,特征/对照测试为裁判;MMS 无特征测试,W1 系只锁了 SMS——MMS 行为以旧码读码锚点 + 新增对照测试双重约束)。

## 任务图

```
Z1 :core:mms-protocol(PDU 门面 + MmsTransport 双轨 + MmsConfig 迁移)──┬─ Z2 发送/下载/接收翻转上引擎(heal 解冻)──┬─ V 全绿+两轴评审+回写
                                                                      └─(Z2 依赖 Z1;Z3 并入 V 阶段评审)
```

| 票 | 内容 | 验收 |
|---|---|---|
| Z1 | `:core:mms-protocol` 模块:①`PduFacade`(Kotlin 门面:compose SendReq→bytes、parse RetrieveConf/NotificationInd、persist 到 telephony——内部委托 mmslib Java,零语义漂移);②`MmsTransport` 接口移入(domain)+ 平台实现(SmsManager.sendMultimediaMessage/downloadMultimediaMessage + PendingIntent 回执协程化)+ HTTP 兜底实现(Kotlin 化 android.support.v7.mms 的 MmsHttpClient/MmsNetworkManager/requestNetwork MMS APN,OkHttp);③选择器:平台主、失败自动降级一次 + DataStore 手动开关;④`MmsConfig` 迁移(按订阅,资源+系统 CarrierConfig 叠加,复用 ApnsXmlProcessor);⑤android.support.v7.mms 遗留壳与 MmsService 死代码删除评估(有调用面则留,无则删,登记) | 门面/传输/选择器测试绿(ShadowSmsManager + MockWebServer);mmslib Java 零改动 |
| Z2 | 引擎接 MMS:①SendMessageAction MMS 分支 → engine.enqueue(MMS 行;协议守卫解封 SMS-only 为 SMS|MMS);②下载:DownloadMmsAction 翻转 → 引擎 MMS 下载通道(带网络约束的 WM 扳机,heal DOWNLOADING 解冻);③ReceiveMmsMessageAction 翻转 → 用例(PduFacade+网关);④ProcessPendingMessagesAction MMS 分支删除;⑤Y4 交接清单逐项销账 | MMS 发送/下载/接收对照测试绿(fake transport+MockWebServer);全仓测试绿;legacy MMS Action 残壳删除或空转 |
| V | 全绿 + 两轴评审 + 修复 + 回写 | 全绿 |
