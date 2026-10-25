package dev.bipinnatus.messaging.feature.mediapicker

import android.os.Build
import android.Manifest
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import coil3.compose.AsyncImage
import dev.bipinnatus.messaging.core.designsystem.MessagingGallery
import dev.bipinnatus.messaging.core.designsystem.MessagingShapes
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing

/** 图库网格页大小(增量加载页;Paging 3 薄化差异见 GalleryRepository KDoc)。 */
private const val PAGE_SIZE: Int = 60

/** 滚动接近尾部时预载阈值(格数)。 */
private const val LOAD_MORE_THRESHOLD: Int = 12

/**
 * 图库页签(MP2):MediaStore 查询 + Coil 缩略图 + 多选(规则 = [MediaSelection],
 * 总数 ≤ 10、视频 ≤ 1、同 uri 去重;点已选项 = 取消选择)。
 *
 * 权限:API 33+ 需 READ_MEDIA_IMAGES + READ_MEDIA_VIDEO,以下 READ_EXTERNAL_STORAGE;
 * 缺权态 = legacy missing_permission_view 同位(描述 + 允许按钮),进页签自动请求
 * (legacy chooser 选中即请求的语义,CameraMediaChooser.setSelected 同型)。
 *
 * 分页状态(S15 T15.2 状态上提):items/loading/endReached 与滚动位持在注入的
 * [GalleryGridState] 里(缺省 = 会话级共享实例),页签来回切、面板收起重开都不丢;
 * [state] 缝供测试自持实例保证隔离。
 */
@Composable
fun GalleryTabContent(
    selected: List<MediaPickerItem>,
    onSelect: (MediaPickerItem) -> Unit,
    onUnselect: (String) -> Unit,
    onRejected: (MediaSelection.AddResult) -> Unit,
    modifier: Modifier = Modifier,
    repository: GalleryRepository? = null,
    gate: PermissionGate = rememberPermissionGate(),
    state: GalleryGridState? = null,
) {
    val mediaPermissions = remember {
        if (Build.VERSION.SDK_INT >= 33) {
            listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        } else {
            listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }
    val mediaGranted = gate.areGranted(*mediaPermissions.toTypedArray())
    val effectiveRepository = repository ?: rememberDefaultGalleryRepository()
    val grid = state ?: DefaultGalleryGridState

    // 进入页签即请求(legacy 选中 chooser 即请求同语义);权限纪元翻转 → 复位分页
    // 状态(旧 remember(mediaGranted) 的复位语义,holder 持久后改为显式比对)。
    LaunchedEffect(mediaGranted) {
        if (grid.permissionEpoch != mediaGranted) {
            grid.reset()
            grid.permissionEpoch = mediaGranted
        }
        if (!mediaGranted) {
            gate.request(mediaPermissions)
        }
    }
    if (!mediaGranted) {
        MissingPermissionView(
            text = stringResource(R.string.mediapicker_missing_media_permission),
            onAllow = { gate.request(mediaPermissions) },
            modifier = modifier,
        )
        return
    }

    fun loadMore() {
        grid.loadMore(effectiveRepository, PAGE_SIZE)
    }

    // 首帧装载(holder 已有数据/在途/翻尽则跳过:页签回来与面板重开保持原状)。
    LaunchedEffect(Unit) {
        if (grid.items.isEmpty()) loadMore()
    }

    if (grid.items.isEmpty() && grid.endReached) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.mediapicker_gallery_chooser_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    Column(
        modifier
    ) {

        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            state = grid.listState,
            modifier = modifier
                .fillMaxSize()
                .testTag("mediapicker_gallery_grid"),
            contentPadding = PaddingValues(MessagingGallery.gutter),
            verticalArrangement = Arrangement.spacedBy(MessagingGallery.gutter),
            horizontalArrangement = Arrangement.spacedBy(MessagingGallery.gutter),
        ) {
            itemsIndexed(grid.items, key = { _, item -> item.uri }) { index, item ->
                GalleryCell(
                    item = item,
                    selected = selected.any { it.uri == item.uri },
                    onClick = {
                        val pickerItem = MediaPickerItem(item.uri, item.contentType)
                        when (val result = MediaSelection.canAdd(selected, pickerItem)) {
                            MediaSelection.AddResult.Accepted -> onSelect(pickerItem)
                            // 已选中 = 点按取消(旧 onItemUnselected)。
                            MediaSelection.AddResult.Duplicate -> onUnselect(pickerItem.uri)
                            else -> onRejected(result)
                        }
                    },
                )
                if (index >= grid.items.size - LOAD_MORE_THRESHOLD) {
                    LaunchedEffect(grid.items.size) { loadMore() }
                }
            }
        }
    }
}

@Composable
private fun GalleryCell(
    item: GalleryItem,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(MessagingShapes.galleryCell)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .testTag("mediapicker_gallery_item:${item.uri}")
            .clickable(onClick = onClick),
    ) {
        AsyncImage(
            model = item.uri,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (item.isVideo) {
            // over-image 角标:白字/白图标压在缩略图上,补半透明 scrim(S15 T15.5,
            // provenance = us,见 MessagingGallery.scrimAlpha;White 仅存于 over-image 面)。
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(MessagingSpacing.xs)
                    .background(Color.Black.copy(alpha = MessagingGallery.scrimAlpha))
                    .padding(horizontal = MessagingSpacing.xs, vertical = MessagingSpacing.xxs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(MessagingGallery.badgeIconSize),
                )
                item.durationMs?.let { duration ->
                    Text(
                        text = formatDuration(duration),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                    )
                }
            }
        }
        if (selected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .border(MessagingGallery.selectionStroke, MaterialTheme.colorScheme.primary),
            )
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(MessagingSpacing.xs)
                    .background(
                        MaterialTheme.colorScheme.surface,
                        CircleShape,
                    )
                    .padding(MessagingGallery.checkIconPadding)
                    .size(MessagingGallery.badgeIconSize),
            )
        }
    }
}

/** 缺权限空态(legacy missing_permission_view 同位:描述 + 允许按钮)。 */
@Composable
internal fun MissingPermissionView(
    text: String,
    onAllow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(MessagingSpacing.xl)
            .testTag("mediapicker_missing_permission"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.size(MessagingSpacing.l))
        Button(onClick = onAllow) {
            Text(stringResource(R.string.mediapicker_grant_permission))
        }
    }
}

/** mm:ss 时长角标(展示用;不参与预检)。 */
internal fun formatDuration(durationMs: Long): String {
    val totalSeconds = durationMs / 1000
    return "%02d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}

@Composable
private fun rememberDefaultGalleryRepository(): GalleryRepository {
    val context = LocalContext.current
    return remember { MediaStoreGalleryRepository(context) }
}
