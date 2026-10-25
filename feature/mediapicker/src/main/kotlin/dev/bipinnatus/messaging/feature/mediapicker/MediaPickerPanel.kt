package dev.bipinnatus.messaging.feature.mediapicker

import android.content.res.Configuration
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.core.designsystem.MessagingAttachmentPanel
import kotlin.math.abs

/**
 * 页签序(票面:图库/相机/录音/文档;vcard 走文档口,不做专用 chooser——票面差异)。
 */
enum class MediaPickerTab { GALLERY, CAMERA, AUDIO, DOCUMENT }

/**
 * 附件选择器面板(MP1:底部面板 ↔ 拖拽全屏 + 四页签 + 选中集确认条)。
 *
 * 尺寸/手势语义对齐 legacy MediaPickerPanel:
 *  - 半屏 = 旧 R.dimen.mediapicker_default_chooser_height(215dp)+ 页签条;
 *  - 上滑(fling ≥ 150dp/s)→ 全屏;下滑全屏且速度 ≥ 1000dp/s → 收起,其余回半屏;
 *    半屏下滑 → 收起(旧 TouchHandler ACTION_UP,MediaPickerPanel.java:477-505);
 *  - 横屏强制全屏且下滑即收起(旧 requiresFullScreen,:268-269);
 *  - 重开面板回半屏、页签记忆上一次(旧 saveSelectedChooserIndex 的会话内等价,
 *    不落 prefs,差异登记)。
 *
 * 简化(登记):拖拽仅在面板顶部把手 + 页签条生效(旧全面板拦截 + chooser
 * canSwipeDown 互操作不做);垂直 fling 不做 |dy/dx| > 1.1 方向比(垂直 draggable
 * 天然只收纵向);面板高度切换为纯两档 + 动画(旧无级拖高不做)。
 *
 * 附件语义(legacy ConversationInputManager.ConversationMediaPicker 的监听面):
 *  - 选中/取消 = onItemsSelected/onItemUnselected(即选即入待发集,面板保持);
 *  - 确认条/完成 = onConfirmItemSelection(收面板回输入区);
 *  - onDismiss = 面板收起。
 *
 * @param selected          待发附件(会话屏 VM 单一事实源)
 * @param expansion         展开档(规格 ⑤ §7.4:状态**外提**给会话页,这里不再自揣)
 * @param onExpansionChange 展开档的上行通道(把手/惯性手势报告 HALF/FULL)
 * @param galleryRepository 测试注入缝;null = 平台 MediaStore 实现
 * @param permissionGate    测试注入缝;null = 各页签自建平台权限门
 * @param systemBundle      测试注入缝(相机契约);null = 平台契约
 */
@Composable
fun MediaPickerPanel(
    selected: List<MediaPickerItem>,
    onSelect: (MediaPickerItem) -> Unit,
    onUnselect: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    expansion: MediaPickerExpansion,
    onExpansionChange: (MediaPickerExpansion) -> Unit,
    modifier: Modifier = Modifier,
    galleryRepository: GalleryRepository? = null,
    permissionGate: PermissionGate? = null,
    systemBundle: CameraSystemBundle? = null,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    // 多选超限提示(组合期取词,回调内仅 toast;旧为 toast 面)。
    val tooManyAttachmentsText = stringResource(
        R.string.mediapicker_too_many_attachments,
        MediaSelection.MAX_ATTACHMENTS,
    )
    val tooManyVideosText = stringResource(R.string.mediapicker_too_many_videos)

    var tabIndex by rememberSaveable { mutableIntStateOf(MediaPickerTab.GALLERY.ordinal) }
    val activeTab = MediaPickerTab.entries[tabIndex.coerceIn(0, MediaPickerTab.entries.size - 1)]
    val effectiveExpansion = if (isLandscape) MediaPickerExpansion.FULL else expansion

    // 相机页签可见门 = FEATURE_CAMERA_ANY(legacy CameraMediaChooser
    // .getSupportedMediaTypes 同语义)。
    val hasCamera = remember {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }

    // fling 收档(纯函数 resolveFlingExpansion;阈值换算旧 dp 常量)。
    val flingVelocity = with(density) { MessagingAttachmentPanel.flingThresholdDp.dp.toPx() }
    val bigFlingVelocity = with(density) { MessagingAttachmentPanel.bigFlingThresholdDp.dp.toPx() }
    val dragModifier = Modifier.draggable(
        orientation = Orientation.Vertical,
        state = rememberDraggableState { },
        onDragStopped = { velocity ->
            val target = resolveFlingExpansion(
                current = effectiveExpansion,
                upward = velocity < 0,
                velocity = abs(velocity),
                flingVelocity = flingVelocity,
                bigFlingVelocity = bigFlingVelocity,
            )
            when (target) {
                MediaPickerExpansion.HALF -> onExpansionChange(MediaPickerExpansion.HALF)
                MediaPickerExpansion.FULL -> onExpansionChange(MediaPickerExpansion.FULL)
                MediaPickerExpansion.CLOSED -> onDismiss()
                // 横屏全屏-only:下滑(任一速度 ≥ fling)直接收起(旧
                // requiresFullScreen 下 setFullScreenView(false) → setExpanded(false))。
                null -> if (isLandscape && velocity > 0 && effectiveExpansion ==
                    MediaPickerExpansion.FULL
                ) {
                    onDismiss()
                }
            }
        },
    )

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val fullHeight = constraints.maxHeight
        val confirmBarHeight = if (selected.isEmpty()) 0.dp else MessagingAttachmentPanel.confirmBarHeight
        val halfHeight = MessagingAttachmentPanel.halfContentHeight +
            MessagingAttachmentPanel.tabStripHeight +
            MessagingAttachmentPanel.handleHeight +
            confirmBarHeight
        val targetHeight = if (effectiveExpansion == MediaPickerExpansion.FULL) {
            with(density) { fullHeight.toDp() }
        } else {
            halfHeight
        }
        val animatedHeight by animateDpAsState(targetHeight, label = "mediapicker-height")

        Surface(
//            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
            color = MaterialTheme.colorScheme.surface,
//            tonalElevation = 4.dp,
//            shadowElevation = 8.dp,
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (effectiveExpansion == MediaPickerExpansion.FULL) {
                        Modifier.fillMaxHeight()
                    } else {
                        Modifier.height(animatedHeight)
                    },
                )
                .testTag("mediapicker_panel"),
        ) {
            Column(modifier = dragModifier) {
                // 拖拽把手(视觉柄 + 手势面)。
//                Box(
//                    modifier = Modifier
//                        .fillMaxWidth()
//                        .height(MessagingAttachmentPanel.handleHeight),
//                    contentAlignment = Alignment.Center,
//                ) {
//                    Box(
//                        modifier = Modifier
//                            .width(40.dp)
//                            .height(4.dp)
//                            .clip(RoundedCornerShape(2.dp))
//                            .background(MaterialTheme.colorScheme.onSurfaceVariant),
//                    )
//                }
                // 确认条(选中集非空;onConfirmItemSelection → resumeCompose 同语义)。
//                if (selected.isNotEmpty()) {
                    ConfirmBar(
                        count = selected.size,
                        onConfirm = onConfirm,
                    )
//                }
                // 页签内容(旧 offscreenPageLimit=0 同语义:只组合当前 chooser,
                // 相机等重资源页签切走即释放)。
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    when (activeTab) {
                        MediaPickerTab.GALLERY -> GalleryTabContent(
                            selected = selected,
                            onSelect = onSelect,
                            onUnselect = onUnselect,
                            onRejected = { result ->
                                val message = when (result) {
                                    MediaSelection.AddResult.TooManyAttachments ->
                                        tooManyAttachmentsText
                                    MediaSelection.AddResult.TooManyVideos ->
                                        tooManyVideosText
                                    else -> null
                                }
                                message?.let {
                                    Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = dragModifier,
                            repository = galleryRepository,
                            gate = permissionGate ?: rememberPermissionGate(),
                        )
                        MediaPickerTab.CAMERA -> CameraTabContent(
                            onAttachment = onSelect,
                            systemBundle = systemBundle ?: rememberCameraSystemBundle(),
                        )
                        // 录音附加后面板关闭(legacy 录完 dispatchItemsSelected(
                        // dismiss=true) 同语义)。
                        MediaPickerTab.AUDIO -> RecordAudioTabContent(
                            onAttachment = { item ->
                                onSelect(item)
                                onConfirm()
                            },
                        )
                        MediaPickerTab.DOCUMENT -> DocumentTabContent(
                            selected = selected,
                            onSelect = onSelect,
                        )
                    }
                }
                // 页签条(旧 tabstrip 的底部位;图标语义同 ic_image/ic_camera/ic_audio)。
                TabStrip(
                    activeTab = activeTab,
                    showCamera = hasCamera,
                    onSelect = { tab -> tabIndex = tab.ordinal },
                )
            }
        }
    }
}

/** 确认条:计数 + 完成(resumeCompose)。 */
@Composable
private fun ConfirmBar(
    count: Int,
    onConfirm: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(MessagingAttachmentPanel.confirmBarHeight)
            .padding(horizontal = 16.dp)
            .testTag("mediapicker_confirm_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.mediapicker_confirm_selection, count),
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(
            onClick = onConfirm,
            modifier = Modifier.testTag("mediapicker_confirm"),
        ) {
            Text(stringResource(R.string.mediapicker_done))
        }
    }
}

/** 页签条:图标 + 可访问性文案(旧 mediapicker_*ChooserDescription 取词)。 */
@Composable
private fun TabStrip(
    activeTab: MediaPickerTab,
    showCamera: Boolean,
    onSelect: (MediaPickerTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tabs = buildList {
        add(MediaPickerTab.GALLERY)
        if (showCamera) add(MediaPickerTab.CAMERA)
        add(MediaPickerTab.AUDIO)
        add(MediaPickerTab.DOCUMENT)
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(MessagingAttachmentPanel.tabStripHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        tabs.forEach { tab ->
            val selected = tab == activeTab
            val description = stringResource(
                when (tab) {
                    MediaPickerTab.GALLERY -> R.string.mediapicker_gallery_chooser_description
                    MediaPickerTab.CAMERA -> R.string.mediapicker_camera_chooser_description
                    MediaPickerTab.AUDIO -> R.string.mediapicker_audio_chooser_description
                    MediaPickerTab.DOCUMENT -> R.string.mediapicker_document_chooser_description
                },
            )
            val alpha = if (selected) 1f else 0.5f // 旧 setSelected 的 alpha 语义。
            Box(
                modifier = Modifier
                    .testTag("mediapicker_tab_${tab.name.lowercase()}")
                    .clickable { onSelect(tab) }
                    .padding(12.dp),
            ) {
                Icon(
                    imageVector = when (tab) {
                        MediaPickerTab.GALLERY -> Icons.Filled.Image
                        MediaPickerTab.CAMERA -> Icons.Filled.CameraAlt
                        MediaPickerTab.AUDIO -> Icons.Filled.Mic
                        MediaPickerTab.DOCUMENT -> Icons.Filled.Description
                    },
                    contentDescription = description,
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = alpha),
                )
            }
        }
    }
}

/** 文档页签(OpenDocument 多选;vcard 也走此口,票面差异)。 */
@Composable
private fun DocumentTabContent(
    selected: List<MediaPickerItem>,
    onSelect: (MediaPickerItem) -> Unit,
) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        // contentType = 系统报告值(旧 DocumentImagePicker 走 ImageUtils 魔数嗅探,
        // 现代面取 provider MIME,差异登记);超限/重复静默截断(旧 "Never go over
        // the limit" 同语义)。
        val candidates = uris.map { uri ->
            MediaPickerItem(
                uri.toString(),
                context.contentResolver.getType(uri) ?: "application/octet-stream",
            )
        }
        MediaSelection.clipToAcceptable(selected, candidates).forEach(onSelect)
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("mediapicker_document_tab"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.mediapicker_document_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = { launcher.launch(arrayOf("*/*")) },
            modifier = Modifier
                .padding(top = 16.dp)
                .testTag("mediapicker_pick_documents"),
        ) {
            Text(stringResource(R.string.mediapicker_pick_documents))
        }
    }
}

// ---- legacy dimen 等价(res/values/dimens.xml) -------------------------------
// 规格 ⑤ §8.2/D11:四个档位与两个速度阈值已收进 `:core:designsystem` 的
// `MessagingAttachmentPanel`,数值真相只留一处(本文件的私有常量退役)。
// `HALF_CONTENT_HEIGHT + TAB_STRIP_HEIGHT + HANDLE_HEIGHT + confirmBarHeight` 那条
// **组装式留在这里**(令牌只给档,不给算式)。
