package dev.bipinnatus.messaging.core.chatui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarStack
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * `AvatarStack` 的几何不变式测试(规格 ②b §10.2)。
 *
 * 断言对象是**外框与层直径**,不是像素/颜色:I1(外框恒等于传入的档)、I2(最后一格右缘恰为
 * `size`)、I3(单层直接委托)、I4(每格直径 = `size × layerRatio`)。度量一律走
 * `assertWidthIsEqualTo` / `assertHeightIsEqualTo`(② 验证过的 API:按节点自身 density 换算,
 * 容差 0.5dp);`ComposeTestRule` 上**没有** `density` 成员,故不手写 px 换算。
 *
 * 层与徽标的节点由组件自己的 tag 命名(D11)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AvatarStackTest {

    @get:Rule
    val compose = createComposeRule()

    private fun showStack(
        layers: List<ChatAvatarSpec>,
        totalParticipantCount: Int,
        size: Dp,
    ) {
        compose.setContent {
            AvatarStack(
                layers = layers,
                totalParticipantCount = totalParticipantCount,
                size = size,
                modifier = Modifier.testTag(STACK_TAG),
            )
        }
        compose.waitForIdle()
    }

    private fun specs(count: Int) = List(count) { index ->
        ChatAvatarSpec(name = "Member $index", photoUri = null)
    }

    private fun layerTag(slot: Int) = AVATAR_STACK_LAYER_TAG + slot

    private fun assertOuterFrame(size: Dp) {
        compose.onNodeWithTag(STACK_TAG)
            .assertWidthIsEqualTo(size)
            .assertHeightIsEqualTo(size)
    }

    /**
     * 徽标的文本断言分两步:先按 tag(D11)证明徽标那格存在,再按文本证明 `+N` 真的渲染了。
     * 不能对 tag 节点直接断言文本——徽标自己那层只是个带背景盘的
     * [androidx.compose.foundation.layout.Box],`+$count` 是它的子
     * [androidx.compose.material3.Text];容器节点没有文本语义,合并树上取不到文本。
     */
    private fun assertBadgeText(expected: String) {
        compose.onNodeWithTag(AVATAR_STACK_BADGE_TAG).assertExists()
        compose.onNodeWithText(expected).assertExists()
    }

    /**
     * I3:一层就是一层——外框等于调用点档位(② 的 list 档基线),且**不走**叠层路径:
     * 叠层才会挂的 `chat_avatar_stack_layer_*` tag 在这里一个都不该出现。
     */
    @Test
    fun singleLayerKeepsRequestedTierSize() {
        showStack(layers = specs(1), totalParticipantCount = 1, size = MessagingAvatarSize.list)

        assertOuterFrame(MessagingAvatarSize.list)
        compose.onNodeWithTag(layerTag(0)).assertDoesNotExist()
        compose.onNodeWithTag(AVATAR_STACK_BADGE_TAG).assertDoesNotExist()
    }

    /**
     * I1 + I4:两层时外框仍是请求档,而每格的直径缩到 `size × layerRatio`
     * (叠压由 offset 承担,不是由外框承担)。
     */
    @Test
    fun twoLayersKeepOuterSizeAndShrinkDiameter() {
        val size = MessagingAvatarSize.list
        showStack(layers = specs(2), totalParticipantCount = 2, size = size)

        assertOuterFrame(size)
        val diameter = size * MessagingAvatarStack.layerRatio
        for (slot in 0..1) {
            compose.onAllNodes(hasTestTag(layerTag(slot))).assertCountEquals(1)
            compose.onNodeWithTag(layerTag(slot))
                .assertWidthIsEqualTo(diameter)
                .assertHeightIsEqualTo(diameter)
        }
    }

    /**
     * I2 + D6:4 层只展开 3 层,余下 1 位以 `+1` 徽标表达——层节点恰 3 个,
     * 徽标节点存在且文本是 `+1`。
     */
    @Test
    fun fourLayersRenderThreePlusBadge() {
        showStack(layers = specs(4), totalParticipantCount = 4, size = MessagingAvatarSize.list)

        assertOuterFrame(MessagingAvatarSize.list)
        // 层节点恰 3 个:每格 tag 各命中 1 个节点,第 4 格不存在。
        for (slot in 0..2) {
            compose.onAllNodes(hasTestTag(layerTag(slot))).assertCountEquals(1)
        }
        compose.onNodeWithTag(layerTag(3)).assertDoesNotExist()
        assertBadgeText("+1")
    }

    /** §6.4:徽标数用真实的他人总数算,不是用协议里被截断的 `p=` 条数算(7 人群 → `+4`)。 */
    @Test
    fun sevenParticipantGroupBadgeUsesTrueCount() {
        showStack(layers = specs(3), totalParticipantCount = 7, size = MessagingAvatarSize.list)

        assertOuterFrame(MessagingAvatarSize.list)
        assertBadgeText("+4")
    }

    /** §6.1:`totalParticipantCount` 非正数时按 `layers.size` 兜底 —— 全员已展开,不显示徽标。 */
    @Test
    fun oneToOneCountFromColumnNullFallsBackToLayers() {
        showStack(layers = specs(2), totalParticipantCount = 0, size = MessagingAvatarSize.list)

        assertOuterFrame(MessagingAvatarSize.list)
        compose.onNodeWithTag(AVATAR_STACK_BADGE_TAG).assertDoesNotExist()
    }

    /**
     * P4/I6:三档令牌各测 2 层的外框 == 传入档——证明组件没有在任何一档里改写尺寸
     * (层直径由档位换算,外框永远等于调用点给的那一档)。
     *
     * 一个测试里换三档必须由状态驱动:test rule 的 Activity **只接受一次 `setContent`**,
     * 第二次会抛 `IllegalStateException: … has already set content`,故档位是一个
     * [mutableStateOf],逐档赋值 + `waitForIdle()` 后再断言。
     */
    @Test
    fun outerSizeIsHonouredForEveryTokenTier() {
        val tier = mutableStateOf(MessagingAvatarSize.chip)
        compose.setContent {
            AvatarStack(
                layers = specs(2),
                totalParticipantCount = 2,
                size = tier.value,
                modifier = Modifier.testTag(STACK_TAG),
            )
        }
        for (size in listOf(MessagingAvatarSize.chip, MessagingAvatarSize.picker, MessagingAvatarSize.list)) {
            tier.value = size
            compose.waitForIdle()
            assertOuterFrame(size)
        }
    }

    private companion object {
        const val STACK_TAG = "avatar_stack"
    }
}
