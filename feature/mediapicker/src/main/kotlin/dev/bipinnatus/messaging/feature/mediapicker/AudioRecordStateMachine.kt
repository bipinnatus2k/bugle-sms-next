package dev.bipinnatus.messaging.feature.mediapicker

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 录音交互状态机(纯逻辑,时间显式注入,Robolectric 可测)。移植 legacy
 * AudioRecordView 的 MODE_IDLE/RECORDING/STOPPING 语义(AudioRecordView.java:67-90):
 *  - 按住开始、松开收尾(tap & hold);
 *  - 过短(< [MIN_DURATION_MILLIS] = 300ms,AudioRecordView.java:90)丢弃 + 提示加粗
 *    (:257-269 的 bolden hint 分支);
 *  - 松开后 500ms 缓冲再收尾(:81-84 的 Bug 16020175 mitigation:防止结尾被截);
 *  - maxFileSize 触达立即收尾(OnInfoListener → onFinishedRecording,:290-293);
 *  - 录音错误 → 停止 + 回 IDLE + 错误信号(onErrorWhileRecording,:305-311)。
 *
 * 对 legacy 的增改(票据登记):收尾产物先进**试听/重录**预览段(legacy 录完立即
 * 附加并关面板;用户拍板补试听/重录),附加动作显式化。
 */
class AudioRecordStateMachine(
    private val recorder: AudioRecorder,
    /** 显式时钟(测试注入)。 */
    private val now: () -> Long = System::currentTimeMillis,
    /** 产物登记(UI 侧注入 context 版 MediaScratchFiles.create;测试注入 fake)。 */
    private val createOutput: () -> MediaScratchFiles.ScratchOutput,
    /** 产物删除(过短丢弃/重录清理;默认删 scratch 物理文件)。 */
    private val deleteOutput: (MediaScratchFiles.ScratchOutput) -> Unit = MediaScratchFiles::delete,
) {

    /** 状态段(legacy MODE_* 的现代对应;STOPPING → BUFFERING)。 */
    enum class Phase { IDLE, RECORDING, BUFFERING, PREVIEW }

    /**
     * UI 快照。startError/saveError 计数供一次性 toast(UI 消费 delta);
     * 产物以 [MediaScratchFiles.ScratchOutput] 双面携带(uri 供试听/附加,file 供清理)。
     */
    data class State(
        val phase: Phase = Phase.IDLE,
        val output: MediaScratchFiles.ScratchOutput? = null,
        val hintBold: Boolean = false,
        val recordStartMillis: Long = 0L,
        val bufferingSinceMillis: Long = 0L,
        val startErrorCount: Int = 0,
        val saveErrorCount: Int = 0,
    )

    private val stateFlow = MutableStateFlow(State())
    val state: StateFlow<State> = stateFlow.asStateFlow()

    /** 实时振幅(0..100;recorder 采集线程写,UI 每帧读 —— SoundLevels 输入面)。 */
    val amplitude: StateFlow<Int> get() = recorder.amplitude

    /** 当前快照。 */
    fun currentState(): State = stateFlow.value

    /** 按下(旧 onRecordButtonTouchDown:IDLE 才启动;启动失败 → startError)。 */
    fun onPressDown(maxSizeBytes: Long?) {
        val current = stateFlow.value
        if (current.phase != Phase.IDLE) return
        val output = createOutput()
        if (recorder.start(output, maxSizeBytes)) {
            stateFlow.value = current.copy(
                phase = Phase.RECORDING,
                output = output,
                recordStartMillis = now(),
                hintBold = false,
            )
        } else {
            deleteOutput(output)
            stateFlow.value = current.copy(
                startErrorCount = current.startErrorCount + 1,
                hintBold = false,
            )
        }
    }

    /** 松开(旧 onRecordButtonTouchUp:过短丢弃加粗提示;否则进缓冲段)。 */
    fun onPressUp() {
        val current = stateFlow.value
        if (current.phase != Phase.RECORDING) return
        val elapsed = now() - current.recordStartMillis
        if (elapsed < MIN_DURATION_MILLIS) {
            discardCurrent(current)
            stateFlow.value = current.copy(
                phase = Phase.IDLE,
                output = null,
                hintBold = true,
            )
        } else {
            stateFlow.value = current.copy(
                phase = Phase.BUFFERING,
                bufferingSinceMillis = now(),
            )
        }
    }

    /**
     * 缓冲段计时到了(旧 postDelayed(ENDING_BUFFER) 的显式时间驱动);maxFileSize
     * 触达也调 [finish] 立即收尾。
     */
    fun onBufferElapsed() {
        val current = stateFlow.value
        if (current.phase != Phase.BUFFERING) return
        if (now() - current.bufferingSinceMillis < ENDING_BUFFER_MILLIS) return
        finish(current)
    }

    /** maxFileSize 触达(旧 onInfo INFO_MAX_FILESIZE_REACHED 分支:立即收尾)。 */
    fun onMaxFileSizeReached() {
        val current = stateFlow.value
        if (current.phase != Phase.RECORDING && current.phase != Phase.BUFFERING) return
        finish(current)
    }

    /** 录音错误(旧 onError/onInfo 其余分支:停止 + IDLE + 错误信号)。 */
    fun onError() {
        val current = stateFlow.value
        if (current.phase != Phase.RECORDING && current.phase != Phase.BUFFERING) return
        discardCurrent(current)
        stateFlow.value = current.copy(
            phase = Phase.IDLE,
            output = null,
            saveErrorCount = current.saveErrorCount + 1,
        )
    }

    /**
     * 试听段确认附加(旧 onFinishedRecording 的 onAudioRecorded;一次后回 IDLE)。
     * @return 附件(uri = scratch content uri)或 null(无产物)。
     */
    fun attachPreviewed(): MediaPickerItem? {
        val current = stateFlow.value
        if (current.phase != Phase.PREVIEW) return null
        val output = current.output ?: return null
        stateFlow.value = current.copy(phase = Phase.IDLE, output = null)
        return MediaPickerItem(output.uri, AUDIO_CONTENT_TYPE)
    }

    /** 试听段重录:丢弃产物回 IDLE(legacy 无此段,用户拍板新增)。 */
    fun discardPreviewed() {
        val current = stateFlow.value
        if (current.phase != Phase.PREVIEW) return
        current.output?.let(deleteOutput)
        stateFlow.value = current.copy(phase = Phase.IDLE, output = null)
    }

    /**
     * 强制收尾(旧 onPause/onDetachedFromWindow 的 stopRecording:离开面板/页面时
     * 硬停,不产附件)。
     */
    fun forceStop() {
        val current = stateFlow.value
        when (current.phase) {
            Phase.RECORDING, Phase.BUFFERING -> {
                discardCurrent(current)
                stateFlow.value = current.copy(phase = Phase.IDLE, output = null)
            }
            Phase.PREVIEW -> discardPreviewed()
            Phase.IDLE -> Unit
        }
    }

    /** 缓冲段是否到期(UI 定时器轮询用;纯时间判定便于测试)。 */
    fun isBufferDue(): Boolean {
        val current = stateFlow.value
        if (current.phase != Phase.BUFFERING) return false
        return now() - current.bufferingSinceMillis >= ENDING_BUFFER_MILLIS
    }

    private fun finish(current: State) {
        val uri = recorder.stop()
        if (uri != null) {
            stateFlow.value = current.copy(phase = Phase.PREVIEW)
        } else {
            // stop 失败(过短等):recorder 已自删产物;按旧 onFinishedRecording 的
            // null 分支静默回 IDLE。
            current.output?.let(deleteOutput)
            stateFlow.value = current.copy(phase = Phase.IDLE, output = null)
        }
    }

    private fun discardCurrent(current: State) {
        recorder.stop()
        current.output?.let(deleteOutput)
    }

    private companion object {
        /** legacy AUDIO_RECORD_MINIMUM_DURATION_MILLIS(AudioRecordView.java:90)。 */
        const val MIN_DURATION_MILLIS: Long = 300

        /** legacy AUDIO_RECORD_ENDING_BUFFER_MILLIS(AudioRecordView.java:84)。 */
        const val ENDING_BUFFER_MILLIS: Long = 500
    }
}
