package dev.bipinnatus.messaging.arch.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val NOW = 1_000_000L
private const val SUB_ID = 1
private const val SIM_ID = "sim-1"

class SendPolicyTest {

    private val sim = SimIdentity(subId = SUB_ID, simId = SIM_ID)
    private val healthySnapshot = PlatformSnapshot(
        userRole = UserRole.PRIMARY,
        smsRole = SmsRole.DEFAULT_APP,
        lockState = LockState.UNLOCKED,
        activeSims = listOf(sim),
        radioState = RadioState.ON,
        networkState = NetworkState.CONNECTED,
    )

    private fun smsItem(
        retryStartTimestamp: Long = NOW,
        routeSubId: Int = SUB_ID,
        routeSimId: String = SIM_ID,
    ) = OutboxItem(
        messageId = 1L,
        status = MessageState.OUTGOING_YET_TO_SEND,
        protocol = MessageProtocol.SMS,
        retryStartTimestamp = retryStartTimestamp,
        nextAttemptAt = NOW,
        routeSubId = routeSubId,
        routeSimId = routeSimId,
    )

    private fun mmsItem(
        retryStartTimestamp: Long = NOW,
        routeSubId: Int = SUB_ID,
        routeSimId: String = SIM_ID,
        mmsExpiryMillis: Long? = null,
    ) = OutboxItem(
        messageId = 2L,
        status = MessageState.OUTGOING_YET_TO_SEND,
        protocol = MessageProtocol.MMS,
        retryStartTimestamp = retryStartTimestamp,
        nextAttemptAt = NOW,
        routeSubId = routeSubId,
        routeSimId = routeSimId,
        mmsExpiryMillis = mmsExpiryMillis,
    )

    // ---- SmsResultPolicy: new policy ----

    @Test
    fun newPolicy_allOk_isSent() {
        val outcome = SmsResultPolicy.classifyAggregate(
            listOf(SmsResultCodes.RESULT_OK, SmsResultCodes.RESULT_OK),
        )
        assertEquals(SmsAttemptOutcome(SendOutcome.SENT, FailureReason.NONE), outcome)
    }

    @Test
    fun newPolicy_noService_isRetryable() {
        val outcome = SmsResultPolicy.classifyAggregate(
            listOf(SmsResultCodes.RESULT_ERROR_NO_SERVICE),
        )
        assertEquals(SmsAttemptOutcome(SendOutcome.RETRYABLE, FailureReason.NO_SERVICE), outcome)
    }

    @Test
    fun newPolicy_genericFailure_isRetryable() {
        val outcome = SmsResultPolicy.classifyAggregate(
            listOf(SmsResultCodes.RESULT_ERROR_GENERIC_FAILURE),
        )
        assertEquals(SmsAttemptOutcome(SendOutcome.RETRYABLE, FailureReason.GENERIC_FAILURE), outcome)
    }

    @Test
    fun newPolicy_mixedOkAndNoService_isRetryable() {
        val outcome = SmsResultPolicy.classifyAggregate(
            listOf(SmsResultCodes.RESULT_OK, SmsResultCodes.RESULT_ERROR_NO_SERVICE),
        )
        assertEquals(SmsAttemptOutcome(SendOutcome.RETRYABLE, FailureReason.NO_SERVICE), outcome)
    }

    @Test
    fun newPolicy_nullPdu_isTerminal() {
        val outcome = SmsResultPolicy.classifyAggregate(
            listOf(SmsResultCodes.RESULT_OK, SmsResultCodes.RESULT_ERROR_NULL_PDU),
        )
        assertEquals(SmsAttemptOutcome(SendOutcome.TERMINAL, FailureReason.NULL_PDU), outcome)
    }

    @Test
    fun newPolicy_radioOff_waitsRadio() {
        val outcome = SmsResultPolicy.classifyAggregate(
            listOf(SmsResultCodes.RESULT_ERROR_RADIO_OFF),
        )
        assertEquals(SmsAttemptOutcome(SendOutcome.WAIT_RADIO, FailureReason.RADIO_OFF), outcome)
    }

    @Test
    fun newPolicy_emergencyWithAnyFailure_isTerminalEmergencyNumber() {
        val failingPartLists = listOf(
            listOf(SmsResultCodes.RESULT_ERROR_NO_SERVICE),
            listOf(SmsResultCodes.RESULT_ERROR_GENERIC_FAILURE),
            listOf(SmsResultCodes.RESULT_ERROR_RADIO_OFF),
            listOf(SmsResultCodes.RESULT_ERROR_NULL_PDU),
            listOf(SmsResultCodes.RESULT_OK, SmsResultCodes.RESULT_ERROR_NO_SERVICE),
        )
        for (codes in failingPartLists) {
            assertEquals(
                SmsAttemptOutcome(SendOutcome.TERMINAL, FailureReason.EMERGENCY_NUMBER),
                SmsResultPolicy.classifyAggregate(codes, emergency = true),
            )
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun newPolicy_emptyCodes_throws() {
        SmsResultPolicy.classifyAggregate(emptyList())
    }

    // ---- SmsResultPolicy: legacy policy ----

    @Test
    fun legacyPolicy_noService_isRetryable() {
        val outcome = SmsResultPolicy.classifyAggregate(
            listOf(SmsResultCodes.RESULT_ERROR_NO_SERVICE),
            legacy = true,
        )
        assertEquals(SmsAttemptOutcome(SendOutcome.RETRYABLE, FailureReason.NO_SERVICE), outcome)
    }

    @Test
    fun legacyPolicy_radioOff_isTerminal() {
        val outcome = SmsResultPolicy.classifyAggregate(
            listOf(SmsResultCodes.RESULT_ERROR_RADIO_OFF),
            legacy = true,
        )
        assertEquals(SmsAttemptOutcome(SendOutcome.TERMINAL, FailureReason.RADIO_OFF), outcome)
        assertEquals(
            SmsAttemptOutcome(SendOutcome.WAIT_RADIO, FailureReason.RADIO_OFF),
            SmsResultPolicy.classifyAggregate(listOf(SmsResultCodes.RESULT_ERROR_RADIO_OFF)),
        )
    }

    @Test
    fun legacyPolicy_genericFailure_isTerminal() {
        val outcome = SmsResultPolicy.classifyAggregate(
            listOf(SmsResultCodes.RESULT_ERROR_GENERIC_FAILURE),
            legacy = true,
        )
        assertEquals(SmsAttemptOutcome(SendOutcome.TERMINAL, FailureReason.GENERIC_FAILURE), outcome)
        assertEquals(
            SmsAttemptOutcome(SendOutcome.RETRYABLE, FailureReason.GENERIC_FAILURE),
            SmsResultPolicy.classifyAggregate(listOf(SmsResultCodes.RESULT_ERROR_GENERIC_FAILURE)),
        )
    }

    @Test
    fun legacyPolicy_unknownCode_isTerminal() {
        val outcome = SmsResultPolicy.classifyAggregate(listOf(99), legacy = true)
        assertEquals(SmsAttemptOutcome(SendOutcome.TERMINAL, FailureReason.GENERIC_FAILURE), outcome)
    }

    @Test
    fun legacyPolicy_allOk_isSent() {
        val outcome = SmsResultPolicy.classifyAggregate(
            listOf(SmsResultCodes.RESULT_OK, SmsResultCodes.RESULT_OK),
            legacy = true,
        )
        assertEquals(SmsAttemptOutcome(SendOutcome.SENT, FailureReason.NONE), outcome)
    }

    // ---- SmsResultPolicy helpers ----

    @Test
    fun timeoutHelper_isRetryableTimeout() {
        assertEquals(
            SmsAttemptOutcome(SendOutcome.RETRYABLE, FailureReason.TIMEOUT),
            SmsResultPolicy.timeout(),
        )
    }

    @Test
    fun invalidHelper_isTerminalEmptyAddress() {
        assertEquals(
            SmsAttemptOutcome(SendOutcome.TERMINAL, FailureReason.EMPTY_ADDRESS),
            SmsResultPolicy.invalid(),
        )
    }

    // ---- MmsFailurePolicy ----

    @Test
    fun retrieveStatus_okMapsToNone() {
        assertEquals(MmsErrorKind.NONE, MmsFailurePolicy.classifyRetrieveStatus(0x80))
    }

    @Test
    fun retrieveStatus_transientRangeMapsToAutoRetry() {
        assertEquals(MmsErrorKind.AUTO_RETRY, MmsFailurePolicy.classifyRetrieveStatus(0xC0))
        assertEquals(MmsErrorKind.AUTO_RETRY, MmsFailurePolicy.classifyRetrieveStatus(0xC2))
        assertEquals(MmsErrorKind.AUTO_RETRY, MmsFailurePolicy.classifyRetrieveStatus(0xDF))
    }

    @Test
    fun retrieveStatus_permanentRangeMapsToNoRetry() {
        assertEquals(MmsErrorKind.NO_RETRY, MmsFailurePolicy.classifyRetrieveStatus(0xE0))
        assertEquals(MmsErrorKind.NO_RETRY, MmsFailurePolicy.classifyRetrieveStatus(0xE3))
        assertEquals(MmsErrorKind.NO_RETRY, MmsFailurePolicy.classifyRetrieveStatus(0xFF))
    }

    @Test
    fun retrieveStatus_unknownLowValueMapsToNoRetry() {
        assertEquals(MmsErrorKind.NO_RETRY, MmsFailurePolicy.classifyRetrieveStatus(0x00))
        assertEquals(MmsErrorKind.NO_RETRY, MmsFailurePolicy.classifyRetrieveStatus(0x40))
        assertEquals(MmsErrorKind.NO_RETRY, MmsFailurePolicy.classifyRetrieveStatus(0x7F))
    }

    @Test
    fun sendResponseStatus_okMapsToNone() {
        assertEquals(MmsErrorKind.NONE, MmsFailurePolicy.classifySendResponseStatus(0x80))
    }

    @Test
    fun sendResponseStatus_transientRangeMapsToAutoRetry() {
        assertEquals(MmsErrorKind.AUTO_RETRY, MmsFailurePolicy.classifySendResponseStatus(0xC0))
        assertEquals(MmsErrorKind.AUTO_RETRY, MmsFailurePolicy.classifySendResponseStatus(0xDF))
    }

    @Test
    fun sendResponseStatus_permanentRangeMapsToManualRetry() {
        assertEquals(MmsErrorKind.MANUAL_RETRY, MmsFailurePolicy.classifySendResponseStatus(0xE0))
        assertEquals(MmsErrorKind.MANUAL_RETRY, MmsFailurePolicy.classifySendResponseStatus(0xE1))
    }

    @Test
    fun httpStatus_successMapsToNone() {
        assertEquals(MmsErrorKind.NONE, MmsFailurePolicy.classifyHttpStatus(200))
        assertEquals(MmsErrorKind.NONE, MmsFailurePolicy.classifyHttpStatus(204))
    }

    @Test
    fun httpStatus_transientStatusesMapToAutoRetry() {
        assertEquals(MmsErrorKind.AUTO_RETRY, MmsFailurePolicy.classifyHttpStatus(408))
        assertEquals(MmsErrorKind.AUTO_RETRY, MmsFailurePolicy.classifyHttpStatus(429))
        assertEquals(MmsErrorKind.AUTO_RETRY, MmsFailurePolicy.classifyHttpStatus(500))
        assertEquals(MmsErrorKind.AUTO_RETRY, MmsFailurePolicy.classifyHttpStatus(503))
    }

    @Test
    fun httpStatus_permanentClientErrorsMapToNoRetry() {
        assertEquals(MmsErrorKind.NO_RETRY, MmsFailurePolicy.classifyHttpStatus(400))
        assertEquals(MmsErrorKind.NO_RETRY, MmsFailurePolicy.classifyHttpStatus(403))
        assertEquals(MmsErrorKind.NO_RETRY, MmsFailurePolicy.classifyHttpStatus(404))
    }

    @Test
    fun ioFailure_mapsToAutoRetry() {
        assertEquals(MmsErrorKind.AUTO_RETRY, MmsFailurePolicy.classifyIoFailure())
    }

    @Test
    fun shouldFallback_reflectsTransportFailureFlag() {
        assertTrue(MmsFailurePolicy.shouldFallback(true))
        assertFalse(MmsFailurePolicy.shouldFallback(false))
    }

    // ---- RetryLimits ----

    @Test
    fun retryLimits_constantValues() {
        assertEquals(20L * 60L * 1000L, RetryLimits.RESEND_WINDOW_MS)
        assertEquals(20L * 60L * 1000L, RetryLimits.DOWNLOAD_WINDOW_MS)
        assertEquals(5_000L, RetryLimits.INITIAL_BACKOFF_MS)
        assertEquals(2L * 60L * 60L * 1000L, RetryLimits.MAX_BACKOFF_MS)
        assertEquals(3, RetryLimits.MAX_SEND_RETRIES)
        assertEquals(1_200_000L, RetryLimits.RESEND_WINDOW_MS)
        assertEquals(1_200_000L, RetryLimits.DOWNLOAD_WINDOW_MS)
        assertEquals(7_200_000L, RetryLimits.MAX_BACKOFF_MS)
    }

    @Test
    fun retryLimits_backoffDelays() {
        assertEquals(5_000L, RetryLimits.backoffDelayMs(1))
        assertEquals(10_000L, RetryLimits.backoffDelayMs(2))
        assertEquals(20_000L, RetryLimits.backoffDelayMs(3))
        assertEquals(40_000L, RetryLimits.backoffDelayMs(4))
    }

    @Test
    fun retryLimits_backoffIsMonotonicAndCapped() {
        var previous = 0L
        for (attempt in 1..100) {
            val delay = RetryLimits.backoffDelayMs(attempt)
            assertTrue("delay must be positive at attempt $attempt", delay > 0L)
            assertTrue("delay must not decrease at attempt $attempt", delay >= previous)
            assertTrue("delay must not exceed cap at attempt $attempt", delay <= RetryLimits.MAX_BACKOFF_MS)
            previous = delay
        }
        assertEquals(7_200_000L, RetryLimits.backoffDelayMs(100))
        assertEquals(RetryLimits.MAX_BACKOFF_MS, RetryLimits.backoffDelayMs(100))
    }

    // ---- SendGate ----

    @Test
    fun sendGate_primaryDefaultSimMatchingRadioOn_isReady() {
        val decision = SendGate.evaluate(smsItem(), healthySnapshot, NOW)
        assertEquals(GateDecision.Ready, decision)
    }

    @Test
    fun sendGate_secondaryUser_waitsNoCapability() {
        val snapshot = healthySnapshot.copy(userRole = UserRole.SECONDARY)
        val decision = SendGate.evaluate(smsItem(), snapshot, NOW)
        assertEquals(GateDecision.Wait(FailureReason.NO_CAPABILITY), decision)
    }

    @Test
    fun sendGate_nonDefaultSmsApp_waitsNotDefaultAppEvenWhenExpired() {
        val snapshot = healthySnapshot.copy(smsRole = SmsRole.NOT_DEFAULT)
        val expired = smsItem(retryStartTimestamp = NOW - RetryLimits.RESEND_WINDOW_MS)
        val decision = SendGate.evaluate(expired, snapshot, NOW)
        assertEquals(GateDecision.Wait(FailureReason.NOT_DEFAULT_APP), decision)
    }

    @Test
    fun sendGate_noActiveSimForRouteSubId_waitsNoSubscription() {
        val snapshot = healthySnapshot.copy(
            activeSims = listOf(SimIdentity(subId = 2, simId = "other-sim")),
        )
        val decision = SendGate.evaluate(smsItem(), snapshot, NOW)
        assertEquals(GateDecision.Wait(FailureReason.NO_SUBSCRIPTION), decision)
    }

    @Test
    fun sendGate_emptyActiveSims_waitsNoSubscription() {
        val snapshot = healthySnapshot.copy(activeSims = emptyList())
        val decision = SendGate.evaluate(smsItem(), snapshot, NOW)
        assertEquals(GateDecision.Wait(FailureReason.NO_SUBSCRIPTION), decision)
    }

    @Test
    fun sendGate_sameSubIdDifferentSimId_waitsSimChanged() {
        val snapshot = healthySnapshot.copy(
            activeSims = listOf(SimIdentity(subId = SUB_ID, simId = "swapped-sim")),
        )
        val decision = SendGate.evaluate(smsItem(routeSimId = SIM_ID), snapshot, NOW)
        assertEquals(GateDecision.Wait(FailureReason.SIM_CHANGED), decision)
    }

    @Test
    fun sendGate_radioOff_waitsRadioOff() {
        val snapshot = healthySnapshot.copy(radioState = RadioState.OFF)
        val decision = SendGate.evaluate(smsItem(), snapshot, NOW)
        assertEquals(GateDecision.Wait(FailureReason.RADIO_OFF), decision)
    }

    @Test
    fun sendGate_smsWindowExpired_expiresWindowExpired() {
        val expired = smsItem(retryStartTimestamp = NOW - RetryLimits.RESEND_WINDOW_MS)
        val decision = SendGate.evaluate(expired, healthySnapshot, NOW)
        assertEquals(GateDecision.Expire(FailureReason.WINDOW_EXPIRED), decision)
    }

    @Test
    fun sendGate_mmsNetworkDisconnected_waitsNoNetwork() {
        val snapshot = healthySnapshot.copy(networkState = NetworkState.DISCONNECTED)
        val decision = SendGate.evaluate(mmsItem(), snapshot, NOW)
        assertEquals(GateDecision.Wait(FailureReason.NO_NETWORK), decision)
    }

    @Test
    fun sendGate_mmsExpiryReached_expiresMmsExpired() {
        val expired = mmsItem(mmsExpiryMillis = NOW)
        val decision = SendGate.evaluate(expired, healthySnapshot, NOW)
        assertEquals(GateDecision.Expire(FailureReason.MMS_EXPIRED), decision)
    }

    @Test
    fun sendGate_mmsWindowExpired_expiresWindowExpired() {
        val expired = mmsItem(
            retryStartTimestamp = NOW - RetryLimits.DOWNLOAD_WINDOW_MS,
            mmsExpiryMillis = null,
        )
        val decision = SendGate.evaluate(expired, healthySnapshot, NOW)
        assertEquals(GateDecision.Expire(FailureReason.WINDOW_EXPIRED), decision)
    }

    @Test
    fun sendGate_emptyRouteSimId_skipsIdentityComparison() {
        val snapshot = healthySnapshot.copy(
            activeSims = listOf(SimIdentity(subId = SUB_ID, simId = "completely-different-sim")),
        )
        val item = smsItem(routeSimId = "")
        val decision = SendGate.evaluate(item, snapshot, NOW)
        assertEquals(GateDecision.Ready, decision)
    }
}
