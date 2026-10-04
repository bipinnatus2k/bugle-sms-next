package dev.bipinnatus.messaging.feature.mediapicker

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/**
 * 系统相机契约缝(测试 double 注入;MP3 扩展模)。
 *
 * legacy CameraMediaChooser 的 TakePicture/CaptureVideo 双契约
 * (CameraMediaChooser.java:62-71/:117-129):输出 uri 预登记 scratch(TakePicture 契约
 * 自带 grantUriPermission 授写),拍摄完成回调按结果把产出接附件链;用户放弃(result =
 * false)不产附件。
 */
interface SystemCameraLauncher {

    /** 拉起系统相机拍照(输入 = 预登记的 scratch content uri)。 */
    fun launchPhoto(outputUri: String)

    /** 拉起系统相机录像(输入 = 预登记的 scratch content uri)。 */
    fun launchVideo(outputUri: String)
}

/**
 * 双契约回调宿主(进程被杀恢复链的数据面):合同回调 → 宿主(会话屏)按
 * SavedState 恢复的 pendingCapture 判定产出,而非闭包捕获 —— 本 Activity 在系统相机
 * 前台期间可能被杀,闭包不跨进程死亡存活。
 */
class SystemCameraResultRouter {
    internal var onPhotoResult: ((ok: Boolean) -> Unit)? = null
    internal var onVideoResult: ((ok: Boolean) -> Unit)? = null
}

/**
 * 平台契约装配(TakePicture/CaptureVideo;回调路由进 [router],由 CameraTab 的
 * SideEffect 按 SavedState 恢复的 pendingCapture 完成判定)。
 */
@Composable
fun rememberSystemCameraLauncher(router: SystemCameraResultRouter): SystemCameraLauncher {
    val takePicture = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { ok -> router.onPhotoResult?.invoke(ok) }
    val captureVideo = rememberLauncherForActivityResult(
        ActivityResultContracts.CaptureVideo(),
    ) { ok -> router.onVideoResult?.invoke(ok) }
    return remember(takePicture, captureVideo) {
        object : SystemCameraLauncher {
            override fun launchPhoto(outputUri: String) {
                takePicture.launch(Uri.parse(outputUri))
            }

            override fun launchVideo(outputUri: String) {
                captureVideo.launch(Uri.parse(outputUri))
            }
        }
    }
}
