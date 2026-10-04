package dev.bipinnatus.messaging.feature.mediapicker

import android.content.Context
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.UseCase
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.Executor

/** 相机捕获模式(应用内页的拍照/录像两档)。 */
enum class CameraMode { PHOTO, VIDEO }

/**
 * 应用内相机捕获缝(测试 double 注入;MP3 应用内模)。
 *
 * 实现绑定面 = legacy CameraMediaChooser 的系统相机语义同源:
 *  - CAMERA 权限门槛(缺 → 缺权限态,legacy missing_permission_view);
 *  - 录像需要 RECORD_AUDIO(legacy take_video 点击先请求,:121-129);
 *  - 产出入 scratch(legacy buildMediaScratchSpaceUri,:118/:126)。
 */
interface CameraCaptureController {

    /** 预览 SurfaceRequest(CameraXViewfinder 消费;null = 未绑定/无预览)。 */
    val surfaceRequest: StateFlow<SurfaceRequest?>

    /** 是否在录像(快门按钮态)。 */
    val isRecording: StateFlow<Boolean>

    /** 绑定/重绑(模式切换时重调);owner = 组合解析的 LifecycleOwner。 */
    fun bind(owner: LifecycleOwner, mode: CameraMode, withAudio: Boolean)

    /** 解绑(页签切走/销毁)。 */
    fun unbind()

    /** 拍照(产物直写 [MediaScratchFiles.ScratchOutput.file])。 */
    fun takePhoto(
        output: MediaScratchFiles.ScratchOutput,
        onSaved: (MediaScratchFiles.ScratchOutput) -> Unit,
        onError: () -> Unit,
    )

    /** 开始录像;withAudio = RECORD_AUDIO 已持(调用方门槛)。 */
    fun startVideo(
        output: MediaScratchFiles.ScratchOutput,
        withAudio: Boolean,
        onSaved: (MediaScratchFiles.ScratchOutput) -> Unit,
        onError: () -> Unit,
    )

    /** 停止录像(收尾经 VideoRecordEvent.Finalize 回调)。 */
    fun stopVideo()
}

/**
 * CameraX 实现。绑定组合 = 拍照模 Preview+ImageCapture、录像模 Preview+VideoCapture
 * (避开三用例并绑的设备兼容面);产物直写 scratch 物理文件,uri 语义与系统相机模
 * 完全一致(下游无差别,票面要求)。
 */
class CameraXCaptureController(context: Context) : CameraCaptureController {

    private val appContext = context.applicationContext
    private val requestFlow = MutableStateFlow<SurfaceRequest?>(null)
    override val surfaceRequest: StateFlow<SurfaceRequest?> = requestFlow

    private val recordingFlow = MutableStateFlow(false)
    override val isRecording: StateFlow<Boolean> = recordingFlow

    private val mainExecutor: Executor by lazy { ContextCompat.getMainExecutor(appContext) }

    private var provider: ProcessCameraProvider? = null
    private var providerLoading = false
    private var pendingBind: Triple<LifecycleOwner, CameraMode, Boolean>? = null
    private var imageCapture: ImageCapture? = null
    private var recorder: Recorder? = null
    private var activeRecording: Recording? = null

    override fun bind(owner: LifecycleOwner, mode: CameraMode, withAudio: Boolean) {
        pendingBind = Triple(owner, mode, withAudio)
        val current = provider
        if (current != null) {
            performBind()
        } else if (!providerLoading) {
            providerLoading = true
            val future = ProcessCameraProvider.getInstance(appContext)
            future.addListener(
                {
                    providerLoading = false
                    provider = try {
                        future.get()
                    } catch (e: Exception) {
                        Log.w(TAG, "ProcessCameraProvider unavailable", e)
                        null
                    }
                    performBind()
                },
                mainExecutor,
            )
        }
    }

    private fun performBind() {
        val (owner, mode, _) = pendingBind ?: return
        val current = provider ?: return
        val preview = Preview.Builder().build()
        preview.setSurfaceProvider(mainExecutor) { request ->
            requestFlow.value = request
        }
        val useCases = mutableListOf<UseCase>(preview)
        when (mode) {
            CameraMode.PHOTO -> {
                imageCapture = ImageCapture.Builder().build()
                useCases += imageCapture!!
            }
            CameraMode.VIDEO -> {
                val newRecorder = Recorder.Builder().setExecutor(mainExecutor).build()
                recorder = newRecorder
                useCases += VideoCapture.withOutput(newRecorder)
            }
        }
        try {
            current.unbindAll()
            current.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, *useCases.toTypedArray())
        } catch (e: Exception) {
            // 绑定失败(并发上限/设备不支持):清态,UI 留占位(登记的降级面)。
            Log.w(TAG, "Camera bind failed", e)
            current.unbindAll()
            requestFlow.value = null
        }
    }

    override fun unbind() {
        pendingBind = null
        stopVideoQuietly()
        try {
            provider?.unbindAll()
        } catch (ignored: Exception) {
        }
        imageCapture = null
        recorder = null
        requestFlow.value = null
    }

    override fun takePhoto(
        output: MediaScratchFiles.ScratchOutput,
        onSaved: (MediaScratchFiles.ScratchOutput) -> Unit,
        onError: () -> Unit,
    ) {
        val capture = imageCapture
        if (capture == null) {
            onError()
            return
        }
        capture.takePicture(
            ImageCapture.OutputFileOptions.Builder(output.file).build(),
            mainExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(results: ImageCapture.OutputFileResults) {
                    onSaved(output)
                }

                override fun onError(exception: ImageCaptureException) {
                    Log.w(TAG, "takePicture failed", exception)
                    onError()
                }
            },
        )
    }

    override fun startVideo(
        output: MediaScratchFiles.ScratchOutput,
        withAudio: Boolean,
        onSaved: (MediaScratchFiles.ScratchOutput) -> Unit,
        onError: () -> Unit,
    ) {
        val currentRecorder = recorder
        if (currentRecorder == null || recordingFlow.value) {
            onError()
            return
        }
        val pending = try {
            val preparation = currentRecorder.prepareRecording(
                appContext,
                FileOutputOptions.Builder(output.file).build(),
            )
            if (withAudio) preparation.withAudioEnabled() else preparation
        } catch (e: Exception) {
            Log.w(TAG, "prepareRecording failed", e)
            onError()
            return
        }
        activeRecording = pending.start(
            mainExecutor,
        ) { event ->
            if (event is VideoRecordEvent.Finalize) {
                recordingFlow.value = false
                activeRecording = null
                if (event.hasError()) {
                    Log.w(TAG, "video finalize error ${event.error}")
                    onError()
                } else {
                    onSaved(output)
                }
            }
        }
        recordingFlow.value = true
    }

    override fun stopVideo() {
        activeRecording?.stop()
    }

    private fun stopVideoQuietly() {
        try {
            activeRecording?.stop()
        } catch (ignored: Exception) {
        }
        activeRecording = null
        recordingFlow.value = false
    }

    private companion object {
        const val TAG = "MediaPickerCamera"
    }
}
