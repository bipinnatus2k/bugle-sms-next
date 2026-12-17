package dev.bipinnatus.messaging.arch

import dev.bipinnatus.messaging.arch.data.dataset.DatasetPreset
import dev.bipinnatus.messaging.arch.model.MessageProtocol
import dev.bipinnatus.messaging.arch.model.MessageState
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

    private suspend fun await(condition: suspend () -> Boolean) {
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

    @Test
    fun composerScheduledSendAndQuickReplyFlows() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as ValidationApp
        val controller = app.graph.controller
        val graph = app.graph

        controller.sendFromComposer("+15550001", "hello", 0, "sim-A", MessageProtocol.SMS, 0)
        await {
            controller.state.value.messages.any { it.text == "hello" && it.state == MessageState.OUTGOING_COMPLETE }
        }
        assertEquals(1, graph.transport.sends)

        controller.sendFromComposer("+15550002", "later", 0, "sim-A", MessageProtocol.SMS, 60)
        await { controller.state.value.lastAction?.contains("定时") == true }
        await { controller.state.value.messages.any { it.text == "later" } }
        // Scheduled message waits; nothing dispatched yet.
        assertEquals(1, graph.transport.sends)
        controller.advanceClock(61_000)
        await {
            controller.state.value.messages.any { it.text == "later" && it.state == MessageState.OUTGOING_COMPLETE }
        }
        assertEquals(2, graph.transport.sends)

        val firstConv = graph.queries.conversationByTitle("+15550001")!!.id
        controller.quickReplyFromNotification(firstConv, "via notification")
        await {
            graph.queries.messageWindowNewest(firstConv, 10)
                .any { it.text == "via notification" && it.state == MessageState.OUTGOING_COMPLETE }
        }
    }

    @Test
    fun mmsAndClassZeroFlows() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as ValidationApp
        val controller = app.graph.controller
        val graph = app.graph

        controller.setMmsTransportMode(MmsTransportMode.SUCCESS)
        controller.simulateIncomingMms("+15550003", "mms auto", autoDownload = true, expired = false)
        await {
            controller.state.value.messages.any { it.text == "mms auto" && it.state == MessageState.INCOMING_COMPLETE }
        }

        controller.simulateIncomingMms("+15550004", "mms manual", autoDownload = false, expired = false)
        await {
            controller.state.value.messages.any {
                it.text == "mms manual" && it.state == MessageState.INCOMING_YET_TO_MANUAL_DOWNLOAD
            }
        }
        val manualConv = controller.state.value.selectedId!!
        val manualId = graph.queries.messageWindowNewest(manualConv, 10).first { it.text == "mms manual" }.id
        controller.downloadMms(manualId)
        await { graph.queries.message(manualId)?.state == MessageState.INCOMING_COMPLETE }

        controller.setMmsTransportMode(MmsTransportMode.MANUAL_FAILURE)
        controller.simulateIncomingMms("+15550005", "mms fail", autoDownload = true, expired = false)
        await {
            controller.state.value.messages.any {
                it.text == "mms fail" && it.state == MessageState.INCOMING_DOWNLOAD_FAILED
            }
        }
        controller.simulateIncomingMms("+15550006", "mms expired", autoDownload = true, expired = true)
        await {
            controller.state.value.messages.any {
                it.text == "mms expired" && it.state == MessageState.INCOMING_EXPIRED_OR_NOT_AVAILABLE
            }
        }

        controller.simulateClassZero("+15550007", "flash one")
        controller.simulateClassZero("+15550007", "flash two")
        await { controller.state.value.classZeroVisible?.body == "flash one" }
        assertEquals(1, controller.state.value.classZeroQueued)
        controller.saveClassZero()
        await { controller.state.value.classZeroVisible?.body == "flash two" }
        await {
            val conv = graph.queries.conversationByTitle("+15550007")
            conv != null && graph.queries.messageWindowNewest(conv.id, 10).any { it.text == "flash one" }
        }
        controller.advanceClock(5 * 60 * 1000L)
        await { controller.state.value.classZeroVisible == null }
        await {
            val conv = graph.queries.conversationByTitle("+15550007")
            conv != null && graph.queries.messageWindowNewest(conv.id, 10).any { it.text == "flash two" }
        }
    }
}
