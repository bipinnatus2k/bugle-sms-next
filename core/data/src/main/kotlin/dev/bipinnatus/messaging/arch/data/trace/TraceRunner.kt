package dev.bipinnatus.messaging.arch.data.trace

/** Records actions + per-step state hashes; optionally stores DB checkpoints every N steps. */
class TraceRunner(
    val env: ScenarioEnvironment,
    val journal: TraceJournal = TraceJournal(),
    private val checkpointEvery: Int = 0,
) {
    init {
        journal.metadata["initialSnapshot"] = SnapshotCodec.encode(env.snapshot)
        journal.metadata["initialClock"] = env.clock.nowMillis().toString()
    }

    suspend fun perform(action: TraceAction): String {
        env.execute(action)
        val snapshot = env.captureSnapshot()
        val hash = snapshot.sha256()
        val step = journal.events.size + 1
        val checkpoint = if (checkpointEvery > 0 && step % checkpointEvery == 0) snapshot else null
        journal.append(action, hash, checkpoint)
        return hash
    }

    suspend fun performAll(actions: List<TraceAction>) {
        for (action in actions) perform(action)
    }
}
