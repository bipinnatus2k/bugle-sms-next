package dev.bipinnatus.messaging.arch.data.scenario

import dev.bipinnatus.messaging.arch.data.trace.LogicalSnapshot
import dev.bipinnatus.messaging.arch.data.trace.ScenarioEnvironment
import dev.bipinnatus.messaging.arch.data.trace.TraceAction
import dev.bipinnatus.messaging.arch.data.trace.TraceJournal

/**
 * A named, human-readable verification scenario: a scripted sequence of external
 * actions (the same TraceAction vocabulary the trace journal records), a plain-language
 * expectation, and assertions checked after the script runs.
 */
data class ScenarioDefinition(
    val id: String,
    val title: String,
    val purpose: String,
    /** What a human should observe; shown in the UI card. */
    val expected: String,
    val category: ScenarioCategory,
    /** Scripted steps: label + action. Labels are human-readable step descriptions. */
    val steps: List<ScenarioStep>,
    /** Assertions over the final ScenarioEnvironment. */
    val assertions: List<ScenarioAssertion>,
    /** Optional manual observation checklist items (for things a machine cannot assert). */
    val manualChecks: List<String> = emptyList(),
)

data class ScenarioStep(val label: String, val action: TraceAction)

enum class ScenarioCategory(val label: String) {
    SENDING("发送与重试"),
    RECOVERY("崩溃与恢复"),
    CARRIER("SIM / 运营商 / 权限"),
    NOTIFICATION("通知"),
    SYSTEM("系统面（锁屏 / 副用户 / 同步）"),
    ENCODING("编码与内容"),
}

/** Final-state assertion with human-readable failure description. */
fun interface ScenarioAssertion {
    /** Returns null on pass, or a human-readable failure description. */
    suspend fun check(env: ScenarioEnvironment): String?
}

data class ScenarioStepResult(
    val stepIndex: Int,
    val label: String,
    val stateHash: String,
    /** Row-level diff from the previous state to this step (empty for step 0). */
    val diff: List<String> = emptyList(),
    val snapshot: LogicalSnapshot? = null,
)

data class ScenarioResult(
    val scenarioId: String,
    val title: String,
    val passed: Boolean,
    /** Human-readable failure reasons (empty when passed). */
    val failures: List<String>,
    /** One-line summary of the outcome in user language. */
    val summary: String,
    val stepResults: List<ScenarioStepResult>,
    val journal: TraceJournal,
)
