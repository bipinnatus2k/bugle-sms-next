package dev.bipinnatus.messaging.arch.data.system

import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.store.IncomingSms
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.LockState
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.UserRole
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SystemIngressTest {

    private lateinit var db: ValidationDatabase
    private lateinit var store: MessageStore
    private lateinit var spoolDir: File
    private lateinit var spool: PendingInboundStore
    private lateinit var ingress: SystemIngress

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        db = ValidationDatabase.inMemory(app)
        store = MessageStore(db)
        spoolDir = File(app.filesDir, "spool-" + UUID.randomUUID())
        spool = PendingInboundStore(spoolDir)
        ingress = SystemIngress(store, spool, SystemIngressTestClock())
    }

    @After
    fun tearDown() {
        db.close()
        spoolDir.deleteRecursively()
    }

    private fun incoming(
        uri: String = "content://sms/42",
        body: String = "hello",
        receivedAt: Long = 1_000L,
        threadId: Long = 7L,
    ): IncomingSms = IncomingSms(
        threadId = threadId,
        sender = "+15551234",
        body = body,
        receivedAt = receivedAt,
        subId = 1,
        uri = uri,
    )

    private fun rowCount(table: String): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { cursor ->
            cursor.moveToFirst()
            cursor.getInt(0)
        }

    @Test
    fun sys1_lockedSpoolsThenUnlockImportsIdempotently() = runBlocking {
        val locked = PlatformSnapshot(lockState = LockState.LOCKED)
        val unlocked = PlatformSnapshot()
        val message = incoming(uri = "content://sms/42", body = "while locked", receivedAt = 1_234L)

        val lockedResult = ingress.receive(message, locked)

        assertEquals(SystemIngress.Result.Spooled, lockedResult)
        assertEquals(1, ingress.pendingCount())
        assertEquals(0, rowCount("messages"))
        assertEquals(0, rowCount("conversations"))
        assertNull(db.messageDao().findByUri("content://sms/42"))

        assertEquals(0, ingress.reconcileUnlock(locked))
        assertEquals(1, ingress.pendingCount())
        assertEquals(0, rowCount("messages"))

        val imported = ingress.reconcileUnlock(unlocked)

        assertEquals(1, imported)
        assertEquals(0, ingress.pendingCount())
        assertEquals(1, rowCount("messages"))
        val entity = db.messageDao().findByUri("content://sms/42")
        assertNotNull(entity)
        val stored = entity!!
        assertEquals(1, stored.suppressAlert)
        assertEquals(100, stored.status)
        assertEquals(1_234L, stored.receivedTimestamp)
        assertEquals("+15551234", stored.sender)
        assertEquals(1, stored.selfSubId)
        assertEquals("while locked", db.messageDao().partsForMessage(stored.id).single().text)
        assertNotNull(db.conversationDao().findByThreadId(7L))

        assertEquals(0, ingress.reconcileUnlock(unlocked))
        assertEquals(1, rowCount("messages"))
        assertEquals(1, rowCount("parts"))
    }

    @Test
    fun sys1_reconcileReplaySkipsExistingUriAndRemovesEvent() = runBlocking {
        val existing = store.ingestIncoming(
            IncomingSms(
                threadId = 7L,
                sender = "+15551234",
                body = "original",
                receivedAt = 1_000L,
                subId = 1,
                uri = "content://sms/77",
            ),
        )
        assertTrue(existing.inserted)
        spool.append(
            PendingInbound(
                id = "replayed-event",
                threadId = 7L,
                sender = "+15551234",
                body = "replayed body",
                receivedAt = 1_000L,
                subId = 1,
                uri = "content://sms/77",
            ),
        )

        val processed = ingress.reconcileUnlock(PlatformSnapshot())

        assertEquals(1, processed)
        assertEquals(0, ingress.pendingCount())
        assertEquals(1, rowCount("messages"))
        assertEquals(1, rowCount("parts"))
        val entity = db.messageDao().findByUri("content://sms/77")!!
        assertEquals(existing.messageId, entity.id)
        assertEquals(0, entity.suppressAlert)
        assertEquals("original", db.messageDao().partsForMessage(entity.id).single().text)
    }

    @Test
    fun sys1_secondaryUserIsNotifyOnly() = runBlocking {
        val secondary = PlatformSnapshot(userRole = UserRole.SECONDARY)

        val result = ingress.receive(incoming(uri = "content://sms/88"), secondary)

        assertEquals(SystemIngress.Result.NotifyOnly, result)
        assertEquals(0, ingress.pendingCount())
        assertEquals(0, rowCount("messages"))
        assertEquals(0, rowCount("conversations"))

        val secondaryLocked = PlatformSnapshot(
            userRole = UserRole.SECONDARY,
            lockState = LockState.LOCKED,
        )
        assertEquals(
            SystemIngress.Result.NotifyOnly,
            ingress.receive(incoming(uri = "content://sms/89"), secondaryLocked),
        )
        assertEquals(0, ingress.pendingCount())
        assertEquals(0, ingress.reconcileUnlock(secondary))
    }

    @Test
    fun sys1_unlockedPrimaryStoresDirectly() = runBlocking {
        val message = incoming(uri = "content://sms/55", body = "live body", receivedAt = 2_000L)

        val result = ingress.receive(message, PlatformSnapshot())

        assertTrue(result is SystemIngress.Result.Stored)
        val stored = result as SystemIngress.Result.Stored
        assertTrue(stored.inserted)
        val entity = db.messageDao().findById(stored.messageId)
        assertNotNull(entity)
        assertEquals("content://sms/55", entity!!.smsMessageUri)
        assertEquals(stored.conversationId, entity.conversationId)
        assertEquals(0, entity.suppressAlert)
        assertEquals("live body", db.messageDao().partsForMessage(entity.id).single().text)
        assertEquals(0, ingress.pendingCount())
    }
}

private class SystemIngressTestClock(var now: Long = 10_000L) : EngineClock {
    override fun nowMillis(): Long = now
}
