package dev.bipinnatus.messaging.core.data.di

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.provider.ContactsContract
import dagger.hilt.android.EntryPointAccessors
import dev.bipinnatus.messaging.core.data.participant.ParticipantRefreshService
import dev.bipinnatus.messaging.core.data.participant.ParticipantRefresher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * src(legacy Java 侧)触发参与者批量刷新的单一入口(S6/C5 绞杀翻转的接缝;模式照
 * [SyncAccess])。语义锚 = 旧 `ParticipantRefresh` 的三个静态入口(ParticipantRefresh.java):
 *  - [refreshParticipantsIfNeeded] = 旧 :141-149(活动暂停期间联系人有变才全量;CAS 防重,
 *    单线程执行器跑 FULL);
 *  - [refreshSelfParticipants] = 旧 :152-156(订阅/设置变更,self-only);
 *  - ContactContentObserver(:108-136):Phone.CONTENT_URI 观察,首注册即置位(强制进程
 *    首次全量),变更置位;标记持久化进 DataStore(见
 *    [dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore.isParticipantRefreshNeeded],
 *    进程死亡也能补刷,行为增强)。
 *
 * 热路径纪律:[refreshParticipantsIfNeeded] 从 UI 线程(onActivityResume)调用——只做内存
 * 读 + CAS + launch,DataStore 读在注册/刷新协程内落内存镜像,不阻塞主线程。
 *
 * 测试注入位与 [SyncAccess.testOverride] 同纪律:每测试须在 finally 清除
 * ([clearForTest] 一并复位观察者注册态,沙箱类加载器会让静态跨测试存活)。
 */
object ParticipantRefreshAccess {

    /** 测试注入位(Robolectric 测试);生产恒为 null。 */
    @Volatile
    var testOverride: ParticipantRefreshService? = null

    /** 刷新执行作用域(旧 Executors.newSingleThreadExecutor 的协程对应物)。 */
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 旧 sFullRefreshScheduled(:96):CAS 防重。 */
    private val fullRefreshScheduled = AtomicBoolean(false)

    /** 旧 mContactChanged(:109):内存镜像(热路径只读这里)。 */
    @Volatile
    private var contactChangedInMemory = false

    /** 旧 sObserverInitialized(:94):观察者一次性注册。 */
    @Volatile
    private var observerRegistered = false

    /** 服务入口(生产走 Hilt 图;[testOverride] 优先)。 */
    @JvmStatic
    fun service(context: Context): ParticipantRefreshService {
        testOverride?.let { return it }
        return EntryPointAccessors.fromApplication(
            context.applicationContext,
            MessagingCoreEntryPoint::class.java,
        ).participantRefreshService()
    }

    /**
     * 按需全量刷新(旧 refreshParticipantsIfNeeded :141-149 + getNeedFullRefresh :158-175):
     * 首调注册联系人观察者(注册即置位 = 旧 initialize 的强制首刷),有变更才 CAS 调度。
     */
    @JvmStatic
    fun refreshParticipantsIfNeeded(context: Context) {
        if (!observerRegistered) {
            synchronized(this) {
                if (!observerRegistered) {
                    registerContactObserver(context)
                    observerRegistered = true
                    // Force a full refresh on initialization.(旧 :134)
                    contactChangedInMemory = true
                }
            }
        }
        if (contactChangedInMemory && fullRefreshScheduled.compareAndSet(false, true)) {
            val appContext = context.applicationContext
            refreshScope.launch {
                try {
                    val service = service(appContext)
                    // 旧 sFullRefreshRunnable(:97-101)→ refreshParticipants(REFRESH_MODE_FULL);
                    // FULL 开场复位 DataStore 标记(旧 resetNeedFullRefresh :216-220 同位)。
                    contactChangedInMemory = false
                    service.refreshParticipants(ParticipantRefresher.RefreshMode.FULL)
                } catch (e: Exception) {
                    // 刷新失败不吞 CAS:复位调度位让下次 resume 可重试(旧执行器同理不吞任务)。
                    fullRefreshScheduled.set(false)
                    android.util.Log.e("ParticipantRefreshAccess", "Full participant refresh failed", e)
                }
            }
        }
    }

    /** self-only 刷新(旧 refreshSelfParticipants :152-156;订阅/设置变更触发面)。 */
    @JvmStatic
    fun refreshSelfParticipants(context: Context) {
        val appContext = context.applicationContext
        refreshScope.launch {
            runCatching { service(appContext).refreshSelfParticipants() }
                .onFailure {
                    android.util.Log.e("ParticipantRefreshAccess", "Self refresh failed", it)
                }
        }
    }

    /** 旧 ContactContentObserver.initialize(:130-135):注册 Phone.CONTENT_URI 观察。 */
    private fun registerContactObserver(context: Context) {
        context.applicationContext.contentResolver.registerContentObserver(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI, true,
            object : ContentObserver(null) {
                override fun onChange(selfChange: Boolean) {
                    contactChangedInMemory = true
                    // 持久化腿:进程在刷新前死亡,下次启动仍能补刷(行为增强,见 KDoc)。
                    refreshScope.launch {
                        runCatching { service(context).setParticipantRefreshNeeded(true) }
                    }
                }
            },
        )
    }

    /** 测试复位(观察者注册态/CAS/内存标记;生产不调)。 */
    @JvmStatic
    fun clearForTest() {
        testOverride = null
        observerRegistered = false
        contactChangedInMemory = false
        fullRefreshScheduled.set(false)
    }
}
