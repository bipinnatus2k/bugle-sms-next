/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package dev.bipinnatus.messaging.feature.conversation

import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.Protocol
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * P-D 会话行派生纯函数测试(无 Robolectric;跨日边界/同日/空流的分隔行插入语义,
 * 时间锚用确定性日期而非 currentTimeMillis 减 24h——凌晨运行会翻车)。
 */
class ConversationRowsTest {

    private fun epochOf(date: LocalDateTime): Long =
        date.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun msg(id: String, received: Long) = Message(
        id = id,
        conversationId = "c",
        senderParticipantId = null,
        selfId = null,
        state = MessageState.INCOMING_COMPLETE,
        protocol = Protocol.SMS,
        text = "t",
        sentTimestamp = received,
        receivedTimestamp = received,
    )

    @Test
    fun crossDayBoundary_insertsSeparatorAfterNewerGroup_andLeadingForOldest() {
        val todayTen = epochOf(LocalDate.now().atStartOfDay().plusHours(10))
        val yesterdayTen = epochOf(LocalDate.now().minusDays(1).atStartOfDay().plusHours(10))
        // DESC 输入(新→旧)。
        val rows = deriveConversationRows(
            listOf(msg("2", todayTen), msg("1", yesterdayTen)),
        )
        // 期望:[消息2, 分隔(锚2), 消息1, 分隔(锚1)]——分隔锚定其日期组的最新消息,
        // reverseLayout 下渲染在该组视觉上方;最旧一组也带头部分隔。
        assertEquals(
            listOf("2", "sep-2", "1", "sep-1"),
            rows.map { it.key },
        )
        assertEquals(2, rows.count { it is ConversationRow.DateSeparator })
    }

    @Test
    fun sameDayMessages_onlyTrailingGroupSeparator() {
        val time = epochOf(LocalDate.now().atStartOfDay().plusHours(9))
        val rows = deriveConversationRows(listOf(msg("b", time), msg("a", time - 1)))
        // 同日不插中间分隔;最旧一组的头部分隔照常(视觉顶部标注该组日期)。
        assertEquals(listOf("b", "a", "sep-a"), rows.map { it.key })
    }

    @Test
    fun threeGroups_getThreeSeparators_anchoredToEachGroup() {
        val base = LocalDate.now().atStartOfDay()
        val rows = deriveConversationRows(
            listOf(
                msg("c", epochOf(base.plusHours(10))),
                msg("b", epochOf(base.minusDays(1).plusHours(10))),
                msg("a", epochOf(base.minusDays(2).plusHours(10))),
            ),
        )
        assertEquals(
            listOf("c", "sep-c", "b", "sep-b", "a", "sep-a"),
            rows.map { it.key },
        )
    }

    @Test
    fun emptyMessages_yieldsEmptyRows() {
        assertEquals(emptyList<ConversationRow>(), deriveConversationRows(emptyList()))
    }

    @Test
    fun dateSeparatorBetween_sharedRules_forPagingInsertSeparators() {
        // S10/T10.2:共享判定的边界,与 insertSeparators 语义逐条对应。
        // 流首(before=null,最新一组之前)不插。
        assertEquals(null, dateSeparatorBetween(null, msg("1", 100)))
        // 同日(before/after 均非空)不插。
        assertEquals(null, dateSeparatorBetween(msg("2", 200), msg("1", 100)))
        // 跨日插,锚 before(较新一条)。
        val todayTen = epochOf(LocalDate.now().atStartOfDay().plusHours(10))
        val yesterdayTen = epochOf(LocalDate.now().minusDays(1).atStartOfDay().plusHours(10))
        assertEquals(
            ConversationRow.DateSeparator(todayTen, "2"),
            dateSeparatorBetween(msg("2", todayTen), msg("1", yesterdayTen)),
        )
        // 流尾(after=null)对最旧一组也补分隔,锚 before。
        assertEquals(
            ConversationRow.DateSeparator(100, "1"),
            dateSeparatorBetween(msg("1", 100), null),
        )
    }

    // ------------------------------------------------------------------
    // U7-b(搜索跳转锚):jumpRowIndexForMessage —— DESC 行位换算与上面的插行
    // 规则同源;期望行位以"消息行数 + 锚之前的分隔行数"直接对照三条
    // deriveConversationRows 用例的 keys 序列(index 处即锚消息的位置)。
    // ------------------------------------------------------------------

    private fun streamOrder(
        id: String,
        received: Long,
    ) = dev.bipinnatus.messaging.core.domain.MessageStreamOrder(id, received)

    private fun expectedRowIndex(
        rows: List<ConversationRow>,
        anchorId: String,
    ): Int = rows.indexOfFirst { it.key == anchorId }

    @Test
    fun jumpRowIndex_matchesDeriveRowsAcrossGroups() {
        // 三组(days 相邻)对应的 deriveConversationRows keys = ["c","sep-c","b","sep-b","a","sep-a"]:
        // b 的行序位 = 2(c 行 0 → sep-c 1),a = 4(再 b、sep-b)。
        val base = LocalDate.now().atStartOfDay()
        val trace = listOf(
            streamOrder("c", epochOf(base.plusHours(10))),
            streamOrder("b", epochOf(base.minusDays(1).plusHours(10))),
            streamOrder("a", epochOf(base.minusDays(2).plusHours(10))),
        )
        val rows = deriveConversationRows(
            listOf(msg("c", epochOf(base.plusHours(10))), msg("b", epochOf(base.minusDays(1).plusHours(10))), msg("a", epochOf(base.minusDays(2).plusHours(10)))),
        )
        // keys = ["c","sep-c","b","sep-b","a","sep-a"](0 基):b=2(行 c 0 → sep 1),
        // a=4;换算两侧一致。
        assertEquals(expectedRowIndex(rows, "b"), 2)
        assertEquals(expectedRowIndex(rows, "a"), 4)
        assertEquals(2, jumpRowIndexForMessage(trace, "b"))
        assertEquals(4, jumpRowIndexForMessage(trace, "a"))
        // 最新一条(锚在流头)行位 = 0。
        assertEquals(0, jumpRowIndexForMessage(trace, "c"))
    }

    @Test
    fun jumpRowIndex_sameDayGroup_noMidSeparator() {
        val time = epochOf(LocalDate.now().atStartOfDay().plusHours(9))
        val trace = listOf(streamOrder("b", time), streamOrder("a", time - 1))
        // keys = ["b","a","sep-a"]:a 位于 1(同日组中间无分隔)。
        assertEquals(1, jumpRowIndexForMessage(trace, "a"))
    }

    @Test
    fun jumpRowIndex_missingAnchorOrNull_returnsNull() {
        val time = epochOf(LocalDate.now().atStartOfDay().plusHours(9))
        assertNull(jumpRowIndexForMessage(emptyList(), "a"))
        assertNull(jumpRowIndexForMessage(listOf(streamOrder("b", time)), "missing"))
    }
}
