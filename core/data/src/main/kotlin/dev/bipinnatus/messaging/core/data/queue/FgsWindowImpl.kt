package dev.bipinnatus.messaging.core.data.queue

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.ServiceCompat
import dev.bipinnatus.messaging.core.data.debug.RingLog
import dev.bipinnatus.messaging.core.domain.FgsWindow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

private const val TAG: String = "FgsWindowImpl"

/**
 * 窗口会话抽象(FgsWindowImpl 的可测内核,票面"Robolectric 可测的抽象层(不真启
 * Service——抽象为 WindowSession 可 fake)"):[FgsWindow] 的语义 = "block 活在一个
 * 已升起的窗口内",本抽象把"窗口如何升起/降落"从"block 何时执行"中剥离——
 * 测试注入记录型 [WindowSession] 即可断言进出配对与嵌套,无需真实 FGS。
 *
 * 实现契约:`withWindow` 在窗口确认升起后才执行 block;block 结束(含异常/取消)必降落。
 */
interface WindowSession {
    suspend fun <T> withWindow(subId: Int, block: suspend () -> T): T
}

/**
 * [FgsWindow] 的实现(phase-3 Y2):按 API 分档选择窗口会话(ADR-0002 决定 3):
 *  - 两档共用 [SendWindowSession];FGS 类型(shortService/dataSync)在 SendWindowService.onStartCommand 按设备 API 分档。
 *
 * Service 注册已定案(S10/T10.7;原"留接线票"前提失效):AndroidManifest 的
 * `<service android:foregroundServiceType=.../>` 已注册(S7b L4,提交 8f7b9b69),
 * DI 装配见 DataModule(生产会话 = [WindowSessions.forDevice])。
 *
 * 测试注入构造参数 [session](FakeWindowSession,见 SendQueueEngineTest)。
 */
class FgsWindowImpl(
    private val session: WindowSession,
) : FgsWindow {

    override suspend fun <T> inSendWindow(subId: Int, block: suspend () -> T): T =
        session.withWindow(subId, block)
}

/**
 * [SendWindowService] 与窗口会话之间的握手登记:会话在 [awaitOpened] 挂起等待,
 * Service onStartCommand 确认 startForeground 成功后 [open]。键 = subId(异订阅并行
 * 窗口互不阻塞)。
 */
object WindowRegistry {
    private val opened = ConcurrentHashMap<Int, CompletableDeferred<Unit>>()

    internal suspend fun awaitOpened(subId: Int, timeoutMillis: Long): Boolean {
        val gate = opened[subId] ?: CompletableDeferred<Unit>().also {
            opened.putIfAbsent(subId, it) ?: it
        }
        // 服务启动竞态的护栏:超时未确认按窗口失败处理(调用方裁决),不无限等。
        return withTimeoutOrNull(timeoutMillis) { gate.await() } != null
    }

    internal fun open(subId: Int) {
        opened[subId]?.complete(Unit)
    }

    internal fun close(subId: Int) {
        opened.remove(subId)
    }
}

/**
 * API 34+ 窗口会话:`startForegroundService(SendWindowService)` → 等 Service 确认
 * `startForeground(FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)`(经 [WindowRegistry] 握手)
 * → 执行 block → 收窗。shortService 硬上限 ≈3 分钟不可续 ⇒ block 内部必须受引擎硬超时
 * 预算约束(ADR-0002 后果条;QueueEngineLimits.SEND_HARD_TIMEOUT_MS 的接线 clamp 决策
 * 归 Y3)。
 *
 * Y3 定案(S10/T10.7;原 TODO 前提全部失效):manifest 已注册(S7b L4,提交 8f7b9b69)、
 *  发送链已翻转合并(Y3)、真机已验收。豁免面是**运行时真实约束**:排水协程不总持有
 *  WM expedited worker 的豁免上下文——[tryStartForeground] 已捕获 IllegalStateException
 *  按"窗口缺失"降级(block 照跑、硬超时仍在生效),不让启动限制炸掉排水协程楔死队列;
 *  豁免上下文的持续持有(排水协程上下文传递 / QueuePokeWorker expedited 策略)登记
 *  roadmap 遗留(Q12-b),不实施。
 */
/**
 * 发送窗口会话(单实现):窗口生命周期 = startForegroundService → awaitOpened → block →
 * stopService,与 API 分档无关——shortService/dataSync 的 **FGS 类型分档发生在
 * [SendWindowService.onStartCommand]**(按设备 API 选类型),会话层无差别。
 *
 * 窗口未能升起(启动限制/manifest 未注册)时 block 照跑:窗口缺失不是发送失败,硬超时仍在
 * 引擎层生效(ADR-0002"尽力窗口"语义)。
 */
class SendWindowSession(
    private val context: Context,
    private val openConfirmTimeoutMillis: Long = DEFAULT_OPEN_CONFIRM_TIMEOUT_MS,
) : WindowSession {

    override suspend fun <T> withWindow(subId: Int, block: suspend () -> T): T {
        val context = context.applicationContext
        tryStartForeground(context, subId)
        try {
            RingLog.log("FGS", "await window sub=$subId")
            if (!WindowRegistry.awaitOpened(subId, openConfirmTimeoutMillis)) {
                // 窗口未能升起(启动限制/manifest 未注册):按可预期失败返回由引擎裁决——
                // 语义 = 窗口缺失,block 不在 FGS 保护下执行(与 ADR"尽力窗口"一致,
                // 发送仍受硬超时约束)。不抛:启动失败不是发送失败,引擎不应据此判消息失败。
                return block()
            }
            return block()
        } finally {
            WindowRegistry.close(subId)
            RingLog.log("FGS", "close window sub=$subId")
            context.stopService(SendWindowService.intent(context, subId))
        }
    }

    private companion object {
        /** startForegroundService → startForeground 的法定 5s 窗口内确认即可;放宽到 10s 容 ROM 调度。 */
        const val DEFAULT_OPEN_CONFIRM_TIMEOUT_MS: Long = 10_000L
    }
}

/**
 * Y3 加固(Y2 TODO 的落地):API 31+ 的后台 FGS 启动限制下,`startForegroundService` 可能
 * 同步抛 `ForegroundServiceStartNotAllowedException`(IllegalStateException 子类)——引擎
 * 的排水协程运行在自己的 scope(Dispatchers.IO)上,并不始终持有 WM expedited worker 的
 * 豁免上下文。窗口启动失败与"awaitOpened 超时"同义处置:窗口缺失、block 照跑(硬超时仍
 * 生效),**不**让异常炸掉排水协程把队列楔死。
 */
internal fun tryStartForeground(context: Context, subId: Int) {
    try {
        context.startForegroundService(SendWindowService.intent(context, subId))
    } catch (e: IllegalStateException) {
        Log.w(TAG, "SendWindowService start rejected (window-less send proceeds): $e")
        dev.bipinnatus.messaging.core.data.debug.RingLog.log(
            "FGS",
            "start rejected sub=$subId (window-less proceeds): $e",
        )
    }
}


/** 按 API 无分档的生产默认会话工厂(FGS 类型分档在 [SendWindowService.onStartCommand];minSdk 26 ⇒ 全覆盖;Hilt @Provides 持 context 调用)。 */
object WindowSessions {
    fun forDevice(context: Context): WindowSession {
        return SendWindowSession(context.applicationContext)
    }
}

/**
 * 发送窗口前台服务(Y2 交付类本体;manifest 已注册——S7b L4,提交 8f7b9b69,
 * S10/T10.7 定案)。
 *
 * onStartCommand:确认窗口升起 —— API 34+ 以 `FOREGROUND_SERVICE_TYPE_SHORT_SERVICE`、
 * 26–33 以 `FOREGROUND_SERVICE_TYPE_DATA_SYNC` 调 startForeground(ADR-0002 决定 3 的
 * 分档),并经 [WindowRegistry.open] 放行等待中的窗口会话。通知复用队列常驻通知渠道
 * ([QueueNotifierImpl.CHANNEL_ID]——FGS 必须伴随可见通知,与队列通知合并为同渠道,
 * 通知内容为占位,归 Y3 接线时与 QueueNotifier 统一)。
 */
class SendWindowService : Service() {

    override fun onBind(intent: Intent?): android.os.IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val subId = intent?.getIntExtra(EXTRA_SUB_ID, DEFAULT_SUB_ID) ?: DEFAULT_SUB_ID
        val notification = QueueNotifierImpl.buildForegroundNotification(this)
        if (Build.VERSION.SDK_INT >= 34) {
            // shortService:≤3 分钟不可续(ADR-0002 决定 3);系统在窗口耗尽时自动
            // 停服务并触发 onTimeout——引擎的硬超时预算保证 block 先行收尾。
            ServiceCompat.startForeground(
                this, QueueNotifierImpl.FGS_NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE,
            )
        } else {
            ServiceCompat.startForeground(
                this, QueueNotifierImpl.FGS_NOTIFICATION_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        }
        WindowRegistry.open(subId)
        // START_NOT_STICKY:窗口是瞬态保护,重建无意义(引擎按 DB 队列重拉)。
        return Service.START_NOT_STICKY
    }

    companion object {
        const val EXTRA_SUB_ID: String = "dev.bipinnatus.messaging.queue.EXTRA_SUB_ID"
        const val DEFAULT_SUB_ID: Int = -1

        fun intent(context: Context, subId: Int): Intent =
            Intent(context, SendWindowService::class.java).putExtra(EXTRA_SUB_ID, subId)
    }
}
