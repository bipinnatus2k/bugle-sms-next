package dev.bipinnatus.messaging.arch.data.trace

import android.content.Context
import dev.bipinnatus.messaging.arch.model.FailureReason
import dev.bipinnatus.messaging.arch.model.LockState
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.NetworkState
import dev.bipinnatus.messaging.arch.model.PermissionSnapshot
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.RadioState
import dev.bipinnatus.messaging.arch.model.RetryLimits
import dev.bipinnatus.messaging.arch.model.SimIdentity
import dev.bipinnatus.messaging.arch.model.SmsResultCodes
import dev.bipinnatus.messaging.arch.model.SmsRole
import dev.bipinnatus.messaging.arch.model.UserRole
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TraceFuzzTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    private data class MsgRow(
        val id: Long,
        val status: Int,
        val epoch: Int,
        val attemptId: Int,
        val budget: Int,
        val uri: String?,
        val read: Boolean,
        val seen: Boolean,
        val intercepted: Boolean,
    )

    private fun messages(env: ScenarioEnvironment): List<MsgRow> {
        val out = ArrayList<MsgRow>()
        env.db.openHelper.readableDatabase.query(
            "SELECT id, status, epoch, attempt_id, budget_used, sms_message_uri, read, seen, intercepted " +
                "FROM messages ORDER BY id",
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    MsgRow(
                        id = c.getLong(0),
                        status = c.getInt(1),
                        epoch = c.getInt(2),
                        attemptId = c.getInt(3),
                        budget = c.getInt(4),
                        uri = if (c.isNull(5)) null else c.getString(5),
                        read = c.getInt(6) != 0,
                        seen = c.getInt(7) != 0,
                        intercepted = c.getInt(8) != 0,
                    ),
                )
            }
        }
        return out
    }

    private fun ledgerMap(env: ScenarioEnvironment): Map<Long, Pair<Long?, Long?>> {
        val out = HashMap<Long, Pair<Long?, Long?>>()
        env.db.openHelper.readableDatabase.query(
            "SELECT message_id, alerted_at, dismissed_at FROM notification_ledger",
        ).use { c ->
            while (c.moveToNext()) {
                out[c.getLong(0)] = (if (c.isNull(1)) null else c.getLong(1)) to
                    (if (c.isNull(2)) null else c.getLong(2))
            }
        }
        return out
    }

    private fun visibleUnreadConversationIds(env: ScenarioEnvironment): Set<Long> {
        val cutoff = env.clock.nowMillis() - 3L * 24 * 60 * 60 * 1000
        val out = LinkedHashSet<Long>()
        env.db.openHelper.readableDatabase.query(
            "SELECT DISTINCT m.conversation_id FROM messages m " +
                "LEFT JOIN notification_ledger l ON l.message_id = m.id " +
                "WHERE m.status IN (100, 101) AND m.read = 0 AND m.intercepted = 0 " +
                "AND m.received_timestamp >= ? AND l.dismissed_at IS NULL",
            arrayOf<Any?>(cutoff),
        ).use { c ->
            while (c.moveToNext()) out.add(c.getLong(0))
        }
        return out
    }

    private inner class InvariantTracker {
        private var prev: Map<Long, MsgRow> = emptyMap()
        private var prevLedger: Map<Long, Pair<Long?, Long?>> = emptyMap()

        fun observeAndCheck(env: ScenarioEnvironment, action: TraceAction?) {
            val current = messages(env)
            for (m in current) {
                assertNotNull("invalid status ${m.status}", MessageState.fromCode(m.status))
                assertTrue("budget ${m.budget} > max", m.budget <= RetryLimits.MAX_SEND_RETRIES)
            }
            for (m in current) {
                val p = prev[m.id] ?: continue
                assertTrue("epoch decreased for ${m.id}: ${p.epoch} -> ${m.epoch}", m.epoch >= p.epoch)
                if (m.epoch == p.epoch) {
                    assertTrue("attemptId decreased for ${m.id}", m.attemptId >= p.attemptId)
                    assertTrue("budget decreased for ${m.id}", m.budget >= p.budget)
                    when (p.status) {
                        MessageState.OUTGOING_DELIVERED.code ->
                            assertEquals("delivered downgraded for ${m.id}", p.status, m.status)
                        MessageState.OUTGOING_FAILED.code,
                        MessageState.OUTGOING_FAILED_EMERGENCY_NUMBER.code ->
                            // A late delivery report proving delivery may upgrade FAILED -> DELIVERED.
                            assertTrue(
                                "terminal failed changed for ${m.id} to ${m.status}",
                                m.status == p.status ||
                                    m.status == MessageState.OUTGOING_DELIVERED.code,
                            )
                        MessageState.OUTGOING_COMPLETE.code ->
                            assertTrue(
                                "complete went to invalid status ${m.status} for ${m.id}",
                                m.status in setOf(
                                    MessageState.OUTGOING_COMPLETE.code,
                                    MessageState.OUTGOING_DELIVERED.code,
                                    MessageState.OUTGOING_FAILED.code,
                                ),
                            )
                        MessageState.INCOMING_COMPLETE.code ->
                            assertEquals("incoming changed for ${m.id}", p.status, m.status)
                    }
                }
            }

            if (action == TraceAction.Reconcile) {
                assertTrue(
                    "in-flight rows left after reconcile: ${current.filter { it.status == 5 || it.status == 6 }}",
                    current.none { it.status == 5 || it.status == 6 },
                )
            }

            val alerted = HashMap<Long, Int>()
            for ((notification, alert) in env.sink.posts) {
                if (alert) {
                    for (id in notification.alertMessageIds) alerted[id] = (alerted[id] ?: 0) + 1
                }
            }
            for ((id, count) in alerted) {
                assertTrue("message $id alerted $count times", count <= 1)
            }

            val ledger = ledgerMap(env)
            for ((id, old) in prevLedger) {
                val now = ledger[id] ?: continue
                if (old.first != null) {
                    assertEquals("alerted_at changed/cleared for $id", old.first, now.first)
                }
                if (old.second != null) {
                    assertEquals("dismissed_at changed/cleared for $id", old.second, now.second)
                }
            }
            prevLedger = ledger

            if (action == TraceAction.Reconcile) {
                val unread = visibleUnreadConversationIds(env)
                val active = env.sink.activeKeys()
                val activeConvIds = active.filter { it.first == "messages" && it.second != 0 }
                    .map { it.second.toLong() }.toSet()
                assertEquals("shade presence mismatch", unread, activeConvIds)
                val summaryKey = "messages" to 0
                assertEquals("summary presence mismatch", unread.size > 1, summaryKey in active)
            }
            prev = current.associateBy { it.id }
        }
    }

    private fun nextSnapshot(current: PlatformSnapshot, rnd: Random, convs: List<Long>): PlatformSnapshot {
        val simsOptions = listOf(
            emptyList(),
            listOf(SimIdentity(0, "sim-A")),
            listOf(SimIdentity(0, "sim-B")),
            listOf(SimIdentity(1, "sim-C")),
            listOf(SimIdentity(0, "sim-A"), SimIdentity(1, "sim-C")),
        )
        return current.copy(
            userRole = if (rnd.nextInt(10) == 0) UserRole.SECONDARY else UserRole.PRIMARY,
            smsRole = if (rnd.nextInt(10) < 7) SmsRole.DEFAULT_APP else SmsRole.NOT_DEFAULT,
            lockState = if (rnd.nextInt(10) < 2) LockState.LOCKED else LockState.UNLOCKED,
            activeSims = simsOptions[rnd.nextInt(simsOptions.size)],
            radioState = if (rnd.nextInt(5) == 0) RadioState.OFF else RadioState.ON,
            networkState = if (rnd.nextInt(5) == 0) NetworkState.DISCONNECTED else NetworkState.CONNECTED,
            permissions = PermissionSnapshot(
                smsSend = rnd.nextInt(5) != 0,
                smsReceive = rnd.nextInt(6) != 0,
            ),
            focusedConversationId = if (convs.isNotEmpty() && rnd.nextInt(4) == 0) {
                convs[rnd.nextInt(convs.size)]
            } else {
                null
            },
        )
    }

    private suspend fun nextAction(
        seed: Int,
        step: Int,
        rnd: Random,
        env: ScenarioEnvironment,
    ): TraceAction {
        val convs = env.queries.conversationsPage(limit = 50).map { it.id }
        val msgs = messages(env)
        val outgoing = msgs.filter { it.uri != null && it.status < 100 }
        val pending = outgoing.filter { it.status == 4 || it.status == 7 }
        val failed = outgoing.filter { it.status == 8 }
        val roll = rnd.nextInt(100)
        return when {
            roll < 14 -> {
                val thread = 1L + rnd.nextInt(3)
                TraceAction.Incoming(
                    threadId = thread,
                    sender = "+100$thread",
                    body = "in-$seed-$step",
                    receivedAt = env.clock.nowMillis(),
                    subId = if (rnd.nextBoolean()) 0 else 1,
                    uri = "content://sms/fuzz-$seed-$step",
                    intercepted = rnd.nextInt(10) == 0,
                    suppressAlert = rnd.nextInt(5) == 0,
                )
            }
            roll < 28 && convs.isNotEmpty() -> {
                val routes = listOf(0 to "sim-A", 0 to "sim-B", 1 to "sim-C")
                val route = routes[rnd.nextInt(routes.size)]
                TraceAction.Send(
                    conversationId = convs[rnd.nextInt(convs.size)],
                    body = "out-$seed-$step",
                    subId = route.first,
                    simId = route.second,
                    recipient = "+100" + (1 + rnd.nextInt(3)),
                )
            }
            roll < 40 -> TraceAction.SetSnapshot(nextSnapshot(env.snapshot, rnd, convs))
            roll < 50 -> {
                val modes = listOf(
                    TraceTransportMode.SUCCESS, TraceTransportMode.SUCCESS,
                    TraceTransportMode.NO_SERVICE, TraceTransportMode.GENERIC,
                    TraceTransportMode.NULL_PDU, TraceTransportMode.RADIO_OFF,
                    TraceTransportMode.TIMEOUT,
                )
                TraceAction.SetTransportMode(modes[rnd.nextInt(modes.size)].name)
            }
            roll < 60 && outgoing.isNotEmpty() -> {
                val m = outgoing[rnd.nextInt(outgoing.size)]
                val stale = rnd.nextInt(3) == 0
                val epoch = if (stale) maxOf(0, m.epoch - rnd.nextInt(2)) else m.epoch
                val attempt = if (stale) maxOf(0, m.attemptId - rnd.nextInt(2)) else m.attemptId
                val codes = listOf(
                    SmsResultCodes.RESULT_OK,
                    SmsResultCodes.RESULT_ERROR_NO_SERVICE,
                    SmsResultCodes.RESULT_ERROR_GENERIC_FAILURE,
                    SmsResultCodes.RESULT_ERROR_NULL_PDU,
                    SmsResultCodes.RESULT_ERROR_RADIO_OFF,
                )
                TraceAction.Receipt(
                    uri = m.uri!!,
                    epoch = epoch,
                    attemptId = attempt,
                    partId = 1,
                    code = codes[rnd.nextInt(codes.size)],
                )
            }
            roll < 68 && outgoing.isNotEmpty() -> {
                val m = outgoing[rnd.nextInt(outgoing.size)]
                val formats = listOf("3gpp", "3gpp2", null)
                val format = formats[rnd.nextInt(formats.size)]
                val code = if (format == "3gpp2") {
                    when (rnd.nextInt(3)) {
                        0 -> (0 shl 24) or (0x02 shl 16)
                        1 -> (3 shl 24) or (0x02 shl 16)
                        else -> (2 shl 24) or (0x02 shl 16)
                    }
                } else {
                    listOf(0, 32, 64)[rnd.nextInt(3)]
                }
                TraceAction.DeliveryReport(m.uri!!, code, format)
            }
            roll < 76 -> TraceAction.Reconcile
            roll < 84 -> TraceAction.AdvanceClock(rnd.nextLong(0, 20_001))
            roll < 87 -> TraceAction.ProcessKill
            roll < 89 -> TraceAction.Reboot
            roll < 92 && failed.isNotEmpty() -> TraceAction.Resend(failed[rnd.nextInt(failed.size)].id)
            roll < 94 && pending.isNotEmpty() -> TraceAction.InterruptInFlight(pending[rnd.nextInt(pending.size)].id)
            roll < 96 && convs.isNotEmpty() -> {
                val conv = convs[rnd.nextInt(convs.size)]
                when (rnd.nextInt(3)) {
                    0 -> TraceAction.MarkRead(conv)
                    1 -> TraceAction.MarkSeen(conv)
                    else -> TraceAction.Dismiss(conv)
                }
            }
            roll < 99 -> {
                when (rnd.nextInt(10)) {
                    0, 1, 2, 3, 4 -> TraceAction.ProviderAdd(
                        id = seed * 10_000L + step,
                        threadId = 50L + rnd.nextInt(3),
                        address = "+200${50 + rnd.nextInt(3)}",
                        body = "sync-$seed-$step",
                        dateMillis = env.clock.nowMillis() - rnd.nextInt(1_000),
                        subId = 0,
                    )
                    5, 6, 7 -> TraceAction.Sync
                    else -> TraceAction.ReconcileUnlock
                }
            }
            else -> TraceAction.SetGatewayFail(rnd.nextBoolean())
        }
    }

    private suspend fun runSeed(seed: Int, steps: Int) {
        val rnd = Random(seed)
        val env = ScenarioEnvironment(context)
        val runner = TraceRunner(env, checkpointEvery = 15)
        val tracker = InvariantTracker()
        try {
            runner.perform(
                TraceAction.Incoming(1, "+1001", "seed", env.clock.nowMillis(), 0, "content://sms/seed-$seed"),
            )
            runner.perform(TraceAction.Reconcile)
            tracker.observeAndCheck(env, TraceAction.Reconcile)
            for (step in 1..steps) {
                val action = nextAction(seed, step, rnd, env)
                runner.perform(action)
                tracker.observeAndCheck(env, action)
            }

            val json = runner.journal.toJson(includeCheckpoints = true)
            val loaded = TraceJournal.fromJson(json)
            val replay = ReplayHarness(context).verify(loaded)
            try {
                assertTrue(
                    "seed=$seed replay diverged at step ${replay.divergedAt}: " +
                        "${replay.expectedHash} vs ${replay.actualHash}",
                    replay.ok,
                )
            } finally {
                replay.close()
            }
            assertEquals(runner.journal.events.size, runner.journal.hashes.size)
        } catch (t: Throwable) {
            throw AssertionError(
                "fuzz seed=$seed failed after ${runner.journal.events.size} events: ${t.message}",
                t,
            )
        } finally {
            env.close()
        }
    }

    @Test
    fun fuzzSeedsHoldInvariantsAndReplayDeterministically() = runBlocking {
        val seeds = listOf(1, 2, 3, 4, 5, 6)
        for (seed in seeds) {
            runSeed(seed, steps = 80)
        }
    }
}
