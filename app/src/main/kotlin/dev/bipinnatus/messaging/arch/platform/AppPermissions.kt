package dev.bipinnatus.messaging.arch.platform

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** Runtime permission helpers for the validation app (POST_NOTIFICATIONS on API 33+). */
object AppPermissions {
    fun requiresNotificationRuntimePermission(): Boolean = Build.VERSION.SDK_INT >= 33

    fun hasNotificationPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    fun notificationsAvailable(context: Context): Boolean {
        if (!hasNotificationPermission(context)) return false
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!manager.areNotificationsEnabled()) return false
        val alert = manager.getNotificationChannel(AndroidNotificationSink.ALERT_CHANNEL_ID)?.importance
        val silent = manager.getNotificationChannel(AndroidNotificationSink.SILENT_CHANNEL_ID)?.importance
        val alertBlocked = alert == NotificationManager.IMPORTANCE_NONE
        val silentBlocked = silent == NotificationManager.IMPORTANCE_NONE
        return !(alertBlocked && silentBlocked)
    }
}
