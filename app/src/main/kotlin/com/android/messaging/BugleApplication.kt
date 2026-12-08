/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024-2025 The LineageOS Project
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.messaging

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Process
import android.telephony.CarrierConfigManager
import android.telephony.SubscriptionManager
import com.android.messaging.datamodel.NotifierAccess
import com.android.messaging.datamodel.PrefsMigrator
import com.android.messaging.receiver.SmsReceiver
import com.android.messaging.sms.MmsConfig
import com.android.messaging.util.BuglePrefs
import com.android.messaging.util.BuglePrefsKeys
import com.android.messaging.util.BugleStaticContext
import com.android.messaging.util.LogUtil
import com.android.messaging.util.OsUtil
import com.android.messaging.util.PhoneUtils
import com.android.messaging.util.Trace
import dagger.hilt.android.HiltAndroidApp
import dev.bipinnatus.messaging.core.data.debug.RingLog
import dev.bipinnatus.messaging.core.data.di.MessagingCoreEntryPoint
import dev.bipinnatus.messaging.core.data.di.ParticipantRefreshAccess
import dev.bipinnatus.messaging.core.data.di.QueueEngineAccess
import dev.bipinnatus.messaging.core.data.di.RcsInboundAccess
import dev.bipinnatus.messaging.core.data.di.SyncAccess
import java.lang.Thread.UncaughtExceptionHandler

/**
 * The application object
 *
 * S7b L3a:Java -> Kotlin 逐行搬移。bootstrap 顺序不变:
 * Room 交棒(bootstrapRoomDatabase)→ uncaught handler 安装;initializeSync 顺序:
 * PrefsMigrator → updateAppConfig → dataModel.onApplicationCreated → carrier config
 * receiver;initializeAsync:maybeHandleSharedPrefsUpgrade → MmsConfig.load。
 *
 * S13③:Factory 绞杀期组合根(FactoryImpl.register)消亡——register 时序化构造的
 * BugleApplicationPrefs/DataModelImpl/UIIntentsImpl/MediaUtilImpl/MemoryCacheManager/
 * BugleCarrierConfigValuesLoader 与 PhoneUtils per-subId 缓存各有新家(静态 accessor
 * 收编到 BuglePrefs/PhoneUtils/MmsConfig,构造点下沉到首次调用);引导改为
 * [BugleStaticContext.install] 一行 + 预授分支直调
 * [onRequiredPermissionsAcquired](FactoryImpl:173-175 的 if(OsUtil.hasRequiredPermissions())
 * 分支迁入,sInitialized 单次守卫承自 FactoryImpl.onRequiredPermissionsAcquired :63-76)。
 * initializeSync/initializeAsync 的 Factory 形参退役,本类私有直跑;dataModel
 * .onApplicationCreated 体(DataModelImpl:95-111)原样内联(SyncAccess.immediateSync +
 * PhoneUtils 订阅变更监听[MmsConfig.loadAsync + ParticipantRefreshAccess
 * .refreshSelfParticipants]),注册时序与 DataModelImpl 现序逐行对齐。
 *
 * maybeHandleSharedPrefsUpgrade:管理 legacy 键升级链(SHARED_PREFERENCES_VERSION),
 * 原样保留(prefs 走 BuglePrefs.getApplicationPrefs()/getSubscriptionPrefs——与原
 * factory.applicationPrefs/getSubscriptionPrefs 同实例同 store);降级忽略分支保留。
 */
@HiltAndroidApp
class BugleApplication : Application(), UncaughtExceptionHandler {
    private var sSystemUncaughtExceptionHandler: UncaughtExceptionHandler? = null

    /** FactoryImpl.onRequiredPermissionsAcquired(:63-67)的单次守卫等价物。 */
    @Volatile
    private var mInitialized = false

    override fun onCreate() {
        Trace.beginSection("app.onCreate")
        super.onCreate()

        // S11/T11.4:环形诊断日志挂存储(发送链/通知取证流;跨进程死亡的证据在文件)。
        RingLog.attach(applicationContext)

        // X2 ownership handover (ADR-0001): Room is the sole opener/creator of bugle_db.
        // Bootstrap it before anything that could touch the database. S13③:legacy
        // DatabaseHelper/DatabaseWrapper pair is gone; the bootstrap thread now wires the
        // queue infrastructure (WM poke hooks + healOnStartup + uniform drain) directly on
        // the Room-owned singleton.
        bootstrapRoomDatabase()

        // S13③:FactoryImpl.register 的组合根位替换——静态 accessor(PhoneUtils/BuglePrefs/
        // MmsConfig/UIIntents)与 src 幸存件的上下文来路自本行起可用。
        BugleStaticContext.install(applicationContext)

        // FactoryImpl.register 的预授分支(FactoryImpl.kt:173-175)迁入:权限已就绪时
        // 此处触发唯一初始化;未就绪时由 PermissionCheckActivity.redirectIfNeeded 触发。
        if (OsUtil.hasRequiredPermissions()) {
            onRequiredPermissionsAcquired()
        }

        sSystemUncaughtExceptionHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(this)
        Trace.endSection()
    }

    /**
     * S13③:权限授予后的唯一初始化触发点(原 FactoryImpl.onRequiredPermissionsAcquired
     * :63-76 的原样承接)。单次守卫保留——反复进出权限页会重复 initializeSync
     * (PrefsMigrator 重跑 + 订阅监听双注册)。
     */
    fun onRequiredPermissionsAcquired() {
        if (mInitialized) {
            return
        }
        mInitialized = true

        initializeSync()

        val asyncInitialization = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            initializeAsync()
        }
        asyncInitialization.start()
    }

    /**
     * X2: opens the Room-owned bugle_db on a background thread and wires the queue
     * infrastructure on it. Room's first open creates the file (with room_master_table and
     * the Room-flavored schema, x1-report D1-D4), so its identity check always passes.
     *
     * Y1 (deterministic startup barrier): S13③ 后 legacy `DatabaseHelper.getDatabase()`
     * 阻塞屏障随 LegacyDatabaseBridge 消亡——Room open 时点后移到 healOnStartup 首查
     * (同线程先 open 后用,语义同效,见 QueueEngineAccess.wireQueueInfrastructureAtStartup
     * 订正);本线程先于任何 DB 触达完成 open。
     *
     * Y3: the handed-over instance is taken FROM the Hilt graph
     * ([MessagingCoreEntryPoint.bugleDatabase]) — the same lazy singleton the queue engine
     * is constructed with. This thread also lazily constructs the `@Singleton` queue
     * engine and hooks the WorkManager return path `QueuePokeWorker.onPoke = engine::poke`.
     */
    private fun bootstrapRoomDatabase(): Thread {
        val context = applicationContext
        val roomBootstrap = Thread({
            // Y3: same-instance handover (graph singleton, not a second create()) + the WM
            // poke return-path wiring. Both live behind QueueEngineAccess so Room types
            // stay off :app's compile classpath.
            // S13③ 订正:bridge handover 第 1 站删除(LegacyDatabaseBridge 全删),序列
            // 缩为 hookPokeWorker → healOnStartup → pokePendingSubIds/DownloadSubIds →
            // SyncAccess.wireSyncAtStartup;healOnStartup 之前无 DB 触达,Y1 屏障退役无损。
            QueueEngineAccess.wireQueueInfrastructureAtStartup(context)

            // S4(收口):注册现代通知实现——启动未读重建腿(S11/T11.5"app 首次启动就应
            // 显示未读通知",NotifierAccess 引导线程 runBlocking)。S13③:legacy 转发壳
            // (BugleNotifications.setModernNotifier 注册行)删除,本站只保留重建腿。
            NotifierAccess.wireModernNotifierAtStartup(context)

            // u12/03:入向 RCS 事件泵(Provider 回调 → 单事务落库 → 提交后 ack)。
            // 无 Provider 时泵只挂着等事件,零 DB 触达。
            RcsInboundAccess.wireAtStartup(context)
        }, "RoomDatabaseBootstrap")
        roomBootstrap.start()
        return roomBootstrap
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
    }

    // S13③:原由 FactoryImpl.onRequiredPermissionsAcquired 派发(FactoryImpl.kt:69)。
    private fun initializeSync() {
        Trace.beginSection("app.initializeSync")
        val context = applicationContext

        // S7a/P6: one-time legacy-prefs -> DataStore migration (idempotent, version-marked in
        // DataStore). Must precede any settings/widget DataStore read; synchronous by design so
        // no reader can race the migration (first launch = a few tiny xml reads + ~12 writes).
        PrefsMigrator.migrate(this)

        updateAppConfig(context)

        // Fixup messages in flight if we crashed and send any pending
        // (旧 initMmsLib 死注册行删除,见类 KDoc;DataModelImpl.onApplicationCreated
        // :95-111 的体原样内联,见 onApplicationCreatedInSync)。
        onApplicationCreatedInSync(context)
        // Register carrier config change receiver
        registerCarrierConfigChangeReceiver(context)

        Trace.endSection()
    }

    /**
     * S13③:DataModelImpl.onApplicationCreated(DataModelImpl.kt:95-111)的原样内联。
     * 订阅监听注册时序(SyncAccess.immediateSync 先、监听后)与 DataModelImpl 现序逐行
     * 对齐——时序倒置会改变首次订阅变更前的同步/配置装载窗口。
     */
    private fun onApplicationCreatedInSync(context: Context) {
        // Y4 (phase-3): the startup fixup dispatch (FixupMessageStatusOnStartupAction
        // .fixupMessageStatus(), formerly here) is replaced by the queue engine's
        // healOnStartup() - it runs in QueueEngineAccess.wireQueueInfrastructureAtStartup
        // (BugleApplication's bootstrap thread) in the order: WM poke hook armed FIRST ->
        // healOnStartup -> pokePendingSubIds, so crash debris is settled
        // before any drain and no trigger (WM or in-process) can be lost in between.
        // Per-subId retry budget applies there
        // (ADR-0002 defect-fix b: heal lands AWAITING_RETRY instead of a blanket FAILED).
        // S7b L2.3d: the trailing ProcessPendingMessagesAction.processFirstPendingMessage()
        // startup drain is also gone - it was subsumed by the bootstrap's uniform drain
        // (pokePendingSubIds + pokePendingDownloadSubIds in
        // wireQueueInfrastructureAtStartup, which runs BEFORE this method in
        // BugleApplication.onCreate's bootstrap order).
        // S6/C3: startup catch-up sync moved to the Room sync service
        // (was SyncManager.immediateSync).
        SyncAccess.immediateSync(context)

        // Start listening for subscription change events for refreshing any data associated
        // with subscriptions.
        PhoneUtils.getDefault().registerOnSubscriptionsChangedListener(
            object : SubscriptionManager.OnSubscriptionsChangedListener() {
                override fun onSubscriptionsChanged() {
                    // TODO: This dynamically changes the mms config that app is
                    // currently using. It may cause inconsistency in some cases. We need to
                    // check the usage of mms config and handle the dynamic change
                    // gracefully
                    MmsConfig.loadAsync(context)
                    // S6/C5: flipped to the modern stack (was
                    // ParticipantRefresh.refreshSelfParticipants()).
                    ParticipantRefreshAccess.refreshSelfParticipants(context)
                }
            })
    }

    // S13③:原由 FactoryImpl.register 的异步线程派发(FactoryImpl.kt:71-75)。
    private fun initializeAsync() {
        // Handle shared prefs upgrade & Load MMS Configuration
        Trace.beginSection("app.initializeAsync")
        maybeHandleSharedPrefsUpgrade()
        MmsConfig.load(applicationContext)
        Trace.endSection()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        // S13③:Factory 的 reclaimMemory 行纯删——reclaimMemory 链 no-op
        // (registerMemoryCache 全仓零调用,mMemoryCaches 恒空;删除无可观察差异,
        // 见票据订正 reclaimMemory 链 no-op 补登)。
        if (LogUtil.isLoggable(TAG, LogUtil.DEBUG)) {
            LogUtil.d(TAG, "BugleApplication.onLowMemory")
        }
    }

    override fun uncaughtException(thread: Thread, ex: Throwable) {
        val background = mainLooper.thread != thread
        if (background) {
            LogUtil.e(TAG, "Uncaught exception in background thread $thread", ex)

            val handler = Handler(mainLooper)
            handler.post { sSystemUncaughtExceptionHandler!!.uncaughtException(thread, ex) }
        } else {
            sSystemUncaughtExceptionHandler!!.uncaughtException(thread, ex)
        }
    }

    private fun maybeHandleSharedPrefsUpgrade() {
        val existingVersion = BuglePrefs.getApplicationPrefs().getInt(
            BuglePrefsKeys.SHARED_PREFERENCES_VERSION,
            BuglePrefsKeys.SHARED_PREFERENCES_VERSION_DEFAULT
        )
        val targetVersion = getString(R.string.pref_version).toInt()
        if (targetVersion > existingVersion) {
            LogUtil.i(LogUtil.BUGLE_TAG, "Upgrading shared prefs from $existingVersion" +
                " to $targetVersion")
            try {
                // Perform upgrade on application-wide prefs.
                BuglePrefs.getApplicationPrefs().onUpgrade(existingVersion, targetVersion)
                // Perform upgrade on each subscription's prefs.
                PhoneUtils.forEachActiveSubscription { subId ->
                    BuglePrefs.getSubscriptionPrefs(subId)
                        .onUpgrade(existingVersion, targetVersion)
                }
                BuglePrefs.getApplicationPrefs().putInt(
                    BuglePrefsKeys.SHARED_PREFERENCES_VERSION, targetVersion
                )
            } catch (ex: Exception) {
                // Upgrade failed. Don't crash the app because we can always fall back to the
                // default settings.
                LogUtil.e(LogUtil.BUGLE_TAG, "Failed to upgrade shared prefs", ex)
            }
        } else if (targetVersion < existingVersion) {
            // We don't care about downgrade since real user shouldn't encounter this, so log it
            // and ignore any prefs migration.
            LogUtil.e(LogUtil.BUGLE_TAG, "Shared prefs downgrade requested and ignored. " +
                "oldVersion = $existingVersion, newVersion = $targetVersion")
        }
    }

    companion object {
        private const val TAG = LogUtil.BUGLE_TAG

        @JvmStatic
        fun updateAppConfig(context: Context) {
            // Make sure we set the correct state for the SMS/MMS receivers
            SmsReceiver.updateSmsReceiveHandler(context)
        }

        private fun registerCarrierConfigChangeReceiver(context: Context) {

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        LogUtil.i(TAG, "Carrier config changed. Reloading MMS config.")
                        MmsConfig.loadAsync(context)
                    }
                }, IntentFilter(CarrierConfigManager.ACTION_CARRIER_CONFIG_CHANGED),
                    RECEIVER_EXPORTED /* UNAUDITED */)
            } else {
                context.registerReceiver(object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        LogUtil.i(TAG, "Carrier config changed. Reloading MMS config.")
                        MmsConfig.loadAsync(context)
                    }
                }, IntentFilter(CarrierConfigManager.ACTION_CARRIER_CONFIG_CHANGED),
                    0/* UNAUDITED */)
            }
        }
    }
}
