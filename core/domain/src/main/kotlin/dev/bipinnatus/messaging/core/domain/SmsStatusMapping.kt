@file:JvmName("SmsStatusMapping")

package dev.bipinnatus.messaging.core.domain

/**
 * telephony TYPE/STATUS → bugle 消息状态的映射(单一事实源,S6/C3 起)。
 *
 * 权威 = 旧 `SyncMessageBatch.bugleStatusForSms`(SyncMessageBatch.java:194-218,随
 * SyncMessageBatch 删除上收至此);消费方:
 *  - [dev.bipinnatus.messaging.core.data.RoomSyncService](同步导入的状态映射);
 *  - legacy `ProcessDeliveryReportAction.java:79`(送达报告的状态回推,C6 接管前过渡)。
 *
 * telephony 契约值:TYPE INBOX=1/SENT=2/OUTBOX=4/FAILED=5/QUEUED=6,
 * STATUS_COMPLETE=0/STATUS_FAILED=64(android.provider.Telephony.Sms)。
 */
fun bugleStatusForSms(isOutgoing: Boolean, type: Int, status: Int): Int {
    val state = if (isOutgoing) {
        // 出向:未发出(FAILED/OUTBOX/QUEUED,或 SENT 但 status >= FAILED)按失败(可手动重发);
        // STATUS_COMPLETE = 已送达;其余 = 已发出。
        if (type == TELEPHONY_TYPE_FAILED ||
            type == TELEPHONY_TYPE_OUTBOX ||
            type == TELEPHONY_TYPE_QUEUED ||
            (type == TELEPHONY_TYPE_SENT && status >= TELEPHONY_STATUS_FAILED)
        ) {
            MessageState.OUTGOING_FAILED
        } else if (status == TELEPHONY_STATUS_COMPLETE) {
            MessageState.OUTGOING_DELIVERED
        } else {
            MessageState.OUTGOING_COMPLETE
        }
    } else {
        // 入向一律 INCOMING_COMPLETE(旧 :213-216)。
        MessageState.INCOMING_COMPLETE
    }
    return state.toLegacyValue()
}

/** telephony TYPE:收件箱。 */
const val TELEPHONY_TYPE_INBOX: Int = 1

/** telephony TYPE:已发出。 */
const val TELEPHONY_TYPE_SENT: Int = 2

/** telephony TYPE:发件箱(在途)。 */
const val TELEPHONY_TYPE_OUTBOX: Int = 4

/** telephony TYPE:发送失败。 */
const val TELEPHONY_TYPE_FAILED: Int = 5

/** telephony TYPE:排队待发。 */
const val TELEPHONY_TYPE_QUEUED: Int = 6

/** telephony STATUS:送达完成。 */
const val TELEPHONY_STATUS_COMPLETE: Int = 0

/** telephony STATUS:送达失败。 */
const val TELEPHONY_STATUS_FAILED: Int = 64
