package dev.bipinnatus.messaging.feature.mediapicker

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 录音状态机(纯逻辑;legacy AudioRecordView 的 300ms 最短时长/500ms 收尾缓冲/
 * maxFileSize 立即收尾/错误丢弃 + 试听重录段)。
 */
class AudioRecordStateTest {

    private class FakeRecorder : AudioRecorder {
        override val amplitude = MutableStateFlow(0)
        var startAllowed = true
        var stopResult: String? = null
        val started = mutableListOf<Pair<MediaScratchFiles.ScratchOutput, Long?>>()
        var stopCount = 0
        private var inSession = false

        override fun isRecording(): Boolean = inSession

        override fun start(
            output: MediaScratchFiles.ScratchOutput,
            maxSizeBytes: Long?,
        ): Boolean {
            if (!startAllowed) return false
            started += output to maxSizeBytes
            inSession = true
            return true
        }

        override fun stop(): String? {
            stopCount++
            inSession = false
            return stopResult
        }
    }

    private class FakeClock {
        var now = 1_000L
        fun tick(millis: Long) {
            now += millis
        }
    }

    private fun machine(
        recorder: FakeRecorder,
        clock: FakeClock,
        deleted: MutableList<MediaScratchFiles.ScratchOutput>,
    ): AudioRecordStateMachine {
        val counter = intArrayOf(0)
        return AudioRecordStateMachine(
            recorder = recorder,
            now = { clock.now },
            createOutput = {
                counter[0]++
                MediaScratchFiles.ScratchOutput(
                    File("unused-${counter[0]}"),
                    "content://fake/scratch/${counter[0]}",
                )
            },
            deleteOutput = { deleted += it },
        )
    }

    @Test
    fun pressStartsRecording_releaseAfterBuffer_finishesToPreview() {
        val recorder = FakeRecorder()
        val clock = FakeClock()
        val deleted = mutableListOf<MediaScratchFiles.ScratchOutput>()
        val m = machine(recorder, clock, deleted)

        m.onPressDown(null)
        assertEquals(AudioRecordStateMachine.Phase.RECORDING, m.currentState().phase)
        assertEquals(1, recorder.started.size)

        clock.tick(1_000)
        m.onPressUp()
        assertEquals(AudioRecordStateMachine.Phase.BUFFERING, m.currentState().phase)
        // 缓冲未到(500ms)不收尾。
        clock.tick(400)
        m.onBufferElapsed()
        assertEquals(AudioRecordStateMachine.Phase.BUFFERING, m.currentState().phase)
        // 到点收尾 → 试听段(legacy 500ms ending buffer 语义)。
        recorder.stopResult = "content://fake/scratch/1"
        clock.tick(200)
        m.onBufferElapsed()
        assertEquals(AudioRecordStateMachine.Phase.PREVIEW, m.currentState().phase)
        assertTrue(deleted.isEmpty())
    }

    @Test
    fun shortRecording_discarded_andHintBold() {
        val recorder = FakeRecorder()
        val clock = FakeClock()
        val deleted = mutableListOf<MediaScratchFiles.ScratchOutput>()
        val m = machine(recorder, clock, deleted)

        m.onPressDown(null)
        clock.tick(100) // < legacy 300ms。
        m.onPressUp()
        assertEquals(AudioRecordStateMachine.Phase.IDLE, m.currentState().phase)
        assertEquals(true, m.currentState().hintBold)
        assertEquals(1, recorder.stopCount)
        assertEquals(1, deleted.size)
    }

    @Test
    fun maxFileSizeReached_finishesImmediately() {
        val recorder = FakeRecorder()
        val clock = FakeClock()
        val deleted = mutableListOf<MediaScratchFiles.ScratchOutput>()
        val m = machine(recorder, clock, deleted)

        m.onPressDown(null)
        clock.tick(1_000)
        recorder.stopResult = "content://fake/scratch/1"
        m.onMaxFileSizeReached()
        assertEquals(AudioRecordStateMachine.Phase.PREVIEW, m.currentState().phase)
    }

    @Test
    fun recorderError_discards_andSignals() {
        val recorder = FakeRecorder()
        val clock = FakeClock()
        val deleted = mutableListOf<MediaScratchFiles.ScratchOutput>()
        val m = machine(recorder, clock, deleted)

        m.onPressDown(null)
        clock.tick(1_000)
        m.onError()
        assertEquals(AudioRecordStateMachine.Phase.IDLE, m.currentState().phase)
        assertEquals(1, m.currentState().saveErrorCount)
        assertEquals(1, deleted.size)
    }

    @Test
    fun startFailure_signalsStartError() {
        val recorder = FakeRecorder().apply { startAllowed = false }
        val clock = FakeClock()
        val deleted = mutableListOf<MediaScratchFiles.ScratchOutput>()
        val m = machine(recorder, clock, deleted)

        m.onPressDown(null)
        assertEquals(AudioRecordStateMachine.Phase.IDLE, m.currentState().phase)
        assertEquals(1, m.currentState().startErrorCount)
        assertEquals(1, deleted.size)
    }

    @Test
    fun previewAttach_produces3gppItem_andReturnsIdle() {
        val recorder = FakeRecorder()
        val clock = FakeClock()
        val deleted = mutableListOf<MediaScratchFiles.ScratchOutput>()
        val m = machine(recorder, clock, deleted)

        m.onPressDown(null)
        clock.tick(1_000)
        recorder.stopResult = "content://fake/scratch/1"
        m.onPressUp()
        clock.tick(600)
        m.onBufferElapsed()

        val item = m.attachPreviewed()
        assertEquals("content://fake/scratch/1", item?.uri)
        assertEquals(AUDIO_CONTENT_TYPE, item?.contentType)
        assertEquals(AudioRecordStateMachine.Phase.IDLE, m.currentState().phase)
        assertNull(m.attachPreviewed()) // 一次性。
    }

    @Test
    fun previewRerecord_discardsOutput() {
        val recorder = FakeRecorder()
        val clock = FakeClock()
        val deleted = mutableListOf<MediaScratchFiles.ScratchOutput>()
        val m = machine(recorder, clock, deleted)

        m.onPressDown(null)
        clock.tick(1_000)
        recorder.stopResult = "content://fake/scratch/1"
        m.onPressUp()
        clock.tick(600)
        m.onBufferElapsed()

        m.discardPreviewed()
        assertEquals(AudioRecordStateMachine.Phase.IDLE, m.currentState().phase)
        assertEquals(1, deleted.size)
    }

    @Test
    fun forceStop_fromRecording_discardsQuietly() {
        val recorder = FakeRecorder()
        val clock = FakeClock()
        val deleted = mutableListOf<MediaScratchFiles.ScratchOutput>()
        val m = machine(recorder, clock, deleted)

        m.onPressDown(null)
        clock.tick(1_000)
        m.forceStop()
        assertEquals(AudioRecordStateMachine.Phase.IDLE, m.currentState().phase)
        assertEquals(1, recorder.stopCount)
        assertEquals(1, deleted.size)
    }

    @Test
    fun bufferNotDue_isBufferDueReflectsExplicitTime() {
        val recorder = FakeRecorder()
        val clock = FakeClock()
        val deleted = mutableListOf<MediaScratchFiles.ScratchOutput>()
        val m = machine(recorder, clock, deleted)

        m.onPressDown(null)
        clock.tick(1_000)
        m.onPressUp()
        clock.tick(499)
        assertEquals(false, m.isBufferDue())
        clock.tick(1)
        assertEquals(true, m.isBufferDue())
    }
}
