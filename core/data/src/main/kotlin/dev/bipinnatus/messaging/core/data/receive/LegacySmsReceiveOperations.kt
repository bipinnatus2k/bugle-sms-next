package dev.bipinnatus.messaging.core.data.receive

/**
 * Y4(phase-3 接收链翻转)的 **legacy bugle 侧操作缝**:SMS 接收用例把"bugle_db 写入 +
 * 通知 + 会话元数据(auto-switch/broadcast)"原样委托回旧栈([BugleDatabaseOperations].
 * `*InTransaction` 系列、[BugleNotifications]、[ParticipantRefresh] 隐式耦合),保证
 * W1c 锁定语义**零漂移**。
 *
 * ## 为什么需要这个缝(过渡态,Phase 5 撤除)
 *
 * `:core:data` 在编译上不可见 :app 的 legacy 类(`com.android.messaging.*` 依赖方向恒为
 * `:app → :core:data`),而 SMS 接收的三个语义核心**只存在于 legacy 代码里**:
 *
 *  1. **参与者 upsert 的 SubscriptionInfo 回填**(W1c 惊讶点 1):`getOrCreateParticipantInTransaction`
 *     落库前跑 `ParticipantRefresh.refreshParticipant`,用 SubscriptionInfo 回填 self 的
 *     sim_slot_id/号码(ParticipantData.java:402-426)——"auto-switch 是否发生"取决于
 *     "系统能否报出消息的订阅",而非消息值本身;
 *  2. **auto-switch + 无条件广播**(W1c 惊讶点 2):`updateConversationMetadataInTransaction`
 *     忽略 `addSelfIdAutoSwitchInfoToContentValues` 的返回值(BugleDatabaseOperations.java:541-543
 *     vs 549-555),没切换也照发 `conversation_self_id_change` 并通告当前 self id;
 *  3. **通知本体**(接收通知未迁移):`BugleNotifications.update` 的消息通知状态机。
 *
 * 用 1:1 复刻(等价实现)三者 = 重新实现联系人刷新、snippet/preview 生成与通知状态机,
 * 漂移面过大;故按票面选择**优先委托**:本接口的 :app 实现逐行调用旧静态方法,用例只持有
 * 编排权。**这是过渡态**——Phase 5 DB 写路径统一时,本接口连同 :app 适配器一起撤除。
 *
 * 线程约定:全部方法在调用方(legacy ActionService 工作线程 / 测试 worker)上**同步**执行,
 * 与旧 ReceiveSmsMessageAction 相同的 `Assert.isNotMainThread()` 纪律由被委托的 legacy 方法
 * 自身维持。
 */
interface LegacySmsReceiveOperations {

    /**
     * 未知发件人哨兵地址(旧 `ParticipantData.getUnknownSenderDestination()`,
     * ParticipantData.java:102-105——硬编码串而非本地化串,locale 变更不漂移)。
     */
    val unknownSenderDestination: String

    /** 旧 `OsUtil.isSecondaryUser()`(secondary user 不落库,只走通知,ReceiveSmsMessageAction.java:106/168)。 */
    fun isSecondaryUser(): Boolean

    /**
     * 插入前置解析(旧 ReceiveSmsMessageAction.java:78-98 的原样顺序):
     * `SyncManager.onNewMessageInserted` → `MmsSmsUtils.Threads.getOrCreateThreadId` →
     * `ParticipantData.getFromRawPhoneBySimLocale` 构建发件人 → `isBlockedDestination` →
     * `getOrCreateConversationFromRecipient`(会话 upsert,可能建会话/参与者行)→
     * `DataModel.isFocusedConversation` / `isNewMessageObservable`(read/seen 判定输入)。
     */
    fun resolveIncomingConversation(
        address: String,
        subId: Int,
        receivedTimestampMillis: Long,
    ): ResolvedIncomingConversation

    /**
     * bugle 落库事务(旧 ReceiveSmsMessageAction.java:140-161 的原样语句序列):开事务 →
     * 发件人/self 参与者 `getOrCreateParticipantInTransaction`(含 ParticipantRefresh 回填)→
     * `MessageData.createReceivedSmsMessage`(状态 INCOMING_COMPLETE)→
     * `insertNewMessageInTransaction`(消息 + parts 行)→
     * `updateConversationMetadataInTransaction(shouldAutoSwitchSelfId = true)`(snippet/
     * sort_timestamp/auto-switch/无条件广播)→ `BugleActionToasts.onMessageReceived` → 提交。
     *
     * @return 新消息行 id(bugle `_id` 字符串)。
     */
    fun insertIncomingSmsInTransaction(write: IncomingSmsBugleWrite): String?

    /**
     * 接收完成的通知面(旧 ReceiveSmsMessageAction.java:174-178,主/secondary user 都走):
     * `BugleNotifications.update(false, conversationId, UPDATE_ALL)` →
     * `MessagingContentProvider.notifyMessagesChanged(conversationId)` → `notifyPartsChanged()`。
     * 顺序照旧(先通知后 provider 播发)。
     */
    fun notifyReceiveHandled(conversationId: String)
}

/**
 * [LegacySmsReceiveOperations.resolveIncomingConversation] 的产物(纯数据;android 类型以
 * 字符串/原始值承载,与 W2/X3 的载体约定一致)。
 *
 * [sender] 是 :app 侧 legacy 参与者载荷的**不透明句柄**(实现内持有 `ParticipantData`),
 * 原样回流给 [LegacySmsReceiveOperations.insertIncomingSmsInTransaction]——用例侧永不解包,
 * 保证 `getFromRawPhoneBySimLocale`(locale 规范化、unknown-sender 兜底)只跑一次。
 */
class ResolvedIncomingConversation(
    val sender: LegacySenderHandle,
    val threadId: Long,
    val blocked: Boolean,
    val conversationId: String,
    val inFocusedConversation: Boolean,
    val inObservableConversation: Boolean,
)

/** :app 侧 legacy 参与者的不透明载荷(实现 = `ParticipantData`);:core:data 不命名该类型。 */
class LegacySenderHandle(val value: Any)

/**
 * [LegacySmsReceiveOperations.insertIncomingSmsInTransaction] 的入参(纯数据)。列语义逐条
 * 对应旧 ReceiveSmsMessageAction.java:100-161 局部变量。
 *
 * @property sender                 发件人(不透明 legacy 载荷,见 [LegacySenderHandle])。
 * @property selfSubId              消息绑定的订阅 id(旧 `ParticipantData.getSelfParticipant(subId)`,
 *                                  ReceiveSmsMessageAction.java:132)。
 * @property telephonyUri           telephony 收件箱行地址(可 null = telephony insert 失败,
 *                                  旧码照常落 bugle 行,ReceiveSmsMessageAction.java:125-127)。
 * @property conversationId         会话 id([LegacySmsReceiveOperations.resolveIncomingConversation] 产物)。
 * @property text                   正文(旧 `Sms.BODY`)。
 * @property subject                伪主题(旧 `Sms.SUBJECT`;解析路径仅非空才写入,可为 null)。
 * @property sentTimestampMillis    SMSC 侧发出时刻(旧 `Sms.DATE_SENT` → `sent`)。
 * @property receivedTimestampMillis本地接收时刻(旧 `Sms.DATE` → `received`)。
 * @property seen                   bugle 侧已看位(read || observable || blocked,
 *                                  ReceiveSmsMessageAction.java:110;**注意与 telephony SEEN=1
 *                                  不同**,W1c 惊讶点 3)。
 * @property read                   bugle 侧已读位(values READ || focused,ReceiveSmsMessageAction.java:107-108)。
 * @property keepArchived           blocked 时不落 ARCHIVE_STATUS=0(旧码以 blocked 传入)。
 * @property smsServiceCenter       会话短信中心(仅 REPLY_PATH_PRESENT=1 且非空时非 null,
 *                                  ReceiveSmsMessageAction.java:135-139)。
 */
class IncomingSmsBugleWrite(
    val sender: LegacySenderHandle,
    val selfSubId: Int,
    val telephonyUri: String?,
    val conversationId: String,
    val text: String,
    val subject: String?,
    val sentTimestampMillis: Long,
    val receivedTimestampMillis: Long,
    val seen: Boolean,
    val read: Boolean,
    val keepArchived: Boolean,
    val smsServiceCenter: String?,
)
