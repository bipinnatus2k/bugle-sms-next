package dev.bipinnatus.messaging.arch.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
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
 * rendering: one independent notification per conversation/error using
 * Notification.MessagingStyle, private visibility with a redacted public version, content
 * intent into the conversation, and notification actions for quick reply / mark-read /
 * dismiss. No app-level group summary is posted: swiping one conversation notification
 * dismisses only that conversation (system-level auto grouping is left to the OS and is
 * identifiable in diagnostics because app group is null).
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
        val channelId = if (alert) ALERT_CHANNEL_ID else SILENT_CHANNEL_ID
        val builder = Notification.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setAutoCancel(true)
            .setOnlyAlertOnce(!alert)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setShowWhen(true)
            .setWhen(now)

        val title = if (notification.redacted) "新消息" else notification.title
        val lines = notification.lines
        if (notification.conversationId != null) {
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
                    .setPublicVersion(redactedPublicVersion(channelId, intent))
                builder.addAction(replyAction(notification))
                builder.addAction(markReadAction(notification))
            }
            val dismissIntent = Intent(context, DismissReceiver::class.java)
                .setAction(DismissReceiver.ACTION_DISMISS)
                .setData(Uri.parse("dev.bipinnatus.messaging.arch://dismiss/${notification.conversationId}"))
                .putExtra(DismissReceiver.EXTRA_CONVERSATION_ID, notification.conversationId ?: -1L)
            builder.setDeleteIntent(
                PendingIntent.getBroadcast(
                    context,
                    notification.id,
                    dismissIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        } else {
            // Failure/error notification (no conversation target, no actions).
            builder
                .setContentTitle(notification.title)
                .setContentText(lines.joinToString("\n"))
                .setStyle(Notification.BigTextStyle().bigText(lines.joinToString("\n")))
                .setContentIntent(openAppIntent())
        }

        try {
            manager.notify(notification.tag, notification.id, builder.build())
            active.add(notification.tag to notification.id)
            synchronized(lock) {
                activeInfo[notification.tag to notification.id] = ActiveNotificationInfo(
                    tag = notification.tag,
                    id = notification.id,
                    channel = channelId,
                    group = null,
                    summary = false,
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
                    group = null,
                    summary = false,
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
                    group = null,
                    summary = false,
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
            .setData(Uri.parse("dev.bipinnatus.messaging.arch://open"))
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            OPEN_APP_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun openConversationIntent(notification: RenderedNotification): PendingIntent {
        val conversationId = notification.conversationId
        val intent = Intent(context, MainActivity::class.java)
            .setAction(MainActivity.ACTION_OPEN_CONVERSATION)
            .setData(Uri.parse("dev.bipinnatus.messaging.arch://conversation/$conversationId"))
            .putExtra(MainActivity.EXTRA_CONVERSATION_ID, conversationId ?: -1L)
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
        contentIntent: PendingIntent,
    ): Notification {
        return Notification.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle("新消息")
            .setContentText("内容已隐藏")
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()
    }

    private fun replyAction(notification: RenderedNotification): Notification.Action {
        val conversationId = notification.conversationId
        val remoteInput = RemoteInput.Builder(ReplyReceiver.KEY_REPLY_TEXT)
            .setLabel("回复")
            .build()
        val intent = Intent(context, ReplyReceiver::class.java)
            .setAction(ReplyReceiver.ACTION_REPLY)
            .setData(Uri.parse("dev.bipinnatus.messaging.arch://reply/$conversationId"))
            .putExtra(ReplyReceiver.EXTRA_CONVERSATION_ID, conversationId ?: -1L)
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
        val conversationId = notification.conversationId
        val intent = Intent(context, MarkReadReceiver::class.java)
            .setAction(MarkReadReceiver.ACTION_MARK_READ)
            .setData(Uri.parse("dev.bipinnatus.messaging.arch://markread/$conversationId"))
            .putExtra(MarkReadReceiver.EXTRA_CONVERSATION_ID, conversationId ?: -1L)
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
                group = null,
                summary = false,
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
                group = null,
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
        private const val MAX_EVENTS = 80
        private const val OPEN_APP_REQUEST_CODE = 10_000
    }
}
