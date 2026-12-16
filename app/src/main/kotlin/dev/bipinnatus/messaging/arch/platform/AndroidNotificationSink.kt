package dev.bipinnatus.messaging.arch.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.bipinnatus.messaging.arch.MainActivity
import dev.bipinnatus.messaging.arch.data.notification.NotificationSink
import dev.bipinnatus.messaging.arch.data.notification.RenderedNotification
import java.util.Collections

/** Minimal platform adapter implementing the NotificationSink contract. */
class AndroidNotificationSink(private val context: Context) : NotificationSink {

    private val manager: NotificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val active: MutableSet<Pair<String, Int>> =
        Collections.synchronizedSet(HashSet())

    init {
        ensureChannels()
    }

    private fun ensureChannels() {
        manager.createNotificationChannel(
            NotificationChannel(ALERT_CHANNEL_ID, "Message alerts", NotificationManager.IMPORTANCE_HIGH),
        )
        manager.createNotificationChannel(
            NotificationChannel(SILENT_CHANNEL_ID, "Silent updates", NotificationManager.IMPORTANCE_LOW)
                .apply { setSound(null, null) },
        )
    }

    override fun post(notification: RenderedNotification, alert: Boolean) {
        val channelId = if (alert) ALERT_CHANNEL_ID else SILENT_CHANNEL_ID
        val builder = Notification.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(notification.title)
            .setStyle(Notification.BigTextStyle().bigText(notification.lines.joinToString("\n")))
            .setAutoCancel(true)
            .setOnlyAlertOnce(!alert)
        val contentIntent = PendingIntent.getActivity(
            context,
            notification.id,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        builder.setContentIntent(contentIntent)
        if (!notification.summary && notification.conversationId != null) {
            val dismissIntent = Intent(context, DismissReceiver::class.java)
                .setAction(DismissReceiver.ACTION_DISMISS)
                .putExtra(DismissReceiver.EXTRA_CONVERSATION_ID, notification.conversationId)
            val deletePendingIntent = PendingIntent.getBroadcast(
                context,
                notification.id,
                dismissIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setDeleteIntent(deletePendingIntent)
        }
        try {
            manager.notify(notification.tag, notification.id, builder.build())
            active.add(notification.tag to notification.id)
        } catch (_: SecurityException) {
            // Permission revoked after the isEnabled() check: drop this post; the publisher's
            // write-ahead ledger already marked it alerted, so a later reconcile stays silent.
        }
    }

    override fun cancel(tag: String, id: Int) {
        manager.cancel(tag, id)
        active.remove(tag to id)
    }

    override fun activeKeys(): Set<Pair<String, Int>> = active.toSet()

    override fun isEnabled(): Boolean = AppPermissions.notificationsAvailable(context)

    /** Simulates the system clearing the shade on reboot for the app diagnostics screen. */
    fun clearAllForSimulation() {
        manager.cancelAll()
        synchronized(active) { active.clear() }
    }

    companion object {
        const val ALERT_CHANNEL_ID = "arch_alerts"
        const val SILENT_CHANNEL_ID = "arch_silent"
    }
}
