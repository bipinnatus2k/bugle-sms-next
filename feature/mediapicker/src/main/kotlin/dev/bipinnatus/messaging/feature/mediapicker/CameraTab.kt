package dev.bipinnatus.messaging.feature.mediapicker

import android.Manifest
import androidx.camera.compose.CameraXViewfinder
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bipinnatus.messaging.core.designsystem.MessagingCamera
import dev.bipinnatus.messaging.core.designsystem.MessagingSpacing

/** scratch 产物扩展名(contentType 语义见常量注释)。 */
private const val PHOTO_EXTENSION: String = "jpg"
private const val VIDEO_EXTENSION: String = "mp4"

/** 相机产物 contentType(两模式一致面,票面"下游无差别"要求)。 */
const val CAMERA_PHOTO_CONTENT_TYPE: String = "image/jpeg"
const val CAMERA_VIDEO_CONTENT_TYPE: String = "video/mp4"

/** 进程被杀可恢复的 pending 系统相机产出(kind/uri 二元;listSaver 避引 parcelize)。 */
internal data class PendingSystemCapture(
    val isPhoto: Boolean,
    val outputUri: String,
)

private val PendingSystemCaptureSaver = listSaver<PendingSystemCapture?, Any>(
    save = { pending ->
        if (pending == null) {
            listOf(false, "")
        } else {
            listOf(pending.isPhoto, pending.outputUri)
        }
    },
    restore = { values ->
        if (values.size < 2) {
            null
        } else {
            PendingSystemCapture(values[0] as Boolean, values[1] as String)
        }
    },
)

/** 契约 + 回调路由的成对装配(测试可自持一份)。 */
class CameraSystemBundle(
    val launcher: SystemCameraLauncher,
    val router: SystemCameraResultRouter,
)

@Composable
fun rememberCameraSystemBundle(): CameraSystemBundle {
    val router = remember { SystemCameraResultRouter() }
    val launcher = rememberSystemCameraLauncher(router)
    return remember(launcher, router) { CameraSystemBundle(launcher, router) }
}

/**
 * 相机页签(MP3 双模):
 *  - **应用内 CameraX 预览为默认**(camera-compose 的 CameraXViewfinder,用户拍板):
 *    拍照模 Preview+ImageCapture、录像模 Preview+VideoCapture(模式切换重绑);
 *  - **扩展按钮拉起系统相机页**(TakePicture/CaptureVideo 契约;OEM 夜景/HDR 管线仅
 *    系统相机生效的拍板动机):输出 uri 预登记 scratch,拍完按契约结果接附件链、回面板;
 *  - 权限:CAMERA 缺 → missing_permission_view + 自动请求(legacy setSelected 语义);
 *    录像(两模)先要 RECORD_AUDIO(legacy take_video 分支,CameraMediaChooser
 *    .java:121-129);
 *  - 进程被杀恢复:pendingCapture 经 rememberSaveable 存活,契约回调回来后按恢复值
 *    判定(不依赖闭包),失败/放弃不产附件。
 */
@Composable
fun CameraTabContent(
    onAttachment: (MediaPickerItem) -> Unit,
    modifier: Modifier = Modifier,
    gate: PermissionGate = rememberPermissionGate(),
    capture: CameraCaptureController = rememberCameraCapture(),
    systemBundle: CameraSystemBundle = rememberCameraSystemBundle(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cameraGranted = gate.isGranted(Manifest.permission.CAMERA)
    val audioGranted = gate.isGranted(Manifest.permission.RECORD_AUDIO)

    // 模式与 pending(进程可恢复)。
    var mode by rememberSaveable { mutableStateOf(CameraMode.PHOTO.name) }
    val cameraMode = if (mode == CameraMode.VIDEO.name) CameraMode.VIDEO else CameraMode.PHOTO
    var pendingCapture by rememberSaveable(stateSaver = PendingSystemCaptureSaver) {
        mutableStateOf<PendingSystemCapture?>(null)
    }

    // 契约回调 → 附件(按 SavedState 恢复的 pending 判定;onAttachment 经
    // rememberUpdatedState 取最新值)。
    val latestOnAttachment = rememberUpdatedState(onAttachment)
    fun completePending(ok: Boolean) {
        val pending = pendingCapture
        pendingCapture = null
        if (!ok || pending == null) {
            return // 用户放弃/契约失败:不产生附件(票面要求)。
        }
        val contentType =
            if (pending.isPhoto) CAMERA_PHOTO_CONTENT_TYPE else CAMERA_VIDEO_CONTENT_TYPE
        latestOnAttachment.value(MediaPickerItem(pending.outputUri, contentType))
    }
    SideEffect {
        systemBundle.router.onPhotoResult = { ok -> completePending(ok) }
        systemBundle.router.onVideoResult = { ok -> completePending(ok) }
    }
    DisposableEffect(Unit) {
        onDispose {
            systemBundle.router.onPhotoResult = null
            systemBundle.router.onVideoResult = null
        }
    }

    // 进页签即请求相机权限(legacy CameraMediaChooser.setSelected 同语义)。
    LaunchedEffect(Unit) {
        if (!cameraGranted) gate.request(Manifest.permission.CAMERA)
    }
    // 拿到权限后绑定预览(模式切换重绑;录像模的 withAudio 跟随录音权限)。
    LaunchedEffect(cameraGranted, cameraMode) {
        if (cameraGranted) {
            capture.bind(lifecycleOwner, cameraMode, withAudio = audioGranted)
        }
    }
    DisposableEffect(capture) { onDispose { capture.unbind() } }

    fun launchSystemPhoto() {
        val output = MediaScratchFiles.create(context, PHOTO_EXTENSION)
        pendingCapture = PendingSystemCapture(isPhoto = true, outputUri = output.uri)
        systemBundle.launcher.launchPhoto(output.uri)
    }

    // legacy:录像前先要 RECORD_AUDIO(CameraMediaChooser.java:121-129)。
    fun ensureAudioThen(action: () -> Unit) {
        if (audioGranted) action() else gate.request(Manifest.permission.RECORD_AUDIO)
    }

    fun launchSystemVideo() = ensureAudioThen {
        val output = MediaScratchFiles.create(context, VIDEO_EXTENSION)
        pendingCapture = PendingSystemCapture(isPhoto = false, outputUri = output.uri)
        systemBundle.launcher.launchVideo(output.uri)
    }

    fun handleShutter() {
        when (cameraMode) {
            CameraMode.PHOTO -> {
                val output = MediaScratchFiles.create(context, PHOTO_EXTENSION)
                capture.takePhoto(
                    output,
                    onSaved = { saved ->
                        latestOnAttachment.value(
                            MediaPickerItem(saved.uri, CAMERA_PHOTO_CONTENT_TYPE),
                        )
                    },
                    onError = { /* 占位:拍照失败静默(设备态) */ },
                )
            }
            CameraMode.VIDEO -> ensureAudioThen {
                if (capture.isRecording.value) {
                    capture.stopVideo()
                } else {
                    val output = MediaScratchFiles.create(context, VIDEO_EXTENSION)
                    capture.startVideo(
                        output,
                        withAudio = true,
                        onSaved = { saved ->
                            latestOnAttachment.value(
                                MediaPickerItem(saved.uri, CAMERA_VIDEO_CONTENT_TYPE),
                            )
                        },
                        onError = { /* 占位:录像失败静默(设备态) */ },
                    )
                }
            }
        }
    }

    if (!cameraGranted) {
        MissingPermissionView(
            text = stringResource(R.string.mediapicker_missing_camera_permission),
            onAllow = { gate.request(Manifest.permission.CAMERA) },
            modifier = modifier,
        )
        return
    }

    Box(modifier.fillMaxSize().testTag("mediapicker_camera_tab")) {
        // 预览(应用内默认模;SurfaceRequest 未到/绑定失败 → 黑底占位)。
        // S15 T15.7:collectAsState → collectAsStateWithLifecycle(组合域控制器,
        // 后台不收集;StateFlow 语义不变)。
        val surfaceRequest by capture.surfaceRequest.collectAsStateWithLifecycle()
        val request = surfaceRequest
        if (request != null) {
            CameraXViewfinder(
                surfaceRequest = request,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black),
            )
        }

        // 控制排:模式两档 + 快门 + 系统相机扩展按钮(legacy take_picture/take_video
        // 双钮的扩展模承载)。
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(bottom = MessagingSpacing.m),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MessagingSpacing.l),
            ) {
                FilterChip(
                    selected = cameraMode == CameraMode.PHOTO,
                    onClick = { mode = CameraMode.PHOTO.name },
                    label = { Text(stringResource(R.string.mediapicker_take_picture)) },
                    modifier = Modifier.testTag("mediapicker_mode_photo"),
                )
                FilterChip(
                    selected = cameraMode == CameraMode.VIDEO,
                    onClick = { mode = CameraMode.VIDEO.name },
                    label = { Text(stringResource(R.string.mediapicker_take_video)) },
                    modifier = Modifier.testTag("mediapicker_mode_video"),
                )
            }
            Spacer(Modifier.height(MessagingSpacing.m))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MessagingSpacing.xl),
            ) {
                IconButton(
                    onClick = { launchSystemPhoto() },
                    modifier = Modifier.testTag("mediapicker_system_photo"),
                ) {
                    Icon(
                        Icons.Filled.PhotoCamera,
                        contentDescription =
                            stringResource(R.string.mediapicker_system_camera) +
                                "/" + stringResource(R.string.mediapicker_take_picture),
                        tint = Color.White,
                    )
                }
                // 快门(拍照模拍照;录像模起/停)。
                Box(
                    modifier = Modifier
                        .size(MessagingCamera.shutterDiameter)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .testTag("mediapicker_shutter")
                        .clickable { handleShutter() },
                    contentAlignment = Alignment.Center,
                ) {
                    val isRecording by capture.isRecording.collectAsStateWithLifecycle()
                    if (cameraMode == CameraMode.VIDEO && isRecording) {
                        Box(
                            Modifier
                                .size(MessagingSpacing.xl)
                                .background(Color.White, CircleShape),
                        )
                    } else {
                        Box(
                            Modifier
                                .size(MessagingCamera.shutterInnerDisc)
                                .background(Color.White, CircleShape),
                        )
                    }
                }
                IconButton(
                    onClick = { launchSystemVideo() },
                    modifier = Modifier.testTag("mediapicker_system_video"),
                ) {
                    Icon(
                        Icons.Filled.Videocam,
                        contentDescription =
                            stringResource(R.string.mediapicker_system_camera) +
                                "/" + stringResource(R.string.mediapicker_take_video),
                        tint = Color.White,
                    )
                }
            }
        }
    }
}

/** 默认平台相机捕获(测试注入 CameraCaptureController double)。 */
@Composable
private fun rememberCameraCapture(): CameraCaptureController {
    val context = LocalContext.current
    return remember { CameraXCaptureController(context) }
}
