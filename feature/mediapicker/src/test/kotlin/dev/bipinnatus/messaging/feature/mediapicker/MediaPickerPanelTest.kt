package dev.bipinnatus.messaging.feature.mediapicker

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.runtime.mutableStateOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 面板态机冒烟(Robolectric + Compose):页签切换/图库渲染与选择/多选上限拒绝/确认条/
 * 缺权限态。相机与录音页签在 Robolectric 默认无权限 → 走 missing_permission_view
 * (正是 legacy 缺权限语义的冒烟路径)。
 *
 * 分页状态持久(S15 T15.2):图库 items/loading/endReached 与滚动位持在注入的
 * [GalleryGridState](缺省 = 会话级共享实例,Robolectric 每用例独立 sandbox 隔离),
 * 页签来回切、面板收起重开都不丢、不重查。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaPickerPanelTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeGallery(private val items: List<GalleryItem>) : GalleryRepository {
        val loaded = mutableListOf<Pair<Int, Int>>()
        override fun loadPage(offset: Int, limit: Int): List<GalleryItem> {
            loaded += offset to limit
            return items.drop(offset).take(limit)
        }
    }

    private fun galleryItem(id: Int, video: Boolean = false) = GalleryItem(
        uri = "content://media/image/$id",
        contentType = if (video) "video/mp4" else "image/jpeg",
        isVideo = video,
        durationMs = if (video) 5_000L else null,
        sizeBytes = null,
    )

    /** 宿主态:选中集、展开档与事件由测试观察(规格 ⑤ §7.4 把展开档外提成形参)。 */
    private class Host {
        val selected = mutableStateOf<List<MediaPickerItem>>(emptyList())
        val expansion = mutableStateOf(MediaPickerExpansion.HALF)
        val events = mutableListOf<String>()
    }

    /** 图库权限放行、相机/录音不放行(Robolectric 无真实权限面)。 */
    private fun galleryGate() = PermissionGate { permission ->
        permission == android.Manifest.permission.READ_MEDIA_IMAGES ||
            permission == android.Manifest.permission.READ_MEDIA_VIDEO ||
            permission == android.Manifest.permission.READ_EXTERNAL_STORAGE
    }

    /**
     * 复位会话级共享 holder(S15 T15.2)。Robolectric 对同配置用例池化 sandbox/类加载器,
     * 顶层单例的静态态会跨用例存活——每个面板用例起手先归零,隔离与"新装一手"等价。
     */
    private fun resetSharedHolder() {
        DefaultGalleryGridState.reset()
    }

    private fun setContent(host: Host, repository: GalleryRepository) {
        resetSharedHolder()
        composeRule.setContent {
            MaterialTheme {
                MediaPickerPanel(
                    selected = host.selected.value,
                    onSelect = { item ->
                        host.selected.value = host.selected.value + item
                        host.events += "select:${item.uri}|${item.contentType}"
                    },
                    onUnselect = { uri ->
                        host.selected.value = host.selected.value.filterNot { it.uri == uri }
                        host.events += "unselect:$uri"
                    },
                    onConfirm = { host.events += "confirm" },
                    onDismiss = { host.events += "dismiss" },
                    expansion = host.expansion.value,
                    onExpansionChange = { reported -> host.expansion.value = reported },
                    galleryRepository = repository,
                    permissionGate = galleryGate(),
                )
            }
        }
    }

    @Test
    fun panelRenders_withTabs_andGalleryItems() {
        val host = Host()
        setContent(host, FakeGallery((1..3).map { galleryItem(it) }))

        composeRule.onNodeWithTag("mediapicker_panel").assertExists()
        composeRule.onNodeWithTag("mediapicker_tab_gallery").assertExists()
        composeRule.onNodeWithTag("mediapicker_tab_audio").assertExists()
        composeRule.onNodeWithTag("mediapicker_tab_document").assertExists()
        // 图库首屏(分页注入缝被调用,网格渲染首项)。
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule
                .onAllNodesWithTag("mediapicker_gallery_item:content://media/image/1")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNodeWithTag("mediapicker_gallery_item:content://media/image/1")
            .assertExists()
    }

    @Test
    fun galleryTap_selects_andSecondTapUnselects() {
        val host = Host()
        setContent(host, FakeGallery(listOf(galleryItem(1))))

        composeRule.onNodeWithTag("mediapicker_gallery_item:content://media/image/1")
            .performClick()
        composeRule.runOnIdle {
            assertEquals(
                listOf("select:content://media/image/1|image/jpeg"),
                host.events,
            )
        }
        composeRule.onNodeWithTag("mediapicker_gallery_item:content://media/image/1")
            .performClick()
        composeRule.runOnIdle {
            assertEquals("unselect:content://media/image/1", host.events.last())
        }
    }

    @Test
    fun selectionLimit_rejectsEleventh_withToastPath() {
        val host = Host()
        host.selected.value = (1..MediaSelection.MAX_ATTACHMENTS).map {
            MediaPickerItem("content://pre/$it", "image/jpeg")
        }
        setContent(host, FakeGallery(listOf(galleryItem(99))))

        // 分页装载是异步(holder scope;S15 T15.2):点击前先等首项渲染(panelRenders 同款)。
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule
                .onAllNodesWithTag("mediapicker_gallery_item:content://media/image/99")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeRule.onNodeWithTag("mediapicker_gallery_item:content://media/image/99")
            .performClick()
        composeRule.runOnIdle {
            // 超限:不追加(旧 "Never go over the limit")。
            assertTrue(host.events.isEmpty())
            assertEquals(MediaSelection.MAX_ATTACHMENTS, host.selected.value.size)
        }
    }

    @Test
    fun videoLimit_secondVideoRejected() {
        val host = Host()
        host.selected.value = listOf(
            MediaPickerItem("content://pre/video1", "video/mp4"),
        )
        setContent(host, FakeGallery(listOf(galleryItem(7, video = true))))

        composeRule.onNodeWithTag("mediapicker_gallery_item:content://media/image/7")
            .performClick()
        composeRule.runOnIdle {
            assertTrue(host.events.isEmpty())
            assertEquals(1, host.selected.value.size)
        }
    }

    @Test
    fun confirmBar_showsCount_andConfirmFires() {
        val host = Host()
        host.selected.value = listOf(
            MediaPickerItem("content://a", "image/jpeg"),
            MediaPickerItem("content://b", "video/mp4"),
        )
        setContent(host, FakeGallery(emptyList()))

        composeRule.onNodeWithTag("mediapicker_confirm_bar").assertExists()
        composeRule.onNodeWithTag("mediapicker_confirm").performClick()
        composeRule.runOnIdle {
            assertEquals(listOf("confirm"), host.events)
        }
    }

    @Test
    fun noSelection_confirmBarStillRendered() {
        // 54d6a52c(用户裁定):确认条常驻——空选中也渲染(高度算式那一档的错位随
        // s15 批2 修,见 docs/tickets/s15-compose-conformance.md T15.3)。
        val host = Host()
        setContent(host, FakeGallery(emptyList()))
        composeRule.onNodeWithTag("mediapicker_confirm_bar").assertExists()
    }

    @Test
    fun cameraTab_hidden_withoutCameraFeature() {
        // Robolectric 默认包管理器无 FEATURE_CAMERA_ANY(legacy
        // CameraMediaChooser.getSupportedMediaTypes 的隐藏门)。
        val host = Host()
        setContent(host, FakeGallery(emptyList()))
        composeRule.onNodeWithTag("mediapicker_tab_camera").assertDoesNotExist()
    }

    @Test
    fun cameraTab_withoutPermission_showsMissingPermissionView() {
        // 有相机硬件门(CAMERA 权限仍缺 → missing_permission_view)。
        val context = androidx.test.core.app.ApplicationProvider
            .getApplicationContext<android.content.Context>()
        org.robolectric.Shadows.shadowOf(context.packageManager)
            .setSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY, true)
        val host = Host()
        setContent(host, FakeGallery(emptyList()))
        composeRule.onNodeWithTag("mediapicker_tab_camera").performClick()
        composeRule.onNodeWithTag("mediapicker_missing_permission").assertExists()
    }

    @Test
    fun audioTab_withoutPermission_showsMissingPermissionView() {
        val host = Host()
        setContent(host, FakeGallery(emptyList()))
        composeRule.onNodeWithTag("mediapicker_tab_audio").performClick()
        composeRule.onNodeWithTag("mediapicker_missing_permission").assertExists()
    }

    @Test
    fun documentTab_rendersBrowseEntry() {
        val host = Host()
        setContent(host, FakeGallery(emptyList()))
        composeRule.onNodeWithTag("mediapicker_tab_document").performClick()
        composeRule.onNodeWithTag("mediapicker_pick_documents").assertExists()
    }

    // ---- 分页状态持久(S15 T15.2) ------------------------------------------

    private fun itemTag(id: Int) = "mediapicker_gallery_item:content://media/image/$id"

    private fun awaitItem(id: Int) {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag(itemTag(id)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** 页签来回切:图库分页状态保留,不重查 MediaStore(重开 = 旧实现全量重查,即本票要修的回归)。 */
    @Test
    fun galleryPagination_survivesTabSwitch_withoutReload() {
        val host = Host()
        val fake = FakeGallery((1..130).map { galleryItem(it) })
        setContent(host, fake)

        awaitItem(1)
        composeRule.onNodeWithTag("mediapicker_tab_audio").performClick()
        composeRule.onNodeWithTag("mediapicker_missing_permission").assertExists()
        composeRule.onNodeWithTag("mediapicker_tab_gallery").performClick()
        awaitItem(1)

        composeRule.runOnIdle {
            // 只有首屏一页:切回来没有重新 loadPage(0, 60)。
            assertEquals(listOf(0 to 60), fake.loaded)
        }
    }

    /** 面板收起再开(收起 = 整块出组合):分页状态保留,不重查。 */
    @Test
    fun galleryPagination_survivesPanelCollapseAndReopen_withoutReload() {
        val host = Host()
        val fake = FakeGallery((1..130).map { galleryItem(it) })
        resetSharedHolder()
        val panelVisible = mutableStateOf(true)
        composeRule.setContent {
            MaterialTheme {
                if (panelVisible.value) {
                    MediaPickerPanel(
                        selected = host.selected.value,
                        onSelect = { item ->
                            host.selected.value = host.selected.value + item
                            host.events += "select:${item.uri}|${item.contentType}"
                        },
                        onUnselect = { uri ->
                            host.selected.value = host.selected.value.filterNot { it.uri == uri }
                            host.events += "unselect:$uri"
                        },
                        onConfirm = { host.events += "confirm" },
                        onDismiss = { host.events += "dismiss" },
                        expansion = host.expansion.value,
                        onExpansionChange = { reported -> host.expansion.value = reported },
                        galleryRepository = fake,
                        permissionGate = galleryGate(),
                    )
                }
            }
        }

        awaitItem(1)
        composeRule.runOnIdle { panelVisible.value = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mediapicker_panel").assertDoesNotExist()
        composeRule.runOnIdle { panelVisible.value = true }
        awaitItem(1)

        composeRule.runOnIdle {
            assertEquals(listOf(0 to 60), fake.loaded)
        }
    }

    /** 网格滚动位(注入 holder 的 LazyGridState)在页签离开再回来后保留。 */
    @Test
    fun galleryScrollPosition_survivesTabLeaveAndReenter() {
        val fake = FakeGallery((1..130).map { galleryItem(it) })
        val grid = GalleryGridState()
        val galleryShown = mutableStateOf(true)
        composeRule.setContent {
            MaterialTheme {
                if (galleryShown.value) {
                    GalleryTabContent(
                        selected = emptyList(),
                        onSelect = { },
                        onUnselect = { },
                        onRejected = { },
                        repository = fake,
                        gate = galleryGate(),
                        state = grid,
                    )
                }
            }
        }

        awaitItem(1)
        // 两段滚动:先滚近尾(格 index ≥ items-12 组合时续载第二页),翻页后再深滚。
        composeRule.onNodeWithTag("mediapicker_gallery_grid").performScrollToIndex(55)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            fake.loaded.size >= 2
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mediapicker_gallery_grid").performScrollToIndex(100)
        composeRule.waitForIdle()

        composeRule.runOnIdle { galleryShown.value = false }
        composeRule.waitForIdle()
        composeRule.runOnIdle { galleryShown.value = true }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertTrue(
                "expected restored scroll deep in the grid, got ${grid.listState.firstVisibleItemIndex}",
                grid.listState.firstVisibleItemIndex >= 96,
            )
        }
    }
}
