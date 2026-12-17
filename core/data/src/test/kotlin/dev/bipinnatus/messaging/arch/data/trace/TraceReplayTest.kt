package dev.bipinnatus.messaging.arch.data.trace

import android.content.Context
import dev.bipinnatus.messaging.arch.model.LockState
import dev.bipinnatus.messaging.arch.model.MessageState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class TraceReplayTest {

    private lateinit var context: Context
    private val harness by lazy { ReplayHarness(context) }

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    private suspend fun conversationId(env: ScenarioEnvironment): Long =
        env.queries.conversationsPage(limit = 10).first().id

    private fun latestMessage(env: ScenarioEnvironment, where: String): Triple<Long, String, IntArray> {
        val db = env.db.openHelper.readableDatabase
        db.query(
            "SELECT id, sms_message_uri, epoch, attempt_id FROM messages WHERE $where ORDER BY id DESC LIMIT 1",
        ).use { c ->
            assertTrue("no message matching $where", c.moveToFirst())
            return Triple(c.getLong(0), c.getString(1), intArrayOf(c.getInt(2), c.getInt(3)))
        }
    }

    private fun statusOf(env: ScenarioEnvironment, messageId: Long): Int =
        env.db.openHelper.readableDatabase.query("SELECT status FROM messages WHERE id = ?", arrayOf(messageId))
            .use { c -> c.moveToFirst(); c.getInt(0) }

    @Test
    fun scriptedComplexScenario_replaysToIdenticalHashesAndSupportsTimeTravel() = runBlocking {
        val env = ScenarioEnvironment(context)
        val runner = TraceRunner(env, checkpointEvery = 3)
        try {
            // 1) live incoming message + alert once
            runner.perform(TraceAction.Incoming(1, "+1001", "hello", env.clock.nowMillis(), 0, "content://sms/t1"))
            val conv1 = conversationId(env)
            runner.perform(TraceAction.Reconcile)

            // 2) send with retryable failure, backoff, then success
            runner.perform(TraceAction.Send(conv1, "retry me", 0, "sim-A", recipient = "+1001"))
            runner.perform(TraceAction.SetTransportMode(TraceTransportMode.NO_SERVICE.name))
            runner.perform(TraceAction.Reconcile)
            val pendingId = latestMessage(env, "status IN (7, 4)").first
            assertEquals(MessageState.OUTGOING_AWAITING_RETRY.code, statusOf(env, pendingId))
            runner.perform(TraceAction.SetTransportMode(TraceTransportMode.SUCCESS.name))
            runner.perform(TraceAction.AdvanceClock(5_000))
            runner.perform(TraceAction.Reconcile)
            assertEquals(MessageState.OUTGOING_COMPLETE.code, statusOf(env, pendingId))

            // 3) permission gate pauses a send, grant resumes
            val denied = env.snapshot.copy(permissions = env.snapshot.permissions.copy(smsSend = false))
            runner.perform(TraceAction.Send(conv1, "blocked by perm", 0, "sim-A", recipient = "+1001"))
            runner.perform(TraceAction.SetSnapshot(denied))
            runner.perform(TraceAction.Reconcile)
            val blockedId = latestMessage(env, "status = 4").first
            assertEquals(MessageState.OUTGOING_YET_TO_SEND.code, statusOf(env, blockedId))
            runner.perform(TraceAction.SetSnapshot(env.snapshot.copy(permissions = env.snapshot.permissions.copy(smsSend = true))))
            runner.perform(TraceAction.Reconcile)
            assertEquals(MessageState.OUTGOING_COMPLETE.code, statusOf(env, blockedId))

            // 4) notification dismiss, new message resurrects it
            runner.perform(TraceAction.Dismiss(conv1))
            runner.perform(TraceAction.Reconcile)
            runner.perform(
                TraceAction.Incoming(1, "+1001", "after dismiss", env.clock.nowMillis(), 0, "content://sms/t2"),
            )
            runner.perform(TraceAction.Reconcile)

            // 5) process kill while in-flight -> receipt settles, budget unchanged
            runner.perform(TraceAction.Send(conv1, "receipt settles", 0, "sim-A", recipient = "+1001"))
            val receiptMsgId = latestMessage(env, "status = 4").first
            runner.perform(TraceAction.InterruptInFlight(receiptMsgId))
            val receiptRow = latestMessage(env, "id = $receiptMsgId")
            val uri = receiptRow.second
            val epoch = receiptRow.third[0]
            val attemptId = receiptRow.third[1]
            runner.perform(TraceAction.ProcessKill)
            runner.perform(TraceAction.Receipt(uri, epoch, attemptId, 1, -1))
            runner.perform(TraceAction.Reconcile)
            assertEquals(MessageState.OUTGOING_COMPLETE.code, statusOf(env, receiptMsgId))

            // 6) another in-flight crash healed by boot change, then retried
            runner.perform(TraceAction.Send(conv1, "reboot heals", 0, "sim-A", recipient = "+1001"))
            val rebootMsgId = latestMessage(env, "status = 4").first
            runner.perform(TraceAction.InterruptInFlight(rebootMsgId))
            runner.perform(TraceAction.Reboot)
            runner.perform(TraceAction.Reconcile)
            runner.perform(TraceAction.AdvanceClock(10_000))
            runner.perform(TraceAction.Reconcile)
            assertEquals(MessageState.OUTGOING_COMPLETE.code, statusOf(env, rebootMsgId))

            // 7) SIM swap blocks a queued message
            runner.perform(TraceAction.Send(conv1, "sim gate", 0, "sim-A", recipient = "+1001"))
            runner.perform(
                TraceAction.SetSnapshot(
                    env.snapshot.copy(activeSims = listOf(dev.bipinnatus.messaging.arch.model.SimIdentity(0, "sim-B"))),
                ),
            )
            runner.perform(TraceAction.Reconcile)
            runner.perform(TraceAction.DeliveryReport(uri, 0, "3gpp"))
            runner.perform(TraceAction.SetSnapshot(env.snapshot.copy(activeSims = listOf(dev.bipinnatus.messaging.arch.model.SimIdentity(0, "sim-A")))))
            runner.perform(TraceAction.Reconcile)

            // 8) provider sync import (silent presence) + locked spool import
            runner.perform(
                TraceAction.ProviderAdd(9001, 50, "+2002", "sync row", env.clock.nowMillis(), 0),
            )
            runner.perform(TraceAction.Sync)
            runner.perform(TraceAction.Reconcile)
            val locked = env.snapshot.copy(lockState = LockState.LOCKED)
            runner.perform(TraceAction.SetSnapshot(locked))
            runner.perform(
                TraceAction.Incoming(2, "+1002", "locked msg", env.clock.nowMillis(), 0, "content://sms/locked-1"),
            )
            runner.perform(TraceAction.ReconcileUnlock)
            runner.perform(TraceAction.SetSnapshot(locked.copy(lockState = LockState.UNLOCKED)))
            runner.perform(TraceAction.ReconcileUnlock)
            runner.perform(TraceAction.Reconcile)

            assertEquals(runner.journal.events.size, runner.journal.hashes.size)
            assertTrue(runner.journal.checkpoints.isNotEmpty())

            // 9) JSON round-trip and replay verification
            val json = runner.journal.toJson(includeCheckpoints = true)
            val loaded = TraceJournal.fromJson(json)
            val tempFile = java.io.File(context.cacheDir, "trace-${System.nanoTime()}.json")
            try {
                loaded.save(tempFile, includeCheckpoints = true)
                val fromFile = TraceJournal.load(tempFile)
                assertEquals(loaded.events.size, fromFile.events.size)
                val result = harness.verify(fromFile)
                try {
                    assertTrue(
                        "replay diverged at ${result.divergedAt}: ${result.expectedHash} vs ${result.actualHash}",
                        result.ok,
                    )
                } finally {
                    result.close()
                }
            } finally {
                tempFile.delete()
            }

            // 10) time travel: checkpoint lookup, replay-to-step, and row diffs
            val checkpointStep = runner.journal.checkpoints.keys.min()
            val fromCheckpoint = harness.stateAt(loaded, checkpointStep)
            assertEquals(
                runner.journal.checkpoints.getValue(checkpointStep).sha256(),
                fromCheckpoint.sha256(),
            )
            val beforeLast = harness.stateAt(loaded, loaded.events.size - 1)
            val last = harness.stateAt(loaded, loaded.events.size)
            assertTrue(loaded.hashes.last() == last.sha256())
            val lastChangedIndex = (1 until loaded.hashes.size).last { loaded.hashes[it] != loaded.hashes[it - 1] }
            val beforeChange = harness.stateAt(loaded, lastChangedIndex)
            val afterChange = harness.stateAt(loaded, lastChangedIndex + 1)
            assertTrue("expected the last DB-changing step to change state", beforeChange.diff(afterChange).isNotEmpty())
            val early = harness.stateAt(loaded, 8)
            val late = harness.stateAt(loaded, loaded.events.size)
            val diff = early.diff(late)
            assertTrue(diff.any { it.startsWith("+messages ") || it.startsWith("-messages ") || it.startsWith("+conversations ") })

            // 11) tampering with one hash is detected at that exact step
            val tampered = TraceJournal.fromJson(json)
            val badIndex = 4
            tampered.hashes[badIndex] = "0".repeat(64)
            val bad = harness.verify(tampered)
            try {
                assertFalse(bad.ok)
                assertEquals(badIndex + 1, bad.divergedAt)
            } finally {
                bad.close()
            }
        } finally {
            env.close()
        }
    }

    @Test
    fun logicalSnapshot_roundTripAndRestore() = runBlocking {
        val env = ScenarioEnvironment(context)
        try {
            env.execute(TraceAction.Incoming(1, "+1001", "snapshot me", env.clock.nowMillis(), 0, "content://sms/s1"))
            env.execute(TraceAction.Reconcile)
            val snapshot = env.captureSnapshot()
            val json = snapshot.toJsonString()
            val decoded = LogicalSnapshot.fromJsonString(json)
            assertEquals(snapshot.sha256(), decoded.sha256())
            assertEquals(snapshot.canonicalString(), decoded.canonicalString())

            val restored = ScenarioEnvironment(context)
            try {
                restored.snapshotter.restore(decoded)
                assertEquals(snapshot.sha256(), restored.captureSnapshot().sha256())
                assertNotNull(env.queries.conversationsPage(limit = 5).firstOrNull())
            } finally {
                restored.close()
            }
        } finally {
            env.close()
        }
    }
}
