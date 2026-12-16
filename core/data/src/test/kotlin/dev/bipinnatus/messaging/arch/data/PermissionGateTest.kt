package dev.bipinnatus.messaging.arch.data

import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.queue.MmsDownloadEngine
import dev.bipinnatus.messaging.arch.data.queue.MmsDownloadRequest
import dev.bipinnatus.messaging.arch.data.queue.MmsDownloadResult
import dev.bipinnatus.messaging.arch.data.queue.MmsDownloadTransport
import dev.bipinnatus.messaging.arch.data.queue.QueueConfig
import dev.bipinnatus.messaging.arch.data.queue.QueueTrigger
import dev.bipinnatus.messaging.arch.data.queue.SendQueueEngine
import dev.bipinnatus.messaging.arch.data.queue.SmsSendRequest
import dev.bipinnatus.messaging.arch.data.queue.SmsTransport
import dev.bipinnatus.messaging.arch.data.queue.TelephonyGateway
import dev.bipinnatus.messaging.arch.data.queue.TransportResult
import dev.bipinnatus.messaging.arch.data.store.IncomingSms
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.data.store.ReadQueries
import dev.bipinnatus.messaging.arch.data.system.PendingInboundStore
import dev.bipinnatus.messaging.arch.data.system.SystemIngress
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.PermissionSnapshot
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.SimIdentity
import dev.bipinnatus.messaging.arch.model.SmsResultCodes
import kotlinx.coroutines.runBlocking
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
class PermissionGateTest {

    private lateinit var db: ValidationDatabase
    private lateinit var store: MessageStore
    private lateinit var queries: ReadQueries
    private var now = 1_000_000L
    private val clock = EngineClock { now }
    private var snapshot = PlatformSnapshot(activeSims = listOf(SimIdentity(0, "sim-A")))

    @Before
    fun setUp() {
        db = ValidationDatabase.inMemory(RuntimeEnvironment.getApplication())
        store = MessageStore(db)
        queries = ReadQueries(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private class OkTransport : SmsTransport {
        var calls = 0
        override suspend fun send(request: SmsSendRequest): TransportResult {
            calls++
            return TransportResult(listOf(SmsResultCodes.RESULT_OK))
        }
    }

    private class OkGateway : TelephonyGateway {
        override suspend fun updateSmsStatus(messageUri: String, state: MessageState, now: Long): Boolean = true
    }

    private object NoopTrigger : QueueTrigger {
        override fun pokeNow(subId: Int) = Unit
        override fun pokeAfter(delayMillis: Long, subId: Int) = Unit
    }

    @Test
    fun data_ingressDeniedWithoutReceivePermission() = runBlocking {
        val dir = java.io.File(RuntimeEnvironment.getApplication().cacheDir, "perm-spool-${System.nanoTime()}")
        try {
            val ingress = SystemIngress(store, PendingInboundStore(dir), clock)
            val deniedSnapshot = snapshot.copy(permissions = PermissionSnapshot(smsReceive = false))
            val locked = deniedSnapshot.copy(lockState = dev.bipinnatus.messaging.arch.model.LockState.LOCKED)
            assertTrue(
                ingress.receive(
                    IncomingSms(11, "+1", "denied", now, 0, "content://sms/perm-1"),
                    locked,
                ) is SystemIngress.Result.Denied,
            )
            assertTrue(
                ingress.receive(
                    IncomingSms(11, "+1", "denied", now, 0, "content://sms/perm-2"),
                    deniedSnapshot,
                ) is SystemIngress.Result.Denied,
            )
            assertEquals(0, ingress.pendingCount())
            assertTrue(queries.search("denied").isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun send_queueWaitsWithoutSendPermissionAndResumes() = runBlocking {
        val conv = store.ingestIncoming(
            IncomingSms(12, "+2", "seed", now, 0, "content://sms/perm-3"),
        ).conversationId
        val id = store.createOutgoing(conv, "hello", 0, "sim-A", now, recipient = "+2")!!
        val transport = OkTransport()
        val engine = SendQueueEngine(db, clock, { snapshot }, transport, OkGateway(), NoopTrigger, QueueConfig())
        snapshot = snapshot.copy(permissions = PermissionSnapshot(smsSend = false))
        engine.reconcile()
        assertEquals(0, transport.calls)
        assertEquals(MessageState.OUTGOING_YET_TO_SEND, queries.message(id)!!.state)
        assertEquals(0, queries.message(id)!!.budgetUsed)
        snapshot = snapshot.copy(permissions = PermissionSnapshot(smsSend = true))
        engine.reconcile()
        assertEquals(1, transport.calls)
        assertEquals(MessageState.OUTGOING_COMPLETE, queries.message(id)!!.state)
    }

    @Test
    fun mmsDownloadWaitsWithoutReceivePermissionAndResumes() = runBlocking {
        val id = store.createMmsPlaceholder(
            threadId = 13,
            sender = "+3",
            text = "mms",
            receivedAt = now,
            subId = 0,
            simId = "sim-A",
            mmsExpiry = null,
            autoDownload = true,
        )
        var calls = 0
        val transport = MmsDownloadTransport { _: MmsDownloadRequest ->
            calls++
            MmsDownloadResult()
        }
        val engine = MmsDownloadEngine(db, clock, { snapshot }, transport, trigger = NoopTrigger)
        snapshot = snapshot.copy(permissions = PermissionSnapshot(smsReceive = false))
        engine.reconcile()
        assertEquals(0, calls)
        assertEquals(MessageState.INCOMING_RETRYING_AUTO_DOWNLOAD, queries.message(id)!!.state)
        snapshot = snapshot.copy(permissions = PermissionSnapshot(smsReceive = true))
        engine.reconcile()
        assertEquals(1, calls)
        assertEquals(MessageState.INCOMING_COMPLETE, queries.message(id)!!.state)
    }
}
