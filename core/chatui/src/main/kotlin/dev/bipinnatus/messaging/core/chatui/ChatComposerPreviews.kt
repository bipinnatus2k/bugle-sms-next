package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing

// ---------------------------------------------------------------------------
// 规格 ⑤ 两个原语(`ChatComposerBar` / `ChatChipRow`)的调试预览。渲染器只在 debug
// 变体参与(release 不编入),注解 artifact 走 implementation —— 与 :feature:conversationlist
// 文件尾那批预览同一套约定。
//
// **为什么不与组件同文件**(那边的先例是同文件尾):规格 ⑤ 的门 G1(零裸 dp)、G3(零带引号
// 中文串)、G4(零图标 import)的 pathspec 恰好只圈 `ChatComposerBar.kt`;预览必须 import
// 图标并写样例文案,同文件会把这三道门先天打红。预览里的文案是**英文样例**(组件不持文案,
// 真实调用点见 :feature:conversation 的 ConversationScreen)。
//
// 预览里 Coil 拿不到 ContentResolver,所以带 `leadingImageUri` 的 chip 会画那个 20dp 的
// 空白占位圆(这正是 D12 的加载/失败分支,不是渲染错误)。
// ---------------------------------------------------------------------------

/** 预览统一外壳:主题 + 底色(等宽预览里输入区的底与页面一致)。 */
@Composable
private fun PreviewFrame(content: @Composable () -> Unit) {
    BugleTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            content()
        }
    }
}

/** 三个状态的公共一半:只换文本/可用性,其余形参固定。 */
@Composable
private fun SampleComposer(
    text: String = "",
    enabled: Boolean = true,
    sendEnabled: Boolean = false,
    placeholder: String = "Type a message",
    panelExpanded: Boolean = false,
    attachments: List<ChatComposerAttachment> = emptyList(),
    sims: List<ChatComposerSim> = emptyList(),
    selectedSimLabel: String? = null,
) {
    ChatComposerBar(
        text = text,
        onTextChange = {},
        onSend = {},
        onAttach = {},
        panelExpanded = panelExpanded,
        enabled = enabled,
        sendEnabled = sendEnabled,
        placeholder = placeholder,
        attachLabel = "Add attachment",
        sendLabel = "Send",
        attachIcon = Icons.Default.Add,
        sendIcon = Icons.AutoMirrored.Filled.Send,
        attachments = attachments,
        onRemoveAttachment = {},
        removeAttachmentLabel = "Remove attachment",
        attachmentRemoveIcon = Icons.Default.Close,
        attachmentTypeIcon = Icons.Filled.Description,
        sims = sims,
        selectedSimLabel = selectedSimLabel,
    )
}

/** 空闲:无 SIM 按钮(单卡/零卡)、空文本、发送键禁用。 */
@Preview(name = "空闲 · 无 SIM 按钮", widthDp = 411, showBackground = true)
@Composable
internal fun ChatComposerBarIdlePreview() {
    PreviewFrame { SampleComposer() }
}

/** 有文本:发送键可点(D9 之后它只看 sendEnabled)。 */
@Preview(name = "有文本 · 可发送", widthDp = 411, showBackground = true)
@Composable
internal fun ChatComposerBarTypingPreview() {
    PreviewFrame { SampleComposer(text = "See you at 8", sendEnabled = true) }
}

/** 面板展开:附件键旋成叉(真实下行 panelExpanded,R2;选择器归会话页预览看不到)。 */
@Preview(name = "面板展开 · 附件键旋叉", widthDp = 411, showBackground = true)
@Composable
internal fun ChatComposerBarPanelExpandedPreview() {
    PreviewFrame { SampleComposer(text = "hello", sendEnabled = true, panelExpanded = true) }
}

/** 多卡:胶囊内尾部 SIM 按钮(未锁定显示自动档;选择器弹层预览里不展开)。 */
@Preview(name = "多卡 · SIM 尾部按钮", widthDp = 411, showBackground = true)
@Composable
internal fun ChatComposerBarSimTailPreview() {
    PreviewFrame {
        SampleComposer(
            text = "hello",
            sendEnabled = true,
            sims = listOf(
                ChatComposerSim(id = "auto", label = "Auto"),
                ChatComposerSim(id = "2", label = "SIM 1"),
                ChatComposerSim(id = "5", label = "SIM 2"),
            ),
            selectedSimLabel = "Auto",
        )
    }
}

/** 待发附件:图片缩略块(Coil 在预览里画空白占位)+ 文档类型图标块,各带移除 ×。 */
@Preview(name = "待发附件 · 胶囊内块行", widthDp = 411, showBackground = true)
@Composable
internal fun ChatComposerBarAttachmentsPreview() {
    PreviewFrame {
        SampleComposer(
            text = "with two attachments",
            sendEnabled = true,
            attachments = listOf(
                ChatComposerAttachment(id = "content://media/1", imageUri = "content://media/1"),
                ChatComposerAttachment(id = "doc-1", label = "notes.pdf"),
            ),
        )
    }
}

/** 禁发态(非默认短信应用):输入框与发送键一起禁用,提示走 placeholder 文案。 */
@Preview(name = "禁发态 · 非默认短信应用", widthDp = 411, showBackground = true)
@Composable
internal fun ChatComposerBarDisabledPreview() {
    PreviewFrame {
        SampleComposer(
            enabled = false,
            sendEnabled = false,
            placeholder = "Enable as default SMS app to send",
        )
    }
}

private fun sampleChips(): List<ChatChipSpec> = listOf(
    // 图片:文本档为空(规格 ⑤ D12/W3),身份交给 leading。
    ChatChipSpec(id = "content://media/1", label = "", leadingImageUri = "content://media/1"),
    // 非图片:有文本档、没有缩略图(调用点仍传 uri 时画空白占位,见文件头的注)。
    ChatChipSpec(id = "content://media/2", label = "notes.pdf"),
    // 文本档很长:验证省略号与 chip 宽度不被撑爆。
    ChatChipSpec(
        id = "content://media/3",
        label = "a-very-long-attachment-name-for-ellipsis.pdf",
        leadingImageUri = "content://media/3",
    ),
)

/** 三种 chips 形态:空文本档带 leading / 纯文本 / 长文本省略。 */
@Preview(name = "chips · 三种形态", widthDp = 411, showBackground = true)
@Composable
internal fun ChatChipRowMixedPreview() {
    PreviewFrame {
        ChatChipRow(
            chips = sampleChips(),
            onRemove = {},
            closeIcon = Icons.Default.Close,
            removeLabel = "Remove attachment",
            modifier = Modifier.padding(vertical = MessagingSpacing.s),
        )
    }
}

/** 空列表:整行不组合(预览里只剩底板,即"没有待发附件时这里什么都不画")。 */
@Preview(name = "chips · 空列表(整行不组合)", widthDp = 411, heightDp = 56, showBackground = true)
@Composable
internal fun ChatChipRowEmptyPreview() {
    PreviewFrame {
        ChatChipRow(
            chips = emptyList(),
            onRemove = {},
            closeIcon = Icons.Default.Close,
            removeLabel = "Remove attachment",
        )
    }
}

/** 10 条上限:溢出可横向滚动(PT-3 的观感;屏外 chip 在预览里被裁掉)。 */
@Preview(name = "chips · 10 条溢出可滚", widthDp = 340, showBackground = true)
@Composable
internal fun ChatChipRowOverflowPreview() {
    PreviewFrame {
        ChatChipRow(
            chips = (1..10).map {
                ChatChipSpec(
                    id = "content://media/$it",
                    label = "IMG_00$it",
                    leadingImageUri = "content://media/$it",
                )
            },
            onRemove = {},
            closeIcon = Icons.Default.Close,
            removeLabel = "Remove attachment",
            modifier = Modifier.padding(vertical = MessagingSpacing.s),
        )
    }
}

/**
 * 会话页底部整块的组合态:composer 在下,面板打开时也从这里长出来(待发附件的入框展示
 * 已收进胶囊内,R4)。两个原语各自的最左/最右内缩由 `MessagingComposer` 令牌给,
 * 所以预览里不补 padding。
 */
@Preview(name = "组合 · chips + composer(会话页底部)", widthDp = 411, showBackground = true)
@Composable
internal fun ChatBottomBlockPreview() {
    PreviewFrame {
        Column {
            ChatChipRow(
                chips = sampleChips(),
                onRemove = {},
                closeIcon = Icons.Default.Close,
                removeLabel = "Remove attachment",
            )
            SampleComposer(
                text = "with two attachments",
                sendEnabled = true,
                attachments = listOf(
                    ChatComposerAttachment(id = "content://media/1", imageUri = "content://media/1"),
                    ChatComposerAttachment(id = "doc-1", label = "notes.pdf"),
                ),
            )
        }
    }
}
