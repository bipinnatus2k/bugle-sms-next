package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.core.designsystem.MessagingAttachmentPanel
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize
import dev.bipinnatus.messaging.core.designsystem.MessagingBubble
import dev.bipinnatus.messaging.core.designsystem.MessagingCamera
import dev.bipinnatus.messaging.core.designsystem.MessagingDateSeparator
import dev.bipinnatus.messaging.core.designsystem.MessagingChip
import dev.bipinnatus.messaging.core.designsystem.MessagingComposer
import dev.bipinnatus.messaging.core.designsystem.MessagingContactPicker
import dev.bipinnatus.messaging.core.designsystem.MessagingCorner
import dev.bipinnatus.messaging.core.designsystem.MessagingGallery
import dev.bipinnatus.messaging.core.designsystem.MessagingOverlay
import dev.bipinnatus.messaging.core.designsystem.MessagingPeopleOptions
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
    fun `spacing scale is 0 2 4 8 12 16 24`() {
        assertEquals(0.dp, MessagingSpacing.none)
        assertEquals(2.dp, MessagingSpacing.xxs)
        assertEquals(4.dp, MessagingSpacing.xs)
        assertEquals(8.dp, MessagingSpacing.s)
        assertEquals(12.dp, MessagingSpacing.m)
        assertEquals(16.dp, MessagingSpacing.l)
        assertEquals(24.dp, MessagingSpacing.xl)
    }

    @Test
    fun `corner radius scale is 12 4 8 6 16 4`() {
        assertEquals(12.dp, MessagingCorner.bubble)
        assertEquals(4.dp, MessagingCorner.bubbleClustered)
        assertEquals(8.dp, MessagingCorner.attachment)
        assertEquals(6.dp, MessagingCorner.thumbnail)
        assertEquals(16.dp, MessagingCorner.chip)
        assertEquals(4.dp, MessagingCorner.galleryCell)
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
        assertEquals(RoundedCornerShape(MessagingCorner.galleryCell), MessagingShapes.galleryCell)
    }

    /**
     * 胶囊 Shape(`MessagingShapes.pill`,S15 T15.3a)。它是**百分比**圆角
     * (原 `RoundedCornerShape(50)` = 50%),不对应任何 [MessagingCorner] 的 Dp 档,
     * 所以单列一条锁取值。
     */
    @Test
    fun `pill shape is 50 percent rounded`() {
        assertEquals(RoundedCornerShape(50), MessagingShapes.pill)
    }

    /**
     * composer 输入胶囊 Shape(⑤草案 §3 `MessagingShapes.capsule`):**dp 档**,组装自
     * [MessagingComposer.capsuleCorner](与百分比档的 [MessagingShapes.pill] 不同族)。
     */
    @Test
    fun `capsule shape is assembled from the composer capsule corner`() {
        assertEquals(RoundedCornerShape(MessagingComposer.capsuleCorner), MessagingShapes.capsule)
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
     * 胶囊自绘几何九值(⑤草案 §3 的 `stream-measured` 新令牌)。这些值的证据 = ⑤草案
     * §2.1/§2.2 的结构自述(参照树只有设计方可读),所以这条契约是"自绘实现没顺手改数"的
     * 唯一锁——关系式锁不住取值(⑦-r4 C-22,同 [MessagingSwipe.actionCell] 的分工)。
     * `attachIconRotation` 是 Float 度数,用带容差的 `assertEquals` 锁(手法照
     * `maxWidthFraction` 那一条)。
     */
    @Test
    fun `composer capsule scale is 24 1 16 8 16 12 48 48 225`() {
        assertEquals(24.dp, MessagingComposer.capsuleCorner)
        assertEquals(1.dp, MessagingComposer.capsuleStroke)
        assertEquals(16.dp, MessagingComposer.capsulePaddingH)
        assertEquals(8.dp, MessagingComposer.capsulePaddingV)
        assertEquals(16.dp, MessagingComposer.textPaddingH)
        assertEquals(12.dp, MessagingComposer.textPaddingV)
        assertEquals(48.dp, MessagingComposer.inputMinHeight)
        assertEquals(48.dp, MessagingComposer.actionSlot)
        assertEquals(225.0f, MessagingComposer.attachIconRotation, 0f)
    }

    /**
     * 胶囊内附件块几何(⑤草案 §9 R4 的 `us` 新令牌,2026-10-26 真机反馈自定标):
     * Stream"输入框内缩略块"语义,数值本仓自定;× 命中 20dp = ChatChipRow × 的同档先例。
     */
    @Test
    fun `composer attachment block scale is 40 20 12 20`() {
        assertEquals(40.dp, MessagingComposer.attachmentBlockSize)
        assertEquals(20.dp, MessagingComposer.attachmentBadgeSize)
        assertEquals(12.dp, MessagingComposer.attachmentBadgeIconSize)
        assertEquals(20.dp, MessagingComposer.attachmentTypeIconSize)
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

    /**
     * 图库网格几何(S15 T15.3a/T15.5 `MessagingGallery`)。`gutter`/`checkIconPadding`
     * 是 [MessagingSpacing.xxs] 的别名档(数值锁定在此防止别名漂走);
     * `scrimAlpha` 是 `us` 档(over-image 角标 scrim)。
     */
    @Test
    fun `gallery scale is 2 3 16 2 04`() {
        assertEquals(2.dp, MessagingGallery.gutter)
        assertEquals(3.dp, MessagingGallery.selectionStroke)
        assertEquals(16.dp, MessagingGallery.badgeIconSize)
        assertEquals(2.dp, MessagingGallery.checkIconPadding)
        assertEquals(0.4f, MessagingGallery.scrimAlpha, 0f)
    }

    /** 相机快门几何(S15 T15.3a `MessagingCamera`)。 */
    @Test
    fun `camera scale is 64 52`() {
        assertEquals(64.dp, MessagingCamera.shutterDiameter)
        assertEquals(52.dp, MessagingCamera.shutterInnerDisc)
    }

    /** 选人屏行几何(S15 T15.3a `MessagingContactPicker`)。 */
    @Test
    fun `contact picker scale is 60 14 10`() {
        assertEquals(60.dp, MessagingContactPicker.placeholderRowHeight)
        assertEquals(14.dp, MessagingContactPicker.closeIconSize)
        assertEquals(10.dp, MessagingContactPicker.contactRowVerticalPadding)
    }

    /** People & Options 行几何(S15 T15.3a `MessagingPeopleOptions`)。 */
    @Test
    fun `people options scale is 14 10`() {
        assertEquals(14.dp, MessagingPeopleOptions.optionRowVerticalPadding)
        assertEquals(10.dp, MessagingPeopleOptions.participantRowVerticalPadding)
    }

    /** 会话屏日期分隔行几何(S15 T15.3b `MessagingDateSeparator`)。 */
    @Test
    fun `date separator scale is 6`() {
        assertEquals(6.dp, MessagingDateSeparator.verticalPadding)
    }

    /**
     * 聚簇细粒度几何七值(③草案 §3.3,2026-10-25 裁定生效)。`tailCorner` 是 C2 的
     * 尾角档(0dp 直角);内边距四档是 `stream-measured` 的别名锁(同 [MessagingGallery]
     * 的别名分工:数值锁定在此防止别名漂走)。既有取值([MessagingCorner.bubble] 12dp、
     * [MessagingCorner.bubbleClustered] 4dp、`maxWidthFraction` 0.78)由上面的既有条锁,
     * C1/C3 裁定**不变**,此处不重复。
     */
    @Test
    fun `bubble cluster scale is 0 12 8 4 2 2 8`() {
        assertEquals(0.dp, MessagingBubble.tailCorner)
        assertEquals(12.dp, MessagingBubble.bodyPaddingH)
        assertEquals(8.dp, MessagingBubble.sectionGap)
        assertEquals(4.dp, MessagingBubble.bottomLift)
        assertEquals(2.dp, MessagingBubble.bottomLiftClustered)
        assertEquals(2.dp, MessagingBubble.clusterRowGap)
        assertEquals(8.dp, MessagingBubble.rowGap)
    }

    /**
     * 长按操作浮层几何(③草案 §4/§5.3,2026-10-25 裁定生效;`MessagingShapes.overlayCard`
     * 的取值同锁在此,不动既有 shapes 条)。动画五值 = 裁定值(参照原值整体调慢 ~1.2×,
     * provenance `us`);`dimAlpha` 的平台常量申报位在 Dimens.kt 的 [MessagingOverlay] KDoc。
     */
    @Test
    fun `overlay scale is 07 8 56 16 8 8 4 12 250 40 48 24 12 8 4 24 038 and 300 180 150 120 80`() {
        assertEquals(0.7f, MessagingOverlay.dimAlpha, 0f)
        assertEquals(8.dp, MessagingOverlay.windowMargin)
        assertEquals(56.dp, MessagingOverlay.previewStartInset)
        assertEquals(16.dp, MessagingOverlay.previewEndInset)
        assertEquals(8.dp, MessagingOverlay.previewCardGap)
        assertEquals(8.dp, MessagingOverlay.cardCorner)
        assertEquals(4.dp, MessagingOverlay.cardShadow)
        assertEquals(1.2.dp, MessagingOverlay.cardStroke)
        assertEquals(250.dp, MessagingOverlay.itemMinWidth)
        assertEquals(40.dp, MessagingOverlay.itemMinHeight)
        assertEquals(48.dp, MessagingOverlay.itemHitTarget)
        assertEquals(24.dp, MessagingOverlay.itemIconSize)
        assertEquals(12.dp, MessagingOverlay.itemPaddingH)
        assertEquals(8.dp, MessagingOverlay.iconTextGap)
        assertEquals(4.dp, MessagingOverlay.dividerSpacing)
        assertEquals(24.dp, MessagingOverlay.attachedSlideOffset)
        assertEquals(0.38f, MessagingOverlay.itemDisabledAlpha, 0f)
        assertEquals(300, MessagingOverlay.durationMoveMs)
        assertEquals(180, MessagingOverlay.attachedFadeInMs)
        assertEquals(150, MessagingOverlay.attachedDelayMs)
        assertEquals(120, MessagingOverlay.attachedFadeOutMs)
        assertEquals(80, MessagingOverlay.moveExitDelayMs)
        assertEquals(RoundedCornerShape(MessagingOverlay.cardCorner), MessagingShapes.overlayCard)
    }
}
