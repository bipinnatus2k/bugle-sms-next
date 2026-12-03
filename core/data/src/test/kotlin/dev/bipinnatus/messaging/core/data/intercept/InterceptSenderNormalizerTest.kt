package dev.bipinnatus.messaging.core.data.intercept

import dev.bipinnatus.messaging.core.data.entity.InterceptSenderRuleEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Locale

/**
 * u10 后置收尾:发件人规则键归一化(格式变体等价)+ 匹配表白优先合并。
 * 归一化依赖系统 locale 国别,测试固定为 CN(恢复原值)。
 */
class InterceptSenderNormalizerTest {

    private lateinit var previousLocale: Locale

    @Before
    fun setUp() {
        previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.CHINA)
    }

    @After
    fun tearDown() {
        Locale.setDefault(previousLocale)
    }

    @Test
    fun normalize_internationalAndNationalFormCollapseToE164() {
        assertEquals("+8613800138000", normalizeSenderDestination("+8613800138000"))
        assertEquals("+8613800138000", normalizeSenderDestination("13800138000"))
    }

    @Test
    fun normalize_separatorsAndUnicodeDigitsCollapse() {
        assertEquals("+8613800138000", normalizeSenderDestination("+86 138-0013-8000"))
        assertEquals("+8613800138000", normalizeSenderDestination("１３８００１３８０００"))
    }

    @Test
    fun normalize_unparseableSendersPassThrough() {
        // 短号/字母发件人/email 解析不了 → 原串(两侧仍精确匹配,不误合并)。
        assertEquals("5555", normalizeSenderDestination("5555"))
        assertEquals("BANK-ALERT", normalizeSenderDestination("BANK-ALERT"))
        assertEquals("notice@example.com", normalizeSenderDestination("notice@example.com"))
    }

    @Test
    fun ruleMap_normalizesKeys_andAllowWinsAcrossVariants() {
        val rows = listOf(
            InterceptSenderRuleEntity(id = 1, destination = "13800138000", allow = true),
            InterceptSenderRuleEntity(id = 2, destination = "+8613800138000", allow = false),
        )

        val map = interceptSenderRuleMap(rows)

        assertEquals(1, map.size)
        assertEquals(true, map["+8613800138000"])
    }

    @Test
    fun ruleMap_distinctSendersStayDistinct() {
        val rows = listOf(
            InterceptSenderRuleEntity(id = 1, destination = "13800138000", allow = true),
            InterceptSenderRuleEntity(id = 2, destination = "13900139000", allow = false),
        )

        val map = interceptSenderRuleMap(rows)

        assertEquals(2, map.size)
        assertEquals(true, map["+8613800138000"])
        assertEquals(false, map["+8613900139000"])
        assertTrue(map.containsKey("+8613900139000"))
    }
}
