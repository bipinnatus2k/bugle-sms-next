package com.android.messaging.debug

import dev.bipinnatus.messaging.core.domain.MessageState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 调试工具导航模型(纯 Kotlin,无 Robolectric):分区→页注册表、goTo 语义、
 * 宽度→导航模式阈值、强制状态档与 ⓘ 说明覆盖面——先于 [DebugScreen] 存在(TDD 红)。
 */
class DebugNavModelTest {

    @Test
    fun sectionsCarryPagesInPrototypeOrder() {
        assertEquals(
            listOf(DebugPage.ANALYZE, DebugPage.INJECT_SMS, DebugPage.FORCE_STATUS),
            DebugNav.pagesOf(DebugSection.INJECT),
        )
        assertEquals(
            listOf(
                DebugPage.PENDING_QUEUE,
                DebugPage.NOTIFICATIONS,
                DebugPage.CONVERSATIONS,
                DebugPage.MESSAGES,
                DebugPage.PARTICIPANTS,
            ),
            DebugNav.pagesOf(DebugSection.INSPECT),
        )
        assertEquals(
            listOf(DebugPage.RING_LOG, DebugPage.ENVIRONMENT, DebugPage.SYNC_STATUS),
            DebugNav.pagesOf(DebugSection.LOGS),
        )
    }

    @Test
    fun homeOfIsFirstPageOfSection() {
        assertEquals(DebugPage.ANALYZE, DebugNav.homeOf(DebugSection.INJECT))
        assertEquals(DebugPage.PENDING_QUEUE, DebugNav.homeOf(DebugSection.INSPECT))
        assertEquals(DebugPage.RING_LOG, DebugNav.homeOf(DebugSection.LOGS))
    }

    @Test
    fun goToWithinSectionKeepsExplicitPage() {
        val next = DebugNavState.initial().goTo(DebugSection.INJECT, DebugPage.FORCE_STATUS)
        assertEquals(DebugSection.INJECT, next.section)
        assertEquals(DebugPage.FORCE_STATUS, next.page)
    }

    @Test
    fun goToSectionChangeFallsBackToHomePage() {
        val next = DebugNavState.initial().goTo(DebugSection.INSPECT, null)
        assertEquals(DebugSection.INSPECT, next.section)
        assertEquals(DebugPage.PENDING_QUEUE, next.page)
    }

    @Test
    fun goToPageOfAnotherSectionFallsBackToThatSectionsHome() {
        // 带入 ID 的跨区跳转语义:目标页必须属于目标区,否则落该区首页
        val next = DebugNavState.initial().goTo(DebugSection.LOGS, DebugPage.MESSAGES)
        assertEquals(DebugSection.LOGS, next.section)
        assertEquals(DebugPage.RING_LOG, next.page)
    }

    @Test
    fun navModeFollowsWidthThreshold() {
        assertEquals(DebugNavMode.BOTTOM_BAR, DebugNav.navModeForWidth(340f))
        assertEquals(DebugNavMode.BOTTOM_BAR, DebugNav.navModeForWidth(599f))
        assertEquals(DebugNavMode.RAIL, DebugNav.navModeForWidth(600f))
        assertEquals(DebugNavMode.RAIL, DebugNav.navModeForWidth(844f))
        assertEquals(DebugNavMode.RAIL, DebugNav.navModeForWidth(700f))
    }

    @Test
    fun forceOptionsExactlySixWithDistinctLegacyValues() {
        val legacyValues = DebugForceOptions.all.map { it.state.legacyValue }
        assertEquals(listOf(8, 7, 4, 5, 1, 100), legacyValues)
        assertEquals(legacyValues.size, legacyValues.toSet().size)
        DebugForceOptions.all.forEach { option ->
            assertTrue(option.labelZh.isNotBlank())
            assertTrue(option.effect.isNotBlank())
            assertEquals(option.state, MessageState.fromLegacyValue(option.state.legacyValue))
        }
    }

    @Test
    fun infoKeysCoverExactlyTheFiveDocumentedPages() {
        val pages = DebugInfoKey.entries.map { it.page }.toSet()
        assertEquals(
            setOf(
                DebugPage.ANALYZE,
                DebugPage.FORCE_STATUS,
                DebugPage.PENDING_QUEUE,
                DebugPage.PARTICIPANTS,
                DebugPage.RING_LOG,
            ),
            pages,
        )
        DebugInfoKey.entries.forEach { key ->
            assertEquals(key.title, key.page.label + "说明")
            assertTrue(key.paragraphs.isNotEmpty())
            key.paragraphs.forEach { paragraph -> assertTrue(paragraph.isNotBlank()) }
        }
    }
}
