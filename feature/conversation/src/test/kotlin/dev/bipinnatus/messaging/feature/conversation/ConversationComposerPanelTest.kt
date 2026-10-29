package dev.bipinnatus.messaging.feature.conversation

import dev.bipinnatus.messaging.core.domain.SelfSubscription
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 底部三态与账号位文案的纯函数契约(规格 ⑤ §11.3 T12–T14)。无 Compose:这三条把
 * "看起来对"的取词/收档规则钉成可直接读的取值表。
 */
class ConversationComposerPanelTest {

    private val subs = listOf(
        SelfSubscription(2, "卡一"),
        SelfSubscription(5, null),
    )
    private val slotLabel: (Int) -> String = { n -> "SIM $n" }

    /** T12 前半:未锁定(或 subId 不在活动列表里)即「自动」。 */
    @Test
    fun selectedAccountLabel_isAutoWhenUnlocked() {
        assertEquals("Auto", selectedAccountLabel(null, subs, "Auto", slotLabel))
        assertEquals("Auto", selectedAccountLabel(99, subs, "Auto", slotLabel))
    }

    /** T12 后半:锁定即该卡名;名字空缺回退 `SIM n`,n 是**列表内序号**(不是 subId)。 */
    @Test
    fun selectedAccountLabel_resolvesNameOrSlotIndex() {
        assertEquals("卡一", selectedAccountLabel(2, subs, "Auto", slotLabel))
        assertEquals("SIM 2", selectedAccountLabel(5, subs, "Auto", slotLabel))
    }

    /** T12 的序号语义单列一条:subId 是 5,文案却是第 2 个(`index + 1`)。 */
    @Test
    fun accountSlotLabel_indexIsListLocalNotSubId() {
        assertEquals("SIM 2", accountSlotLabel(subs[1], index = 1, slotLabel = slotLabel))
        assertEquals("卡一", accountSlotLabel(subs[0], index = 0, slotLabel = slotLabel))
    }

    /**
     * T13:取值表 + 与旧实现的可观察差别(这条差别就是规格 ⑤ §12 W3 的边界)。
     * 最后一行把**旧值**也钉住,防止有人"顺手"把前缀语义退回来却对不上记录。
     */
    @Test
    fun attachmentTypeLabel_valueTableDiffersFromLegacyPrefix() {
        assertEquals("", attachmentTypeLabel("image/png"))
        assertEquals("pdf", attachmentTypeLabel("application/pdf"))
        assertEquals("mp4", attachmentTypeLabel("video/mp4"))
        assertEquals("weird", attachmentTypeLabel("weird"))
        assertEquals("image", "image/png".substringBefore('/'))
        assertEquals("application", "application/pdf".substringBefore('/'))
    }

    /** T14:收档规则现在就是直通(任意 (current, reported) → reported);带 `if` 的版本会红。 */
    @Test
    fun reducePanelExpansion_isPurePassThrough() {
        ComposerPanelExpansion.entries.forEach { current ->
            ComposerPanelExpansion.entries.forEach { reported ->
                assertEquals(reported, reducePanelExpansion(current, reported))
            }
        }
    }
}