package dev.bipinnatus.messaging.arch.ui

import dev.bipinnatus.messaging.arch.TransportMode
import dev.bipinnatus.messaging.arch.model.FailureReason
import dev.bipinnatus.messaging.arch.model.LockState
import dev.bipinnatus.messaging.arch.model.Message
import dev.bipinnatus.messaging.arch.model.MessageProtocol
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.NetworkState
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.RadioState
import dev.bipinnatus.messaging.arch.model.SmsRole
import dev.bipinnatus.messaging.arch.model.UserRole

/** Human-language rendering of internal states; internal IDs/enums stay in Advanced. */
object StatusText {
    fun transport(mode: TransportMode): String = mode.label

    fun reason(reason: FailureReason?): String = when (reason) {
        null, FailureReason.NONE -> ""
        FailureReason.NO_SERVICE -> "无服务"
        FailureReason.RADIO_OFF -> "飞行模式"
        FailureReason.GENERIC_FAILURE -> "发送失败"
        FailureReason.TIMEOUT -> "发送超时"
        FailureReason.NULL_PDU -> "短信格式无效"
        FailureReason.EMPTY_ADDRESS -> "收件号码为空"
        FailureReason.EMERGENCY_NUMBER -> "紧急号码"
        FailureReason.TELEPHONY_LOST -> "电话服务中断"
        FailureReason.WINDOW_EXPIRED -> "重发时限已过"
        FailureReason.MMS_EXPIRED -> "彩信已过期"
        FailureReason.MMS_TRANSIENT -> "彩信网络异常"
        FailureReason.MMS_PERMANENT -> "彩信无法下载"
        FailureReason.INVALID_PDU -> "彩信格式无效"
        FailureReason.NOT_DEFAULT_APP -> "不是默认短信应用"
        FailureReason.NO_SUBSCRIPTION -> "没有可用 SIM 卡"
        FailureReason.SIM_CHANGED -> "SIM 卡已更换"
        FailureReason.NO_NETWORK -> "网络不可用"
        FailureReason.NO_CAPABILITY -> "副用户无发送能力"
        FailureReason.PERMISSION_DENIED -> "缺少发送权限"
        FailureReason.DEVICE_LOCKED -> "设备未解锁（首次解锁前）"
        FailureReason.INTERRUPTED -> "发送被中断"
    }

    /** Current platform reason that would hold a queued outgoing message, if any. */
    fun waitHint(
        snapshot: PlatformSnapshot,
        protocol: MessageProtocol = MessageProtocol.SMS,
        routeSubId: Int? = null,
        routeSimId: String? = null,
    ): String? {
        if (snapshot.userRole != UserRole.PRIMARY) return "副用户无发送能力"
        if (snapshot.smsRole != SmsRole.DEFAULT_APP) return "不是默认短信应用"
        if (!snapshot.permissions.smsSend) return "缺少发送权限"
        if (snapshot.lockState == LockState.LOCKED) return "设备未解锁（首次解锁前）"
        if (routeSubId != null) {
            val sim = snapshot.simFor(routeSubId) ?: return "没有可用 SIM 卡"
            if (!routeSimId.isNullOrEmpty() && sim.simId != routeSimId) return "SIM 卡已更换"
        }
        if (snapshot.radioState == RadioState.OFF) return "飞行模式（radio 关）"
        if (protocol == MessageProtocol.MMS && snapshot.networkState == NetworkState.DISCONNECTED) {
            return "网络断开（彩信需要网络）"
        }
        return null
    }

    fun state(state: MessageState, reason: FailureReason? = null, budgetUsed: Int = 0): String = when (state) {
        MessageState.OUTGOING_YET_TO_SEND -> "待发送"
        MessageState.OUTGOING_SENDING -> "发送中…"
        MessageState.OUTGOING_RESENDING -> "重新发送中…"
        MessageState.OUTGOING_AWAITING_RETRY -> when (reason) {
            FailureReason.RADIO_OFF -> "等待飞行模式关闭（不耗重试预算）"
            FailureReason.NO_NETWORK -> "等待网络恢复（不耗重试预算）"
            else -> {
                val why = reason(reason).ifEmpty { "可重试错误" }
                "发送失败（$why），等待第 ${budgetUsed + 1} 次重试"
            }
        }
        MessageState.OUTGOING_FAILED -> {
            val why = reason(reason)
            if (why.isEmpty()) "发送失败" else "发送失败（$why）"
        }
        MessageState.OUTGOING_FAILED_EMERGENCY_NUMBER -> "发送失败（紧急号码）"
        MessageState.OUTGOING_COMPLETE -> "已发送"
        MessageState.OUTGOING_DELIVERED -> "已送达"
        MessageState.OUTGOING_DRAFT -> "草稿"
        MessageState.INCOMING_COMPLETE -> "已接收"
        MessageState.INCOMING_YET_TO_MANUAL_DOWNLOAD -> "彩信待手动下载"
        MessageState.INCOMING_RETRYING_MANUAL_DOWNLOAD -> "彩信等待手动下载重试"
        MessageState.INCOMING_MANUAL_DOWNLOADING -> "彩信下载中…"
        MessageState.INCOMING_RETRYING_AUTO_DOWNLOAD -> "彩信等待自动重试"
        MessageState.INCOMING_AUTO_DOWNLOADING -> "彩信自动下载中…"
        MessageState.INCOMING_DOWNLOAD_FAILED -> "彩信下载失败"
        MessageState.INCOMING_EXPIRED_OR_NOT_AVAILABLE -> "彩信已过期或不可用"
    }

    fun message(msg: Message, now: Long = 0L, snapshot: PlatformSnapshot? = null): String = when {
        msg.isOutgoing && msg.state == MessageState.OUTGOING_YET_TO_SEND &&
            now > 0L && msg.nextAttemptAt > now ->
            "定时发送（约 ${((msg.nextAttemptAt - now) / 1000L).coerceAtLeast(1L)} 秒后）"
        msg.isOutgoing && msg.state == MessageState.OUTGOING_YET_TO_SEND && snapshot != null -> {
            val hint = waitHint(snapshot, msg.protocol, msg.routeSubId, msg.routeSimId)
            if (hint != null) "待发送（等待：$hint）" else "待发送"
        }
        msg.isOutgoing && msg.state == MessageState.OUTGOING_AWAITING_RETRY ->
            state(msg.state, msg.failureReason, msg.budgetUsed)
        msg.isOutgoing -> state(msg.state, msg.failureReason)
        !msg.read -> "未读"
        !msg.seen -> "已读（列表未展示）"
        else -> state(msg.state)
    }
}
