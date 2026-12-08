package dev.bipinnatus.messaging.rcs.provider

import android.content.Intent
import dev.bipinnatus.messaging.core.rcs.contract.IRcsProvider
import dev.bipinnatus.messaging.core.rcs.contract.IRcsProviderCallback
import dev.bipinnatus.messaging.core.rcs.contract.RcsCallerCheck
import dev.bipinnatus.messaging.core.rcs.contract.RcsCallerDenial
import dev.bipinnatus.messaging.core.rcs.contract.RcsCallerVerdict
import dev.bipinnatus.messaging.core.rcs.contract.RcsContract
import dev.bipinnatus.messaging.core.rcs.contract.RcsIncomingMessage
import dev.bipinnatus.messaging.core.rcs.contract.RcsOutgoingMessage
import dev.bipinnatus.messaging.core.rcs.contract.RcsSubInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RcsProviderServiceTest {

    private class RecordingCallback : IRcsProviderCallback.Stub() {
        val events = mutableListOf<String>()

        override fun onRegistrationStateChanged(subId: Int, state: Int, reason: String?) {
            events += "reg:$subId:$state"
        }

        override fun onProvisioningStateChanged(subId: Int, state: Int) {
            events += "prov:$subId:$state"
        }

        override fun onIncomingMessage(message: RcsIncomingMessage?) {
            events += "in:${message?.messageId}"
        }

        override fun onMessageStatus(messageId: String?, status: Int, reason: String?) {
            events += "status:$messageId:$status"
        }

        override fun onOtpRequired(subId: Int) {
            events += "otp:$subId"
        }

        override fun onTosRequired(subId: Int, tosId: String?) {
            events += "tos:$subId:$tosId"
        }
    }

    private fun buildService(
        engine: FakeRcsEngine = FakeRcsEngine(),
        callerCheck: RcsCallerCheck = RcsCallerCheck {
            RcsCallerVerdict.Allowed(RcsContract.MAIN_APP_PACKAGE)
        },
    ): Pair<RcsProviderService, IRcsProvider> {
        val controller = Robolectric.buildService(RcsProviderService::class.java)
        val service = controller.get()
        service.engineFactory = { engine }
        service.callerCheckFactory = { callerCheck }
        controller.create()
        val provider = service.onBind(Intent(RcsContract.ACTION_BIND_RCS_PROVIDER)) as IRcsProvider
        return service to provider
    }

    private fun subInfo(subId: Int = 0) = RcsSubInfo(subId, subId, null, null, null)

    @Test
    fun attach_withAllowedCaller_issuesTokenAndReportsCaps() {
        val (_, provider) = buildService()

        val token = provider.attach(RecordingCallback(), RcsContract.VERSION)

        assertNotNull(token)
        assertTrue(token!!.isNotBlank())
        assertEquals(RcsContract.VERSION, provider.contractVersion)
        assertEquals("RCS Provider", provider.providerCaps.providerLabel)
    }

    @Test
    fun attach_withDeniedCaller_returnsNull() {
        val (_, provider) = buildService(
            callerCheck = RcsCallerCheck {
                RcsCallerVerdict.Denied(RcsCallerDenial.SIGNATURE_MISMATCH)
            },
        )

        assertNull(provider.attach(RecordingCallback(), RcsContract.VERSION))
    }

    @Test
    fun attach_withOutOfRangeContractVersion_returnsNull() {
        val (_, provider) = buildService()

        assertNull(provider.attach(RecordingCallback(), RcsContract.VERSION + 1))
        assertNull(provider.attach(RecordingCallback(), 0))
    }

    @Test
    fun startForSub_forwardsEngineCallbacksToAttachedClient() {
        val (_, provider) = buildService()
        val callback = RecordingCallback()
        val token = provider.attach(callback, RcsContract.VERSION)

        provider.startForSub(token, subInfo(0))

        assertEquals(
            listOf(
                "prov:0:${RcsContract.PROV_CONFIGURED}",
                "reg:0:${RcsContract.REG_REGISTERING}",
                "reg:0:${RcsContract.REG_REGISTERED}",
            ),
            callback.events,
        )
    }

    @Test
    fun otpScriptedEngine_reportsWaitingForOtp() {
        val (_, provider) = buildService(engine = FakeRcsEngine(requireOtp = true))
        val callback = RecordingCallback()
        val token = provider.attach(callback, RcsContract.VERSION)

        provider.startForSub(token, subInfo(0))

        assertEquals(
            listOf(
                "prov:0:${RcsContract.PROV_WAITING_FOR_OTP}",
                "otp:0",
            ),
            callback.events,
        )
    }

    @Test
    fun sendText_forwardsMessageAndReturnsEngineResult() {
        val engine = FakeRcsEngine()
        val (_, provider) = buildService(engine = engine)
        val token = provider.attach(RecordingCallback(), RcsContract.VERSION)
        val message = RcsOutgoingMessage("m1", 0, "+10086", "text/plain", "hi", null)

        val result = provider.sendText(token, message)

        assertTrue(result.accepted)
        assertEquals(listOf(message), engine.sentMessages)
    }

    @Test
    fun sendText_withoutToken_isRejectedAsNotAttached() {
        val (_, provider) = buildService()

        val result = provider.sendText(null, RcsOutgoingMessage("m1", 0, "+1", "text/plain", "hi", null))

        assertEquals(false, result.accepted)
        assertEquals(RcsContract.REASON_NOT_ATTACHED, result.reasonCode)
    }

    @Test
    fun detach_revokesToken() {
        val (_, provider) = buildService()
        val token = provider.attach(RecordingCallback(), RcsContract.VERSION)

        provider.detach(token)

        val result = provider.sendText(token, RcsOutgoingMessage("m1", 0, "+1", "text/plain", "hi", null))
        assertEquals(false, result.accepted)
        assertEquals(RcsContract.REASON_NOT_ATTACHED, result.reasonCode)
    }

    @Test
    fun engineInjectedIncoming_isBroadcastToAllAttachedClients() {
        val engine = FakeRcsEngine()
        val (_, provider) = buildService(engine = engine)
        val first = RecordingCallback()
        val second = RecordingCallback()
        provider.attach(first, RcsContract.VERSION)
        provider.attach(second, RcsContract.VERSION)

        engine.injectIncoming(
            RcsIncomingMessage("m9", 0, "+10086", "text/plain", "hi", 1L, null),
        )

        assertEquals(listOf("in:m9"), first.events)
        assertEquals(listOf("in:m9"), second.events)
    }
}
