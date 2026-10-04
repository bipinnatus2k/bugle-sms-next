package dev.bipinnatus.messaging.feature.mediapicker

import android.Manifest
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 相机双模(应用内 CameraX + 系统相机契约)的返回链与权限门(测试 double 注入)。
 *
 * 契约链 = legacy CameraMediaChooser 的 TakePicture/CaptureVideo:launch(uri 预登记
 * scratch)→ 契约结果(true/false)→ 附件接入/放弃不产附件;pertains 进程被杀恢复的
 * pending 判定面见 CameraTabContent(rememberSaveable)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CameraTabTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeCapture : CameraCaptureController {
        override val surfaceRequest =
            kotlinx.coroutines.flow.MutableStateFlow<androidx.camera.core.SurfaceRequest?>(null)
        override val isRecording =
            kotlinx.coroutines.flow.MutableStateFlow(false)
        val binds = mutableListOf<Triple<CameraMode, Boolean, Boolean>>()
        var photoOutput: MediaScratchFiles.ScratchOutput? = null
        var photoSaved: ((MediaScratchFiles.ScratchOutput) -> Unit)? = null
        var videoOutput: MediaScratchFiles.ScratchOutput? = null
        var videoSaved: ((MediaScratchFiles.ScratchOutput) -> Unit)? = null
        var unbindCount = 0
        var stopVideoCount = 0

        override fun bind(owner: androidx.lifecycle.LifecycleOwner, mode: CameraMode, withAudio: Boolean) {
            binds += Triple(mode, withAudio, true)
        }

        override fun unbind() {
            unbindCount++
        }

        override fun takePhoto(
            output: MediaScratchFiles.ScratchOutput,
            onSaved: (MediaScratchFiles.ScratchOutput) -> Unit,
            onError: () -> Unit,
        ) {
            photoOutput = output
            photoSaved = onSaved
        }

        override fun startVideo(
            output: MediaScratchFiles.ScratchOutput,
            withAudio: Boolean,
            onSaved: (MediaScratchFiles.ScratchOutput) -> Unit,
            onError: () -> Unit,
        ) {
            videoOutput = output
            videoSaved = onSaved
            isRecording.value = true
        }

        override fun stopVideo() {
            stopVideoCount++
            isRecording.value = false
        }
    }

    private class FakeLauncher : SystemCameraLauncher {
        val photos = mutableListOf<String>()
        val videos = mutableListOf<String>()
        override fun launchPhoto(outputUri: String) {
            photos += outputUri
        }

        override fun launchVideo(outputUri: String) {
            videos += outputUri
        }
    }

    private fun setContent(
        gate: PermissionGate,
        capture: FakeCapture,
        bundle: CameraSystemBundle,
        attachments: MutableList<MediaPickerItem>,
    ) {
        composeRule.setContent {
            MaterialTheme {
                CameraTabContent(
                    onAttachment = { attachments += it },
                    gate = gate,
                    capture = capture,
                    systemBundle = bundle,
                )
            }
        }
    }

    @Test
    fun systemPhotoLaunch_preRegistersScratchUri_andResultAttachesJpeg() {
        val gate = PermissionGate { permission -> permission == Manifest.permission.CAMERA }
        val capture = FakeCapture()
        val launcher = FakeLauncher()
        val bundle = CameraSystemBundle(launcher, SystemCameraResultRouter())
        val attachments = mutableListOf<MediaPickerItem>()
        setContent(gate, capture, bundle, attachments)

        composeRule.onNodeWithTag("mediapicker_system_photo").performClick()
        composeRule.runOnIdle {
            assertEquals(1, launcher.photos.size)
            assertTrue(launcher.photos[0].startsWith("content://"))
        }
        // 系统相机返回成功 → 附件接入(image/jpeg)。
        composeRule.runOnIdle { bundle.router.onPhotoResult?.invoke(true) }
        composeRule.runOnIdle {
            assertEquals(1, attachments.size)
            assertEquals("image/jpeg", attachments[0].contentType)
            assertEquals(launcher.photos[0], attachments[0].uri)
        }
    }

    @Test
    fun systemPhotoAbandon_attachesNothing_andClearsPending() {
        val gate = PermissionGate { true }
        val capture = FakeCapture()
        val launcher = FakeLauncher()
        val bundle = CameraSystemBundle(launcher, SystemCameraResultRouter())
        val attachments = mutableListOf<MediaPickerItem>()
        setContent(gate, capture, bundle, attachments)

        composeRule.onNodeWithTag("mediapicker_system_photo").performClick()
        // 用户放弃(result=false):不产附件;pending 清空(再来 true 也不产)。
        composeRule.runOnIdle { bundle.router.onPhotoResult?.invoke(false) }
        composeRule.runOnIdle {
            assertEquals(0, attachments.size)
            bundle.router.onPhotoResult?.invoke(true)
            assertEquals(0, attachments.size)
        }
    }

    @Test
    fun systemVideo_requiresRecordAudio_thenLaunches() {
        val gate = PermissionGate { permission -> permission == Manifest.permission.CAMERA }
        val capture = FakeCapture()
        val launcher = FakeLauncher()
        val bundle = CameraSystemBundle(launcher, SystemCameraResultRouter())
        val attachments = mutableListOf<MediaPickerItem>()
        setContent(gate, capture, bundle, attachments)

        // 缺 RECORD_AUDIO:launch 被挡(legacy take_video 先请求录音权限)。
        composeRule.onNodeWithTag("mediapicker_system_video").performClick()
        composeRule.runOnIdle {
            assertEquals(0, launcher.videos.size)
        }
        // 授权后(回调覆盖写回,驱动 recomposition)再次点击 → 契约拉起。
        composeRule.runOnIdle { gate.overrides[Manifest.permission.RECORD_AUDIO] = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mediapicker_system_video").performClick()
        composeRule.runOnIdle {
            assertEquals(1, launcher.videos.size)
            bundle.router.onVideoResult?.invoke(true)
            assertEquals("video/mp4", attachments.single().contentType)
        }
    }

    @Test
    fun inAppShutter_photoMode_usesCaptureAndAttachesOnSaved() {
        val gate = PermissionGate { true }
        val capture = FakeCapture()
        val bundle = CameraSystemBundle(FakeLauncher(), SystemCameraResultRouter())
        val attachments = mutableListOf<MediaPickerItem>()
        setContent(gate, capture, bundle, attachments)

        composeRule.waitForIdle()
        // 默认拍照模:进页签即绑定(权限已给)。
        assertTrue(capture.binds.isNotEmpty() && capture.binds[0].first == CameraMode.PHOTO)
        composeRule.onNodeWithTag("mediapicker_shutter").performClick()
        composeRule.runOnIdle {
            val output = capture.photoOutput!!
            assertTrue(output.uri.startsWith("content://"))
            capture.photoSaved?.invoke(output)
            assertEquals("image/jpeg", attachments.single().contentType)
        }
    }

    @Test
    fun modeVideo_shutterTogglesRecording() {
        val gate = PermissionGate { true }
        val capture = FakeCapture()
        val bundle = CameraSystemBundle(FakeLauncher(), SystemCameraResultRouter())
        val attachments = mutableListOf<MediaPickerItem>()
        setContent(gate, capture, bundle, attachments)

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mediapicker_mode_video").performClick()
        composeRule.waitForIdle()
        // 模式切换重绑(Preview+VideoCapture)。
        assertTrue(capture.binds.any { it.first == CameraMode.VIDEO })
        composeRule.onNodeWithTag("mediapicker_shutter").performClick()
        composeRule.runOnIdle {
            assertNotNull(capture.videoOutput)
        }
        composeRule.onNodeWithTag("mediapicker_shutter").performClick()
        composeRule.runOnIdle {
            assertEquals(1, capture.stopVideoCount)
        }
        // 收尾(Finalize 成功)→ 附件。
        composeRule.runOnIdle {
            val output = capture.videoOutput!!
            capture.videoSaved?.invoke(output)
            assertEquals("video/mp4", attachments.single().contentType)
        }
    }
}
