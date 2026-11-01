package dev.bipinnatus.messaging.core.data.di

import android.util.Log

import android.content.Context
import android.provider.Telephony
import android.telephony.TelephonyManager
import android.os.UserManager
import dagger.hilt.android.EntryPointAccessors
import dev.bipinnatus.messaging.core.domain.SyncService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * src(legacy Java 侧)访问同步服务的单一入口(S6/C3 绞杀翻转的接缝;模式照
 * [QueueEngineAccess]):legacy 调用点(SyncManager 的全部幸存消费者)经本对象取图内
 * 唯一 `@Singleton` [SyncService](DataModule 提供,= [dev.bipinnatus.messaging.core.data.RoomSyncService])。
 *
 * 语义锚 = 旧 SyncManager 的静态入口(SyncManager.java:93-109 sync/immediateSync/forceSync,
 * :269-274 updateSyncObserver,:242-247 getHasFirstSyncCompleted,:318-323
 * resetLastSyncTimestamps)与 SyncMessagesAction 的入参构造(:93-110 的 5s/无退避):
 *  - [sync] = 旧 `sync()`:增量,退避 5s(SMS_SYNC_BACKOFF_TIME_MILLIS_DEFAULT,
 *    BugleGservicesKeys.java:83);
 *  - [immediateSync] = 旧 `immediateSync()`:增量,无退避(启动/复查路径);
 *  - 旧 `forceSync`(调试全量)无生产调用方,不设对应入口;
 *  - [onNewMessageInserted] = 旧脏标记喂点(InsertNewMessageAction.java:299-300/:355-356),
 *    内存写、即时返回,在调用方线程执行(SyncService 实现自带监视器锁);
 *  - [updateSyncObserver] = 旧观察者注册语义整体移植(见 [TelephonySyncObserver]);
 *  - [hasFirstSyncCompleted] 首读经 DataStore(磁盘 IO),bootstrap 处 [warmUp] 预热后
 *    走缓存;legacy UI 侧(休眠的 ConversationListFragment.java:354)同步调用不再有磁盘风险。
 *
 * 测试注入位与 [QueueEngineAccess.testOverride] 同纪律:每测试须在 finally 清除。
 */
object SyncAccess {

    /** 测试注入位(Robolectric 特征测试);生产恒为 null。 */
    @Volatile
    var testOverride: SyncService? = null

    /** sync 触发的进程内作用域(fire-and-forget;服务内部单飞 Mutex 保证唯一在飞)。 */
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** [hasFirstSyncCompleted] 的缓存;bootstrap([wireSyncAtStartup])预热,同步终局刷新。 */
    @Volatile
    private var hasFirstSyncCompletedCache: Boolean? = null

    /** 旧码调用点用:`SyncAccess.syncService(Factory.get().getApplicationContext())`。 */
    @JvmStatic
    fun syncService(context: Context): SyncService {
        testOverride?.let { return it }
        return EntryPointAccessors.fromApplication(
            context.applicationContext,
            MessagingCoreEntryPoint::class.java,
        ).syncService()
    }

    /** 旧 SyncManager.onNewMessageInserted(InsertNewMessageAction 喂点;内存写,不换线程)。 */
    @JvmStatic
    fun onNewMessageInserted(context: Context, timestamp: Long) {
        syncService(context).onNewMessageInserted(timestamp)
    }

    /** 旧 `SyncManager.immediateSync()`:增量、无退避、水位续传。 */
    @JvmStatic
    fun immediateSync(context: Context) {
        val service = syncService(context)
        syncScope.launch {
            // 真机反馈(2026-11-02,ConvEntryPerf 三层探针定罪):Room 单连接把所有
            // 读写完全串行化——进场窗口里同步的长查询链(逐批跨进程 telephony 读 +
            // 落库)与分页首载/markRead 互相拖累,"加载中"被拉到 5-8s。延后 3s 让
            // 首载(瘦身后 ~100-300ms)先走,同步落到用户可读窗口之后跑。
            kotlinx.coroutines.delay(SYNC_ENTRY_DEFER_MILLIS)
            Log.i("ConvEntryPerf", "sync.immediateSync.begin") // 真机测量桩(临时,量完移除)
            service.sync(full = false, startTimestamp = System.currentTimeMillis())
            hasFirstSyncCompletedCache = service.hasFirstSyncCompleted()
            Log.i("ConvEntryPerf", "sync.immediateSync.end")
        }
    }

    /** 旧 `SyncManager.sync()`:增量、退避 5s(避免拉扯收发中的消息,Action.java:93-101)。 */
    @JvmStatic
    fun sync(context: Context) {
        val service = syncService(context)
        syncScope.launch {
            service.sync(
                full = false,
                startTimestamp = System.currentTimeMillis() - SYNC_BACKOFF_MILLIS,
            )
            hasFirstSyncCompletedCache = service.hasFirstSyncCompleted()
        }
    }

    /** 旧 getHasFirstSyncCompleted(休眠 legacy UI 面;bootstrap 预热后为纯内存读)。 */
    @JvmStatic
    fun hasFirstSyncCompleted(context: Context): Boolean {
        hasFirstSyncCompletedCache?.let { return it }
        return runBlocking {
            syncService(context).hasFirstSyncCompleted().also { hasFirstSyncCompletedCache = it }
        }
    }

    /** 旧 resetLastSyncTimestamps(库重建路径,DataModelImpl.onCreateTables)。 */
    @JvmStatic
    fun resetLastSyncTimestamps(context: Context) {
        val service = syncService(context)
        syncScope.launch { service.resetLastSyncTimestamps() }
        hasFirstSyncCompletedCache = null
    }

    /** 旧 updateSyncObserver:注册观察者(按语义) + 触发一次 catch-up 同步。 */
    @JvmStatic
    fun updateSyncObserver(context: Context) {
        TelephonySyncObserver.register(context) { immediateSync(context) }
        immediateSync(context)
    }

    /**
     * 启动预热(BugleApplication bootstrap 线程一次):提前完成 DataStore 首读并回填
     * [hasFirstSyncCompletedCache];此后每次 [immediateSync]/[sync] 收尾都会刷新缓存。
     */
    @JvmStatic
    fun wireSyncAtStartup(context: Context) {
        val service = syncService(context)
        syncScope.launch {
            hasFirstSyncCompletedCache = service.hasFirstSyncCompleted()
        }
    }

    /** 5s 退避(BugleGservicesKeys.SMS_SYNC_BACKOFF_TIME_MILLIS_DEFAULT,BugleGservicesKeys.java:83)。 */
    private const val SYNC_BACKOFF_MILLIS: Long = 5000L

    /**
     * 进场同步延后窗(真机反馈 2026-11-02):Room 单连接串行化一切读写,进场窗口里
     * 同步与分页首载/markRead 互相拖累;3s 让首载先完成,同步落到可读窗口之后。
     * provenance = `us`(真机测量推得;若有消息到达需更早同步,另议事件驱动)。
     */
    private const val SYNC_ENTRY_DEFER_MILLIS: Long = 3_000L
}

/**
 * 旧 SyncManager.TelephonyMessagesObserver + registerObserver(SyncManager.java:262-356)
 * 的移植:注册决策按旧三分支——
 *  1. 非默认短信应用:监听变更并触发同步(别的应用在写 telephony);
 *  2. 默认短信应用 + 副用户:监听(系统仍可能代写);
 *  3. 默认短信应用 + 主用户:不监听(变更几乎都来自本应用;旧 Automotive 特例随
 *     `hasSystemFeature(AUTOMOTIVE)` 一并移植)。
 * 判定实现:[TelephonyManager.getDefaultSmsPackage] 替代旧
 * `PhoneUtils.getDefault().isDefaultSmsApp()`(同义;core:data 不依赖 legacy util),
 * `UserManager.isSystemUser` 替代旧 `OsUtil.isSecondaryUser()`(同义,API 24+)。
 */
internal object TelephonySyncObserver {

    @Volatile
    private var registered: Boolean = false

    @JvmStatic
    fun register(context: Context, onTelephonyChanged: () -> Unit) {
        val appContext = context.applicationContext
        val isDefaultSmsApp =
            Telephony.Sms.getDefaultSmsPackage(appContext) == appContext.packageName
        val syncOnChanges = !isDefaultSmsApp ||
            !(appContext.getSystemService(UserManager::class.java).isSystemUser)
        if (!syncOnChanges) {
            // 主用户默认短信应用:旧码不注册(主用例), Automotive 特例保持监听关闭
            // (旧码 Automotive 只开 notify 不开 sync——notify 无消费者,等价不注册)。
            return
        }
        synchronized(this) {
            if (registered) {
                return
            }
            registered = true
            appContext.contentResolver.registerContentObserver(
                Telephony.MmsSms.CONTENT_URI,
                true,
                object : android.database.ContentObserver(null) {
                    override fun onChange(selfChange: Boolean) {
                        onTelephonyChanged()
                    }
                },
            )
        }
    }
}
