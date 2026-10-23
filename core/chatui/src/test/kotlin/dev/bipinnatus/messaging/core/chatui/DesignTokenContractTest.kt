package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.core.designsystem.MessagingAttachmentPanel
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize
import dev.bipinnatus.messaging.core.designsystem.MessagingBubble
import dev.bipinnatus.messaging.core.designsystem.MessagingChip
import dev.bipinnatus.messaging.core.designsystem.MessagingComposer
import dev.bipinnatus.messaging.core.designsystem.MessagingCorner
import dev.bipinnatus.messaging.core.designsystem.MessagingRow
import dev.bipinnatus.messaging.core.designsystem.MessagingRowBadge
import dev.bipinnatus.messaging.core.designsystem.MessagingShapes
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import dev.bipinnatus.messaging.core.designsystem.MessagingSwipe
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 设计令牌契约测试(规格 ① 7.1)。
 *
 * 作用:把 [MessagingSpacing] / [MessagingCorner] / [MessagingAvatarSize] /
 * [MessagingSwipe] / [MessagingRow] / [MessagingRowBadge] / [MessagingBubble] 的数值钉成契约,防止后续规格顺手改值而不改
 * Dimens.kt 里的 provenance 标注——那会让"该动谁"的判断失效。
 *
 * 改这里之前先看 Dimens.kt 的 provenance:标注为 `current-code` 的值有现存
 * 代码证据支撑,改动必须连带动过那些调用点;`us` / `structure:stream` 才允许
 * 视觉微调。
 */
class DesignTokenContractTest {

    @Test
    fun `spacing scale is 0 4 8 12 16 24`() {
        assertEquals(0.dp, MessagingSpacing.none)
        assertEquals(4.dp, MessagingSpacing.xs)
        assertEquals(8.dp, MessagingSpacing.s)
        assertEquals(12.dp, MessagingSpacing.m)
        assertEquals(16.dp, MessagingSpacing.l)
        assertEquals(24.dp, MessagingSpacing.xl)
    }

    @Test
    fun `corner radius scale is 12 4 8 6 16`() {
        assertEquals(12.dp, MessagingCorner.bubble)
        assertEquals(4.dp, MessagingCorner.bubbleClustered)
        assertEquals(8.dp, MessagingCorner.attachment)
        assertEquals(6.dp, MessagingCorner.thumbnail)
        assertEquals(16.dp, MessagingCorner.chip)
    }

    @Test
    fun `avatar size scale is 44 40 18 28 96`() {
        assertEquals(44.dp, MessagingAvatarSize.list)
        assertEquals(40.dp, MessagingAvatarSize.picker)
        assertEquals(18.dp, MessagingAvatarSize.chip)
        assertEquals(28.dp, MessagingAvatarSize.bubble)
        assertEquals(96.dp, MessagingAvatarSize.info)
    }

    /**
     * 侧滑几何五值(⑦ §7 的四档 + ⑦-r3 §17.6 的 `actionCell`)。
     *
     * `actionCell` 此前只以**关系式**被钉住(`ChatSwipeToRevealTest` T9 的
     * `revealLimit == 2 × actionCell`),那条锁得住"两格正好铺满",锁不住"每格 48dp":
     * 把两档一起改成 60/30,T9 其余三条不变式照样全绿。所以 T9 管关系,这条管取值。
     */
    @Test
    fun `swipe geometry scale is 96 56 24 24 48`() {
        assertEquals(96.dp, MessagingSwipe.revealLimit)
        assertEquals(56.dp, MessagingSwipe.threshold)
        assertEquals(24.dp, MessagingSwipe.backgroundPadding)
        assertEquals(24.dp, MessagingSwipe.iconSize)
        assertEquals(48.dp, MessagingSwipe.actionCell)
    }

    /**
     * 行尾徽标四值(⑦ §7 `MessagingRowBadge`)。它们是从迁移前那四处裸 dp 原样搬来的,
     * 所以这条契约就是"搬的时候没顺手改数"的唯一锁(数值来源见 ⑦ §3.2 的快照)。
     */
    @Test
    fun `row badge scale is 18 10 2 8`() {
        assertEquals(18.dp, MessagingRowBadge.failureIcon)
        assertEquals(10.dp, MessagingRowBadge.unreadOuter)
        assertEquals(2.dp, MessagingRowBadge.unreadRing)
        assertEquals(8.dp, MessagingRowBadge.unreadDot)
    }

    /**
     * 行几何四值(⑦ §16 `MessagingRow`,自实现布局后这是行内缩与最小高的唯一来源)。
     *
     * 数值是用户的追加裁定("Stream 式新基线:水平 16 / 垂直 12 / minHeight 64"),
     * 所以这条契约锁的是"裁定值没被后续视觉微调悄悄改掉";`slotGap` 是唯一沿用
     * m3 1.4.0 观感(LeadingContentEndPadding = 16dp)的那一档。
     */
    @Test
    fun `row geometry scale is 16 12 64 16`() {
        assertEquals(16.dp, MessagingRow.horizontalPadding)
        assertEquals(12.dp, MessagingRow.verticalPadding)
        assertEquals(64.dp, MessagingRow.minHeight)
        assertEquals(16.dp, MessagingRow.slotGap)
    }

    /**
     * 气泡几何六值(③ §7.1 `MessagingBubble`)。数值就是本票从 `ConversationScreen.kt`
     * 删掉的那批裸字面量,所以这条锁的是"收口成令牌时没顺手改数"——与 ⑦-r4 给
     * [MessagingSwipe] 补 `actionCell` 同一分工:**关系式锁不住取值**。
     * (`maxWidthFraction` 作为比例的行为面由 ③ §10.1 T6 锁。)
     */
    @Test
    fun `bubble geometry scale is 078 200 240 2 2 56`() {
        assertEquals(0.78f, MessagingBubble.maxWidthFraction, 0f)
        assertEquals(200.dp, MessagingBubble.attachmentMaxWidth)
        assertEquals(240.dp, MessagingBubble.attachmentMaxHeight)
        assertEquals(2.dp, MessagingBubble.selectionStroke)
        assertEquals(2.dp, MessagingBubble.attachmentLabelGap)
        assertEquals(56.dp, MessagingBubble.placeholderRowHeight)
    }

    /**
     * Shape 必须组装自对应的 radius 令牌,而不是调用点另写一遍字面量
     * (Dimens.kt 的 [MessagingShapes] 契约)。
     */
    @Test
    fun `shapes are assembled from the matching corner radius`() {
        assertEquals(RoundedCornerShape(MessagingCorner.bubble), MessagingShapes.bubble)
        assertEquals(
            RoundedCornerShape(MessagingCorner.bubbleClustered),
            MessagingShapes.bubbleClustered,
        )
        assertEquals(RoundedCornerShape(MessagingCorner.attachment), MessagingShapes.attachment)
        assertEquals(RoundedCornerShape(MessagingCorner.thumbnail), MessagingShapes.thumbnail)
        assertEquals(RoundedCornerShape(MessagingCorner.chip), MessagingShapes.chip)
    }

    /**
     * 输入区几何(规格 ⑤ §8.1 `MessagingComposer`)。前四值就是本票从 `ConversationScreen.kt`
     * 的 `ComposeBar` 删掉的那批字面量(`padding(8.dp)` / `spacedBy(4.dp)` / `maxLines = 4`),
     * `accountLabelMaxWidth` 是取代"整行 FilterChip"的 `us` 档——同 [MessagingBubble] 的分工:
     * **关系式锁不住取值**。
     */
    @Test
    fun `composer geometry scale is 8 8 4 4 96`() {
        assertEquals(8.dp, MessagingComposer.horizontalPadding)
        assertEquals(8.dp, MessagingComposer.verticalPadding)
        assertEquals(4.dp, MessagingComposer.gap)
        assertEquals(4, MessagingComposer.maxLines)
        assertEquals(96.dp, MessagingComposer.accountLabelMaxWidth)
    }

    /**
     * 附件面板几何(规格 ⑤ §8.2 `MessagingAttachmentPanel`)。四值是 `:feature:mediapicker`
     * 私有常量的迁移值(规格 ⑤ §3 E9 的原锚);两个 `Float` 是进 velocity 比较的 dp/s 门限,
     * 用带容差的 `assertEquals` 锁(手法照上面 `maxWidthFraction` 那一条)。
     */
    @Test
    fun `attachment panel scale is 215 48 16 48`() {
        assertEquals(215.dp, MessagingAttachmentPanel.halfContentHeight)
        assertEquals(48.dp, MessagingAttachmentPanel.tabStripHeight)
        assertEquals(16.dp, MessagingAttachmentPanel.handleHeight)
        assertEquals(48.dp, MessagingAttachmentPanel.confirmBarHeight)
        assertEquals(150f, MessagingAttachmentPanel.flingThresholdDp, 0f)
        assertEquals(1000f, MessagingAttachmentPanel.bigFlingThresholdDp, 0f)
    }

    /**
     * 待发附件 chip 几何(规格 ⑤ §8.3 `MessagingChip`)。`height` / `innerPadding` 的
     * `current-code` 半边来自被删掉的 `AttachmentChipsRow`(§3 E8),`leadingSize` 是 `us` 档。
     */
    @Test
    fun `chip scale is 32 6 20`() {
        assertEquals(32.dp, MessagingChip.height)
        assertEquals(6.dp, MessagingChip.innerPadding)
        assertEquals(20.dp, MessagingChip.leadingSize)
    }
}
