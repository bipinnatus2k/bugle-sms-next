package dev.bipinnatus.messaging.core.data.queue

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.bipinnatus.messaging.core.domain.QueueNotifier

/**
 * [QueueNotifier] 的 NotificationChannel 实现(phase-3 Y2,ADR-0002 决定 4):低重要性
 * 渠道 + pending 非空显示 / 空即撤。
 *
 * **不可关闭开关的语义([QueueNotifier] KDoc + 用户决策,ADR-0002 决定 4 原文)**:
 * 本类只做"队列状态的状态展示",不承载任何功能开关——引擎([SendQueueEngine])不读
 * 通知/渠道状态,用户在系统设置里关闭本渠道**不改变收发行为**;UI 层(Y3+ 票)负责在
 * 渠道被关闭时引导用户改用"静默/最小化"。渠道以 IMPORTANCE_LOW 创建:不发声、不弹
 * 横幅,常驻但不打扰。
 *
 * 文案/图标为字面量占位(本模块无 res;归 Y3 接线票统一挪到资源并接 ADR-0002 的
 * "静默/最小化"提示路径)。
 */
class QueueNotifierImpl(private val context: Context) : QueueNotifier {

    private val appContext: Context = context.applicationContext
    private val manager: NotificationManagerCompat = NotificationManagerCompat.from(appContext)

    override suspend fun showQueueActive(depth: Int) {
        if (depth <= 0) {
            // 引擎以刚观测到的深度调用;空深度误调安全等价 clear(队列 KDoc)。
            clear()
            return
        }
        ensureChannel()
        // Robolectric 与生产均可能未授 POST_NOTIFICATIONS(API 33+ 运行时权限):通知是
        // 状态展示而非功能路径,缺权限静默跳过(引擎行为不受影响——不可关闭开关语义)。
        if (!canNotify()) return
        manager.notify(NOTIFICATION_ID, buildQueueNotification(depth))
    }

    override suspend fun clear() {
        if (!canNotify()) return
        manager.cancel(NOTIFICATION_ID)
    }

    private fun canNotify(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun ensureChannel() {
        // 幂等:已存在同 id 渠道时系统忽略(importance 等设置以首次为准)。
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_LOW, // 温和 ii 版:低重要性,不发声不弹横幅
            ).apply {
                description = CHANNEL_DESCRIPTION
                setShowBadge(false)
            },
        )
    }

    private fun buildQueueNotification(depth: Int): Notification =
        NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat) // 占位图标,归 Y3 换品牌资源
            .setContentTitle(NOTIFICATION_TITLE)
            .setContentText(NOTIFICATION_TEXT_PREFIX + depth)
            .setOngoing(true) // 常驻:队列清空前不可滑除(状态真实投影)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

    companion object {
        /** 队列通知与 FGS 前台通知共用渠道(FGS 必须伴随可见通知,见 SendWindowService)。 */
        const val CHANNEL_ID: String = "queue_active"

        const val CHANNEL_NAME: String = "正在发送的消息"
        const val CHANNEL_DESCRIPTION: String = "消息队列进行中时显示,队列清空即消失"

        /** 队列常驻通知 id(引擎侧)。 */
        const val NOTIFICATION_ID: Int = 2001

        /** FGS 窗口通知 id(与队列通知同渠道;shortService/dataSync 的伴随通知)。 */
        const val FGS_NOTIFICATION_ID: Int = 2002

        const val NOTIFICATION_TITLE: String = "消息"
        const val NOTIFICATION_TEXT_PREFIX: String = "还有 "

        /**
         * [SendWindowService] 的伴随通知(FGS startForeground 必需;shortService 通知
         * 不可由用户撤销,系统窗口期内的合法占用)。
         */
        internal fun buildForegroundNotification(context: Context): Notification {
            NotificationManagerCompat.from(context).createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW,
                ),
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle(NOTIFICATION_TITLE)
                .setContentText(NOTIFICATION_TEXT_PREFIX + "…")
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .build()
        }
    }
}
