package dev.bipinnatus.messaging.core.chatui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.captureToImage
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 输入区原语契约(规格 ⑤ §11.1 + ⑤草案 §2.5 T-05-1..T-05-5)。
 *
 * 每条例只调一次 `setContent`(规格 ⑤ P8 / 仓库常见坑:第二次会抛
 * `ComponentActivity … has already set content`),多状态由 [mutableStateOf] 驱动。
 *
 * 与 7d02824e 中间态的差异(C3 生效后重写):旧断言"sendEnabled=false → 键存在但禁用"与
 * "可见性 = text.isNotEmpty()"都是显隐腿落地时的过渡形状;C3 把"不可用"从"灰"改成
 * "不组合",组件不自看文本,组合与否 = `sendEnabled` 的唯一投影。T-05-5 的键盘翻转腿
 * (键盘可见 → 面板收)在 Robolectric 无软键盘可驱动(行为面见
 * `:feature:conversation` 的 `LaunchedEffect(isKeyboardVisible)` 接线),记真机复核;
 * 本文件锁它的组件侧状态面(附件键面板请求位的翻转)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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
     * 就位一棵"发送合法性由内容推导"的输入区(调用点 D9 同式:`sendEnabled` =
     * 文本非空白 || 有附件;组件内无附件面,这里只演文本半边),返回文本状态。
     * T-05-2 的三段(空 → 键不在;有文 → 键在;再清空 → 键不在)用它跑。
     */
    private fun setContentDrivenBar(onSend: () -> Unit = {}): MutableState<String> {
        val text = mutableStateOf("")
        compose.setContent {
            MaterialTheme {
                ChatComposerBar(
                    text = text.value,
                    onTextChange = { text.value = it },
                    onSend = onSend,
                    onAttach = {},
                    enabled = true,
                    sendEnabled = text.value.isNotBlank(),
                    placeholder = "Type a message",
                    attachLabel = "Add attachment",
                    sendLabel = "Send",
                    attachIcon = Icons.Default.Add,
                    sendIcon = Icons.AutoMirrored.Filled.Send,
                    account = null,
                )
            }
        }
        return text
    }

    /**
     * T-05-1 几何:胶囊最小高 ≥ 48dp 令牌(下限档;空态自然高 60dp 由行高决定,锁下限);
     * 整栏高 = 胶囊高 + 上下内缩两档(外壳令牌关系式;胶囊是最高子项,底对齐不改变最大者);
     * 胶囊撑开剩余宽。圆角/描边等取值锁在 `DesignTokenContractTest`(分工:锚管关系,契约管取值)。
     */
    @Test
    fun capsuleRespectsMinHeight_andBarWrapsIt() {
        setBar()
        val capsule = compose.onNodeWithTag("chat_compose_capsule").getUnclippedBoundsInRoot()
        val bar = compose.onNodeWithTag("chat_compose_bar").getUnclippedBoundsInRoot()
        assertTrue("胶囊高 ${capsule.h()} 低于最小高档", capsule.h() >= MessagingComposer.inputMinHeight)
        assertEquals(
            "整栏高应为胶囊高 + 上下内缩两档",
            capsule.h() + MessagingComposer.verticalPadding * 2,
            bar.h(),
        )
        assertTrue("胶囊未撑开剩余宽: ${capsule.w()}", capsule.w() > 0.dp)
    }

    /** T-05-2 前半(C3):`sendEnabled = false` → 发送键**不组合**,给了文本也不出现。 */
    @Test
    fun sendEnabledFalse_composesNoSendKey() {
        val text = setBar(sendEnabled = false)
        compose.onNodeWithTag("chat_compose_send").assertDoesNotExist()
        compose.runOnIdle { text.value = "hi" }
        compose.waitForIdle()
        compose.onNodeWithTag("chat_compose_send").assertDoesNotExist()
    }

    /**
     * T-05-2 后半(C3,调用点同式驱动):空输入 → 发送键不存在;有文本 → 存在且可点
     * (C3 后无禁用观感面);再清空 → 消失。
     */
    @Test
    fun sendKey_composedOnlyWhenContentLegit_andGoneWhenCleared() {
        var sends = 0
        val text = setContentDrivenBar(onSend = { sends++ })
        compose.onNodeWithTag("chat_compose_send").assertDoesNotExist()
        compose.runOnIdle { text.value = "hi" }
        compose.waitForIdle()
        compose.onNodeWithTag("chat_compose_send").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, sends) }
        compose.runOnIdle { text.value = "" }
        compose.waitForIdle()
        compose.onNodeWithTag("chat_compose_send").assertDoesNotExist()
    }

    /**
     * T-05-2 尾(⑤ T2b,用户 2026-10-23 追加裁定):`enabled = false` 时输入框禁用——
     * 禁发态输入框灰掉的观感保留(⑤ 落地纪要第 6 条),C2 的"无焦点态"不改这条。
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

    /**
     * 占位两态(⑤草案 §2.2:占位与正文同盒叠放,空态门只关占位自身):
     * 空态占位可读(PT-N10 读数:占位经合并语义进了文本字段节点,`Text = [占位]`,
     * 不需要手挂);有文本后占位消失。
     */
    @Test
    fun placeholderVisibleOnlyInEmptyState() {
        val text = setBar()
        compose.onNodeWithText("Type a message").assertExists()
        compose.runOnIdle { text.value = "hi" }
        compose.waitForIdle()
        compose.onNodeWithText("Type a message").assertDoesNotExist()
    }

    /** T-05-3 前半(C4):`enabled = false`(不可发)→ 附件键整键不组合。 */
    @Test
    fun attachKey_hiddenWhenNotEnabled() {
        setBar(enabled = false, sendEnabled = false)
        compose.onNodeWithTag("chat_compose_attach").assertDoesNotExist()
    }

    /**
     * T-05-3 后半(C4):点击附件键 → [ChatComposerBar.onAttach] 送达 + 面板请求态翻转:
     * 语义 `selected` 位(§2.4-2 的开/合状态描述,组件不持文案)与图标 225° 旋转的像素面
     * 同帧出现(PT-N11 读数:Robolectric NATIVE 下 graphicsLayer 旋转有像素差,捕获在
     * `waitForIdle` 后做——涟漪已收敛,差值即旋转)。旋转角取值锁在 DesignTokenContractTest。
     */
    @Test
    fun attachKey_panelRequestFlipsSelected_andRotatesIconPixels() {
        var attaches = 0
        setBar(onAttach = { attaches++ })
        val attach = compose.onNodeWithTag("chat_compose_attach")
        attach.assertIsNotSelected()
        val before = attach.captureToImage().asAndroidBitmap()
        attach.performClick()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(1, attaches) }
        compose.onNodeWithTag("chat_compose_attach").assertIsSelected()
        val after = compose.onNodeWithTag("chat_compose_attach").captureToImage().asAndroidBitmap()
        assertNotEquals("面板请求态翻转应改变图标像素(225° 旋转)", before.hashCode(), after.hashCode())
        assertTrue(
            "旋转前后位图应逐像素不同",
            (0 until before.width).any { x -> (0 until before.height).any { y -> before.getPixel(x, y) != after.getPixel(x, y) } },
        )
    }

    /** T-05-4 前半(⑤ T4):[account] 为 null 时账号位节点不存在(规格 ⑤ I-3)。 */
    @Test
    fun nullAccount_composesNoSlot() {
        setBar(account = null)
        compose.onNodeWithTag("chat_compose_account").assertDoesNotExist()
    }

    /** T-05-4 后半(⑤ T5):账号位存在且真点击送达(P10:用 `performClick`,不用语义动作)。 */
    @Test
    fun accountSlot_clickDelivers() {
        var clicked = 0
        setBar(account = ChatComposerAccount(label = "Auto", onClick = { clicked++ }))
        compose.onNodeWithTag("chat_compose_account").assertExists()
        compose.onNodeWithTag("chat_compose_account").performClick()
        compose.runOnIdle { assertEquals(1, clicked) }
    }

    /** 六个 tag 在**同一次**组合里全部到位(零依赖面:整棵子树不需要第二次 setContent)。 */
    @Test
    fun allTagsExistInOneComposition() {
        val text = setBar(account = ChatComposerAccount(label = "Auto", onClick = {}))
        // 发送键随 sendEnabled 组合:给文本(探针同式:合法性由内容推的调用点会给真值)。
        compose.runOnIdle { text.value = "hi" }
        compose.waitForIdle()
        listOf(
            "chat_compose_bar",
            "chat_compose_capsule",
            "chat_compose_input",
            "chat_compose_attach",
            "chat_compose_send",
            "chat_compose_account",
        ).forEach { compose.onNodeWithTag(it).assertExists() }
    }
}
