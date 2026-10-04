package dev.bipinnatus.messaging.feature.mediapicker

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 录音器抽象(测试 double 注入缝)。
 *
 * 实现语义逐条对齐 legacy LevelTrackingMediaRecorder(LevelTrackingMediaRecorder.java):
 *  - MIC 来源 + THREE_GPP 容器 + AMR_NB 编码(:62-64)→ 附件类型 audio/3gpp;
 *  - maxFileSize 上限 = 调用方给 maxSizeBytes × [AUDIO_MAX_SIZE_RATIO](0.8,:58/:105);
 *  - 100ms 轮询 getMaxAmplitude,/32768×100 截到 0..100(:49-54/:178-187/:196);
 *  - MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED → listener.onMaxFileSizeReached
 *    (AudioRecordView.java:290-293 立即收尾),其余 info/error → onError;
 *  - stop 时 RuntimeException(过短)→ 丢弃产物(:143-154)。
 *
 * 票面写的 "AudioRecord" 落地为 MediaRecorder:3gpp/AMR 编码与 maxFileSize 截断均由
 * MediaRecorder 承载(legacy 同款);AudioRecord 只产 PCM,自编码成本大且偏离 legacy
 * 阈值语义 —— 差异已在票据登记。
 */
interface AudioRecorder {

    /** 实时振幅(0..100;UI 侧 SoundLevels 语义的输入)。 */
    val amplitude: StateFlow<Int>

    /** 是否在录音会话中(LevelTrackingMediaRecorder.isRecording 同语义)。 */
    fun isRecording(): Boolean

    /** 开始会话;false = 启动失败(设备/IO 错误)或已在会话中。 */
    fun start(output: MediaScratchFiles.ScratchOutput, maxSizeBytes: Long?): Boolean

    /** 结束会话;返回产物 uri(附件链用),过短/无会话返回 null。 */
    fun stop(): String?

    /** 外部事件监听(max size / 错误;实现线程回调,UI 侧自行切线程)。 */
    interface Listener {
        fun onMaxFileSizeReached()
        fun onError()
    }
}

/** legacy MAX_SIZE_RATIO(LevelTrackingMediaRecorder.java:58)。 */
const val AUDIO_MAX_SIZE_RATIO: Float = 0.8f

/** legacy MAX_AMPLITUDE_FACTOR = 32768/100(LevelTrackingMediaRecorder.java:54)。 */
private const val MAX_AMPLITUDE_FACTOR: Int = 32768 / 100

/** legacy REFRESH_INTERVAL_MILLIS(LevelTrackingMediaRecorder.java:49)。 */
private const val REFRESH_INTERVAL_MILLIS: Long = 100

/** 音频附件类型(旧 ContentType.AUDIO_3GPP,AudioRecordView.java:320)。 */
const val AUDIO_CONTENT_TYPE: String = "audio/3gpp"

/** scratch 扩展名(旧 ContentType.THREE_GPP_EXTENSION)。 */
const val AUDIO_SCRATCH_EXTENSION: String = "3gpp"

/**
 * MediaRecorder 实现(LevelTrackingMediaRecorder 的等价收编;差异:产物直写 scratch
 * 物理文件而非经 legacy provider 的 FD,uri 语义见 [MediaScratchFiles])。
 */
class AndroidAudioRecorder(
    context: Context,
) : AudioRecorder {

    /** 外部事件监听(装配晚于构造:状态机在组合期才创建,见 rememberAudioRecordMachine)。 */
    var listener: AudioRecorder.Listener? = null

    private val appContext = context.applicationContext
    private val amplitudeFlow = MutableStateFlow(0)
    override val amplitude: StateFlow<Int> = amplitudeFlow.asStateFlow()

    @Volatile
    private var recorder: MediaRecorder? = null
    private var output: MediaScratchFiles.ScratchOutput? = null
    private var levelThread: Thread? = null

    override fun isRecording(): Boolean = recorder != null

    @Synchronized
    override fun start(output: MediaScratchFiles.ScratchOutput, maxSizeBytes: Long?): Boolean {
        if (recorder != null) return false
        val mediaRecorder = if (Build.VERSION.SDK_INT >= 31) {
            MediaRecorder(appContext)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        return try {
            mediaRecorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.THREE_GPP)
            mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AMR_NB)
            mediaRecorder.setOutputFile(output.file.absolutePath)
            if (maxSizeBytes != null && maxSizeBytes > 0) {
                // legacy:setMaxFileSize(maxSize * 0.8)(LevelTrackingMediaRecorder.java:105/112)。
                mediaRecorder.setMaxFileSize((maxSizeBytes * AUDIO_MAX_SIZE_RATIO).toLong())
            }
            mediaRecorder.setOnErrorListener { _, _, _ -> listener?.onError() }
            mediaRecorder.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) {
                    listener?.onMaxFileSizeReached()
                } else {
                    listener?.onError()
                }
            }
            mediaRecorder.prepare()
            mediaRecorder.start()
            recorder = mediaRecorder
            this.output = output
            amplitudeFlow.value = 0
            startTrackingSoundLevel()
            true
        } catch (e: Exception) {
            // 设备/IO 失败:记录并降级(legacy 同语义,LevelTrackingMediaRecorder.java:119-126)。
            Log.e(TAG, "Something went wrong when starting media recorder.", e)
            mediaRecorder.release()
            false
        }
    }

    @Synchronized
    override fun stop(): String? {
        val mediaRecorder = recorder ?: return null
        val scratchOutput = output
        recorder = null
        output = null
        stopTrackingSoundLevel()
        return try {
            mediaRecorder.stop()
            scratchOutput?.uri
        } catch (ex: RuntimeException) {
            // 过短等停止失败:丢弃产物(legacy :143-154 同语义)。
            Log.w(TAG, "Something went wrong when stopping media recorder.", ex)
            scratchOutput?.let { MediaScratchFiles.delete(it) }
            null
        } finally {
            mediaRecorder.release()
        }
    }

    /** 振幅采集(getAmplitude,LevelTrackingMediaRecorder.java:178-187)。 */
    private fun getAmplitude(): Int {
        val mediaRecorder = recorder ?: return 0
        val maxAmplitude = try {
            mediaRecorder.maxAmplitude / MAX_AMPLITUDE_FACTOR
        } catch (ignored: IllegalStateException) {
            0
        }
        return minOf(maxAmplitude, 100).coerceAtLeast(0)
    }

    /** legacy startTrackingSoundLevel(:189-209):100ms 轮询线程。 */
    private fun startTrackingSoundLevel() {
        stopTrackingSoundLevel()
        val thread = Thread {
            try {
                while (recorder != null) {
                    amplitudeFlow.value = getAmplitude()
                    Thread.sleep(REFRESH_INTERVAL_MILLIS)
                }
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        levelThread = thread
        thread.start()
    }

    private fun stopTrackingSoundLevel() {
        levelThread?.interrupt()
        levelThread = null
        amplitudeFlow.value = 0
    }

    private companion object {
        const val TAG = "MediaPickerAudio"
    }
}
