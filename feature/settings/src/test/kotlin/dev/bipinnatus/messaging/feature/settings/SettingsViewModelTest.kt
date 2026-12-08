package dev.bipinnatus.messaging.feature.settings

import app.cash.turbine.test
import dev.bipinnatus.messaging.core.domain.GeneralSettings
import dev.bipinnatus.messaging.core.domain.MmsTransportPreference
import dev.bipinnatus.messaging.core.domain.RcsControl
import dev.bipinnatus.messaging.core.domain.RcsControlResult
import dev.bipinnatus.messaging.core.domain.RcsEvent
import dev.bipinnatus.messaging.core.domain.RcsSendFailure
import dev.bipinnatus.messaging.core.domain.SettingsRepository
import dev.bipinnatus.messaging.core.domain.SettingsSelfRow
import dev.bipinnatus.messaging.core.domain.SubscriptionSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** S1/U5 设置三屏 VM 测试(fake 仓库;存储零漂移由 :app 的 LegacySettingsRepositoryPrefsTest 守卫)。 */
@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    private class FakeSettingsRepository : SettingsRepository {
        // S10/T10.6 补接口新成员(滑动偏好活流;本测试不触达)。
        override fun observeSwipeToDelete(): kotlinx.coroutines.flow.Flow<Boolean> =
            kotlinx.coroutines.flow.flowOf(false)

        var general = GeneralSettings(
            isDefaultSmsApp = true, defaultSmsAppLabel = "Messaging",
            sendSound = true, swipeToDelete = false,
        )
        val selfRows = MutableStateFlow<List<SettingsSelfRow>>(emptyList())
        var subscription = SubscriptionSettings(
            subId = 0, groupMmsAllowed = true, deliveryReportsAllowed = true,
            groupMmsEnabled = true, displayPhoneNumber = "+8610086",
            autoRetrieveMms = true, autoRetrieveMmsWhenRoaming = false,
            deliveryReports = false, editable = true,
        )
        var transport = MmsTransportPreference.AUTO
        val calls = mutableListOf<String>()

        override suspend fun getGeneralSettings(): GeneralSettings = general
        override suspend fun setSendSound(enabled: Boolean) {
            calls += "sendSound=$enabled"; general = general.copy(sendSound = enabled)
        }

        override suspend fun setSwipeToDelete(enabled: Boolean) {
            calls += "swipe=$enabled"; general = general.copy(swipeToDelete = enabled)
        }

        override fun observeSelfRows(): Flow<List<SettingsSelfRow>> = selfRows
        override suspend fun getSubscriptionSettings(subId: Int): SubscriptionSettings =
            subscription.copy(subId = subId)

        override suspend fun setGroupMms(subId: Int, enabled: Boolean) {
            calls += "groupMms=$subId,$enabled"
        }

        override suspend fun setPhoneNumber(subId: Int, rawInput: String) {
            calls += "phone=$subId,$rawInput"
        }

        override suspend fun setAutoRetrieveMms(subId: Int, enabled: Boolean) {
            calls += "autoRetrieve=$subId,$enabled"
        }

        override suspend fun setAutoRetrieveMmsWhenRoaming(subId: Int, enabled: Boolean) {
            calls += "roaming=$subId,$enabled"
        }

        override suspend fun setDeliveryReports(subId: Int, enabled: Boolean) {
            calls += "delivery=$subId,$enabled"
        }

        // 补接口新成员(u9)。
        override suspend fun setSpamFilter(subId: Int, enabled: Boolean) {
            calls += "spamfilter=$subId,$enabled"
        }

        override suspend fun getMmsTransportMode(): MmsTransportPreference = transport
        override suspend fun setMmsTransportMode(mode: MmsTransportPreference) {
            calls += "transport=$mode"; transport = mode
        }
    }

    private val repo = FakeSettingsRepository()
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() { Dispatchers.setMain(dispatcher) }

    @After
    fun tearDown() { Dispatchers.resetMain() }

    @Test
    fun hub_leadsWithGeneralRow_thenRepositoryRows() = runTest(dispatcher) {
        val vm = SettingsHubViewModel(repo, FakeRcsClient())
        vm.rows.test {
            assertEquals("初始为空列表", emptyList<SettingsHubRow>(), awaitItem())
            repo.selfRows.value = listOf(
                SettingsSelfRow(0, "SIM 卡 “卡一”", "+8610086"),
                SettingsSelfRow(1, "SIM 卡 “卡二”", "未知号码"),
            )
            val rows = awaitItem()
            assertEquals(3, rows.size)
            assertEquals(SettingsHubRow.General, rows[0])
            assertEquals(0, (rows[1] as SettingsHubRow.Subscription).subId)
            assertEquals(1, (rows[2] as SettingsHubRow.Subscription).subId)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun hub_hidesRcsRowWhenUnavailable_andShowsItWhenConnected() = runTest(dispatcher) {
        val rcs = FakeRcsClient(
            dev.bipinnatus.messaging.core.domain.RcsState(
                availability = dev.bipinnatus.messaging.core.domain.RcsAvailability.AVAILABLE,
                providerLabel = "RCS Provider",
                contractVersion = 1,
            ),
        )
        val vm = SettingsHubViewModel(repo, rcs)
        vm.rows.test {
            assertEquals("初始为空列表", emptyList<SettingsHubRow>(), awaitItem())
            repo.selfRows.value = listOf(SettingsSelfRow(0, "SIM 卡 “卡一”", "+8610086"))
            val connected = awaitItem()
            assertTrue(
                "RCS row must appear while the Provider is available",
                connected.any { it is SettingsHubRow.Rcs },
            )
            assertEquals(
                "RCS Provider",
                (connected.first { it is SettingsHubRow.Rcs } as SettingsHubRow.Rcs).title,
            )

            rcs.state.value = dev.bipinnatus.messaging.core.domain.RcsState(
                availability = dev.bipinnatus.messaging.core.domain.RcsAvailability.UNAVAILABLE,
            )
            val unavailable = awaitItem()
            assertTrue(
                "no RCS entry when the Provider is unavailable",
                unavailable.none { it is SettingsHubRow.Rcs },
            )
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun perSub_rcsSwitch_persistsAndSendsStopOrStart() = runTest(dispatcher) {
        val rcs = FakeRcsClient()
        val switch = FakeRcsSwitchStore(enabled = true)
        val vm = PerSubscriptionSettingsViewModel(repo, rcs, switch, subId = 3)
        runCurrent()

        vm.setRcsEnabled(false)
        runCurrent()

        assertEquals(listOf(3 to false), switch.writes)
        assertTrue(rcs.controlCommands.contains(RcsControl.StopSubscription(3)))
        assertFalse(vm.state.value.rcsEnabled)

        vm.setRcsEnabled(true)
        runCurrent()

        assertEquals(listOf(3 to false, 3 to true), switch.writes)
        assertTrue(rcs.controlCommands.contains(RcsControl.StartSubscription(3)))
    }

    @Test
    fun perSub_otp_rejectionKeepsDialog_andSuccessClosesIt() = runTest(dispatcher) {
        val rcs = FakeRcsClient()
        var result: RcsControlResult = RcsControlResult.Rejected(
            RcsSendFailure.INVALID_OTP,
            "invalid code",
        )
        rcs.controlHandler = { result }
        val vm = PerSubscriptionSettingsViewModel(repo, rcs, FakeRcsSwitchStore(), subId = 3)
        runCurrent()

        // OTP-required event opens the dialog.
        rcs.emitForTest(RcsEvent.OtpRequired(3))
        runCurrent()
        assertTrue(vm.state.value.rcsOtpRequired)

        vm.submitRcsOtp("000000")
        runCurrent()
        assertEquals("invalid code", vm.state.value.rcsOtpError)
        assertTrue("retryable: dialog stays open", vm.state.value.rcsOtpRequired)
        assertEquals(RcsControl.SubmitOtp(3, "000000"), rcs.controlCommands.last())

        result = RcsControlResult.Success
        vm.submitRcsOtp("123456")
        runCurrent()
        assertFalse(vm.state.value.rcsOtpRequired)
        assertEquals(null, vm.state.value.rcsOtpError)
    }

    @Test
    fun perSub_tosRequirement_opensDialog_andConsentIsSent() = runTest(dispatcher) {
        val rcs = FakeRcsClient()
        val vm = PerSubscriptionSettingsViewModel(repo, rcs, FakeRcsSwitchStore(), subId = 3)
        runCurrent()

        rcs.emitForTest(RcsEvent.TosRequired(3, "tos-v1"))
        runCurrent()
        assertEquals("tos-v1", vm.state.value.rcsTosId)

        vm.submitRcsTos(accepted = true)
        runCurrent()

        assertEquals(null, vm.state.value.rcsTosId)
        assertEquals(
            RcsControl.SubmitTosConsent(3, "tos-v1", true),
            rcs.controlCommands.last(),
        )
    }

    @Test
    fun general_refresh_pullsRuntimeState_transportIncluded() = runTest(dispatcher) {
        val vm = GeneralSettingsViewModel(repo)
        repo.transport = MmsTransportPreference.PLATFORM
        vm.refresh()
        runCurrent()
        assertEquals(
            MmsTransportPreference.PLATFORM,
            vm.state.value.transportMode,
        )
        assertEquals("Messaging", vm.state.value.defaultSmsAppLabel)
    }

    @Test
    fun general_setters_optimisticUpdate_andDelegate() = runTest(dispatcher) {
        val vm = GeneralSettingsViewModel(repo)
        vm.setSendSound(false)
        vm.setSwipeToDelete(true)
        vm.setTransportMode(MmsTransportPreference.HTTP)
        runCurrent()
        assertEquals(false, vm.state.value.sendSound)
        assertEquals(true, vm.state.value.swipeToDelete)
        assertEquals(MmsTransportPreference.HTTP, vm.state.value.transportMode)
        assertEquals(
            listOf("sendSound=false", "swipe=true", "transport=HTTP"),
            repo.calls,
        )
    }

    @Test
    fun perSub_refresh_mapsCarrierGates_andEditable() = runTest(dispatcher) {
        val vm = PerSubscriptionSettingsViewModel(repo, FakeRcsClient(), FakeRcsSwitchStore(), subId = 5)
        vm.refresh()
        runCurrent()
        assertTrue(vm.state.value.loaded)
        assertTrue(vm.state.value.groupMmsAllowed)
        assertEquals("+8610086", vm.state.value.displayPhoneNumber)
        vm.setAutoRetrieveMms(false)
        runCurrent()
        assertEquals(false, vm.state.value.autoRetrieveMms)
        assertTrue(repo.calls.contains("autoRetrieve=5,false"))
    }

    @Test
    fun perSub_setPhoneNumber_delegates_andRefreshes() = runTest(dispatcher) {
        val vm = PerSubscriptionSettingsViewModel(repo, FakeRcsClient(), FakeRcsSwitchStore(), subId = 3)
        vm.setPhoneNumber("+86139")
        runCurrent()
        assertEquals(listOf("phone=3,+86139"), repo.calls)
        // 刷新后状态回到仓库值(显示号码)。
        assertEquals("+8610086", vm.state.value.displayPhoneNumber)
    }
}
