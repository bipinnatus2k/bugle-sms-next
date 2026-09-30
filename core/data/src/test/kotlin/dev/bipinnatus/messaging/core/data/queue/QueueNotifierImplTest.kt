package dev.bipinnatus.messaging.core.data.queue

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import androidx.core.content.ContextCompat
import dev.bipinnatus.messaging.core.domain.QueueNotifier
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * QueueNotifierImpl 通知状态测试(phase-3 Y2;票面:通知状态转换——渠道化、仅 pending
 * 非空时显示)。引擎侧转换(SendQueueEngineTest)之外,这里锁实现侧的渠道形态与
 * 显示/撤除语义。ADR-0002 决定 4:低重要性、不可作功能开关(接口与引擎解耦)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QueueNotifierImplTest {

    private lateinit var context: Context
    private lateinit var notifier: QueueNotifier
    private lateinit var notificationManager: NotificationManager

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication() as Context
        // Robolectric 默认不授运行时权限;通知是状态展示,测试里显式授予以走 notify 路径。
        Shadows.shadowOf(context as android.app.Application).grantPermissions(
            Manifest.permission.POST_NOTIFICATIONS,
        )
        notifier = QueueNotifierImpl(context)
        notificationManager = context.getSystemService(NotificationManager::class.java)
    }

    @Test
    fun showQueueActive_createsLowImportanceChannel_andPostsOngoingNotification() = runBlocking {
        notifier.showQueueActive(3)

        val channel = notificationManager.getNotificationChannel(QueueNotifierImpl.CHANNEL_ID)
        assertNotNull(channel) // 渠道化
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance) // 温和 ii 版

        val active = notificationManager.activeNotifications
        assertEquals(1, active.size)
        assertEquals(QueueNotifierImpl.NOTIFICATION_ID, active[0].id)
        assertTrue(active[0].notification.flags and android.app.Notification.FLAG_ONGOING_EVENT != 0)
    }

    @Test
    fun clear_removesNotification_andZeroDepthStaysGone() = runBlocking {
        notifier.showQueueActive(1)
        assertEquals(1, notificationManager.activeNotifications.size)

        notifier.clear()
        assertEquals(0, notificationManager.activeNotifications.size)

        // 空深度误调 = clear 语义(引擎以刚观测的深度调用,误调安全)。
        notifier.showQueueActive(0)
        assertEquals(0, notificationManager.activeNotifications.size)
    }
}
