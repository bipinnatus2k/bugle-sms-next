package dev.bipinnatus.messaging.feature.mediapicker

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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

    private fun setContent(host: Host, repository: GalleryRepository) {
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
    fun noSelection_noConfirmBar() {
        val host = Host()
        setContent(host, FakeGallery(emptyList()))
        composeRule.onNodeWithTag("mediapicker_confirm_bar").assertDoesNotExist()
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
}
