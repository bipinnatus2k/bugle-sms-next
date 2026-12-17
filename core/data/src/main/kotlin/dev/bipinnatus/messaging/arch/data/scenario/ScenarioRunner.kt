package dev.bipinnatus.messaging.arch.data.scenario

import android.content.Context
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.notification.NotificationPublisher
import dev.bipinnatus.messaging.arch.data.notification.NotificationSink
import dev.bipinnatus.messaging.arch.data.notification.RenderedNotification
import dev.bipinnatus.messaging.arch.data.trace.LogicalSnapshot
import dev.bipinnatus.messaging.arch.data.trace.ScenarioEnvironment
import dev.bipinnatus.messaging.arch.data.trace.SnapshotCodec
import dev.bipinnatus.messaging.arch.data.trace.TraceAction
import dev.bipinnatus.messaging.arch.data.trace.TraceJournal
import dev.bipinnatus.messaging.arch.data.trace.TraceRunner
import dev.bipinnatus.messaging.arch.model.LockState
import dev.bipinnatus.messaging.arch.model.MessageState
import dev.bipinnatus.messaging.arch.model.PermissionSnapshot
import dev.bipinnatus.messaging.arch.model.PlatformSnapshot
import dev.bipinnatus.messaging.arch.model.SimIdentity
import dev.bipinnatus.messaging.arch.model.SmsResultCodes
import dev.bipinnatus.messaging.arch.model.SmsRole
import dev.bipinnatus.messaging.arch.model.UserRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Executes a ScenarioDefinition against a fresh ScenarioEnvironment and records the trace. */
class ScenarioRunner(private val context: Context) {

    suspend fun run(definition: ScenarioDefinition): ScenarioResult = withContext(Dispatchers.IO) {
        val env = ScenarioEnvironment(context)
        val runner = TraceRunner(env)
        val stepResults = ArrayList<ScenarioStepResult>()
        val failures = ArrayList<String>()
        try {
            var previous = env.captureSnapshot()
            definition.steps.forEachIndexed { index, step ->
                runner.perform(step.action)
                val snapshot = env.captureSnapshot()
                val hash = snapshot.sha256()
                val diff = previous.diff(snapshot)
                stepResults.add(ScenarioStepResult(index, step.label, hash, diff, snapshot))
                previous = snapshot
            }
            for (assertion in definition.assertions) {
                val failure = assertion.check(env)
                if (failure != null) failures.add(failure)
            }
            val summary = if (failures.isEmpty()) {
                "通过：${definition.expected}"
            } else {
                "失败（${failures.size} 项）：${failures.joinToString("；")}"
            }
            ScenarioResult(
                scenarioId = definition.id,
                title = definition.title,
                passed = failures.isEmpty(),
                failures = failures,
                summary = summary,
                stepResults = stepResults,
                journal = runner.journal,
            )
        } finally {
            env.close()
        }
    }

    /**
     * Imports a repro-pack JSON (journal + optional checkpoints) into a fresh environment,
     * verifies hashes step by step and returns a replay result for the time-travel UI.
     */
    suspend fun replayPack(json: String): PackReplay = withContext(Dispatchers.IO) {
        val pack = ReproPack.fromJson(json)
        val journal = pack.journal
        val env = ScenarioEnvironment(
            context = context,
            initialSnapshot = journal.metadata["initialSnapshot"]?.let { SnapshotCodec.decode(it) }
                ?: PlatformSnapshot(activeSims = listOf(SimIdentity(0, "sim-A"))),
            initialClock = journal.metadata["initialClock"]?.toLongOrNull() ?: 1_000_000L,
        )
        val steps = ArrayList<ScenarioStepResult>()
        val failures = ArrayList<String>()
        try {
            var previous = env.captureSnapshot()
            journal.events.forEachIndexed { index, event ->
                val action = event.toAction()
                env.execute(action)
                val snapshot = env.captureSnapshot()
                val actual = snapshot.sha256()
                val expected = journal.hashes.getOrNull(index)
                val diff = previous.diff(snapshot)
                steps.add(
                    ScenarioStepResult(
                        stepIndex = index,
                        label = describeAction(action),
                        stateHash = actual,
                        diff = diff,
                        snapshot = snapshot,
                    ),
                )
                if (expected != null && expected != actual) {
                    failures.add("第 ${index + 1} 步状态 hash 与记录不一致（期望 ${expected.take(12)}…，实际 ${actual.take(12)}…）")
                }
                previous = snapshot
            }
            PackReplay(
                ok = failures.isEmpty(),
                failures = failures,
                steps = steps,
                metadata = pack.metadata,
            )
        } finally {
            env.close()
        }
    }

    companion object {
        /** Human-readable description of a trace action for the timeline UI. */
        fun describeAction(action: TraceAction): String = when (action) {
            is TraceAction.Incoming -> "收到短信（${action.sender}）：${action.body.take(24)}"
            is TraceAction.SetSnapshot -> "平台状态变化：${describeSnapshot(action.snapshot)}"
            is TraceAction.Send -> "发送短信：${action.body.take(24)}"
            is TraceAction.SetTransportMode -> "传输结果模式 → ${action.mode}"
            is TraceAction.SetGatewayFail -> "telephony 回写失败 → ${action.fail}"
            is TraceAction.Receipt -> "收到发送回执（code=${action.code}）"
            is TraceAction.DeliveryReport -> "收到送达报告（code=${action.resultCode}）"
            is TraceAction.Resend -> "用户点击重发"
            is TraceAction.MarkRead -> "标记会话已读"
            is TraceAction.MarkSeen -> "列表已见（静默）"
            is TraceAction.Dismiss -> "划掉通知"
            TraceAction.Reconcile -> "对账（队列 + 通知）"
            is TraceAction.AdvanceClock -> "时间前进 ${action.ms}ms"
            TraceAction.ProcessKill -> "进程被杀"
            TraceAction.Reboot -> "设备重启"
            is TraceAction.InterruptInFlight -> "发送途中进程死亡"
            is TraceAction.ProviderAdd -> "Provider 新增一行：${action.body.take(24)}"
            TraceAction.Sync -> "同步 Provider 数据"
            TraceAction.ReconcileUnlock -> "解锁后导入暂存（spool）"
        }

        private fun describeSnapshot(snapshot: PlatformSnapshot): String {
            val parts = ArrayList<String>()
            if (snapshot.userRole != UserRole.PRIMARY) parts.add("副用户")
            if (snapshot.smsRole != SmsRole.DEFAULT_APP) parts.add("非默认短信应用")
            if (snapshot.lockState == LockState.LOCKED) parts.add("已锁屏")
            parts.add("SIM=" + snapshot.activeSims.joinToString(",") { it.simId }.ifEmpty { "无" })
            parts.add("radio=" + snapshot.radioState)
            parts.add("network=" + snapshot.networkState)
            if (!snapshot.permissions.smsSend) parts.add("缺发送权限")
            if (!snapshot.permissions.smsReceive) parts.add("缺接收权限")
            return parts.joinToString(" / ")
        }
    }
}

data class PackReplay(
    val ok: Boolean,
    val failures: List<String>,
    val steps: List<ScenarioStepResult>,
    val metadata: Map<String, String>,
)

/** Export/import container for a trace journal + optional checkpoints + human summary. */
data class ReproPack(
    val journal: TraceJournal,
    val metadata: Map<String, String>,
) {
    fun toJson(includeCheckpoints: Boolean = true): String {
        val root = JSONObject()
        root.put("format", "arch-validation-repro-pack")
        root.put("version", 1)
        val meta = JSONObject()
        for ((k, v) in metadata) meta.put(k, v)
        root.put("metadata", meta)
        root.put("journal", JSONObject(journal.toJson(includeCheckpoints = includeCheckpoints)))
        return root.toString()
    }

    companion object {
        fun fromJson(text: String): ReproPack {
            val root = JSONObject(text)
            val meta = LinkedHashMap<String, String>()
            root.optJSONObject("metadata")?.let { m ->
                for (key in m.keys()) meta[key] = m.getString(key)
            }
            val journal = TraceJournal.fromJson(root.getJSONObject("journal").toString())
            return ReproPack(journal, meta)
        }

        fun fromResult(result: ScenarioResult): ReproPack = ReproPack(
            journal = result.journal,
            metadata = mapOf(
                "scenarioId" to result.scenarioId,
                "title" to result.title,
                "passed" to result.passed.toString(),
                "summary" to result.summary,
            ),
        )
    }
}
