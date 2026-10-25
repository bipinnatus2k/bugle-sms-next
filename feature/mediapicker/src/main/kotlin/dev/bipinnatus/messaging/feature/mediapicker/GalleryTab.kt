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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.withFrameNanos
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    // 进入页签即请求(legacy 选中 chooser 即请求同语义);拿到权限后复位加载。
    LaunchedEffect(mediaGranted) {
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

    var items by remember(mediaGranted) { mutableStateOf<List<GalleryItem>>(emptyList()) }
    var endReached by remember(mediaGranted) { mutableStateOf(false) }
    var loading by remember(mediaGranted) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun loadMore() {
        if (loading || endReached) return
        loading = true
        val offset = items.size
        scope.launch(Dispatchers.IO) {
            val page = try {
                effectiveRepository.loadPage(offset, PAGE_SIZE)
            } catch (ignored: SecurityException) {
                emptyList()
            }
            withContext(Dispatchers.Main) {
                loading = false
                if (page.isEmpty()) {
                    endReached = true
                } else {
                    items = items + page
                }
            }
        }
    }

    // 首帧装载。
    LaunchedEffect(Unit) { loadMore() }

    if (items.isEmpty() && endReached) {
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
            modifier = modifier
                .fillMaxSize()
                .testTag("mediapicker_gallery_grid"),
            contentPadding = PaddingValues(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            itemsIndexed(items, key = { _, item -> item.uri }) { index, item ->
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
                if (index >= items.size - LOAD_MORE_THRESHOLD) {
                    LaunchedEffect(items.size) { loadMore() }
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
            .clip(RoundedCornerShape(4.dp))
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
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = androidx.compose.ui.graphics.Color.White,
                    modifier = Modifier.size(16.dp),
                )
                item.durationMs?.let { duration ->
                    Text(
                        text = formatDuration(duration),
                        style = MaterialTheme.typography.labelSmall,
                        color = androidx.compose.ui.graphics.Color.White,
                    )
                }
            }
        }
        if (selected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .border(3.dp, MaterialTheme.colorScheme.primary),
            )
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .background(
                        MaterialTheme.colorScheme.surface,
                        CircleShape,
                    )
                    .padding(2.dp)
                    .size(16.dp),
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
            .padding(24.dp)
            .testTag("mediapicker_missing_permission"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.size(16.dp))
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
