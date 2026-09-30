package dev.bipinnatus.messaging.core.domain

/**
 * 消息状态(Message State)——一条消息在其生命周期(草稿→发送中→已发送→已送达/失败;
 * 接收方向含彩信下载各阶段)中所处的位置。
 *
 * 与旧实现的 Bugle 状态码(`MessageData.BUGLE_STATUS_*`)1:1 对应:出向占 1-9,入向占 100-107,
 * 数值即旧库 `messages` 表 `message_status` 列的取值。每个枚举值携带的旧码以**字面量**写入
 * (本模块禁止任何 Android 依赖),来源:
 * `src/com/android/messaging/datamodel/data/MessageData.java` 121-143 行(下称 MessageData.java)。
 *
 * 旧码 0(`BUGLE_STATUS_UNKNOWN`,MessageData.java:121)不属于这 17 个生命周期态,本枚举不收编;
 * [fromLegacyValue] 对 0 及其余未知值一律返回 null 而非抛异常。
 */
enum class MessageState(val legacyValue: Int) {
    /** 已发出、未请求(或未收到)送达报告。旧 `BUGLE_STATUS_OUTGOING_COMPLETE = 1`(MessageData.java:124)。 */
    OUTGOING_COMPLETE(1),

    /** 已发出且收到送达报告(Delivery Report)。旧 `BUGLE_STATUS_OUTGOING_DELIVERED = 2`(MessageData.java:125)。 */
    OUTGOING_DELIVERED(2),

    /** 草稿:正在编辑、尚未提交发送。旧 `BUGLE_STATUS_OUTGOING_DRAFT = 3`(MessageData.java:127)。 */
    OUTGOING_DRAFT(3),

    /** 已提交、排队待发。旧 `BUGLE_STATUS_OUTGOING_YET_TO_SEND = 4`(MessageData.java:128)。 */
    OUTGOING_YET_TO_SEND(4),

    /** 正在发送。旧 `BUGLE_STATUS_OUTGOING_SENDING = 5`(MessageData.java:129)。 */
    OUTGOING_SENDING(5),

    /** 正在重发(用户触发的 resend)。旧 `BUGLE_STATUS_OUTGOING_RESENDING = 6`(MessageData.java:130)。 */
    OUTGOING_RESENDING(6),

    /** 发送失败、等待退避重试窗口。旧 `BUGLE_STATUS_OUTGOING_AWAITING_RETRY = 7`(MessageData.java:131)。 */
    OUTGOING_AWAITING_RETRY(7),

    /** 发送失败(终态,允许手动重发)。旧 `BUGLE_STATUS_OUTGOING_FAILED = 8`(MessageData.java:132)。 */
    OUTGOING_FAILED(8),

    /** 发送失败:对方号码是紧急号码(终态,禁止重发)。旧 `BUGLE_STATUS_OUTGOING_FAILED_EMERGENCY_NUMBER = 9`(MessageData.java:133)。 */
    OUTGOING_FAILED_EMERGENCY_NUMBER(9),

    /** 已接收完成。旧 `BUGLE_STATUS_INCOMING_COMPLETE = 100`(MessageData.java:136)。 */
    INCOMING_COMPLETE(100),

    /** 彩信通知已入库、等待用户手动下载。旧 `BUGLE_STATUS_INCOMING_YET_TO_MANUAL_DOWNLOAD = 101`(MessageData.java:137)。 */
    INCOMING_YET_TO_MANUAL_DOWNLOAD(101),

    /** 手动下载失败、自动重试中。旧 `BUGLE_STATUS_INCOMING_RETRYING_MANUAL_DOWNLOAD = 102`(MessageData.java:138)。 */
    INCOMING_RETRYING_MANUAL_DOWNLOAD(102),

    /** 手动下载进行中。旧 `BUGLE_STATUS_INCOMING_MANUAL_DOWNLOADING = 103`(MessageData.java:139)。 */
    INCOMING_MANUAL_DOWNLOADING(103),

    /** 自动下载失败、自动重试中。旧 `BUGLE_STATUS_INCOMING_RETRYING_AUTO_DOWNLOAD = 104`(MessageData.java:140)。 */
    INCOMING_RETRYING_AUTO_DOWNLOAD(104),

    /** 自动下载进行中。旧 `BUGLE_STATUS_INCOMING_AUTO_DOWNLOADING = 105`(MessageData.java:141)。 */
    INCOMING_AUTO_DOWNLOADING(105),

    /** 彩信下载失败(终态,可手动重下)。旧 `BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED = 106`(MessageData.java:142)。 */
    INCOMING_DOWNLOAD_FAILED(106),

    /** 彩信已过期或不可用(终态,不可下载)。旧 `BUGLE_STATUS_INCOMING_EXPIRED_OR_NOT_AVAILABLE = 107`(MessageData.java:143)。 */
    INCOMING_EXPIRED_OR_NOT_AVAILABLE(107),
    ;

    /**
     * 旧库 `messages.message_status` / 旧常量 `MessageData.BUGLE_STATUS_*` 的数值(1:1,恒等映射)。
     */
    fun toLegacyValue(): Int = legacyValue

    // ---------------------------------------------------------------------------
    // 判定属性(语义均取自旧代码的既有判断,来源以行号标注;KDoc 中文说明)
    // ---------------------------------------------------------------------------

    /**
     * 是否入向(接收方向)的消息状态。
     * 旧判定:status >= BUGLE_STATUS_FIRST_INCOMING(= 100,MessageData.java:189);
     * 同语义实现见 MessageData.java:650-652(getIsIncoming)与
     * ConversationMessageData.java:506-508。
     */
    val isIncoming: Boolean
        get() = legacyValue >= INCOMING_LEGACY_BASE

    /**
     * 是否出向(发出方向)的消息状态(含草稿、发送中、失败等全部出向态)。
     * 旧判定:非入向即出向,见 ConversationListItemData.java:211-213(getIsMessageTypeOutgoing)。
     */
    val isOutgoing: Boolean
        get() = !isIncoming

    /**
     * 是否失败态(发送失败两态 + 下载失败/过期不可用两态)。
     * 旧判定:ConversationListItemData.java:197-202(getIsFailedStatus)——
     * OUTGOING_FAILED、OUTGOING_FAILED_EMERGENCY_NUMBER、INCOMING_DOWNLOAD_FAILED、
     * INCOMING_EXPIRED_OR_NOT_AVAILABLE 恰好四态。
     */
    val isFailed: Boolean
        get() = this == OUTGOING_FAILED ||
            this == OUTGOING_FAILED_EMERGENCY_NUMBER ||
            this == INCOMING_DOWNLOAD_FAILED ||
            this == INCOMING_EXPIRED_OR_NOT_AVAILABLE

    /**
     * 是否待处理(Pending Message):已提交、正由(或将由)按订阅区分的待处理队列调度,
     * 即发送在途四态 + 彩信下载在途四态。
     * 旧判定依据:ProcessPendingMessagesAction.java:313-314(在途 = SENDING/RESENDING)、
     * :324-325(可启动 = YET_TO_SEND/AWAITING_RETRY)、:396-397(在途下载 =
     * AUTO/MANUAL_DOWNLOADING)、:407-409(可重试下载 = RETRYING_AUTO/MANUAL_DOWNLOAD)。
     * 注意:INCOMING_YET_TO_MANUAL_DOWNLOAD 在等用户手动触发,不入队列,不算待处理。
     */
    val isPending: Boolean
        get() = this == OUTGOING_YET_TO_SEND ||
            this == OUTGOING_SENDING ||
            this == OUTGOING_RESENDING ||
            this == OUTGOING_AWAITING_RETRY ||
            this == INCOMING_RETRYING_MANUAL_DOWNLOAD ||
            this == INCOMING_MANUAL_DOWNLOADING ||
            this == INCOMING_RETRYING_AUTO_DOWNLOAD ||
            this == INCOMING_AUTO_DOWNLOADING

    /**
     * 是否已成功发出(含已送达:送达蕴含已发出)。
     * 旧判定:ConversationMessageData.java:515-518(getIsSendComplete)——
     * OUTGOING_COMPLETE 或 OUTGOING_DELIVERED,恰好二态。
     */
    val isSent: Boolean
        get() = this == OUTGOING_COMPLETE || this == OUTGOING_DELIVERED

    /**
     * 是否已送达(收到送达报告,区别于仅"已发出")。
     * 旧判定:UI 送达角标仅对 OUTGOING_DELIVERED 可见
     * (ui/conversation/ConversationMessageView.java:426 deliveredBadgeVisible)。
     */
    val isDelivered: Boolean
        get() = this == OUTGOING_DELIVERED

    /**
     * 是否 UI 可见终态:生命周期已出结果(成功/失败/过期)、内容可完整展示的状态——
     * 出向 COMPLETE/DELIVERED/失败两态,入向 COMPLETE/DOWNLOAD_FAILED/EXPIRED_OR_NOT_AVAILABLE。
     * 旧判定为三处集合的并集:getIsSendComplete(ConversationMessageData.java:515-518)、
     * getIsFailedStatus(ConversationListItemData.java:197-202)、
     * getCanForwardMessage 的 INCOMING_COMPLETE(ConversationMessageData.java:566-572);
     * 即"终态且可展示",草稿与在途(待处理)态不在内。
     */
    val isVisible: Boolean
        get() = this == OUTGOING_COMPLETE ||
            this == OUTGOING_DELIVERED ||
            this == OUTGOING_FAILED ||
            this == OUTGOING_FAILED_EMERGENCY_NUMBER ||
            this == INCOMING_COMPLETE ||
            this == INCOMING_DOWNLOAD_FAILED ||
            this == INCOMING_EXPIRED_OR_NOT_AVAILABLE

    companion object {
        /**
         * 入向状态码下界,即旧 `BUGLE_STATUS_FIRST_INCOMING = BUGLE_STATUS_INCOMING_COMPLETE`
         * (MessageData.java:136、189)的字面量。
         */
        const val INCOMING_LEGACY_BASE: Int = 100

        /**
         * 按旧码反查状态。未知值(含旧 `BUGLE_STATUS_UNKNOWN = 0`)返回 null,不抛异常。
         */
        fun fromLegacyValue(legacyValue: Int): MessageState? =
            entries.firstOrNull { it.legacyValue == legacyValue }
    }
}
