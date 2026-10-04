package dev.bipinnatus.messaging.feature.mediapicker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 面板 fling 收档判定(legacy MediaPickerPanel.TouchHandler ACTION_UP 分支的移植面;
 * 阈值 = 旧 dimens 的 150dp/s 与 1000dp/s 换算语义)。
 */
class PanelExpansionTest {

    private val half = MediaPickerExpansion.HALF
    private val full = MediaPickerExpansion.FULL

    @Test
    fun half_upFling_expandsToFull() {
        assertEquals(
            MediaPickerExpansion.FULL,
            resolveFlingExpansion(half, upward = true, velocity = 2000f, flingVelocity = 150f, bigFlingVelocity = 1000f),
        )
    }

    @Test
    fun full_upFling_noChange() {
        assertNull(
            resolveFlingExpansion(full, upward = true, velocity = 2000f, flingVelocity = 150f, bigFlingVelocity = 1000f),
        )
    }

    @Test
    fun belowFlingThreshold_noChange() {
        assertNull(
            resolveFlingExpansion(half, upward = true, velocity = 149f, flingVelocity = 150f, bigFlingVelocity = 1000f),
        )
        assertNull(
            resolveFlingExpansion(half, upward = false, velocity = 10f, flingVelocity = 150f, bigFlingVelocity = 1000f),
        )
    }

    @Test
    fun half_downFling_dismisses() {
        assertEquals(
            MediaPickerExpansion.CLOSED,
            resolveFlingExpansion(half, upward = false, velocity = 500f, flingVelocity = 150f, bigFlingVelocity = 1000f),
        )
    }

    @Test
    fun full_downSmallFling_backToHalf() {
        assertEquals(
            MediaPickerExpansion.HALF,
            resolveFlingExpansion(full, upward = false, velocity = 500f, flingVelocity = 150f, bigFlingVelocity = 1000f),
        )
    }

    @Test
    fun full_downBigFling_dismisses() {
        assertEquals(
            MediaPickerExpansion.CLOSED,
            resolveFlingExpansion(full, upward = false, velocity = 1200f, flingVelocity = 150f, bigFlingVelocity = 1000f),
        )
    }

    @Test
    fun thresholdsBoundary_semantics() {
        // 恰在 fling 阈值:有效(旧 Math.abs(yVelocity) > threshold 的边界取等不敏感,
        // 本移植取 ≥ 语义,登记于票据差异的数值边界说明)。
        assertEquals(
            MediaPickerExpansion.FULL,
            resolveFlingExpansion(half, upward = true, velocity = 150f, flingVelocity = 150f, bigFlingVelocity = 1000f),
        )
    }
}
