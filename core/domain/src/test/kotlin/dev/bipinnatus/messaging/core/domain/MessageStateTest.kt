package dev.bipinnatus.messaging.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MessageState 穷尽测试:17 态 × 旧码双向 1:1、未知值容错、全部判定属性真值表。
 * 旧码字面量来源:MessageData.java:121-143(BUGLE_STATUS_*)。
 * 真值表的期望集合全部显式列出,不借用被测语义推导;并对全部 17 态逐一断言。
 */
class MessageStateTest {

    /** 穷尽表:每个枚举值与其旧码字面量(与 MessageData.java:121-143 逐行对照)。 */
    private val legacyTable = listOf(
        MessageState.OUTGOING_COMPLETE to 1,
        MessageState.OUTGOING_DELIVERED to 2,
        MessageState.OUTGOING_DRAFT to 3,
        MessageState.OUTGOING_YET_TO_SEND to 4,
        MessageState.OUTGOING_SENDING to 5,
        MessageState.OUTGOING_RESENDING to 6,
        MessageState.OUTGOING_AWAITING_RETRY to 7,
        MessageState.OUTGOING_FAILED to 8,
        MessageState.OUTGOING_FAILED_EMERGENCY_NUMBER to 9,
        MessageState.INCOMING_COMPLETE to 100,
        MessageState.INCOMING_YET_TO_MANUAL_DOWNLOAD to 101,
        MessageState.INCOMING_RETRYING_MANUAL_DOWNLOAD to 102,
        MessageState.INCOMING_MANUAL_DOWNLOADING to 103,
        MessageState.INCOMING_RETRYING_AUTO_DOWNLOAD to 104,
        MessageState.INCOMING_AUTO_DOWNLOADING to 105,
        MessageState.INCOMING_DOWNLOAD_FAILED to 106,
        MessageState.INCOMING_EXPIRED_OR_NOT_AVAILABLE to 107,
    )

    /** 出向 9 态(旧码 1-9)。 */
    private val outgoingExpected = listOf(
        MessageState.OUTGOING_COMPLETE,
        MessageState.OUTGOING_DELIVERED,
        MessageState.OUTGOING_DRAFT,
        MessageState.OUTGOING_YET_TO_SEND,
        MessageState.OUTGOING_SENDING,
        MessageState.OUTGOING_RESENDING,
        MessageState.OUTGOING_AWAITING_RETRY,
        MessageState.OUTGOING_FAILED,
        MessageState.OUTGOING_FAILED_EMERGENCY_NUMBER,
    )

    /** 入向 8 态(旧码 100-107)。 */
    private val incomingExpected = listOf(
        MessageState.INCOMING_COMPLETE,
        MessageState.INCOMING_YET_TO_MANUAL_DOWNLOAD,
        MessageState.INCOMING_RETRYING_MANUAL_DOWNLOAD,
        MessageState.INCOMING_MANUAL_DOWNLOADING,
        MessageState.INCOMING_RETRYING_AUTO_DOWNLOAD,
        MessageState.INCOMING_AUTO_DOWNLOADING,
        MessageState.INCOMING_DOWNLOAD_FAILED,
        MessageState.INCOMING_EXPIRED_OR_NOT_AVAILABLE,
    )

    /** 失败 4 态(旧 getIsFailedStatus,ConversationListItemData.java:197-202)。 */
    private val failedExpected = listOf(
        MessageState.OUTGOING_FAILED,
        MessageState.OUTGOING_FAILED_EMERGENCY_NUMBER,
        MessageState.INCOMING_DOWNLOAD_FAILED,
        MessageState.INCOMING_EXPIRED_OR_NOT_AVAILABLE,
    )

    /** 待处理 8 态(发送在途 4 + 下载在途 4,见 MessageState.isPending KDoc)。 */
    private val pendingExpected = listOf(
        MessageState.OUTGOING_YET_TO_SEND,
        MessageState.OUTGOING_SENDING,
        MessageState.OUTGOING_RESENDING,
        MessageState.OUTGOING_AWAITING_RETRY,
        MessageState.INCOMING_RETRYING_MANUAL_DOWNLOAD,
        MessageState.INCOMING_MANUAL_DOWNLOADING,
        MessageState.INCOMING_RETRYING_AUTO_DOWNLOAD,
        MessageState.INCOMING_AUTO_DOWNLOADING,
    )

    /** 已发送 2 态(旧 getIsSendComplete,ConversationMessageData.java:515-518)。 */
    private val sentExpected = listOf(
        MessageState.OUTGOING_COMPLETE,
        MessageState.OUTGOING_DELIVERED,
    )

    /** 已送达 1 态(旧 UI 送达角标仅此态,ConversationMessageView.java:426)。 */
    private val deliveredExpected = listOf(MessageState.OUTGOING_DELIVERED)

    /** UI 可见终态 7 态(见 MessageState.isVisible KDoc)。 */
    private val visibleExpected = listOf(
        MessageState.OUTGOING_COMPLETE,
        MessageState.OUTGOING_DELIVERED,
        MessageState.OUTGOING_FAILED,
        MessageState.OUTGOING_FAILED_EMERGENCY_NUMBER,
        MessageState.INCOMING_COMPLETE,
        MessageState.INCOMING_DOWNLOAD_FAILED,
        MessageState.INCOMING_EXPIRED_OR_NOT_AVAILABLE,
    )

    // ------------------------------------------------------------------ 映射

    @Test
    fun enumHasExactly17StatesMatchingExhaustiveTable() {
        assertEquals(17, MessageState.entries.size)
        assertEquals(legacyTable.map { it.first }.toSet(), MessageState.entries.toSet())
    }

    @Test
    fun legacyValuesAreAllDistinct() {
        assertEquals(17, legacyTable.map { it.second }.toSet().size)
    }

    @Test
    fun toLegacyValueExhaustiveAll17States() {
        legacyTable.forEach { (state, legacy) ->
            assertEquals("toLegacyValue($state)", legacy, state.toLegacyValue())
        }
    }

    @Test
    fun fromLegacyValueExhaustiveAll17Values() {
        legacyTable.forEach { (state, legacy) ->
            assertEquals("fromLegacyValue($legacy)", state, MessageState.fromLegacyValue(legacy))
        }
    }

    @Test
    fun roundTripIdentityForAllStates() {
        MessageState.entries.forEach { state ->
            assertEquals(state, MessageState.fromLegacyValue(state.toLegacyValue()))
        }
    }

    @Test
    fun fromLegacyValueReturnsNullForUnknownValues() {
        // 0 = 旧 BUGLE_STATUS_UNKNOWN(MessageData.java:121,不属于 17 态);
        // 其余为出向(1-9)/入向(100-107)区间内外的未定义值。
        listOf(
            Int.MIN_VALUE, -2, -1, 0, 10, 11, 50, 98, 99, 108, 109, 110, 200, Int.MAX_VALUE,
        ).forEach { unknown ->
            assertNull("fromLegacyValue($unknown) 应返回 null", MessageState.fromLegacyValue(unknown))
        }
    }

    @Test
    fun legacyValueMatchesToLegacyValueAndIncomingBaseIs100() {
        MessageState.entries.forEach { state ->
            assertEquals(state.legacyValue, state.toLegacyValue())
        }
        assertEquals(100, MessageState.INCOMING_LEGACY_BASE)
    }

    // ------------------------------------------------------------- 真值表

    @Test
    fun isIncomingTruthTable() {
        incomingExpected.forEach { state ->
            assertTrue("$state.isIncoming 应为 true", state.isIncoming)
        }
        outgoingExpected.forEach { state ->
            assertFalse("$state.isIncoming 应为 false", state.isIncoming)
        }
    }

    @Test
    fun isOutgoingTruthTable() {
        outgoingExpected.forEach { state ->
            assertTrue("$state.isOutgoing 应为 true", state.isOutgoing)
        }
        incomingExpected.forEach { state ->
            assertFalse("$state.isOutgoing 应为 false", state.isOutgoing)
        }
    }

    @Test
    fun isFailedTruthTable() {
        MessageState.entries.forEach { state ->
            assertEquals("$state.isFailed", state in failedExpected, state.isFailed)
        }
    }

    @Test
    fun isPendingTruthTable() {
        MessageState.entries.forEach { state ->
            assertEquals("$state.isPending", state in pendingExpected, state.isPending)
        }
    }

    @Test
    fun isSentTruthTable() {
        MessageState.entries.forEach { state ->
            assertEquals("$state.isSent", state in sentExpected, state.isSent)
        }
    }

    @Test
    fun isDeliveredTruthTable() {
        MessageState.entries.forEach { state ->
            assertEquals("$state.isDelivered", state in deliveredExpected, state.isDelivered)
        }
    }

    @Test
    fun isVisibleTruthTable() {
        MessageState.entries.forEach { state ->
            assertEquals("$state.isVisible", state in visibleExpected, state.isVisible)
        }
    }

    // ------------------------------------------------------------- 不变式

    @Test
    fun incomingAndOutgoingAreDisjointAndExhaustive() {
        assertEquals(0, incomingExpected.toSet().intersect(outgoingExpected.toSet()).size)
        assertEquals(MessageState.entries.toSet(), (incomingExpected + outgoingExpected).toSet())
    }

    @Test
    fun visibleEqualsAllMinusDraftMinusPendingMinusAwaitManualDownload() {
        // 可见终态 = 全集 − 草稿 − 待处理(在途 8 态)− 等待手动下载(等用户动作,非终态)。
        // 差集恰为 17 − 1 − 8 − 1 = 7 态,与 visibleExpected 对账。
        val remainder = MessageState.entries.toSet() -
            MessageState.OUTGOING_DRAFT -
            pendingExpected.toSet() -
            MessageState.INCOMING_YET_TO_MANUAL_DOWNLOAD
        assertEquals(visibleExpected.toSet(), remainder)
    }

    @Test
    fun failedAndPendingAreDisjointFromEverythingSentDeliveredImpliesSent() {
        val failed = failedExpected.toSet()
        val pending = pendingExpected.toSet()
        val sent = sentExpected.toSet()
        val delivered = deliveredExpected.toSet()
        // 失败、待处理与其余各集合均互斥(失败/在途不可能同时"已发出")
        assertTrue(failed.intersect(pending).isEmpty())
        assertTrue(failed.intersect(sent).isEmpty())
        assertTrue(failed.intersect(delivered).isEmpty())
        assertTrue(pending.intersect(sent).isEmpty())
        assertTrue(pending.intersect(delivered).isEmpty())
        // 唯一交叠:delivered ⊆ sent(送达蕴含已发出,by design)
        assertEquals(delivered, sent.intersect(delivered))
    }

    @Test
    fun deliveredImpliesSentImpliesOutgoing() {
        // 送达蕴含已发出、已发出必为出向(集合包含即逻辑蕴含)
        assertTrue(sentExpected.toSet().containsAll(deliveredExpected))
        assertTrue(outgoingExpected.containsAll(sentExpected))
    }

    @Test
    fun draftIsTerminalStateFree() {
        val draft = MessageState.OUTGOING_DRAFT
        assertFalse(draft.isPending)
        assertFalse(draft.isFailed)
        assertFalse(draft.isSent)
        assertFalse(draft.isDelivered)
        assertFalse(draft.isVisible)
        assertTrue(draft.isOutgoing)
    }
}
