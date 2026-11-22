package dev.bipinnatus.messaging.core.chatui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpRect
import dev.bipinnatus.messaging.core.designsystem.MessagingChip
import dev.bipinnatus.messaging.core.designsystem.MessagingComposer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 待发附件 chips 行契约(规格 ⑤ §11.2 T8–T11)。
 *
 * 每条例只调一次 `setContent`(规格 ⑤ P8)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatChipRowTest {

    @get:Rule
    val compose = createComposeRule()

    private fun DpRect.w() = right - left
    private fun DpRect.h() = bottom - top

    private fun setRow(
        chips: List<ChatChipSpec>,
        onRemove: (String) -> Unit = {},
        removeLabel: String = "Remove attachment",
    ) {
        compose.setContent {
            MaterialTheme {
                ChatChipRow(
                    chips = chips,
                    onRemove = onRemove,
                    closeIcon = Icons.Filled.Close,
                    removeLabel = removeLabel,
                )
            }
        }
    }

    /** T8 前半:空列表 → 整行不组合。 */
    @Test
    fun emptyChips_composesNothing() {
        setRow(emptyList())
        compose.onNodeWithTag("chat_chip_row").assertDoesNotExist()
    }

    /** T8 后半:一条 chip → 行与 chip 都在,tag = `chat_chip_<id>`,chip 高 = 令牌档。 */
    @Test
    fun oneChip_rowAndChipExist() {
        setRow(listOf(ChatChipSpec(id = "content://media/1", label = "1")))
        compose.onNodeWithTag("chat_chip_row").assertExists()
        compose.onNodeWithTag("chat_chip_content://media/1").assertExists()
        // PT-3 实测 chip 高守在 32dp:trailing IconButton 的最小触摸目标被紧约束压下来。
        assertEquals(
            MessagingChip.height,
            compose.onNodeWithTag("chat_chip_content://media/1").getUnclippedBoundsInRoot().h(),
        )
    }

    /** T9:两颗 chip 点第二颗 → 收到第二颗的 id(没串位;按组合序索引)。 */
    @Test
    fun removeCarriesTheClickedId() {
        val removed = mutableListOf<String>()
        setRow(
            chips = listOf(
                ChatChipSpec(id = "content://a", label = "a"),
                ChatChipSpec(id = "content://b", label = "b"),
            ),
            onRemove = { removed += it },
        )
        compose.onAllNodesWithContentDescription("Remove attachment")[1].performClick()
        compose.runOnIdle { assertEquals(listOf("content://b"), removed) }
    }

    /**
     * T10:leading 只在 uri 存在时占位(规格 ⑤ D12 两个方向)。
     *
     * Coil 在 Robolectric 下不产真图,所以不断言像素;但宽度可以断到**令牌算术**:
     *  - 没有 leading 的那颗 == 两侧内缩 + trailing(证明 leading 节点真的不在);
     *  - 有 leading 的那颗 == 上式 + leadingSize + gap。
     * 用 label 留空消掉文本档的干扰。
     */
    @Test
    fun leadingOnlyWhenUriPresent() {
        setRow(
            listOf(
                ChatChipSpec(id = "with", label = "", leadingImageUri = "content://media/1"),
                ChatChipSpec(id = "without", label = "", leadingImageUri = null),
            ),
        )
        val withLeading = compose.onNodeWithTag("chat_chip_with").getUnclippedBoundsInRoot().w()
        val without = compose.onNodeWithTag("chat_chip_without").getUnclippedBoundsInRoot().w()
        val trailingOnly = MessagingChip.innerPadding * 2 + MessagingChip.leadingSize
        assertEquals("没有 leading 的那颗应只剩内缩 + trailing", trailingOnly, without)
        assertEquals(
            "有 leading 的那颗应再宽出 leadingSize + gap",
            trailingOnly + MessagingChip.leadingSize + MessagingComposer.gap,
            withLeading,
        )
    }

    /** T11:`removeLabel` 形参真的透到 `contentDescription`(组件不持文案,规格 ⑤ I-1 的同族)。 */
    @Test
    fun removeLabelIsCallerSupplied() {
        setRow(listOf(ChatChipSpec(id = "content://a", label = "a")), removeLabel = "Dismiss attachment")
        compose.onNodeWithContentDescription("Dismiss attachment").assertExists()
        compose.onNodeWithContentDescription("Remove attachment").assertDoesNotExist()
    }
}
