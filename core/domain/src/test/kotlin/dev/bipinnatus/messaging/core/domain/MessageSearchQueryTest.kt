package dev.bipinnatus.messaging.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 搜索复合查询(六维)与结果行投影的纯领域断言(方向 B 重设计票)。
 *
 * 覆盖契约:各维空缺 = 不过滤;时间区间按本地日界折算为
 * [fromInclusive, untilExclusive) 半开区间且非法区间为空区间;排序方向枚举;
 * 结果行方向由消息状态派生(入向 ≥100)、发送方来源由联系人命中派生、
 * 含附件位由部件构成派生(数据层在映射阶段填入,领域只持投影不猜);
 * [MessageSearchResult.isOutgoing] 默认保守(未投影 = 入向)。
 */
class MessageSearchQueryTest {

    @Test
    fun defaults_areAllUnfiltered() {
        val query = MessageSearchQuery()

        assertEquals("", query.keywords)
        assertTrue(query.subIds.isEmpty())
        assertEquals(MessageSearchDirection.ALL, query.direction)
        assertEquals(MessageSearchTimeRange.AllTime, query.timeRange)
        assertTrue(query.types.isEmpty())
        assertTrue(query.readStates.isEmpty())
        assertTrue(query.senderKinds.isEmpty())
        assertEquals(MessageSearchSort.NEWEST_FIRST, query.sort)
        assertNull(query.fromInclusiveMillis)
        assertNull(query.untilExclusiveMillis)
        assertFalse(query.hasAnyFacet())
    }

    @Test
    fun hasAnyFacet_detectsEachDimension() {
        assertTrue(MessageSearchQuery(keywords = "验证码").hasAnyFacet())
        assertTrue(MessageSearchQuery(keywords = " 验证码 ").hasAnyFacet())
        assertTrue(MessageSearchQuery(subIds = setOf(1)).hasAnyFacet())
        assertTrue(MessageSearchQuery(direction = MessageSearchDirection.INCOMING).hasAnyFacet())
        assertTrue(MessageSearchQuery(direction = MessageSearchDirection.OUTGOING).hasAnyFacet())
        assertTrue(MessageSearchQuery(timeRange = MessageSearchTimeRange.Last7Days).hasAnyFacet())
        assertTrue(MessageSearchQuery(timeRange = MessageSearchTimeRange.Last30Days).hasAnyFacet())
        assertTrue(
            MessageSearchQuery(
                timeRange = MessageSearchTimeRange.Custom(1L, 2L),
            ).hasAnyFacet(),
        )
        assertTrue(MessageSearchQuery(types = setOf(MessageContentKind.TEXT)).hasAnyFacet())
        assertTrue(MessageSearchQuery(types = setOf(MessageContentKind.HAS_ATTACHMENT)).hasAnyFacet())
        assertTrue(MessageSearchQuery(readStates = setOf(MessageReadState.UNREAD)).hasAnyFacet())
        assertTrue(MessageSearchQuery(readStates = setOf(MessageReadState.READ)).hasAnyFacet())
        assertTrue(MessageSearchQuery(senderKinds = setOf(MessageSenderKind.CONTACT)).hasAnyFacet())
        assertTrue(MessageSearchQuery(senderKinds = setOf(MessageSenderKind.SERVICE)).hasAnyFacet())
        assertTrue(MessageSearchQuery(sort = MessageSearchSort.OLDEST_FIRST).hasAnyFacet())
    }

    @Test
    fun hasAnyFacet_blankKeywordsOnly_doesNotCount() {
        assertFalse(MessageSearchQuery(keywords = "   ").hasAnyFacet())
    }

    /** 本地零点毫秒的独立复算(测试机时区不写死;与实现同一 java.time 口径)。 */
    private fun startOfDayMillis(epochDay: Long): Long =
        java.time.LocalDate.ofEpochDay(epochDay)
            .atStartOfDay(java.time.ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

    @Test
    fun customRange_boundsAreHalfOpenDayWindow() {
        val range = MessageSearchTimeRange.Custom(
            startDateEpochDay = 20_788L, // 2026-12-01
            endDateEpochDay = 20_798L, // 2026-12-11
        )

        assertEquals(startOfDayMillis(20_788L), range.fromInclusiveMillis())
        // 上界 = 结束日次日零点(半开,含结束日整日)。
        assertEquals(startOfDayMillis(20_799L), range.untilExclusiveMillis())
    }

    @Test
    fun customRange_invertedOrDegenerate_isEmptyWindow() {
        val inverted = MessageSearchTimeRange.Custom(
            startDateEpochDay = 20_798L,
            endDateEpochDay = 20_788L,
        )
        assertEquals(Long.MAX_VALUE, inverted.fromInclusiveMillis())
        assertEquals(Long.MIN_VALUE, inverted.untilExclusiveMillis())

        val degenerate = MessageSearchTimeRange.Custom(
            startDateEpochDay = 20_788L,
            endDateEpochDay = 20_522L,
        )
        assertEquals(Long.MAX_VALUE, degenerate.fromInclusiveMillis())
        assertEquals(Long.MIN_VALUE, degenerate.untilExclusiveMillis())
    }

    @Test
    fun customRange_singleDay_isOneDayWindow() {
        val range = MessageSearchTimeRange.Custom(
            startDateEpochDay = 20_788L,
            endDateEpochDay = 20_788L,
        )

        assertEquals(startOfDayMillis(20_788L), range.fromInclusiveMillis())
        assertEquals(startOfDayMillis(20_789L), range.untilExclusiveMillis())
    }

    @Test
    fun predefinedRanges_resolveAgainstNow() {
        // 固定 now = 2026-12-11T12:00:00+08:00 → 按整日界截断到当日 00:00。
        val now = 1_796_161_600_000L

        assertNull(MessageSearchTimeRange.AllTime.fromInclusiveMillis())
        assertNull(MessageSearchTimeRange.AllTime.untilExclusiveMillis())

        assertEquals(1_796_161_600_000L - 7L * 86_400_000L, MessageSearchTimeRange.Last7Days.fromInclusiveMillis(now))
        assertNull(MessageSearchTimeRange.Last7Days.untilExclusiveMillis(now))

        assertEquals(1_796_161_600_000L - 30L * 86_400_000L, MessageSearchTimeRange.Last30Days.fromInclusiveMillis(now))
        assertNull(MessageSearchTimeRange.Last30Days.untilExclusiveMillis(now))
    }

    @Test
    fun resultDirection_derivesFromMessageStateLegacyValue() {
        assertEquals(MessageSearchDirection.OUTGOING, MessageSearchDirection.fromStatusLegacyValue(1))
        assertEquals(MessageSearchDirection.OUTGOING, MessageSearchDirection.fromStatusLegacyValue(9))
        assertEquals(MessageSearchDirection.INCOMING, MessageSearchDirection.fromStatusLegacyValue(100))
        assertEquals(MessageSearchDirection.INCOMING, MessageSearchDirection.fromStatusLegacyValue(107))
        // 与既有真值表对齐:MessageState.isIncoming = 状态码 >= 100,其余即出向
        // (含草稿 3 与未知码 0——草稿在数据层已被搜索 SQL 剔除,派生口径仍同源)。
        assertEquals(MessageSearchDirection.OUTGOING, MessageSearchDirection.fromStatusLegacyValue(3))
        assertEquals(MessageSearchDirection.OUTGOING, MessageSearchDirection.fromStatusLegacyValue(0))
        assertEquals(MessageSearchDirection.OUTGOING, MessageSearchDirection.fromStatusLegacyValue(null))
    }

    @Test
    fun resultFields_defaultConservatively() {
        val result = MessageSearchResult(
            messageId = "1",
            conversationId = "1",
            conversationTitle = "Alice",
            text = "验证码 8848",
            receivedTimestamp = 123L,
        )

        assertFalse(result.isOutgoing)
        assertFalse(result.isRead)
        assertFalse(result.hasAttachment)
        assertNull(result.senderKind)
        assertEquals(0, result.unreadCount)
    }

    @Test
    fun resultFields_carryProjections() {
        val result = MessageSearchResult(
            messageId = "1",
            conversationId = "1",
            conversationTitle = "Alice",
            text = "验证码 8848",
            receivedTimestamp = 123L,
            subId = 1,
            isOutgoing = true,
            isRead = false,
            hasAttachment = true,
            senderKind = MessageSenderKind.CONTACT,
        )

        assertTrue(result.isOutgoing)
        assertFalse(result.isRead)
        assertTrue(result.hasAttachment)
        assertEquals(MessageSenderKind.CONTACT, result.senderKind)
    }

    @Test
    fun queryTimeBounds_delegateToRange() {
        val query = MessageSearchQuery(
            timeRange = MessageSearchTimeRange.Custom(
                startDateEpochDay = 20_788L,
                endDateEpochDay = 20_788L,
            ),
        )

        assertEquals(startOfDayMillis(20_788L), query.fromInclusiveMillis)
        assertEquals(startOfDayMillis(20_789L), query.untilExclusiveMillis)
    }
}
