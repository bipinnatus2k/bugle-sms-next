# S9 票面:写路径收口(2026-10-06 立案)

目标::app 对 bugle_db 的遗留写路径经 Direct 直连体的调用清零,写侧完成 ADR-0001
绞杀——调用流收敛为 `:app` Action/Service → `:core:domain` UseCase → Repository
接口(`:core:domain` MessageRepository/ConversationRepository)→ `:core:data`
Room 实现 → bugle_db。用户拍板(2026-10-06):做,遵循 Clean Architecture,逐步推进。

来源:2026-10-06 架构评审(Spec 轴 #1"S6 收口目标未真正达成")+ grilling 会话 Q1。
前置:hygiene-boundaries 票完成(构建约定收口,避免 :core:data build 文件冲突)。

## 量级对账(2026-10-06 复核,BugleDatabaseOperations 调用点 31,与评审一致)

| 族 | 点数 | 位置 |
|---|---|---|
| 发送 | 19 | MessagingOpsDirect.kt:78-361(insertNewMessage 全链) |
| 草稿 | 1 | MessagingOpsDirect.kt:420(writeDraftMessage) |
| 删除 | 2 | MessagingOpsDirect.kt:434,437(deleteMessage) |
| 重发 | 3 | MessagingOpsDirect.kt:473,485,490(resendMessage) |
| 重下载 | 3 | MessagingOpsDirect.kt:513,522,529(redownloadMessage) |
| 会话创建 | 3 | ConversationOpsDirect.kt:61,63,72 |
| 接收 | 0 | ReceiveOpsDirect 已零调用点(S6 收口) |

同区间伴随调用(不计入 31,迁移时随族同翻):SyncAccess ×2、
QueueEngineAccess.pokeSendAndDownload(MessagingOpsDirect.kt:120)、
MmsUtils.insertSmsMessage ×2。

接缝已备:`:core:domain` MessageRepository.kt:67-107 已声明 sendMessage/saveDraft/
deleteMessage/resendMessage/redownloadMms 五方法;RoomMessageRepository.kt:29-49
现为纯委托桩(KDoc 自注"Phase 7 换实现");绑定点 DataModule.kt:409-411。
:app 直调面(委托层之外):NoConfirmationSmsSendService.kt:98/110、
NotificationReceiver.kt:44;src/ 侧 LaunchConversationData.kt:59。

## 任务分解(风险递增,逐步推进;每票独立提交 + 测试门)

**T3.0 特征测试盘点(先行,裁判就位)**
对 31 点补齐/核对特征测试,锁定四项 parity 语义:
1. 事务边界:insertNewMessageInTransaction / updateConversationMetadataInTransaction /
   updateDraftMessageData 的 CLEAR 语义三件套 → Room withTransaction 等价;
2. QueueEngineAccess.pokeSendAndDownload 扳机时序(MessagingOpsDirect.kt:120);
3. 通知刷新联动(写后 BugleNotifications 侧效应);
4. Room invalidation 触发(legacy 原始 SQL 与 Room 写同库,触发器等价性抽查)。

**T3.1 会话创建族(3 点)**
ConversationOpsDirect.kt:61-72 → ConversationRepository 真实现;随翻调用方
LegacyConversationModule.kt:212、LaunchConversationData.kt:59;完成后整文件删除
(该文件仅承载本族)。

**T3.2 发送后生命周期族(8 点)**
删除 2 + 重发 3 + 重下载 3(MessagingOpsDirect.kt:429-550):同型
"读态 → 单行状态翻转 → poke → 通知刷新",整体换 Room DAO update。

**T3.3 发送+草稿状态机(20 点,压轴)**
insertNewMessage 全链(:62-391,SMS broadcast/单发/MMS 占位三分支 + self 绑定 +
参与者规范化 + 清草稿)+ writeDraftMessage(:397-422)。共享事务三件套与
QueueEngine 扳机,最高风险;开工时若仍偏大,按 broadcast SMS/单发 SMS/MMS 再切。

**T3.4 :app 直调面翻转**
NoConfirmationSmsSendService.kt:98/110、NotificationReceiver.kt:44 → UseCase。

**T3.5 收尾**
删 MessagingOpsDirect.kt(551 行)+ LegacyMessagingOperationsImpl 委托层
(确认零残留后)+ DataModule.kt:409-411 重绑定真实现;本票与 roadmap 回写销账。

## 验收门(每票)

- 全仓测试绿(Robolectric 特征套件,当前基线 806);
- 对应操作族真机冒烟(用户手动;主机无虚拟化);
- 不新增 :app → DAO/BugleDatabaseOperations 直连(对照 T3.0 清单核对)。

## 回写

(执行时逐条销账)
