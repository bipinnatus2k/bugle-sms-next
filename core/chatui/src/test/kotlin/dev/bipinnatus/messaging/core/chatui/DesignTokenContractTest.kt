package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize
import dev.bipinnatus.messaging.core.designsystem.MessagingCorner
import dev.bipinnatus.messaging.core.designsystem.MessagingShapes
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing
import dev.bipinnatus.messaging.core.designsystem.MessagingSwipe
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 设计令牌契约测试(规格 ① 7.1)。
 *
 * 作用:把 [MessagingSpacing] / [MessagingCorner] / [MessagingAvatarSize] /
 * [MessagingSwipe] 的数值钉成契约,防止后续规格(②③⑤⑥⑦)顺手改值而不改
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

    @Test
    fun `swipe geometry scale is 56 24 24`() {
        assertEquals(56.dp, MessagingSwipe.threshold)
        assertEquals(24.dp, MessagingSwipe.backgroundPadding)
        assertEquals(24.dp, MessagingSwipe.iconSize)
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
}
