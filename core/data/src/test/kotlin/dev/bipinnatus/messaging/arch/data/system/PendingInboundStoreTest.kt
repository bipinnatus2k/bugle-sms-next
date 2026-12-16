package dev.bipinnatus.messaging.arch.data.system

import java.io.File
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PendingInboundStoreTest {

    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = File(
            RuntimeEnvironment.getApplication().filesDir,
            "pending-store-" + UUID.randomUUID(),
        )
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun storeRoundTripsFieldsAndOrdersByReceivedAtThenId() {
        val store = PendingInboundStore(File(dir, "nested/spool"))
        val eventB = PendingInbound(
            id = "b",
            threadId = 1,
            sender = "+1",
            body = "line1\nline2|tab\t",
            receivedAt = 200L,
            subId = 2,
            uri = "content://sms/2",
        )
        val eventA = PendingInbound(
            id = "a",
            threadId = 2,
            sender = "+2",
            body = "same-time",
            receivedAt = 200L,
            subId = 3,
            uri = "content://sms/3",
        )
        val eventC = PendingInbound(
            id = "c",
            threadId = 3,
            sender = "+3",
            body = "earlier",
            receivedAt = 100L,
            subId = 4,
            uri = "content://sms/4",
        )

        store.append(eventB)
        store.append(eventA)
        store.append(eventC)

        val events = store.list()
        assertEquals(listOf("c", "a", "b"), events.map { it.id })
        assertEquals(eventB, events[2])
        assertEquals(3, store.count())

        store.remove("a")
        assertEquals(listOf("c", "b"), store.list().map { it.id })

        store.clear()
        assertEquals(0, store.count())
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun corruptFilesAreSkippedAndDoNotBreakValidEvents() {
        val store = PendingInboundStore(dir)
        store.append(PendingInbound("ok", 1, "+1", "body", 10L, 0, "content://sms/1"))
        File(dir, "garbage.evt").writeText("not a spool record")
        File(dir, "corrupt.evt").writeText("1\n!!!notbase64")
        File(dir, "ignored.txt").writeText("not an event")

        val events = store.list()

        assertEquals(1, events.size)
        assertEquals("ok", events[0].id)
    }

    @Test
    fun appendWithSameIdReplacesExistingEvent() {
        val store = PendingInboundStore(dir)
        val original = PendingInbound("same", 1, "+1", "v1", 10L, 0, "content://sms/1")
        store.append(original)
        store.append(original.copy(body = "v2"))

        val events = store.list()

        assertEquals(1, events.size)
        assertEquals("v2", events[0].body)
    }
}
