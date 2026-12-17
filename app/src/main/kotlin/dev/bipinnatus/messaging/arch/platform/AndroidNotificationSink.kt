package dev.bipinnatus.messaging.arch.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import dev.bipinnatus.messaging.arch.MainActivity
import dev.bipinnatus.messaging.arch.data.notification.NotificationMessage
import dev.bipinnatus.messaging.arch.data.notification.NotificationSink
import dev.bipinnatus.messaging.arch.data.notification.RenderedNotification
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong

/** Diagnostics event recorded for every real notification post/cancel/clear. */
data class NotificationDebugEvent(
    val at: Long,
    val action: String,
    val tag: String?,
    val id: Int,
    val channel: String?,
    val group: String?,
    val summary: Boolean,
    val alert: Boolean,
    val title: String,
    val lines: List<String>,
    val redacted: Boolean,
    val note: String? = null,
)

data class ActiveNotificationInfo(
    val tag: String?,
    val id: Int,
    val channel: String,
    val group: String?,
    val summary: Boolean,
    val title: String,
    val lines: List<String>,
    val redacted: Boolean,
    val alert: Boolean,
)

/**
 * Platform adapter implementing the NotificationSink contract with Android-conventional
 * rendering: one notification per conversation using Notification.MessagingStyle, explicit
 * group + group summary (so grouping is deterministic and not left to auto-bundling),
 * private visibility with a redacted public version, content intent into the conversation,
 * and notification actions for quick reply / mark-read / dismiss.
 */
class AndroidNotificationSink(private val context: Context) : NotificationSink {

    private val manager: NotificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val active: MutableSet<Pair<String, Int>> =
        Collections.synchronizedSet(HashSet())
    private val lock = Any()
    private val activeInfo = LinkedHashMap<Pair<String, Int>, ActiveNotificationInfo>()
    private val events = ArrayDeque<NotificationDebugEvent>()
    private val eventCounter = AtomicLong(0)

    init {
        ensureChannels()
    }

    private fun ensureChannels() {
        manager.createNotificationChannel(
            NotificationChannel(ALERT_CHANNEL_ID, "消息提醒（响铃）", NotificationManager.IMPORTANCE_HIGH)
                .apply {
                    description = "新消息到达时响铃/振动提示"
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                    enableVibration(true)
                },
        )
        manager.createNotificationChannel(
            NotificationChannel(SILENT_CHANNEL_ID, "静默更新（仅显示）", NotificationManager.IMPORTANCE_LOW)
                .apply {
                    description = "静默展示存在/内容更新，不响铃"
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                    setSound(null, null)
                    enableVibration(false)
                },
        )
    }

    override fun post(notification: RenderedNotification, alert: Boolean) {
        val now = System.currentTimeMillis()
        val channelId = if (alert && !notification.summary) ALERT_CHANNEL_ID else SILENT_CHANNEL_ID
        val group = if (notification.summary || notification.conversationId != null) MESSAGES_GROUP else null
        val builder = Notification.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setAutoCancel(!notification.summary)
            .setOnlyAlertOnce(!alert || notification.summary)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setShowWhen(true)
            .setWhen(now)
        if (group != null) {
            builder.setGroup(group)
            builder.setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
        }

        val title: String
        val lines: List<String>
        if (notification.summary) {
            val count = notification.lines.firstOrNull()?.toIntOrNull() ?: 0
            title = "消息"
            lines = listOf("$count 个未读会话")
            builder
                .setContentTitle(title)
                .setContentText("$count 个未读会话")
                .setStyle(
                    Notification.InboxStyle()
                        .setBigContentTitle(title)
                        .setSummaryText("$count 个未读会话")
                        .addLine("点击查看全部未读会话"),
                )
                .setGroupSummary(true)
                .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
                .setAutoCancel(false)
                .setOnlyAlertOnce(true)
                .setContentIntent(openAppIntent())
        } else {
            title = notification.title
            lines = notification.lines
            val intent = openConversationIntent(notification)
            builder.setContentIntent(intent)
            builder.setNumber(notification.messageIds.size.takeIf { it > 0 } ?: lines.size)
            if (notification.redacted) {
                builder
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .setContentTitle("新消息")
                    .setContentText("内容已隐藏")
                    .setStyle(Notification.BigTextStyle().bigText("内容已隐藏"))
            } else {
                builder
                    .setContentTitle(title)
                    .setContentText(lines.lastOrNull() ?: "")
                    .setStyle(messagingStyle(notification, now))
                    .setPublicVersion(redactedPublicVersion(channelId, notification, group, intent))
                if (notification.conversationId != null) {
                    builder.addAction(replyAction(notification))
                    builder.addAction(markReadAction(notification))
                }
            }
            if (notification.conversationId != null) {
                val dismissIntent = Intent(context, DismissReceiver::class.java)
                    .setAction(DismissReceiver.ACTION_DISMISS)
                    .putExtra(DismissReceiver.EXTRA_CONVERSATION_ID, notification.conversationId)
                builder.setDeleteIntent(
                    PendingIntent.getBroadcast(
                        context,
                        notification.id,
                        dismissIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
            }
        }
        if (notification.summary) {
            val dismissAllIntent = Intent(context, DismissReceiver::class.java)
                .setAction(DismissReceiver.ACTION_DISMISS)
                .putExtra(DismissReceiver.EXTRA_CONVERSATION_ID, DismissReceiver.ALL_CONVERSATIONS)
            builder.setDeleteIntent(
                PendingIntent.getBroadcast(
                    context,
                    SUMMARY_DISMISS_REQUEST_CODE,
                    dismissAllIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }

        try {
            manager.notify(notification.tag, notification.id, builder.build())
            active.add(notification.tag to notification.id)
            synchronized(lock) {
                activeInfo[notification.tag to notification.id] = ActiveNotificationInfo(
                    tag = notification.tag,
                    id = notification.id,
                    channel = channelId,
                    group = group,
                    summary = notification.summary,
                    title = title,
                    lines = lines,
                    redacted = notification.redacted,
                    alert = alert,
                )
            }
            record(
                NotificationDebugEvent(
                    at = now,
                    action = "post",
                    tag = notification.tag,
                    id = notification.id,
                    channel = channelId,
                    group = group,
                    summary = notification.summary,
                    alert = alert,
                    title = title,
                    lines = lines,
                    redacted = notification.redacted,
                ),
            )
        } catch (e: SecurityException) {
            record(
                NotificationDebugEvent(
                    at = now,
                    action = "post-failed",
                    tag = notification.tag,
                    id = notification.id,
                    channel = channelId,
                    group = group,
                    summary = notification.summary,
                    alert = alert,
                    title = title,
                    lines = lines,
                    redacted = notification.redacted,
                    note = "SecurityException: 通知权限可能被撤销",
                ),
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun messagingStyle(notification: RenderedNotification, now: Long): Notification.MessagingStyle {
        val style = Notification.MessagingStyle("我")
        style.conversationTitle = notification.title
        val messages = notification.messages.ifEmpty {
            notification.lines.map { line ->
                val idx = line.indexOf(": ")
                if (idx > 0) {
                    NotificationMessage(line.substring(0, idx), line.substring(idx + 2), now)
                } else {
                    NotificationMessage(null, line, now)
                }
            }
        }
        for (message in messages) {
            val sender = message.sender?.takeIf { it.isNotBlank() }
                ?: notification.title.ifBlank { "消息" }
            style.addMessage(message.text, message.timestamp.takeIf { it > 0 } ?: now, sender)
        }
        return style
    }

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            OPEN_APP_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun openConversationIntent(notification: RenderedNotification): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(MainActivity.ACTION_OPEN_CONVERSATION)
            .putExtra(MainActivity.EXTRA_CONVERSATION_ID, notification.conversationId)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            notification.id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun redactedPublicVersion(
        channelId: String,
        notification: RenderedNotification,
        group: String?,
        contentIntent: PendingIntent,
    ): Notification {
        val builder = Notification.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle("新消息")
            .setContentText("内容已隐藏")
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
        if (group != null) {
            builder.setGroup(group)
            builder.setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
        }
        return builder.build()
    }

    private fun replyAction(notification: RenderedNotification): Notification.Action {
        val remoteInput = RemoteInput.Builder(ReplyReceiver.KEY_REPLY_TEXT)
            .setLabel("回复")
            .build()
        val intent = Intent(context, ReplyReceiver::class.java)
            .setAction(ReplyReceiver.ACTION_REPLY)
            .putExtra(ReplyReceiver.EXTRA_CONVERSATION_ID, notification.conversationId)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag()
        val pending = PendingIntent.getBroadcast(context, notification.id, intent, flags)
        return Notification.Action.Builder(
            Icon.createWithResource(context, android.R.drawable.ic_menu_send),
            "回复",
            pending,
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(true)
            .build()
    }

    private fun markReadAction(notification: RenderedNotification): Notification.Action {
        val intent = Intent(context, MarkReadReceiver::class.java)
            .setAction(MarkReadReceiver.ACTION_MARK_READ)
            .putExtra(MarkReadReceiver.EXTRA_CONVERSATION_ID, notification.conversationId)
        val pending = PendingIntent.getBroadcast(
            context,
            notification.id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Action.Builder(
            Icon.createWithResource(context, android.R.drawable.ic_menu_agenda),
            "标记已读",
            pending,
        ).build()
    }

    private fun mutableFlag(): Int =
        if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0

    private fun record(event: NotificationDebugEvent) {
        synchronized(lock) {
            eventCounter.incrementAndGet()
            events.addLast(event)
            while (events.size > MAX_EVENTS) events.removeFirst()
        }
    }

    fun debugEvents(): List<NotificationDebugEvent> = synchronized(lock) { events.toList() }

    fun activeNotifications(): List<ActiveNotificationInfo> = synchronized(lock) {
        activeInfo.values.toList()
    }

    fun channelReport(): String {
        val alert = manager.getNotificationChannel(ALERT_CHANNEL_ID)
        val silent = manager.getNotificationChannel(SILENT_CHANNEL_ID)
        fun describe(id: String, channel: NotificationChannel?): String =
            if (channel == null) "$id=未创建"
            else "$id=${channel.name} importance=${channel.importance} 被禁=${channel.importance == NotificationManager.IMPORTANCE_NONE}"
        return "${describe(ALERT_CHANNEL_ID, alert)}；${describe(SILENT_CHANNEL_ID, silent)}"
    }

    override fun cancel(tag: String, id: Int) {
        manager.cancel(tag, id)
        active.remove(tag to id)
        val info = synchronized(lock) { activeInfo.remove(tag to id) }
        record(
            NotificationDebugEvent(
                at = System.currentTimeMillis(),
                action = "cancel",
                tag = tag,
                id = id,
                channel = info?.channel,
                group = info?.group,
                summary = info?.summary ?: false,
                alert = false,
                title = info?.title ?: "",
                lines = info?.lines ?: emptyList(),
                redacted = info?.redacted ?: false,
            ),
        )
    }

    override fun activeKeys(): Set<Pair<String, Int>> = active.toSet()

    override fun isEnabled(): Boolean = AppPermissions.notificationsAvailable(context)

    /** Simulates the system clearing the shade on reboot for the app diagnostics screen. */
    fun clearAllForSimulation() {
        manager.cancelAll()
        synchronized(active) { active.clear() }
        synchronized(lock) { activeInfo.clear() }
        record(
            NotificationDebugEvent(
                at = System.currentTimeMillis(),
                action = "clearAll",
                tag = null,
                id = -1,
                channel = null,
                group = MESSAGES_GROUP,
                summary = false,
                alert = false,
                title = "",
                lines = emptyList(),
                redacted = false,
                note = "模拟系统清空通知栏",
            ),
        )
    }

    companion object {
        const val ALERT_CHANNEL_ID = "arch_alerts"
        const val SILENT_CHANNEL_ID = "arch_silent"
        const val MESSAGES_GROUP = "dev.bipinnatus.messaging.arch.MESSAGES"
        private const val MAX_EVENTS = 80
        private const val OPEN_APP_REQUEST_CODE = 10_000
        private const val SUMMARY_DISMISS_REQUEST_CODE = 10_001
    }
}
