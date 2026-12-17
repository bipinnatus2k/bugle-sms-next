package dev.bipinnatus.messaging.arch

import dev.bipinnatus.messaging.arch.data.dataset.DatasetPreset
import dev.bipinnatus.messaging.arch.selfcheck.DeviceChecklist
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppControllerTest {

    private suspend fun await(condition: () -> Boolean) {
        withTimeout(15_000) {
            while (!condition()) delay(20)
        }
    }

    @Test
    fun scenarioDatasetSearchAndChecklistFlows() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as ValidationApp
        val controller = app.graph.controller

        controller.runScenario("send_retry_success")
        await { controller.state.value.scenarioResults["send_retry_success"] != null }
        val result = controller.state.value.scenarioResults.getValue("send_retry_success")
        assertTrue(result.summary, result.passed)
        assertTrue(result.stepResults.isNotEmpty())

        controller.loadDataset(DatasetPreset.SMALL, "42")
        await { controller.state.value.datasetStats != null && !controller.state.value.datasetBusy }
        val stats = controller.state.value.datasetStats!!
        assertEquals(20, stats.conversations)
        assertEquals(175, stats.messages)
        await { controller.state.value.conversations.size == 20 }

        controller.updateSearchQuery("验证码")
        controller.runSearch()
        await { controller.state.value.searchQuery == "验证码" && controller.state.value.searchResults.isNotEmpty() }

        val first = DeviceChecklist.items.first()
        controller.selectChecklistResult(first.id, true)
        controller.setChecklistNote(first.id, "测试备注")
        val checklistFile = File(app.filesDir, "device-checklist.json")
        await { checklistFile.exists() && checklistFile.readText().contains("测试备注") }
        val reloaded = DeviceChecklist.fromJson(checklistFile.readText())
        assertEquals(true, reloaded[first.id]?.passed)
        assertEquals("测试备注", reloaded[first.id]?.note)
    }
}
