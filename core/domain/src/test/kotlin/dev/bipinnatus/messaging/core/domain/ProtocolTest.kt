package dev.bipinnatus.messaging.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Protocol 穷尽测试:4 值 × 旧码双向 1:1、未知值容错。
 * 旧码字面量来源:MessageData.java:115-118(PROTOCOL_*);RCS = 3 为 u12 追加
 * (旧库无此值,取下一个自由码,见 Protocol.RCS KDoc)。
 */
class ProtocolTest {

    /** 穷尽表:每个枚举值与其旧码字面量(与 MessageData.java:115-118 逐行对照)。 */
    private val legacyTable = listOf(
        Protocol.SMS to 0,
        Protocol.MMS to 1,
        Protocol.MMS_PUSH_NOTIFICATION to 2,
        Protocol.RCS to 3,
    )

    @Test
    fun enumHasExactly4ValuesMatchingExhaustiveTable() {
        assertEquals(4, Protocol.entries.size)
        assertEquals(legacyTable.map { it.first }.toSet(), Protocol.entries.toSet())
    }

    @Test
    fun legacyValuesAreAllDistinct() {
        assertEquals(4, legacyTable.map { it.second }.toSet().size)
    }

    @Test
    fun toLegacyValueExhaustiveAll4Values() {
        legacyTable.forEach { (protocol, legacy) ->
            assertEquals("toLegacyValue($protocol)", legacy, protocol.toLegacyValue())
        }
    }

    @Test
    fun fromLegacyValueExhaustiveAll4Values() {
        legacyTable.forEach { (protocol, legacy) ->
            assertEquals("fromLegacyValue($legacy)", protocol, Protocol.fromLegacyValue(legacy))
        }
    }

    @Test
    fun roundTripIdentityForAllValues() {
        Protocol.entries.forEach { protocol ->
            assertEquals(protocol, Protocol.fromLegacyValue(protocol.toLegacyValue()))
        }
    }

    @Test
    fun fromLegacyValueReturnsNullForUnknownValues() {
        // -1 = 旧 PROTOCOL_UNKNOWN(MessageData.java:115,草稿入库即用该值,
        // 见 MessageData.java:219);4 起为未定义值。
        listOf(Int.MIN_VALUE, -2, -1, 4, 99, Int.MAX_VALUE).forEach { unknown ->
            assertNull("fromLegacyValue($unknown) 应返回 null", Protocol.fromLegacyValue(unknown))
        }
    }

    @Test
    fun legacyValueMatchesToLegacyValue() {
        Protocol.entries.forEach { protocol ->
            assertEquals(protocol.legacyValue, protocol.toLegacyValue())
        }
    }
}
