package dev.bipinnatus.messaging.arch.data.trace

import android.content.Context
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.SimIdentity

/**
 * Replays a [TraceJournal] against a fresh in-memory environment and verifies that every
 * recorded step hash (and optional checkpoint snapshot) matches. Also supports stateTime
 * inspection and row-level diffs between arbitrary steps ("logical time travel").
 */
class ReplayHarness(private val context: Context) {

    data class ReplayResult(
        val ok: Boolean,
        /** 1-based event number where divergence was detected, or null when ok. */
        val divergedAt: Int? = null,
        val expectedHash: String? = null,
        val actualHash: String? = null,
        val environment: ScenarioEnvironment? = null,
    ) {
        fun close() {
            environment?.close()
        }
    }

    private fun initialSnapshot(journal: TraceJournal): PlatformSnapshot =
        journal.metadata["initialSnapshot"]?.let { SnapshotCodec.decode(it) }
            ?: PlatformSnapshot(activeSims = listOf(SimIdentity(0, "sim-A")))

    private fun initialClock(journal: TraceJournal): Long =
        journal.metadata["initialClock"]?.toLongOrNull() ?: 1_000_000L

    suspend fun replay(
        journal: TraceJournal,
        untilStep: Int = journal.events.size,
        verifyHashes: Boolean = true,
        environment: ScenarioEnvironment? = null,
    ): ReplayResult {
        val env = environment ?: ScenarioEnvironment(
            context = context,
            initialSnapshot = initialSnapshot(journal),
            initialClock = initialClock(journal),
        )
        val limit = minOf(untilStep, journal.events.size)
        for (i in 0 until limit) {
            val action = journal.events[i].toAction()
            env.execute(action)
            if (verifyHashes) {
                val captured = env.captureSnapshot()
                val actual = captured.sha256()
                val expected = journal.hashes.getOrNull(i)
                if (expected != null && expected != actual) {
                    return ReplayResult(false, i + 1, expected, actual, env)
                }
                val expectedCheckpoint = journal.checkpoints[i + 1]
                if (expectedCheckpoint != null &&
                    expectedCheckpoint.canonicalString() != captured.canonicalString()
                ) {
                    return ReplayResult(
                        false, i + 1, expectedCheckpoint.sha256(), actual, env,
                    )
                }
            }
        }
        return ReplayResult(true, environment = env)
    }

    suspend fun verify(journal: TraceJournal): ReplayResult = replay(journal)

    /** State after [step] events; uses a recorded checkpoint when available, else replays. */
    suspend fun stateAt(journal: TraceJournal, step: Int): LogicalSnapshot {
        journal.checkpoints[step]?.let { return it }
        val result = replay(journal, untilStep = step, verifyHashes = false)
        val env = result.environment ?: error("replay did not create an environment")
        return try {
            env.captureSnapshot()
        } finally {
            env.close()
        }
    }

    suspend fun diff(journal: TraceJournal, fromStep: Int, toStep: Int): List<String> =
        stateAt(journal, fromStep).diff(stateAt(journal, toStep))
}
