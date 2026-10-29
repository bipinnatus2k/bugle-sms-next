package dev.bipinnatus.messaging.feature.conversation

import dev.bipinnatus.messaging.core.chatui.ChatBubbleCluster
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.Participant
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import kotlin.math.abs

/** 同簇时间窗:两条消息的间隔不超过 60s 才可能同簇。 */
private const val CLUSTER_WINDOW_MILLIS = 60_000L

/** 图片附件的 MIME 判定:全模块唯一谓词(`image/` 前缀)。 */
internal fun isImageContentType(contentType: String): Boolean =
    contentType.startsWith("image/")

/**
 * 气泡卡号名(多订阅时):按 [Message.selfId] 取所用订阅名;未解析或空名返回 null,
 * 两种情况都不渲染卡号。详情对话框与本屏幕同源共用。
 */
internal fun simSubscriptionName(
    message: Message,
    multiSubscription: Boolean,
    selfParticipants: List<Participant>,
): String? {
    if (!multiSubscription) return null
    return selfParticipants
        .firstOrNull { it.id == message.selfId }
        ?.subscriptionName
        ?.takeUnless { it.isEmpty() }
}

/** 两条消息是否同簇:同参与者、同向、同订阅,且时间差 ≤ [CLUSTER_WINDOW_MILLIS]。 */
private fun sameCluster(a: Message?, b: Message?): Boolean =
    a != null && b != null &&
        a.senderParticipantId == b.senderParticipantId &&
        a.state.isIncoming == b.state.isIncoming &&
        a.selfId == b.selfId &&
        abs(a.receivedTimestamp - b.receivedTimestamp) <= CLUSTER_WINDOW_MILLIS

/**
 * 由两侧邻居推出聚簇位置。列表是 reverseLayout:index 越大越靠上,故 [older] = index + 1、
 * [newer] = index - 1;任一侧为 null(流首、未装载占位、日期分隔行)即不同簇。
 */
internal fun clusterOf(older: Message?, current: Message, newer: Message?): ChatBubbleCluster {
    val above = sameCluster(older, current)
    val below = sameCluster(current, newer)
    return when {
        above && below -> ChatBubbleCluster.Middle
        above -> ChatBubbleCluster.Bottom
        below -> ChatBubbleCluster.Top
        else -> ChatBubbleCluster.Isolated
    }
}

/**
 * 待发附件的类型文案(composer 附件块):图片返回空串(身份交给缩略图),
 * 其余取 MIME 子类型(`application/pdf` → `pdf`);无 `/` 的类型原样返回。
 */
internal fun attachmentTypeLabel(contentType: String): String =
    if (isImageContentType(contentType)) {
        ""
    } else {
        contentType.substringAfter('/', contentType)
    }

/** 单张订阅的显示名:订阅名空缺时回退 `SIM n`。n 是列表内序号,不是 subId。 */
internal fun accountSlotLabel(
    subscription: SelfSubscription,
    index: Int,
    slotLabel: (Int) -> String,
): String = subscription.displayName ?: slotLabel(index + 1)

/**
 * 账号位当前文案:未锁定(`selectedSubId == null`)或该 subId 不在活动列表里即回退「自动」,
 * 否则是该卡的显示名。可见门(`subscriptions.size >= 2`)由调用点负责。
 */
internal fun selectedAccountLabel(
    selectedSubId: Int?,
    subscriptions: List<SelfSubscription>,
    autoLabel: String,
    slotLabel: (Int) -> String,
): String {
    val index = subscriptions.indexOfFirst { it.subId == selectedSubId }
    if (index < 0) return autoLabel
    return accountSlotLabel(subscriptions[index], index, slotLabel)
}
