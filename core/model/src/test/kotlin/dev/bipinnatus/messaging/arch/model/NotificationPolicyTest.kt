package dev.bipinnatus.messaging.arch.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val CUTOFF = 10_000L

class NotificationPolicyTest {

    private val cutoff = CUTOFF

    private fun row(
        messageId: Long,
        conversationId: Long = 1L,
        receivedTimestamp: Long = CUTOFF + 1_000L,
        read: Boolean = false,
        seen: Boolean = false,
        suppressedAlert: Boolean = false,
        intercepted: Boolean = false,
        alertedAt: Long? = null,
        dismissedAt: Long? = null,
    ) = NotificationRow(
        messageId = messageId,
        conversationId = conversationId,
        conversationTitle = "Conversation $conversationId",
        text = "Message $messageId",
        sender = null,
        receivedTimestamp = receivedTimestamp,
        read = read,
        seen = seen,
        suppressedAlert = suppressedAlert,
        intercepted = intercepted,
        alertedAt = alertedAt,
        dismissedAt = dismissedAt,
    )

    @Test
    fun unreadEligibleRow_isVisibleWithAlertableId() {
        val result = NotificationPolicy.evaluate(
            listOf(row(messageId = 1L, conversationId = 7L)),
            cutoff,
        )
        val decision = result.getValue(7L)
        assertTrue(decision.visible)
        assertEquals(listOf(1L), decision.contentMessageIds)
        assertEquals(setOf(1L), decision.alertMessageIds)
        assertTrue(decision.shouldAlert)
    }

    @Test
    fun readRow_isExcluded() {
        val result = NotificationPolicy.evaluate(
            listOf(row(messageId = 1L, read = true)),
            cutoff,
        )
        assertTrue(result.isEmpty())
        assertFalse(result.containsKey(1L))
    }

    @Test
    fun interceptedRow_isExcluded() {
        val result = NotificationPolicy.evaluate(
            listOf(row(messageId = 1L, intercepted = true)),
            cutoff,
        )
        assertTrue(result.isEmpty())
        assertFalse(result.containsKey(1L))
    }

    @Test
    fun rowOlderThanCutoff_isExcluded() {
        val result = NotificationPolicy.evaluate(
            listOf(row(messageId = 1L, receivedTimestamp = cutoff - 1L)),
            cutoff,
        )
        assertTrue(result.isEmpty())
        assertFalse(result.containsKey(1L))
    }

    @Test
    fun allRowsDismissed_isNotVisible() {
        val result = NotificationPolicy.evaluate(
            listOf(row(messageId = 1L, dismissedAt = 500L)),
            cutoff,
        )
        val decision = result.getValue(1L)
        assertFalse(decision.visible)
        assertTrue(decision.alertMessageIds.isEmpty())
        assertFalse(decision.shouldAlert)
    }

    @Test
    fun mixedDismissedAndNewRows_onlyNonDismissedAreAlertable() {
        val result = NotificationPolicy.evaluate(
            listOf(
                row(messageId = 1L, receivedTimestamp = cutoff + 100L, dismissedAt = 50L),
                row(messageId = 2L, receivedTimestamp = cutoff + 200L, dismissedAt = null),
                row(messageId = 3L, receivedTimestamp = cutoff + 300L, dismissedAt = 60L),
            ),
            cutoff,
        )
        val decision = result.getValue(1L)
        assertTrue(decision.visible)
        assertEquals(setOf(2L), decision.alertMessageIds)
        assertTrue(decision.shouldAlert)
    }

    @Test
    fun seenRow_isVisibleButNotAlertable() {
        val result = NotificationPolicy.evaluate(
            listOf(row(messageId = 1L, seen = true)),
            cutoff,
        )
        val decision = result.getValue(1L)
        assertTrue(decision.visible)
        assertEquals(listOf(1L), decision.contentMessageIds)
        assertTrue(decision.alertMessageIds.isEmpty())
        assertFalse(decision.shouldAlert)
    }

    @Test
    fun suppressedAlertRow_isVisibleButNotAlertable() {
        val result = NotificationPolicy.evaluate(
            listOf(row(messageId = 1L, suppressedAlert = true)),
            cutoff,
        )
        val decision = result.getValue(1L)
        assertTrue(decision.visible)
        assertTrue(decision.alertMessageIds.isEmpty())
        assertFalse(decision.shouldAlert)
    }

    @Test
    fun alreadyAlertedRow_isVisibleButNotAlertable() {
        val result = NotificationPolicy.evaluate(
            listOf(row(messageId = 1L, alertedAt = 123L)),
            cutoff,
        )
        val decision = result.getValue(1L)
        assertTrue(decision.visible)
        assertTrue(decision.alertMessageIds.isEmpty())
        assertFalse(decision.shouldAlert)
    }

    @Test
    fun focusedConversation_isVisibleButSilent() {
        val result = NotificationPolicy.evaluate(
            listOf(row(messageId = 1L, conversationId = 7L)),
            cutoff,
            focusedConversationId = 7L,
        )
        val decision = result.getValue(7L)
        assertTrue(decision.visible)
        assertEquals(listOf(1L), decision.contentMessageIds)
        assertTrue(decision.alertMessageIds.isEmpty())
        assertFalse(decision.shouldAlert)
    }

    @Test
    fun multipleConversations_areIndependent() {
        val result = NotificationPolicy.evaluate(
            listOf(
                row(messageId = 1L, conversationId = 10L, dismissedAt = null),
                row(messageId = 2L, conversationId = 20L, dismissedAt = 500L),
            ),
            cutoff,
        )
        assertEquals(2, result.size)

        val first = result.getValue(10L)
        assertTrue(first.visible)
        assertEquals(setOf(1L), first.alertMessageIds)
        assertTrue(first.shouldAlert)

        val second = result.getValue(20L)
        assertFalse(second.visible)
        assertTrue(second.alertMessageIds.isEmpty())
        assertFalse(second.shouldAlert)
    }

    @Test
    fun contentMessageIds_sortedByTimestampThenMessageId() {
        val result = NotificationPolicy.evaluate(
            listOf(
                row(messageId = 5L, receivedTimestamp = 200L),
                row(messageId = 2L, receivedTimestamp = 100L),
                row(messageId = 9L, receivedTimestamp = 100L),
                row(messageId = 1L, receivedTimestamp = 300L),
            ),
            cutoffMillis = 0L,
        )
        val decision = result.getValue(1L)
        assertEquals(listOf(2L, 9L, 5L, 1L), decision.contentMessageIds)
    }

    @Test
    fun failureAlertRequired_epoch1VsNull_returnsTrue() {
        assertTrue(
            NotificationPolicy.failureAlertRequired(
                failureEpoch = 1,
                failureAlertedEpoch = null,
                suppressed = false,
            ),
        )
    }

    @Test
    fun failureAlertRequired_epoch1Vs1_returnsFalse() {
        assertFalse(
            NotificationPolicy.failureAlertRequired(
                failureEpoch = 1,
                failureAlertedEpoch = 1,
                suppressed = false,
            ),
        )
    }

    @Test
    fun failureAlertRequired_epoch2Vs1_returnsTrue() {
        assertTrue(
            NotificationPolicy.failureAlertRequired(
                failureEpoch = 2,
                failureAlertedEpoch = 1,
                suppressed = false,
            ),
        )
    }

    @Test
    fun failureAlertRequired_suppressed_returnsFalse() {
        assertFalse(
            NotificationPolicy.failureAlertRequired(
                failureEpoch = 1,
                failureAlertedEpoch = null,
                suppressed = true,
            ),
        )
        assertFalse(
            NotificationPolicy.failureAlertRequired(
                failureEpoch = 2,
                failureAlertedEpoch = 1,
                suppressed = true,
            ),
        )
    }
}
