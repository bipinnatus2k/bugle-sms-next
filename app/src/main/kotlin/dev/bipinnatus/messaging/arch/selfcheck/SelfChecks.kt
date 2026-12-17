package dev.bipinnatus.messaging.arch.selfcheck

import android.content.Context
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.notification.NotificationPublisher
import dev.bipinnatus.messaging.arch.data.notification.NotificationSink
import dev.bipinnatus.messaging.arch.data.notification.RenderedNotification
import dev.bipinnatus.messaging.arch.data.queue.QueueConfig
import dev.bipinnatus.messaging.arch.data.queue.QueueTrigger
import dev.bipinnatus.messaging.arch.data.queue.SendQueueEngine
import dev.bipinnatus.messaging.arch.data.queue.SmsSendRequest
import dev.bipinnatus.messaging.arch.data.queue.SmsTransport
import dev.bipinnatus.messaging.arch.data.queue.TelephonyGateway
import dev.bipinnatus.messaging.arch.data.queue.TransportResult
import dev.bipinnatus.messaging.arch.data.scenario.ScenarioCatalog
import dev.bipinnatus.messaging.arch.data.scenario.ScenarioRunner
import dev.bipinnatus.messaging.arch.data.store.IncomingSms
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.data.store.ReadQueries
import dev.bipinnatus.messaging.arch.data.sync.ProviderSmsRow
import dev.bipinnatus.messaging.arch.data.sync.SyncEngine
import dev.bipinnatus.messaging.arch.data.sync.TelephonyProviderSource
import dev.bipinnatus.messaging.arch.data.system.PendingInboundStore
import dev.bipinnatus.messaging.arch.data.system.SystemIngress
import dev.bipinnatus.messaging.arch.data.trace.ReplayHarness
import dev.bipinnatus.messaging.arch.data.trace.ScenarioEnvironment
import dev.bipinnatus.messaging.arch.data.trace.TraceAction
import dev.bipinnatus.messaging.arch.data.trace.TraceJournal
import dev.bipinnatus.messaging.arch.data.trace.TraceRunner
import dev.bipinnatus.messaging.arch.model.EngineClock
import dev.bipinnatus.messaging.arch.model.InboundDecoder
import dev.bipinnatus.messaging.arch.model.LockState
import dev.bipinnatus.messaging.arch.model.MessageProtocol
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.PermissionSnapshot
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.SimIdentity
import dev.bipinnatus.messaging.arch.model.SmsResultCodes
import dev.bipinnatus.messaging.arch.model.SmsRole
import dev.bipinnatus.messaging.arch.model.UserRole
import java.io.File
import java.nio.charset.Charset
import java.util.UUID

data class SelfCheckResult(val name: String, val passed: Boolean, val detail: String)

/**
 * In-app deterministic checks: each one builds an isolated in-memory DB and drives the
 * same production classes as the unit tests. The detailed matrix lives in :core:data tests;
 * these are the quick on-device smoke checks for the diagnostics panel.
 */
object SelfChecks {

    private class RecSink : NotificationSink {
        val posts = ArrayList<Pair<RenderedNotification, Boolean>>()
        val active = LinkedHashSet<Pair<String, Int>>()

        override fun post(notification: RenderedNotification, alert: Boolean) {
            posts.add(notification to alert)
            active.add(notification.tag to notification.id)
        }

        override fun cancel(tag: String, id: Int) {
            active.remove(tag to id)
        }

        override fun activeKeys(): Set<Pair<String, Int>> = active.toSet()

        override fun isEnabled(): Boolean = true

        fun alertCount() = posts.count { it.second }
    }

    private class ScriptedTransport : SmsTransport {
        var result: TransportResult = TransportResult(listOf(SmsResultCodes.RESULT_OK))
        var calls: Int = 0
        override suspend fun send(request: SmsSendRequest): TransportResult {
            calls++
            return result
        }
    }

    private class SimpleGateway : TelephonyGateway {
        override suspend fun updateSmsStatus(messageUri: String, state: MessageState, now: Long): Boolean = true
    }

    private class RecordingTrigger : QueueTrigger {
        var lastDelay: Long? = null
        override fun pokeNow(subId: Int) = Unit
        override fun pokeAfter(delayMillis: Long, subId: Int) {
            lastDelay = delayMillis
        }
    }

    private class Provider : TelephonyProviderSource {
        val rows = ArrayList<ProviderSmsRow>()
        private var nextId = 1L
        fun add(threadId: Long, address: String, body: String, date: Long) {
            rows.add(ProviderSmsRow(nextId++, threadId, address, body, date, 0))
        }
        override suspend fun smsAfter(afterDateMillis: Long, afterId: Long, limit: Int): List<ProviderSmsRow> =
            rows.filter { it.dateMillis > afterDateMillis || (it.dateMillis == afterDateMillis && it.id > afterId) }
                .sortedWith(compareBy({ it.dateMillis }, { it.id }))
                .take(limit)
        override suspend fun allSmsIds(): List<Long> = rows.map { it.id }
    }

    private fun require(condition: Boolean, message: String) {
        if (!condition) throw IllegalStateException(message)
    }

    private suspend fun check(name: String, block: suspend () -> String): SelfCheckResult =
        try {
            SelfCheckResult(name, true, block())
        } catch (t: Throwable) {
            SelfCheckResult(name, false, "${t.javaClass.simpleName}: ${t.message}")
        }

    suspend fun run(context: Context): List<SelfCheckResult> {
        val results = ArrayList<SelfCheckResult>()
        val now = longArrayOf(1_000_000L)
        val clock = EngineClock { now[0] }
        val snapshot = object { var value = PlatformSnapshot(activeSims = listOf(SimIdentity(0, "sim-A"))) }

        results.add(check("write path dedupe + search") {
            val db = ValidationDatabase.inMemory(context)
            try {
                val store = MessageStore(db)
                val queries = ReadQueries(db)
                val first = store.ingestIncoming(
                    IncomingSms(1, "+1", "您的验证码是 8848", 1000, 0, "content://sms/1"),
                )
                val dup = store.ingestIncoming(
                    IncomingSms(1, "+1", "您的验证码是 8848", 1000, 0, "content://sms/1"),
                )
                require(first.inserted && !dup.inserted, "duplicate URI was not deduped")
                val hits = queries.search("验证码")
                require(hits.size == 1 && hits[0].text == "您的验证码是 8848", "bigram search missed")
                "inserted=${first.messageId}, hits=${hits.size}"
            } finally {
                db.close()
            }
        })

        results.add(check("retry backoff / poke gating / budget") {
            val db = ValidationDatabase.inMemory(context)
            try {
                val store = MessageStore(db)
                val queries = ReadQueries(db)
                val conv = store.ingestIncoming(
                    IncomingSms(2, "+2", "seed", now[0], 0, "content://sms/2"),
                ).conversationId
                val id = store.createOutgoing(conv, "hello", 0, "sim-A", now[0], recipient = "+2")!!
                val transport = ScriptedTransport().apply {
                    result = TransportResult(listOf(SmsResultCodes.RESULT_ERROR_NO_SERVICE))
                }
                val trigger = RecordingTrigger()
                val engine = SendQueueEngine(db, clock, { snapshot.value }, transport, SimpleGateway(), trigger, QueueConfig())
                engine.reconcile()
                val first = queries.message(id)!!
                require(first.state == MessageState.OUTGOING_AWAITING_RETRY, "state=${first.state}")
                require(first.budgetUsed == 1, "budget=${first.budgetUsed}")
                require(trigger.lastDelay == 5_000L, "delay=${trigger.lastDelay}")
                val sendsAfterFirst = transport.calls
                now[0] += 1_000L
                engine.reconcile()
                require(transport.calls == sendsAfterFirst, "dispatched before nextAttemptAt")
                now[0] += 4_000L
                engine.reconcile()
                require(transport.calls == sendsAfterFirst + 1, "did not retry after backoff")
                "budget=${queries.message(id)!!.budgetUsed} attempts=${transport.calls}"
            } finally {
                db.close()
            }
        })

        results.add(check("process kill heal does not burn budget") {
            val db = ValidationDatabase.inMemory(context)
            try {
                val store = MessageStore(db)
                val queries = ReadQueries(db)
                val conv = store.ingestIncoming(
                    IncomingSms(3, "+3", "seed", now[0], 0, "content://sms/3"),
                ).conversationId
                val id = store.createOutgoing(conv, "kill me", 0, "sim-A", now[0], recipient = "+3")!!
                // simulate an old process that died while the row was in flight
                db.outboxDao().markSending(id, now[0], "dead-process", snapshot.value.bootId)
                val transport = ScriptedTransport()
                val engine = SendQueueEngine(
                    db, clock, { snapshot.value }, transport, SimpleGateway(), RecordingTrigger(),
                    QueueConfig(), processOwner = "new-process",
                )
                engine.reconcile()
                val healed = queries.message(id)!!
                require(healed.state == MessageState.OUTGOING_AWAITING_RETRY, "state=${healed.state}")
                require(healed.budgetUsed == 0, "budget consumed on interrupt")
                require(transport.calls == 0, "sent before grace elapsed")
                now[0] += 10_000L
                engine.reconcile()
                val done = queries.message(id)!!
                require(done.state == MessageState.OUTGOING_COMPLETE, "state=${done.state}")
                "healed -> ${healed.state.name} -> ${done.state.name}"
            } finally {
                db.close()
            }
        })

        results.add(check("SIM identity gate") {
            val db = ValidationDatabase.inMemory(context)
            try {
                val store = MessageStore(db)
                val queries = ReadQueries(db)
                val conv = store.ingestIncoming(
                    IncomingSms(4, "+4", "seed", now[0], 0, "content://sms/4"),
                ).conversationId
                val id = store.createOutgoing(conv, "sim gate", 0, "sim-A", now[0], recipient = "+4")!!
                val transport = ScriptedTransport()
                val engine = SendQueueEngine(db, clock, { snapshot.value }, transport, SimpleGateway(), RecordingTrigger(), QueueConfig())
                snapshot.value = snapshot.value.copy(activeSims = listOf(SimIdentity(0, "sim-B")))
                engine.reconcile()
                require(transport.calls == 0, "sent with swapped SIM")
                require(queries.message(id)!!.state == MessageState.OUTGOING_YET_TO_SEND, "row mutated while waiting")
                snapshot.value = snapshot.value.copy(activeSims = listOf(SimIdentity(0, "sim-A")))
                engine.reconcile()
                require(queries.message(id)!!.state == MessageState.OUTGOING_COMPLETE, "did not resume on same SIM")
                "blocked sim-B, resumed sim-A"
            } finally {
                db.close()
            }
        })

        results.add(check("role loss pauses and resumes") {
            val db = ValidationDatabase.inMemory(context)
            try {
                val store = MessageStore(db)
                val queries = ReadQueries(db)
                val conv = store.ingestIncoming(
                    IncomingSms(5, "+5", "seed", now[0], 0, "content://sms/5"),
                ).conversationId
                val id = store.createOutgoing(conv, "role gate", 0, "sim-A", now[0], recipient = "+5")!!
                val transport = ScriptedTransport()
                val engine = SendQueueEngine(db, clock, { snapshot.value }, transport, SimpleGateway(), RecordingTrigger(), QueueConfig())
                snapshot.value = snapshot.value.copy(smsRole = SmsRole.NOT_DEFAULT)
                engine.reconcile()
                require(transport.calls == 0, "sent while not default app")
                require(queries.message(id)!!.state == MessageState.OUTGOING_YET_TO_SEND, "row failed on role loss")
                snapshot.value = snapshot.value.copy(smsRole = SmsRole.DEFAULT_APP)
                engine.reconcile()
                require(queries.message(id)!!.state == MessageState.OUTGOING_COMPLETE, "did not resume after role regain")
                "paused, resumed"
            } finally {
                db.close()
            }
        })

        results.add(check("user resend opens new epoch") {
            val db = ValidationDatabase.inMemory(context)
            try {
                val store = MessageStore(db)
                val queries = ReadQueries(db)
                val conv = store.ingestIncoming(
                    IncomingSms(6, "+6", "seed", now[0], 0, "content://sms/6"),
                ).conversationId
                val id = store.createOutgoing(conv, "resend me", 0, "sim-A", now[0], recipient = "+6")!!
                val transport = ScriptedTransport().apply {
                    result = TransportResult(listOf(SmsResultCodes.RESULT_ERROR_NULL_PDU))
                }
                val engine = SendQueueEngine(db, clock, { snapshot.value }, transport, SimpleGateway(), RecordingTrigger(), QueueConfig())
                engine.reconcile()
                require(queries.message(id)!!.state == MessageState.OUTGOING_FAILED, "not failed")
                require(store.resend(id, now[0] + 1), "resend rejected")
                val resent = queries.message(id)!!
                require(resent.state == MessageState.OUTGOING_YET_TO_SEND, "state=${resent.state}")
                require(resent.epoch == 1 && resent.attemptId == 0 && resent.budgetUsed == 0, "epoch not reset")
                "epoch=${resent.epoch}"
            } finally {
                db.close()
            }
        })

        results.add(check("notification alert once + dismiss/reappear") {
            val db = ValidationDatabase.inMemory(context)
            try {
                val store = MessageStore(db)
                val sink = RecSink()
                val publisher = NotificationPublisher(db, clock, sink)
                val msg = store.ingestIncoming(
                    IncomingSms(7, "+7", "ping", now[0], 0, "content://sms/7"),
                )
                snapshot.value = snapshot.value.copy(lockState = LockState.UNLOCKED)
                publisher.reconcile(snapshot.value)
                require(sink.alertCount() == 1, "alerts=${sink.alertCount()}")
                publisher.reconcile(snapshot.value)
                require(sink.alertCount() == 1, "repeat reconcile re-alerted")
                publisher.dismissConversation(msg.conversationId)
                publisher.reconcile(snapshot.value)
                require(sink.activeKeys().none { it.second == msg.conversationId.toInt() }, "dismissed stayed visible")
                store.ingestIncoming(
                    IncomingSms(7, "+7", "ping again", now[0] + 10, 0, "content://sms/8"),
                )
                publisher.reconcile(snapshot.value)
                require(sink.alertCount() == 2, "new message after dismiss did not alert once")
                "alerts=${sink.alertCount()}"
            } finally {
                db.close()
            }
        })

        results.add(check("direct-boot spool imports on unlock") {
            val db = ValidationDatabase.inMemory(context)
            val dir = File(context.cacheDir, "selfcheck-spool-${UUID.randomUUID()}")
            try {
                val store = MessageStore(db)
                val queries = ReadQueries(db)
                val spool = PendingInboundStore(dir)
                val ingress = SystemIngress(store, spool, clock)
                snapshot.value = snapshot.value.copy(lockState = LockState.LOCKED)
                val result = ingress.receive(
                    IncomingSms(8, "+8", "locked msg", now[0], 0, "content://sms/9"),
                    snapshot.value,
                )
                require(result is SystemIngress.Result.Spooled, "result=$result")
                require(queries.search("locked").isEmpty(), "wrote CE DB while locked")
                require(spool.count() == 1, "spool=${spool.count()}")
                snapshot.value = snapshot.value.copy(lockState = LockState.UNLOCKED)
                val imported = ingress.reconcileUnlock(snapshot.value)
                require(imported == 1 && spool.count() == 0, "imported=$imported spool=${spool.count()}")
                require(queries.search("locked").size == 1, "not imported")
                require(ingress.reconcileUnlock(snapshot.value) == 0, "replay duplicated")
                "spooled -> imported -> idempotent"
            } finally {
                db.close()
                dir.deleteRecursively()
            }
        })

        results.add(check("provider sync incremental + idempotent") {
            val db = ValidationDatabase.inMemory(context)
            try {
                val store = MessageStore(db)
                val provider = Provider()
                provider.add(1, "+1", "sync a", 100)
                provider.add(2, "+2", "sync b", 200)
                val sync = SyncEngine(db, store, provider, clock)
                sync.requestSync()
                val first = sync.syncLoop()
                require(first == 2, "first=$first")
                provider.add(3, "+3", "sync c", 300)
                val second = sync.syncOnce()
                require(second == 1, "second=$second")
                require(sync.syncOnce() == 0, "rerun was not idempotent")
                "imported=$first+$second"
            } finally {
                db.close()
            }
        })

        results.add(check("permission gate pauses send and resumes") {
            val db = ValidationDatabase.inMemory(context)
            try {
                val store = MessageStore(db)
                val queries = ReadQueries(db)
                val conv = store.ingestIncoming(
                    IncomingSms(15, "+15", "seed", now[0], 0, "content://sms/15"),
                ).conversationId
                val id = store.createOutgoing(conv, "perm gate", 0, "sim-A", now[0], recipient = "+15")!!
                val transport = ScriptedTransport()
                val engine = SendQueueEngine(db, clock, { snapshot.value }, transport, SimpleGateway(), RecordingTrigger(), QueueConfig())
                snapshot.value = snapshot.value.copy(permissions = PermissionSnapshot(smsSend = false))
                engine.reconcile()
                require(transport.calls == 0, "sent without SEND_SMS permission")
                require(queries.message(id)!!.state == MessageState.OUTGOING_YET_TO_SEND, "row mutated without permission")
                snapshot.value = snapshot.value.copy(permissions = PermissionSnapshot(smsSend = true))
                engine.reconcile()
                require(queries.message(id)!!.state == MessageState.OUTGOING_COMPLETE, "did not resume after grant")
                "paused without permission, resumed after grant"
            } finally {
                db.close()
            }
        })

        results.add(check("trace journal replay determinism") {
            val env = ScenarioEnvironment(context)
            try {
                val runner = TraceRunner(env, checkpointEvery = 2)
                runner.perform(
                    TraceAction.Incoming(1, "+1", "trace", env.clock.nowMillis(), 0, "content://sms/trace-1"),
                )
                runner.perform(TraceAction.Reconcile)
                runner.perform(TraceAction.Send(1, "out", 0, "sim-A", recipient = "+1"))
                runner.perform(TraceAction.Reconcile)
                val json = runner.journal.toJson(includeCheckpoints = true)
                val loaded = TraceJournal.fromJson(json)
                val result = ReplayHarness(context).verify(loaded)
                try {
                    require(result.ok, "replay diverged at ${result.divergedAt}")
                } finally {
                    result.close()
                }
                "events=${loaded.events.size} replay=ok"
            } finally {
                env.close()
            }
        })

        results.add(check("human scenario catalog") {
            val runner = ScenarioRunner(context)
            val definitions = ScenarioCatalog.all()
            val failures = ArrayList<String>()
            for (definition in definitions) {
                val result = runner.run(definition)
                if (!result.passed) failures.add("${definition.id}: ${result.summary}")
            }
            require(failures.isEmpty(), failures.joinToString("；"))
            "passed=${definitions.size}"
        })

        results.add(check("encoding fallback + surrogate-safe truncate") {
            val gbkBytes = "验证码".toByteArray(Charset.forName("GBK"))
            val decoded = InboundDecoder.decodeBytes(gbkBytes, declaredCharset = null)
            require(decoded.text == "验证码", "decoded=${decoded.text} charset=${decoded.charsetUsed}")
            val truncated = InboundDecoder.safeTruncate("a😀b", 2)
            require(truncated == "a😀", "truncated=$truncated")
            "charset=${decoded.charsetUsed}"
        })

        return results
    }
}
