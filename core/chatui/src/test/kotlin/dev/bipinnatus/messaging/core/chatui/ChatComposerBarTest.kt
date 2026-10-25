package dev.bipinnatus.messaging.core.chatui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.core.designsystem.MessagingComposer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 输入区原语契约(规格 ⑤ §11.1 T1–T7)。
 *
 * 每条例只调一次 `setContent`(规格 ⑤ P8 / 仓库常见坑:第二次会抛
 * `ComponentActivity … has already set content`),多状态由 [mutableStateOf] 驱动。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatComposerBarTest {

    @get:Rule
    val compose = createComposeRule()

    private fun DpRect.h() = bottom - top
    private fun DpRect.w() = right - left

    /** 就位一棵输入区,返回驱动输入框的文本状态(T3 要读回传值)。 */
    private fun setBar(
        initial: String = "",
        enabled: Boolean = true,
        sendEnabled: Boolean = true,
        account: ChatComposerAccount? = null,
        onSend: () -> Unit = {},
        onAttach: () -> Unit = {},
    ): MutableState<String> {
        val text = mutableStateOf(initial)
        compose.setContent {
            MaterialTheme {
                ChatComposerBar(
                    text = text.value,
                    onTextChange = { text.value = it },
                    onSend = onSend,
                    onAttach = onAttach,
                    enabled = enabled,
                    sendEnabled = sendEnabled,
                    placeholder = "Type a message",
                    attachLabel = "Add attachment",
                    sendLabel = "Send",
                    attachIcon = Icons.Default.Add,
                    sendIcon = Icons.AutoMirrored.Filled.Send,
                    account = account,
                )
            }
        }
        return text
    }

    /**
     * T1:整栏高 = 输入框高 + 上下内缩两档(令牌关系式),输入框宽度 > 0。
     *
     * ui-test 1.12.1 **没有** `assertWidthIsGreaterThan`(规格 ⑤ §11.1 的推定落空,实测
     * `Unresolved reference`),宽度改用 `getUnclippedBoundsInRoot()` 两值比较。
     */
    @Test
    fun barHeightIsInputHeightPlusTokenPadding_andInputFills() {
        setBar()
        val input = compose.onNodeWithTag("chat_compose_input").getUnclippedBoundsInRoot()
        compose.onNodeWithTag("chat_compose_bar")
            .assertHeightIsEqualTo(input.h() + MessagingComposer.verticalPadding * 2)
        assertTrue("输入框未撑开剩余宽: ${input.w()}", input.w() > 0.dp)
    }

    /** T2 前半:[sendEnabled] 为 false 即禁用;发送键空文本不组合(7d02824e 显隐),先有文本再断言。 */
    @Test
    fun sendEnabledFalse_disablesSend() {
        val text = setBar(sendEnabled = false)
        compose.onNodeWithTag("chat_compose_send").assertDoesNotExist()
        compose.runOnIdle { text.value = "hi" }
        compose.onNodeWithTag("chat_compose_send").assertIsNotEnabled()
    }

    /** T2 后半(7d02824e 推翻规格 ⑤ D9 的"组件不看文本"):空文本发送键**不存在**;
     *  有文本且 `sendEnabled = true` 时 enabled。 */
    @Test
    fun sendKey_composedOnlyWithText_andEnabledWhenSendEnabled() {
        val text = setBar(initial = "", sendEnabled = true)
        compose.onNodeWithTag("chat_compose_send").assertDoesNotExist()
        compose.runOnIdle { text.value = "hi" }
        compose.onNodeWithTag("chat_compose_send").assertIsEnabled()
    }

    /**
     * T2b(用户 2026-10-23 追加裁定):`enabled = false` 时**输入框也禁用**——这是规格 ⑤ §5.2
     * 原写"组件内不出现 enabled 形参"时被抹掉、而 §12 白名单没有列出的那条行为;裁定为保持
     * 今天的禁用观感,所以这条锁住"非默认短信应用时输入框不可编辑"。
     */
    @Test
    fun enabledFalse_disablesTheInputField() {
        setBar(enabled = false, sendEnabled = false)
        compose.onNodeWithTag("chat_compose_input").assertIsNotEnabled()
    }

    /** T3:输入回传到调用点。 */
    @Test
    fun typingReportsTextBack() {
        val text = setBar()
        compose.onNodeWithTag("chat_compose_input").performTextInput("hi")
        compose.runOnIdle { assertEquals("hi", text.value) }
    }

    /** T4:[account] 为 null 时账号位节点不存在(规格 ⑤ I-3)。 */
    @Test
    fun nullAccount_composesNoSlot() {
        setBar(account = null)
        compose.onNodeWithTag("chat_compose_account").assertDoesNotExist()
    }

    /** T5:账号位存在且真点击送达(P10:用 `performClick`,不用语义动作)。 */
    @Test
    fun accountSlot_clickDelivers() {
        var clicked = 0
        setBar(account = ChatComposerAccount(label = "Auto", onClick = { clicked++ }))
        compose.onNodeWithTag("chat_compose_account").assertExists()
        compose.onNodeWithTag("chat_compose_account").performClick()
        compose.runOnIdle { assertEquals(1, clicked) }
    }

    /** T6:placeholder 落在文本节点上(容器与文本两步走,规格 ⑤ P9)。 */
    @Test
    fun placeholderIsRenderedAsTextNode() {
        setBar()
        compose.onNodeWithTag("chat_compose_bar").assertExists()
        compose.onNodeWithText("Type a message").assertExists()
    }

    /** T7:五个 tag 在**同一次**组合里全部到位(零依赖面:整棵子树不需要第二次 setContent)。 */
    @Test
    fun allFiveTagsExistInOneComposition() {
        val text = setBar(account = ChatComposerAccount(label = "Auto", onClick = {}))
        // 发送键随文本显隐(7d02824e):先给文本,五件套才同时在组合里。
        compose.runOnIdle { text.value = "hi" }
        listOf(
            "chat_compose_bar",
            "chat_compose_input",
            "chat_compose_attach",
            "chat_compose_send",
            "chat_compose_account",
        ).forEach { compose.onNodeWithTag(it).assertExists() }
    }
}