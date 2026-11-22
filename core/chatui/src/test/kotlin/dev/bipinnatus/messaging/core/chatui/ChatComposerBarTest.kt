package dev.bipinnatus.messaging.core.chatui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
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
import kotlin.math.abs

/**
 * 输入区原语契约(规格 ⑤ §11.1 + ⑤草案 §2.5 T-05-1..T-05-5 + §9 真机反馈修订 R1-R4)。
 *
 * 每条例只调一次 `setContent`(规格 ⑤ P8 / 仓库常见坑:第二次会抛
 * `ComponentActivity … has already set content`),多状态由 [mutableStateOf] 驱动。
 *
 * R2(2026-10-26 真机反馈)后附件键的旋转驱动源 = 真实 `panelExpanded` 形参:组件内
 * `panelRequested` 假态已删,点击只上抛切换请求,状态翻转由测试的 [mutableStateOf] 承担
 * (真机上是 ConversationScreen 的 expansion)。T-05-5 的键盘翻转腿(键盘可见 → 面板收)
 * 在 Robolectric 无软键盘可驱动(行为面见 `:feature:conversation` 的
 * `LaunchedEffect(isKeyboardVisible)` 接线),记真机复核。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatComposerBarTest {

    @get:Rule
    val compose = createComposeRule()

    private fun DpRect.h() = bottom - top
    private fun DpRect.w() = right - left

    /** 竖直中线(dp 值;DpRect 的坐标是 layout dp)。 */
    private fun DpRect.centerY(): Float = ((top + bottom) / 2f).value

    /** 就位一棵输入区,返回驱动输入框的文本状态(T3 要读回传值)。 */
    private fun setBar(
        initial: String = "",
        enabled: Boolean = true,
        sendEnabled: Boolean = true,
        panelExpanded: Boolean = false,
        attachments: List<ChatComposerAttachment> = emptyList(),
        onRemoveAttachment: (String) -> Unit = {},
        sims: List<ChatComposerSim> = emptyList(),
        selectedSimLabel: String? = null,
        onSimSelect: (ChatComposerSim) -> Unit = {},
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
                    panelExpanded = panelExpanded,
                    enabled = enabled,
                    sendEnabled = sendEnabled,
                    placeholder = "Type a message",
                    attachLabel = "Add attachment",
                    sendLabel = "Send",
                    attachIcon = Icons.Default.Add,
                    sendIcon = Icons.AutoMirrored.Filled.Send,
                    attachments = attachments,
                    onRemoveAttachment = onRemoveAttachment,
                    removeAttachmentLabel = "Remove attachment",
                    attachmentRemoveIcon = Icons.Default.Close,
                    attachmentTypeIcon = Icons.Filled.Description,
                    sims = sims,
                    selectedSimLabel = selectedSimLabel,
                    onSimSelect = onSimSelect,
                )
            }
        }
        return text
    }

    /**
     * 就位一棵"发送合法性由内容推导"的输入区(调用点 D9 同式:`sendEnabled` =
     * 文本非空白 || 有附件;组件不自看文本,这里只演文本半边),返回文本状态。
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
                    panelExpanded = false,
                    enabled = true,
                    sendEnabled = text.value.isNotBlank(),
                    placeholder = "Type a message",
                    attachLabel = "Add attachment",
                    sendLabel = "Send",
                    attachIcon = Icons.Default.Add,
                    sendIcon = Icons.AutoMirrored.Filled.Send,
                    attachments = emptyList(),
                    onRemoveAttachment = {},
                    removeAttachmentLabel = "Remove attachment",
                    attachmentRemoveIcon = Icons.Default.Close,
                    attachmentTypeIcon = Icons.Filled.Description,
                )
            }
        }
        return text
    }

    /**
     * T-05-1 几何:胶囊最小高 ≥ 48dp 令牌(下限档;空态自然高 60dp 由行高决定,锁下限);
     * 整栏高 = 胶囊高 + 上下内缩两档(外壳令牌关系式;胶囊是最高子项,垂直居中不改变
     * 最大者);胶囊撑开剩余宽。圆角/描边等取值锁在 `DesignTokenContractTest`
     * (分工:锚管关系,契约管取值)。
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

    /**
     * R1(⑤草案 §9,2026-10-26 真机反馈):外壳子项垂直居中——附件键与发送键的竖直
     * 中线都落在胶囊中线上(键与胶囊同轴心)。原"底对齐"让 48dp 键沉到胶囊底线。
     */
    @Test
    fun shellChildren_shareTheCapsuleVerticalCenterLine() {
        setBar()
        val capsule = compose.onNodeWithTag("chat_compose_capsule").getUnclippedBoundsInRoot()
        val attach = compose.onNodeWithTag("chat_compose_attach").getUnclippedBoundsInRoot()
        val send = compose.onNodeWithTag("chat_compose_send").getUnclippedBoundsInRoot()
        assertTrue(
            "附件键中线 ${attach.centerY()} 应与胶囊中线 ${capsule.centerY()} 同轴",
            abs(attach.centerY() - capsule.centerY()) < 0.5f,
        )
        assertTrue(
            "发送键中线 ${send.centerY()} 应与胶囊中线 ${capsule.centerY()} 同轴",
            abs(send.centerY() - capsule.centerY()) < 0.5f,
        )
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
     * T-05-3 后半(C4,R2 修订):旋转跟随真实 [ChatComposerBar.panelExpanded]——
     * 状态驱动一次 `setContent`:关 → `selected` 位假;翻真 → `selected` 位真 + 图标 225°
     * 旋转的像素面同帧出现(PT-N11 读数:Robolectric NATIVE 下 graphicsLayer 旋转有像素差,
     * 捕获在 `waitForIdle` 后做——涟漪已收敛,差值即旋转)。点击附件键只上抛切换请求
     * ([onAttach] 送达),不再在组件内翻转状态(组件内 `panelRequested` 假态已删)。
     * 旋转角取值锁在 DesignTokenContractTest。
     */
    @Test
    fun attachKey_rotationFollowsPanelExpanded_andClickDeliversToggleRequest() {
        var attaches = 0
        val panelOpen = mutableStateOf(false)
        compose.setContent {
            MaterialTheme {
                ChatComposerBar(
                    text = "",
                    onTextChange = {},
                    onSend = {},
                    onAttach = { attaches++ },
                    panelExpanded = panelOpen.value,
                    enabled = true,
                    sendEnabled = false,
                    placeholder = "Type a message",
                    attachLabel = "Add attachment",
                    sendLabel = "Send",
                    attachIcon = Icons.Default.Add,
                    sendIcon = Icons.AutoMirrored.Filled.Send,
                    attachments = emptyList(),
                    onRemoveAttachment = {},
                    removeAttachmentLabel = "Remove attachment",
                    attachmentRemoveIcon = Icons.Default.Close,
                    attachmentTypeIcon = Icons.Filled.Description,
                )
            }
        }
        val attach = compose.onNodeWithTag("chat_compose_attach")
        attach.assertIsNotSelected()
        val before = attach.captureToImage().asAndroidBitmap()
        compose.runOnIdle { panelOpen.value = true }
        compose.waitForIdle()
        compose.onNodeWithTag("chat_compose_attach").assertIsSelected()
        val after = compose.onNodeWithTag("chat_compose_attach").captureToImage().asAndroidBitmap()
        assertNotEquals("面板展开态应改变图标像素(225° 旋转)", before.hashCode(), after.hashCode())
        assertTrue(
            "旋转前后位图应逐像素不同",
            (0 until before.width).any { x ->
                (0 until before.height).any { y ->
                    before.getPixel(
                        x,
                        y,
                    ) != after.getPixel(x, y)
                }
            },
        )
        // 点击 = 切换请求上抛;面板态不归组件(R2),父级收/开由状态所有者执行。
        compose.onNodeWithTag("chat_compose_attach").performClick()
        compose.runOnIdle { assertEquals(1, attaches) }
    }

    /**
     * R3 前半(I-3):[sims] 为空(单卡/零卡)→ SIM 尾部按钮与选择器都不存在
     * (原 leading 账号位的"null 不组合"语义移交给 sims 门)。
     */
    @Test
    fun noSims_composesNoSimButton() {
        setBar()
        compose.onNodeWithTag("chat_compose_sim").assertDoesNotExist()
        compose.onNodeWithTag("chat_compose_sim_selector").assertDoesNotExist()
    }

    /**
     * R3 后半:多卡 → 按钮存在、显示当前 SIM 指示;点击弹出锚定按钮上方的选择器小卡;
     * 选中一行 → 回调按 id 归还 + 卡收起 + 按钮回到单节点态。
     */
    @Test
    fun simTailButton_opensSelector_selectClosesAndReports() {
        var selectedId: String? = null
        setBar(
            sims = listOf(
                ChatComposerSim(id = "auto", label = "Auto"),
                ChatComposerSim(id = "2", label = "SIM 1"),
            ),
            selectedSimLabel = "Auto",
            onSimSelect = { selectedId = it.id },
        )
        compose.onNodeWithTag("chat_compose_sim").assertExists()
        compose.onNodeWithText("Auto").assertExists()
        compose.onNodeWithTag("chat_compose_sim").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("chat_compose_sim_selector").assertExists()
        compose.onNodeWithTag("chat_compose_sim_option_2").performClick()
        compose.waitForIdle()
        compose.runOnIdle { assertEquals("2", selectedId) }
        // 选中后关闭选择器(R3:选中即关卡并反映到按钮)。
        compose.onNodeWithTag("chat_compose_sim_selector").assertDoesNotExist()
    }

    /**
     * R4 前半(I-5):[attachments] 为空 → 附件块行不组合;非空 → 行与块都存在,
     * 图片档与非图片档同场(缩略图 / 类型图标面由组件内分支,行为面 = 块节点存在)。
     */
    @Test
    fun attachmentStrip_composedOnlyWhenAttachmentsPresent() {
        setBar(
            attachments = listOf(
                ChatComposerAttachment(id = "content://a", imageUri = "content://a"),
                ChatComposerAttachment(id = "doc-1", label = "pdf"),
            ),
        )
        compose.onNodeWithTag("chat_compose_attachment_strip").assertExists()
        compose.onNodeWithTag("chat_compose_attachment_content://a").assertExists()
        compose.onNodeWithTag("chat_compose_attachment_doc-1").assertExists()
    }

    /**
     * R4(I-5 空态半边):[attachments] 为空 → 附件块行与任何块节点都不组合。
     */
    @Test
    fun attachmentStrip_absentWhenEmpty() {
        setBar()
        compose.onNodeWithTag("chat_compose_attachment_strip").assertDoesNotExist()
        compose.onNodeWithTag("chat_compose_attachment_content://a").assertDoesNotExist()
    }

    /**
     * R4 移除链:块角移除 × 点击 → [onRemoveAttachment] 按 id 送达(调用点接既有
     * removeAttachment(uri) 链)。
     */
    @Test
    fun attachmentStrip_removeXReportsId() {
        var removed: String? = null
        setBar(
            attachments = listOf(ChatComposerAttachment(id = "content://a", imageUri = "content://a")),
            onRemoveAttachment = { removed = it },
        )
        compose.onNodeWithTag("chat_compose_attachment_remove_content://a").performClick()
        compose.runOnIdle { assertEquals("content://a", removed) }
    }

    /** 六个 tag 在**同一次**组合里全部到位(零依赖面:整棵子树不需要第二次 setContent)。 */
    @Test
    fun allTagsExistInOneComposition() {
        val text = setBar(
            attachments = listOf(ChatComposerAttachment(id = "content://x", imageUri = "content://x")),
            sims = listOf(ChatComposerSim(id = "auto", label = "Auto")),
            selectedSimLabel = "Auto",
        )
        // 发送键随 sendEnabled 组合:给文本(探针同式:合法性由内容推的调用点会给真值)。
        compose.runOnIdle { text.value = "hi" }
        compose.waitForIdle()
        listOf(
            "chat_compose_bar",
            "chat_compose_capsule",
            "chat_compose_input",
            "chat_compose_attach",
            "chat_compose_send",
            "chat_compose_sim",
            "chat_compose_attachment_content://x",
        ).forEach { compose.onNodeWithTag(it).assertExists() }
    }
}
