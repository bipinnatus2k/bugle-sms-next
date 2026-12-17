package dev.bipinnatus.messaging.arch.data.dataset

import androidx.room.withTransaction
import dev.bipinnatus.messaging.arch.data.db.ConversationEntity
import dev.bipinnatus.messaging.arch.data.db.MessageEntity
import dev.bipinnatus.messaging.arch.data.db.PartEntity
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.model.MessageProtocol
import kotlin.random.Random

enum class DatasetPreset(val label: String, val conversations: Int, val messagesPerConversation: Int) {
    SMALL("小数据集（20 会话）", 20, 8),
    REALISTIC("真实感数据集（200 会话 / ~3000 消息）", 200, 15),
    LARGE("大数据集（500 会话 / ~5000 消息）", 500, 10),
}

data class DatasetStats(
    val preset: DatasetPreset,
    val seed: Int,
    val conversations: Int,
    val messages: Int,
    val unread: Int,
    val failed: Int,
    val mms: Int,
    val elapsedMs: Long,
)

/**
 * Deterministic realistic-looking data generator for the validation app and perf tests.
 * Same (preset, seed) always produces identical rows. Covers: dual-SIM mix, group
 * conversations, long threads with same-timestamp ties, unread/read/seen mix, spam
 * intercepted rows, failed outgoing rows, MMS placeholders, Chinese/English/emoji/OTP
 * templates and a 3-day age boundary.
 */
class DatasetGenerator(
    private val db: ValidationDatabase,
    private val store: MessageStore,
    private val now: Long = System.currentTimeMillis(),
) {
    private val contacts = listOf(
        "+8613800138000", "+8613900139000", "+8618600139001", "+8613700137002",
        "+8613500135003", "+12025550101", "+447700900123", "+819012345678",
        "95588", "10690001", "10086", "10010",
    )
    private val groupNames = listOf("家庭群", "同事群", "周末羽毛球", "项目讨论组")
    private val templates = listOf(
        "您的验证码是 %d，5分钟内有效，请勿泄露给他人。",
        "【银行】您尾号1234的账户于今日入账人民币%d元。",
        "今晚一起吃饭吗？",
        "会议改到下午%d点，请准时参加。",
        "Your package has shipped, tracking %d.",
        "回复TD退订，限时优惠仅剩%d天。",
        "收到啦 😀 明天见",
        "验证码 %d 用于登录，请勿转发。",
        "周末羽毛球照常，%d点老地方。",
        "Hi, are you free at %d pm?",
    )
    private val spamTemplates = listOf(
        "【博彩】注册送%d元，回T退订",
        "低息贷款秒到账，额度%d万，回复TD退订",
        "发票代开，税点优惠，详情咨询%d",
    )

    suspend fun generate(preset: DatasetPreset, seed: Int = 42): DatasetStats {
        val started = System.nanoTime()
        val rnd = Random(seed)
        var messageCount = 0
        var unreadCount = 0
        var failedCount = 0
        var mmsCount = 0

        db.withTransaction {
            val dataset = db.datasetDao()
            dataset.clearBigrams()
            dataset.clearParts()
            dataset.clearMessages()
            dataset.clearConversations()
            dataset.clearReceipts()
            dataset.clearExpectations()
            dataset.clearNotificationLedger()
            dataset.clearSyncState()

            for (c in 0 until preset.conversations) {
                val isGroup = c % 11 == 0
                val contactIdx = rnd.nextInt(contacts.size)
                val address = contacts[contactIdx]
                val threadId = 10_000L + c
                val title = if (isGroup) groupNames[c % groupNames.size] else address
                // spread conversations over the last 10 days (oldest far enough to hit age boundary)
                val baseTime = now - (10L * 24 * 3600 * 1000) + c * 3_600_000L
                val subId = if (c % 5 == 0) 1 else 0
                // Only a handful of conversations carry unread rows so opening the dataset
                // does not flood the notification shade; mixed read/unread remains testable.
                val conversationHasUnread = c % 11 == 7
                val count = preset.messagesPerConversation + (if (c % 7 == 0) 5 else 0)
                val lastOutgoingIndex = (0 until count).last { it % 3 == 2 }

                val convId = db.conversationDao().insert(
                    ConversationEntity(
                        threadId = threadId,
                        title = title,
                        snippet = null,
                        sortTimestamp = baseTime,
                        unreadCount = 0,
                    ),
                )

                var lastTimestamp = baseTime
                var lastSnippet: String? = null
                var unreadInConv = 0
                var convFailed = 0
                var convMms = 0
                for (m in 0 until count) {
                    val isOutgoing = m % 3 == 2
                    val isSpam = !isOutgoing && c % 13 == 0 && m % 4 == 0
                    val isMms = !isOutgoing && c % 17 == 0 && m % 5 == 0
                    val isFailed = isOutgoing && c % 19 == 0 && m == lastOutgoingIndex
                    // same-timestamp tie: every 5th message shares the previous timestamp
                    val ts = if (m > 0 && m % 5 == 0) lastTimestamp else lastTimestamp + 60_000L + rnd.nextInt(3_600_000)
                    lastTimestamp = ts
                    val body = when {
                        isSpam -> String.format(spamTemplates[rnd.nextInt(spamTemplates.size)], rnd.nextInt(100))
                        isMms -> "彩信：照片 ${c}-${m}"
                        else -> String.format(templates[rnd.nextInt(templates.size)], rnd.nextInt(9000) + 1000)
                    }
                    val status = when {
                        isMms -> 104 // auto-download placeholder (unread, manual/auto download pending)
                        isOutgoing && isFailed -> 8
                        isOutgoing -> 1
                        else -> 100
                    }
                    val read = if (isOutgoing) 1 else if (conversationHasUnread && m >= count - 2) 0 else 1
                    val seen = if (read == 1) 1 else if (c % 3 == 0) 1 else 0
                    val protocol = if (isMms) MessageProtocol.MMS.code else MessageProtocol.SMS.code
                    val uri = if (isOutgoing) "content://sms/out/${threadId}/${m}" else "content://sms/${threadId}/${m}"
                    val messageId = db.messageDao().insertMessage(
                        MessageEntity(
                            conversationId = convId,
                            protocol = protocol,
                            status = status,
                            read = read,
                            seen = seen,
                            receivedTimestamp = ts,
                            sentTimestamp = if (isOutgoing) ts else 0L,
                            smsMessageUri = uri,
                            sender = if (isOutgoing) null else address,
                            recipient = if (isOutgoing) address else null,
                            selfSubId = subId,
                            routeSubId = subId,
                            routeSimId = if (subId == 0) "sim-A" else "sim-C",
                            intercepted = if (isSpam) 1 else 0,
                            // Historical rows behave like a silent sync import: visible in
                            // the list and notifications, but never ring on first reconcile.
                            suppressAlert = 1,
                            reason = if (isFailed) "NO_SERVICE" else null,
                            failureEpoch = if (isFailed) 1 else 0,
                            threadId = threadId,
                        ),
                    )
                    db.messageDao().insertPart(
                        PartEntity(messageId = messageId, text = body, contentType = "text/plain"),
                    )
                    store.insertBigrams(messageId, body)
                    messageCount++
                    if (read == 0) unreadInConv++
                    if (isFailed) convFailed++
                    if (isMms) convMms++
                    lastSnippet = body
                }
                db.conversationDao().updateMetadata(
                    id = convId,
                    title = title,
                    snippet = lastSnippet,
                    sortTimestamp = lastTimestamp,
                    unreadCount = unreadInConv,
                )
                unreadCount += unreadInConv
                failedCount += convFailed
                mmsCount += convMms
            }
        }
        val elapsed = (System.nanoTime() - started) / 1_000_000
        return DatasetStats(
            preset = preset,
            seed = seed,
            conversations = preset.conversations,
            messages = messageCount,
            unread = unreadCount,
            failed = failedCount,
            mms = mmsCount,
            elapsedMs = elapsed,
        )
    }
}
