package dev.bipinnatus.messaging.core.data.queue

import dev.bipinnatus.messaging.core.data.BugleDatabase
import javax.inject.Inject
import javax.inject.Singleton
import dev.bipinnatus.messaging.core.domain.EngineClock
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.SystemEngineClock
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import dev.bipinnatus.messaging.core.domain.TELEPHONY_TYPE_SENT
import dev.bipinnatus.messaging.core.domain.bugleStatusForSms
import java.util.concurrent.TimeUnit

/**
 * DELIVERED 回执的落点(S6/C6):[PlatformSmsTransport] 的运行期接收器收到送达回执后
 * 交本接口(构造注入,默认 no-op 保既有传输器测试零改);生产装配(DataModule)的
 * 实现把回执甩 IO 协程交 [DeliveryReportProcessor.process](onReceive 在主线程,不落盘)。
 *
 * 入参与旧链对齐:平台对 delivery PendingIntent 的回填是
 * `intent.send(context, TP-Status, ...)`(AOSP SMSDispatcher.handleStatusReport)——
 * resultCode 即状态报告的**原始状态字节**(GSM TP-Status / CDMA 全值),format 取自
 * intent 的 "format" extra(旧 SendStatusReceiver.java:87 的同源读取)。
 */
fun interface DeliveryReportSink {
    fun onDeliveryReport(messageUri: String, resultCode: Int, subId: Int, format: String?)
}

/**
 * SMS 送达报告处理器(S6/C6,ADR-0002 后果节"送达报告消费属引擎职责"的落点;
 * 推翻 PlatformSmsTransport.kt 旧登记"回执消费归删除票")。
 *
 * 语义权威 = 旧链三段(src 源树下原文保留,下称 SendStatusReceiver/Action/MmsUtils):
 *  1. `receiver/SendStatusReceiver.java` MESSAGE_DELIVERED 分支(:78-118)——PDU 状态字节的
 *     CDMA("3gpp2")归一化(本类 [normalizeTelephonyStatus],表格逐行锚定);
 *  2. `datamodel/action/ProcessDeliveryReportAction.java` executeAction(:57-105)——
 *     telephony 回写(STATUS + DATE_SENT)→ bugle 事务(读回校验 → status + sent_timestamp);
 *  3. `sms/MmsUtils.java`(:1113-1134)——getSmsMessageFromDeliveryReport /
 *     updateSmsStatusAndDateSent(网关 [TelephonySmsGateway.updateSmsDeliveryStatus]
 *     已按其锁定,X3 交付)。
 *
 * ## 处理序(旧 Action.executeAction 逐段)
 *
 * ```
 * process(uri, resultCode, subId, format)
 *   ├─ normalizeTelephonyStatus(resultCode, format)     ← 旧 SendStatusReceiver :86-110
 *   ├─ gateway.updateSmsDeliveryStatus(uri, status, now) ← 旧 :71-73(MmsUtils :1122-1134)
 *   ├─ dao.findDeliveryReportRow(uri) ?: return          ← 旧 :88-92(消息已删 → 早退)
 *   ├─ dao.markDeliveryReportStatus(row.id, bugleStatus, micros(now))
 *   │                                                    ← 旧 :84-96(status + 微秒)
 *   └─ bugleStatus == FAILED → sendFailureNotifier       ← 差异登记,见下
 * ```
 *
 * Room 失效追踪自动驱动 UI/通知的 Flow(旧 :98 MessagingContentProvider.notifyMessagesChanged
 * 的现代对应物,与 C2/C4/C5 同一裁决)。
 *
 * ## 登记差异(旧 → 新)
 *
 * 1. **回执载体**:旧经 PDU 解析取状态(`SmsMessage.createFromPdu(pdu).getStatus()`);
 *    新取 resultCode——平台对 delivery PendingIntent 的 `send(ctx, TP-Status, ...)` 回填
 *    与 PDU 内 status 同值(AOSP SMSDispatcher.handleStatusReport),引擎路径的
 *    DELIVERED PendingIntent 本就由本栈自建,无需再解析 PDU。
 * 2. **失败通知**:旧 Action 失败映射后只写库 + notify provider,不触发错误通知刷新
 *    (通知面靠后续事件);新栈终态失败通知由 [SendFailureNotifier] 扳机驱动(S4,
 *    NotificationDao 读 Room),故归一化为 FAILED 时调它——与引擎发送终态失败同一语义
 *    (行为增强:用户更即时看到失败角标/通知)。
 * 3. **sent_timestamp 微秒**:旧 :85-86 写 `MILLISECONDS.toMicros`(微秒),而发送路径
 *    (SendMessageAction.markMessageSent / 本栈 QueueDao.markComplete)写毫秒——旧库
 *    两制本就并存(旧 UI DetailsDialog 直接按毫秒读,送达后时间显示漂移为旧有 quirk),
 *    1:1 复刻不修正,是否统一归后续收口票。
 *
 * 线程模型:process 为 suspend,调用方负责切离主线程(生产 sink 在 DataModule 甩
 * Dispatchers.IO);库访问走 Room 自身执行器。
 */
@Singleton
class DeliveryReportProcessor @Inject constructor(
    private val database: BugleDatabase,
    private val gateway: TelephonySmsGateway,
    /** 终态失败通知(差异登记 2;默认 no-op 保无 :app 绑定的测试环境可用)。 */
    private val sendFailureNotifier: SendFailureNotifier = SendFailureNotifier { _, _, _ -> },
    /** 时刻源(旧 :69 System.currentTimeMillis;注入以便测试锁定 DATE_SENT/微秒值)。 */
    private val clock: EngineClock = SystemEngineClock,
) {

    private val dao = database.queueDao()

    /**
     * 消费一份送达回执(参数见 [DeliveryReportSink])。
     *
     * @param messageUri 消息的 telephony 行地址(intent data;`content://sms/<id>`)。
     * @param resultCode 平台回填的原始状态字节(见 [DeliveryReportSink] KDoc)。
     * @param subId      发送所用订阅(DELIVERED intent 的 EXTRA_SUB_ID;失败通知回调透传)。
     * @param format     intent 的 "format" extra("3gpp"/"3gpp2";CDMA 归一化的开关)。
     */
    suspend fun process(messageUri: String, resultCode: Int, subId: Int, format: String?) {
        val telephonyStatus = normalizeTelephonyStatus(resultCode, format)
        val now = clock.nowMillis() // 旧 :69 System.currentTimeMillis()

        // 1) telephony 回写先行(旧 :70-73:telephony 先于本地 bugle 事务)。
        gateway.updateSmsDeliveryStatus(messageUri, telephonyStatus, now)

        // 2) bugle 行:读回校验(旧 :88-92,messageData == null → 消息已被删,跳过本地侧)。
        val row = dao.findDeliveryReportRow(messageUri) ?: return
        val bugleStatus = bugleStatusForSms(
            isOutgoing = true,
            type = TELEPHONY_TYPE_SENT, // 旧 :82-83 恒 MESSAGE_TYPE_SENT
            status = telephonyStatus,
        )
        dao.markDeliveryReportStatus(
            messageId = row.id,
            status = bugleStatus,
            // 旧 :85-86 的 TimeUnit.MILLISECONDS.toMicros(1:1 复刻,差异登记 3)。
            sentTimestampMicros = TimeUnit.MILLISECONDS.toMicros(now),
        )
        // 失败终态 → 既有失败通知扳机(差异登记 2;engine settleFailure 同款语义)。
        if (bugleStatus == MessageState.OUTGOING_FAILED.toLegacyValue()) {
            sendFailureNotifier.onSendFailed(row.id, row.conversationId?.toString(), subId)
        }
    }

    companion object {

        /**
         * 状态字节 → telephony STATUS 的归一化(旧 SendStatusReceiver.java:86-110 逐行;
         * `MmsUtils.getSmsMessageFromDeliveryReport` 的 PDU 解析按差异登记 1 由 resultCode
         * 取代,本表只做 CDMA 归一化):
         *
         * | format  | 输入(原始字节)                        | 输出(telephony STATUS) |
         * |---|---|---|
         * | !=3gpp2 | 原样(GSM TP-Status:0=COMPLETE,0x20=PENDING,0x40 段=FAILED 族) | 原样 |
         * | 3gpp2   | errorClass=0(bit24-25),statusCode=0x02(bit16-21) | STATUS_COMPLETE(0) |
         * | 3gpp2   | errorClass=0,statusCode != 0x02         | STATUS_PENDING(32) |
         * | 3gpp2   | errorClass=2(ERROR_TEMPORARY,任意 statusCode) | STATUS_PENDING(32) |
         * | 3gpp2   | errorClass=3(ERROR_PERMANENT,任意 statusCode) | STATUS_FAILED(64) |
         * | 3gpp2   | 其余 errorClass(1 等,default 分支)      | STATUS_PENDING(32) |
         *
         * 可见性 public 供特征测试逐行断言。
         */
        fun normalizeTelephonyStatus(statusByte: Int, format: String?): Int {
            if (FORMAT_3GPP2 != format) {
                // GSM("3gpp"):TP-Status 字节已是 telephony STATUS 语义,原样透传
                // (旧码仅在 3gpp2 分支改写,SendStatusReceiver.java:90)。
                return statusByte
            }
            // Simple matching up CDMA status with GSM status(旧 :89-110)。
            val errorClass = (statusByte shr 24) and 0x03
            val statusCode = (statusByte shr 16) and 0x3f
            return when (errorClass) {
                0 -> // ERROR_NONE
                    if (statusCode == 0x02 /*STATUS_DELIVERED*/) {
                        TelephonySmsGateway.STATUS_COMPLETE
                    } else {
                        TelephonySmsGateway.STATUS_PENDING
                    }
                2 -> TelephonySmsGateway.STATUS_PENDING // ERROR_TEMPORARY(旧 :99-103)
                3 -> TelephonySmsGateway.STATUS_FAILED // ERROR_PERMANENT(旧 :104-106)
                else -> TelephonySmsGateway.STATUS_PENDING // default(旧 :107-109)
            }
        }

        /** intent "format" extra 的 CDMA 值(旧 SendStatusReceiver.java:90 的字面量)。 */
        private const val FORMAT_3GPP2: String = "3gpp2"
    }
}
