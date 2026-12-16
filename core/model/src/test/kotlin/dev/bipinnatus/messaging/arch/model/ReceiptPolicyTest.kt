package dev.bipinnatus.messaging.arch.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ReceiptPolicyTest {

    private fun cdmaStatus(errorClass: Int, statusCode: Int): Int =
        (errorClass shl 24) or (statusCode shl 16)

    @Test
    fun statusConstants_matchContract() {
        assertEquals(0, DeliveryReportPolicy.STATUS_COMPLETE)
        assertEquals(32, DeliveryReportPolicy.STATUS_PENDING)
        assertEquals(64, DeliveryReportPolicy.STATUS_FAILED)
    }

    @Test
    fun non3gpp2Format_passesThroughUnchanged() {
        val values = listOf(0, 32, 64, 0x7f, cdmaStatus(3, 0x02), Int.MAX_VALUE)
        for (value in values) {
            assertEquals(value, DeliveryReportPolicy.normalizeTelephonyStatus(value, "3gpp"))
            assertEquals(value, DeliveryReportPolicy.normalizeTelephonyStatus(value, "unknown"))
        }
    }

    @Test
    fun nullFormat_passesThroughUnchanged() {
        val values = listOf(0, 32, 64, 0x7f)
        for (value in values) {
            assertEquals(value, DeliveryReportPolicy.normalizeTelephonyStatus(value, null))
        }
    }

    @Test
    fun cdmaStatus_errorClass0StatusCodeComplete_mapsToComplete() {
        val normalized = DeliveryReportPolicy.normalizeTelephonyStatus(
            cdmaStatus(errorClass = 0, statusCode = 0x02),
            "3gpp2",
        )
        assertEquals(DeliveryReportPolicy.STATUS_COMPLETE, normalized)
        assertEquals(0, normalized)
    }

    @Test
    fun cdmaStatus_errorClass0OtherStatusCode_mapsToPending() {
        val statusCodes = listOf(0x00, 0x01, 0x03, 0x3F)
        for (statusCode in statusCodes) {
            val normalized = DeliveryReportPolicy.normalizeTelephonyStatus(
                cdmaStatus(errorClass = 0, statusCode = statusCode),
                "3gpp2",
            )
            assertEquals(DeliveryReportPolicy.STATUS_PENDING, normalized)
            assertEquals(32, normalized)
        }
    }

    @Test
    fun cdmaStatus_errorClass2_mapsToPending() {
        val statusCodes = listOf(0x00, 0x02, 0x3F)
        for (statusCode in statusCodes) {
            val normalized = DeliveryReportPolicy.normalizeTelephonyStatus(
                cdmaStatus(errorClass = 2, statusCode = statusCode),
                "3gpp2",
            )
            assertEquals(DeliveryReportPolicy.STATUS_PENDING, normalized)
        }
    }

    @Test
    fun cdmaStatus_errorClass3_mapsToFailed() {
        val statusCodes = listOf(0x00, 0x02, 0x3F)
        for (statusCode in statusCodes) {
            val normalized = DeliveryReportPolicy.normalizeTelephonyStatus(
                cdmaStatus(errorClass = 3, statusCode = statusCode),
                "3gpp2",
            )
            assertEquals(DeliveryReportPolicy.STATUS_FAILED, normalized)
            assertEquals(64, normalized)
        }
    }

    @Test
    fun cdmaStatus_otherErrorClass_mapsToPending() {
        val normalized = DeliveryReportPolicy.normalizeTelephonyStatus(
            cdmaStatus(errorClass = 1, statusCode = 0x02),
            "3gpp2",
        )
        assertEquals(DeliveryReportPolicy.STATUS_PENDING, normalized)
    }

    @Test
    fun messageStateFor_complete_mapsToDelivered() {
        assertEquals(
            MessageState.OUTGOING_DELIVERED,
            DeliveryReportPolicy.messageStateFor(
                DeliveryReportPolicy.STATUS_COMPLETE,
                MessageState.OUTGOING_COMPLETE,
            ),
        )
    }

    @Test
    fun messageStateFor_failed_mapsToFailed() {
        assertEquals(
            MessageState.OUTGOING_FAILED,
            DeliveryReportPolicy.messageStateFor(
                DeliveryReportPolicy.STATUS_FAILED,
                MessageState.OUTGOING_COMPLETE,
            ),
        )
    }

    @Test
    fun messageStateFor_pending_keepsCurrentState() {
        assertEquals(
            MessageState.OUTGOING_COMPLETE,
            DeliveryReportPolicy.messageStateFor(
                DeliveryReportPolicy.STATUS_PENDING,
                MessageState.OUTGOING_COMPLETE,
            ),
        )
        assertEquals(
            MessageState.OUTGOING_DELIVERED,
            DeliveryReportPolicy.messageStateFor(
                DeliveryReportPolicy.STATUS_PENDING,
                MessageState.OUTGOING_DELIVERED,
            ),
        )
    }
}
