package dev.bipinnatus.messaging.arch

import dev.bipinnatus.messaging.arch.selfcheck.ChecklistEntry
import dev.bipinnatus.messaging.arch.selfcheck.DeviceChecklist
import dev.bipinnatus.messaging.arch.selfcheck.SelfChecks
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
class AppSelfCheckTest {
    @Test
    fun selfChecksAllPass() = runBlocking {
        val results = SelfChecks.run(RuntimeEnvironment.getApplication())
        val failed = results.filter { !it.passed }
        assertTrue("self checks failed: $failed", failed.isEmpty())
        assertTrue("expected at least 12 checks, got ${results.size}", results.size >= 12)
    }

    @Test
    fun deviceChecklistSerializesAndReports() {
        val items = DeviceChecklist.items
        assertTrue("expected at least 10 checklist items", items.size >= 10)
        val entries = DeviceChecklist.initialEntries() +
            (items[0].id to ChecklistEntry(passed = true, note = "Android 15 / Pixel")) +
            (items[1].id to ChecklistEntry(passed = false, note = "未弹通知"))
        val roundTrip = DeviceChecklist.fromJson(DeviceChecklist.toJson(entries))
        assertEquals(true, roundTrip[items[0].id]?.passed)
        assertEquals("Android 15 / Pixel", roundTrip[items[0].id]?.note)
        assertEquals(false, roundTrip[items[1].id]?.passed)
        assertEquals(null, roundTrip[items[2].id]?.passed)

        val report = DeviceChecklist.report(roundTrip, "snapshot=test", 123456L)
        assertTrue(report.contains("PASS"))
        assertTrue(report.contains("FAIL"))
        assertTrue(report.contains("未记录"))
        assertTrue(report.contains("Android 15 / Pixel"))
    }
}
