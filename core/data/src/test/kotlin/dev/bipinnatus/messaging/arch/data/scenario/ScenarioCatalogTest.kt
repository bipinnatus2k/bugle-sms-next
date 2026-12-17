package dev.bipinnatus.messaging.arch.data.scenario

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScenarioCatalogTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun allBuiltInScenariosPass() = runBlocking {
        val runner = ScenarioRunner(context)
        val failures = ArrayList<String>()
        val definitions = ScenarioCatalog.all()
        assertTrue("catalog should have at least 12 scenarios", definitions.size >= 12)
        for (definition in definitions) {
            val result = runner.run(definition)
            if (!result.passed) failures.add("${definition.id}: ${result.summary}")
            assertEquals(definition.steps.size, result.stepResults.size)
        }
        assertTrue("scenario failures:\n${failures.joinToString("\n")}", failures.isEmpty())
    }

    @Test
    fun reproPackRoundTripAndReplay() = runBlocking {
        val runner = ScenarioRunner(context)
        val definition = ScenarioCatalog.byId("send_retry_success")!!
        val result = runner.run(definition)
        assertTrue(result.summary, result.passed)

        val pack = ReproPack.fromResult(result)
        val json = pack.toJson(includeCheckpoints = true)
        val parsed = ReproPack.fromJson(json)
        assertEquals(result.journal.events.size, parsed.journal.events.size)
        assertEquals(definition.id, parsed.metadata["scenarioId"])

        val replay = runner.replayPack(json)
        assertTrue("replay failures: ${replay.failures}", replay.ok)
        assertEquals(result.journal.events.size, replay.steps.size)
    }

    @Test
    fun tamperedReproPackDivergesAtFirstChangedStep() = runBlocking {
        val runner = ScenarioRunner(context)
        val definition = ScenarioCatalog.byId("send_retry_success")!!
        val result = runner.run(definition)
        val original = ReproPack.fromResult(result)
        // Tamper with the first send event's body while keeping the original hashes.
        val events = original.journal.events.toMutableList()
        val sendIndex = events.indexOfFirst { it.kind == "SEND" }
        assertTrue(sendIndex >= 0)
        val ev = events[sendIndex]
        events[sendIndex] = ev.copy(payload = ev.payload + ("body" to "被篡改的内容"))
        val tamperedJournal = dev.bipinnatus.messaging.arch.data.trace.TraceJournal(
            metadata = LinkedHashMap(original.journal.metadata),
            events = events,
            hashes = ArrayList(original.journal.hashes),
        )
        val tampered = ReproPack(tamperedJournal, original.metadata)
        val replay = runner.replayPack(tampered.toJson(includeCheckpoints = false))
        assertTrue("tampered replay should fail", !replay.ok)
        assertTrue(replay.failures.any { it.contains("${sendIndex + 1}") })
    }
}
