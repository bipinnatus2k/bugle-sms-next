package dev.bipinnatus.messaging.arch

import dev.bipinnatus.messaging.arch.data.notification.NotificationMessage
import dev.bipinnatus.messaging.arch.data.notification.RenderedNotification
import dev.bipinnatus.messaging.arch.platform.AndroidNotificationSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidNotificationSinkTest {

    @Test
    fun childAndSummaryUseExplicitGroupChannelsAndRedaction() {
        val sink = AndroidNotificationSink(RuntimeEnvironment.getApplication())
        val child = RenderedNotification(
            tag = "messages",
            id = 7,
            conversationId = 7L,
            title = "妈妈",
            lines = listOf("妈妈: 你好"),
            messages = listOf(NotificationMessage("妈妈", "你好", 1_000L)),
        )
        sink.post(child, alert = true)
        sink.post(
            RenderedNotification(tag = "messages", id = 0, title = "Messages", lines = listOf("1"), summary = true),
            alert = false,
        )

        val events = sink.debugEvents()
        assertEquals(2, events.size)
        assertEquals(AndroidNotificationSink.ALERT_CHANNEL_ID, events[0].channel)
        assertEquals(AndroidNotificationSink.MESSAGES_GROUP, events[0].group)
        assertFalse(events[0].summary)
        assertTrue(events[0].alert)
        assertEquals(AndroidNotificationSink.SILENT_CHANNEL_ID, events[1].channel)
        assertEquals(AndroidNotificationSink.MESSAGES_GROUP, events[1].group)
        assertTrue(events[1].summary)
        assertFalse(events[1].alert)
        assertEquals(2, sink.activeNotifications().size)

        // Redacted update switches to the silent channel and records the redaction.
        sink.post(
            child.copy(
                redacted = true,
                title = "新消息",
                lines = listOf("内容已隐藏"),
                messages = emptyList(),
            ),
            alert = false,
        )
        val redacted = sink.debugEvents().last()
        assertTrue(redacted.redacted)
        assertEquals(AndroidNotificationSink.SILENT_CHANNEL_ID, redacted.channel)
        assertEquals("新消息", redacted.title)

        sink.cancel("messages", 7)
        assertEquals(1, sink.activeNotifications().size)
        assertEquals("cancel", sink.debugEvents().last().action)
    }
}
