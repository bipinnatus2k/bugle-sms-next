package dev.bipinnatus.messaging.feature.mediapicker

import android.Manifest
import android.media.MediaPlayer
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

/**
 * 录音页签(MP4):按住录音 + 实时振幅圆(legacy SoundLevels 缓动语义)+ 试听/重录。
 *
 * 交互语义 = legacy AudioRecordView:按住开始(Tap & hold 提示)、松开收尾;过短
 * (<300ms)丢弃并加粗提示;收尾 500ms 缓冲;错误 toast。对 legacy 的增改:录完进
 * **试听/重录**预览段,附加显式确认(用户拍板),附加后面板关闭(legacy 录完即关
 * 面板的 dispatchItemsSelected(dismiss=true) 同效)。
 *
 * 权限:RECORD_AUDIO 缺 → missing_permission_view + 进页签自动请求(legacy
 * AudioMediaChooser.setSelected 同语义)。
 */
@Composable
fun RecordAudioTabContent(
    onAttachment: (MediaPickerItem) -> Unit,
    modifier: Modifier = Modifier,
    gate: PermissionGate = rememberPermissionGate(),
    machine: AudioRecordStateMachine = rememberAudioRecordMachine(),
) {
    val audioGranted = gate.isGranted(Manifest.permission.RECORD_AUDIO)
    LaunchedEffect(Unit) {
        if (!audioGranted) gate.request(Manifest.permission.RECORD_AUDIO)
    }

    if (!audioGranted) {
        MissingPermissionView(
            text = stringResource(R.string.mediapicker_audio_chooser_description),
            onAllow = { gate.request(Manifest.permission.RECORD_AUDIO) },
            modifier = modifier,
        )
        return
    }

    // S15 T15.7:collectAsState → collectAsStateWithLifecycle(组合域控制器,
    // 后台不收集;StateFlow 语义不变)。
    val state by machine.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // 一次性错误 toast(旧 UiUtils.showToastAtBottom 的平替)。
    LaunchedEffect(state.startErrorCount) {
        if (state.startErrorCount > 0) {
            Toast.makeText(
                context,
                context.getString(R.string.audio_recording_start_failed),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
    LaunchedEffect(state.saveErrorCount) {
        if (state.saveErrorCount > 0) {
            Toast.makeText(
                context,
                context.getString(R.string.audio_recording_error),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("mediapicker_audio_tab"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        when (state.phase) {
            AudioRecordStateMachine.Phase.PREVIEW -> PreviewStage(
                outputUri = state.output?.uri.orEmpty(),
                machine = machine,
                onAttach = onAttachment,
            )
            else -> RecordStage(state, machine)
        }
    }
}

/** 录制段:提示/计时 + 振幅圆(SoundLevels 缓动)+ 按住麦键。 */
@Composable
private fun RecordStage(
    state: AudioRecordStateMachine.State,
    machine: AudioRecordStateMachine,
) {
    val recording = state.phase == AudioRecordStateMachine.Phase.RECORDING ||
        state.phase == AudioRecordStateMachine.Phase.BUFFERING

    // 计时(RECORDING 段每 200ms 刷新;BUFFERING 停格等待收尾)。
    var nowTick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(recording) {
        if (recording) {
            while (true) {
                nowTick = System.currentTimeMillis()
                if (machine.isBufferDue()) machine.onBufferElapsed()
                delay(50)
            }
        }
    }

    // 振幅圆:legacy SoundLevels.onDraw 的缓动数学(SoundLevels.java:126-137)——
    // level > current 时 current += (level-current)/4,否则 current *= 0.95;半径 =
    // min + (1-min) * volume/100。
    val amplitude by machine.amplitude.collectAsStateWithLifecycle()
    var displayLevel by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(recording) {
        if (recording) {
            while (true) {
                withFrameNanos { }
                val level = amplitude.toFloat()
                displayLevel = if (level > displayLevel) {
                    displayLevel + (level - displayLevel) / 4f
                } else {
                    displayLevel * 0.95f
                }
            }
        } else {
            displayLevel = 0f
        }
    }

    Box(contentAlignment = Alignment.Center) {
        // 振幅圆原为 Color.White 压主题 surface(亮色主题下几乎不可见,S15 T15.5):
        // 改 primary(provenance = us——录制电平读作录音 affordance 的一部分,与下方
        // 按住麦键的主色圆一致),其上的麦克风图标随之取 onPrimary(两主题都可读)。
        // 色值在组合期取出(Canvas 的 DrawScope 非 composable 域,不能读 MaterialTheme)。
        val amplitudeColor = MaterialTheme.colorScheme.primary
        Canvas(modifier = Modifier.size(160.dp)) {
            val minFraction = MIN_LEVEL_FRACTION
            val radius =
                (minFraction + (1f - minFraction) * displayLevel / 100f) * (size.minDimension / 2f)
            drawCircle(
                color = amplitudeColor,
                radius = radius,
            )
        }
        Icon(
            Icons.Filled.Mic,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(28.dp),
        )
    }

    Spacer(Modifier.height(16.dp))
    if (recording) {
        Text(
            text = formatDuration(nowTick - state.recordStartMillis),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.testTag("mediapicker_audio_timer"),
        )
    } else {
        Text(
            text = stringResource(R.string.audio_picker_hint_text),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (state.hintBold) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.testTag("mediapicker_audio_hint"),
        )
    }

    Spacer(Modifier.height(24.dp))
    // 按住麦键:按下启动、松开收尾(legacy AudioRecordView 按住语义;面板拖拽不在
    // 本层,无手势冲突)。
    Box(
        modifier = Modifier
            .size(72.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary)
            .testTag("mediapicker_audio_record")
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        machine.onPressDown(null /* maxSizeBytes:登记差异,见状态机 */)
                        tryAwaitRelease()
                        machine.onPressUp()
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Filled.Mic,
            contentDescription =
                stringResource(R.string.mediapicker_audio_record_content_description),
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(32.dp),
        )
    }
}

/** 试听段:播放/停止 + 重录 + 附加(用户拍板新增段)。 */
@Composable
private fun PreviewStage(
    outputUri: String,
    machine: AudioRecordStateMachine,
    onAttach: (MediaPickerItem) -> Unit,
) {
    val context = LocalContext.current
    var isPlaying by remember { mutableStateOf(false) }
    val player = remember {
        MediaPlayer().apply {
            setOnCompletionListener { isPlaying = false }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            try {
                player.release()
            } catch (ignored: Exception) {
            }
        }
    }
    // 播放失败 toast(旧 audio_recording_replay_failed)。
    var playbackErrors by remember { mutableIntStateOf(0) }
    LaunchedEffect(playbackErrors) {
        if (playbackErrors > 0) {
            Toast.makeText(
                context,
                context.getString(R.string.audio_recording_replay_failed),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    Text(
        text = stringResource(R.string.mediapicker_audio_preview),
        style = MaterialTheme.typography.titleMedium,
    )
    Spacer(Modifier.height(16.dp))
    IconButton(
        onClick = {
            if (isPlaying) {
                try {
                    player.stop()
                } catch (ignored: IllegalStateException) {
                }
                isPlaying = false
            } else {
                try {
                    player.reset()
                    player.setDataSource(context, Uri.parse(outputUri))
                    player.prepare()
                    player.start()
                    isPlaying = true
                } catch (ignored: Exception) {
                    playbackErrors++
                }
            }
        },
        modifier = Modifier.testTag("mediapicker_audio_play"),
    ) {
        Icon(
            if (isPlaying) Icons.Filled.Stop else Icons.Filled.PlayArrow,
            contentDescription = stringResource(
                if (isPlaying) R.string.mediapicker_audio_stop else R.string.mediapicker_audio_play,
            ),
        )
    }
    Spacer(Modifier.height(24.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
            onClick = {
                try {
                    player.stop()
                } catch (ignored: IllegalStateException) {
                }
                isPlaying = false
                machine.discardPreviewed()
            },
            modifier = Modifier.testTag("mediapicker_audio_rerecord"),
        ) {
            Icon(Icons.Filled.Close, contentDescription = null)
            Spacer(Modifier.size(4.dp))
            Text(stringResource(R.string.mediapicker_audio_rerecord))
        }
        Button(
            onClick = {
                try {
                    player.stop()
                } catch (ignored: IllegalStateException) {
                }
                isPlaying = false
                machine.attachPreviewed()?.let(onAttach)
            },
            modifier = Modifier.testTag("mediapicker_audio_attach"),
        ) {
            Text(stringResource(R.string.mediapicker_audio_attach))
        }
    }
}

/**
 * 平台录音状态机装配(recorder 监听晚装配;离开组合硬停,legacy
 * onPause/onDetachedFromWindow 的 stopRecording 同语义)。
 */
@Composable
fun rememberAudioRecordMachine(): AudioRecordStateMachine {
    val context = LocalContext.current
    val recorder = remember { AndroidAudioRecorder(context) }
    val machine = remember(recorder) {
        AudioRecordStateMachine(
            recorder = recorder,
            createOutput = { MediaScratchFiles.create(context, AUDIO_SCRATCH_EXTENSION) },
        )
    }
    SideEffect {
        // 录音器线程事件 → 状态机(MutableStateFlow 写线程安全;UI 组合期装配)。
        recorder.listener = object : AudioRecorder.Listener {
            override fun onMaxFileSizeReached() {
                machine.onMaxFileSizeReached()
            }

            override fun onError() {
                machine.onError()
            }
        }
    }
    DisposableEffect(recorder) {
        onDispose {
            recorder.listener = null
            machine.forceStop()
        }
    }
    return machine
}

/** SoundLevels 最小半径占比(legacy minLevelRadius/maxLevelRadius 的比例面)。 */
private const val MIN_LEVEL_FRACTION: Float = 0.35f
