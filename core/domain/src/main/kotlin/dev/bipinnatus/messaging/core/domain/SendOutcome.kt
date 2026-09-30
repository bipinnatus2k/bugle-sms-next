package dev.bipinnatus.messaging.core.domain

/**
 * 一次 SMS 发送尝试的结果(phase-3 Y2)。四值收编旧发送链的全部结局,失败等级映射
 * 锚定 W1b 报告 §6.2 锁定的旧码映射(SmsSender.SendResult.getFailureLevel,
 * SmsSender.java:105-119 + MmsUtils.sendSmsMessage 的 status 归并,MmsUtils.java:2121-2159):
 *
 * | 本枚举 | 旧 status(MmsUtils) | 失败等级(旧) | 引擎落点 |
 * |---|---|---|---|
 * | [SENT] | MMS_REQUEST_SUCCEEDED(0) | FAILURE_LEVEL_NONE | OUTGOING_COMPLETE |
 * | [FAILED_RETRY] | MMS_REQUEST_AUTO_RETRY(1) | FAILURE_LEVEL_TEMPORARY(如 NO_SERVICE) | 窗口/预算内 → OUTGOING_AWAITING_RETRY |
 * | [FAILED_PERMANENT] | MMS_REQUEST_MANUAL_RETRY(2) | FAILURE_LEVEL_PERMANENT(如 RADIO_OFF/GENERIC_FAILURE/未知) | OUTGOING_FAILED(+ seen=0) |
 * | [TIMEOUT] | (旧 sendSmsMessage 的 hasPending 分支,java:2151-2154,归并到默认 MANUAL_RETRY) | 等待超时无回执 | 窗口/预算内 → OUTGOING_AWAITING_RETRY(ADR-0002 决定 3:超时按旧语义落 AWAITING_RETRY) |
 *
 * Y2 的平台侧映射引擎不感知:引擎按本类型裁决状态机;真实 SmsManager 传输器由 Y3
 * 翻转票提供(按 W1b 锁定的失败等级映射产出本类型)。
 */
enum class SendOutcome {
    /** 发送成功(平台回执 RESULT_OK;终态 OUTGOING_COMPLETE)。 */
    SENT,

    /**
     * 永久失败(MANUAL_RETRY 等价:RADIO_OFF/GENERIC_FAILURE/未知错误)——重试无意义,
     * 终态 OUTGOING_FAILED(seen=0,允许用户手动重发)。
     */
    FAILED_PERMANENT,

    /**
     * 暂时失败(AUTO_RETRY 等价:NO_SERVICE 类)——重发窗口与预算内自动退避重试
     * (AWAITING_RETRY),否则终态 FAILED。
     */
    FAILED_RETRY,

    /**
     * 硬超时(引擎 withTimeout 判定,ADR-0002 决定 3 的"显式超时预算"):等待回执超时,
     * 按旧语义落 AWAITING_RETRY(窗口/预算耗尽同样终态 FAILED)。
     */
    TIMEOUT,
}

/**
 * 一次 SMS 发送请求(引擎 → [SmsTransport] 的打包参数)。列组对应旧
 * SendMessageAction.doBackgroundWork 的 SMS 分支组包(SendMessageAction.java:210-218
 * + queueAction 的参数就绪,java:139-155):
 *
 * @property messageId               bugle messages._id(状态机主体)。
 * @property smsMessageUri           telephony 行地址(content://sms/<_id>;旧
 *                                   SendMessageAction 的 requestUri,PendingIntent 闭环锚,
 *                                   W1b 报告 §6.6)。
 * @property recipient               收件方地址(旧 KEY_RECIPIENT = 会话参与者的
 *                                   send_destination,BugleDatabaseOperations.java:839-851)。
 * @property text                    正文(旧 message.getMessageText();单 part 文本,
 *                                   分段归传输器)。
 * @property subId                   发送所用订阅(旧 KEY_SUB_ID = self.getSubId())。
 * @property serviceCenter           短信中心(旧 smsServiceCenter = conversations.sms_service_center,
 *                                   可 null)。
 * @property deliveryReportRequired  是否要送达报告(旧 MmsUtils.isDeliveryReportRequired 的
 *                                   判定结果,默认 false = 旧默认交付报告关)。
 */
data class SmsSendRequest(
    val messageId: Long,
    val smsMessageUri: String,
    val recipient: String,
    val text: String,
    val subId: Int,
    val serviceCenter: String? = null,
    val deliveryReportRequired: Boolean = false,
)

/**
 * SMS 传输器抽象:平台发送的唯一入口(引擎在 FGS 窗口 + 硬超时内调用)。
 *
 * Y2 票面只交付引擎与测试假传输器;真实实现(平台 SmsManager 分段/回执/失败等级映射
 * 的协程化移植,对应旧 SmsSender.sendMessage + SendStatusReceiver 闭环)归 Y3 发送链
 * 翻转票。实现契约:suspend(在超时预算内挂起等待回执),任何异常应自映射为
 * [SendOutcome] 而非抛出(旧 MmsUtils.sendSmsMessage 的 catch-all 语义,java:2155-2157)。
 */
fun interface SmsTransport {
    suspend fun send(request: SmsSendRequest): SendOutcome
}
