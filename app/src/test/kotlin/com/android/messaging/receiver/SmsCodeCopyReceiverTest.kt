package com.android.messaging.receiver

import android.app.NotificationManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.android.messaging.CharacterizationTestApplication
import com.android.messaging.R
import com.android.messaging.datamodel.MessagingNotifierImpl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * u9 T3:「复制验证码」动作载体的剪贴板/取消腿(通知动作的在场性由
 * MessagingNotifierImplTest 裁判;意图自包含——extra 携码,receiver 不回库)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = CharacterizationTestApplication::class)
class SmsCodeCopyReceiverTest {

    private fun context(): Context = RuntimeEnvironment.getApplication() as Context

    private fun postStubMessageNotification(id: Int) {
        NotificationManagerCompat.from(context()).notify(
            MessagingNotifierImpl.MESSAGES_TAG,
            id,
            NotificationCompat.Builder(
                context(),
                MessagingNotifierImpl.MESSAGES_CHANNEL_ID,
            )
                .setSmallIcon(R.drawable.ic_sms_light)
                .setContentTitle("stub")
                .build(),
        )
    }

    private fun copyIntent(code: String?, conversationId: String?): Intent =
        Intent(context(), SmsCodeCopyReceiver::class.java).apply {
            setAction(SmsCodeCopyReceiver.ACTION_COPY_SMS_CODE)
            code?.let { putExtra(SmsCodeCopyReceiver.EXTRA_CODE, it) }
            conversationId?.let { putExtra(SmsCodeCopyReceiver.EXTRA_CONVERSATION_ID, it) }
        }

    @Test
    fun copiesCodeToClipboard_andCancelsItsNotification() {
        val context = context()
        postStubMessageNotification(97)

        SmsCodeCopyReceiver().onReceive(context, copyIntent(code = "135790", conversationId = "97"))

        val clipboard = context.getSystemService(ClipboardManager::class.java)
        assertEquals("135790", clipboard?.primaryClip?.getItemAt(0)?.text.toString())
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertTrue(
            "码已取,原通知取消(残余 = ${manager.activeNotifications.map { it.tag }})",
            manager.activeNotifications.none { it.tag == MessagingNotifierImpl.MESSAGES_TAG },
        )
    }

    @Test
    fun missingCodeExtra_leavesClipboardAndNotificationsUntouched() {
        val context = context()
        postStubMessageNotification(98)

        SmsCodeCopyReceiver().onReceive(context, copyIntent(code = null, conversationId = "98"))

        val clipboard = context.getSystemService(ClipboardManager::class.java)
        assertNull(clipboard?.primaryClip)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertTrue(manager.activeNotifications.any { it.id == 98 })
    }
}
