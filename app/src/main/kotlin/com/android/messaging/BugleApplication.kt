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
import android.telephony.CarrierConfigManager
import androidx.core.content.ContextCompat
import com.android.messaging.datamodel.DatabaseWrapper
import com.android.messaging.datamodel.NotifierAccess
import com.android.messaging.datamodel.PrefsMigrator
import com.android.messaging.receiver.SmsReceiver
import com.android.messaging.sms.MmsConfig
//import com.android.messaging.ui.ConversationDrawables
import com.android.messaging.util.BuglePrefsKeys
import com.android.messaging.util.LogUtil
import com.android.messaging.util.PhoneUtils
import com.android.messaging.util.Trace
import dagger.hilt.android.HiltAndroidApp
import dev.bipinnatus.messaging.core.data.LegacyDatabaseBridge
import dev.bipinnatus.messaging.core.data.debug.RingLog
import dev.bipinnatus.messaging.core.data.di.MessagingCoreEntryPoint
import dev.bipinnatus.messaging.core.data.di.QueueEngineAccess
import java.lang.Thread.UncaughtExceptionHandler

/**
 * The application object
 *
 * S7b L3a:Java -> Kotlin 逐行搬移。bootstrap 顺序不变:
 * Room 交棒(bootstrapRoomDatabase)→ FactoryImpl.register → uncaught handler 安装;
 * initializeSync 顺序:PrefsMigrator → updateAppConfig → [死注册行已删,见下] →
 * dataModel.onApplicationCreated → carrier config receiver;initializeAsync:
 * maybeHandleSharedPrefsUpgrade → MmsConfig.load。
 *
 * S7b L3a 死注册行删除:旧 initMmsLib(MmsManager.setApnSettingsLoader/setCarrierConfigValuesLoader/
 * setUserAgentInfoLoader)整体删除——三个 loader 的唯一读者是 MmsManager.sendMultimediaMessage/
 * downloadMultimediaMessage/getConfigOverrides(全仓零代码调用方,生产 MMS 走 PduFacade/
 * PlatformMmsTransport,configOverrides 由 :core:mms-protocol MmsProtocolSources 接缝化移植);
 * 死注册行为纯写副作用,删除无可观察行为差异。support.v7.mms 的 ApnSettingsLoader/
 * UserAgentInfoLoader/MmsManager/Utils 随之失去最后读者(同批任务C清算);
 * BugleCarrierConfigValuesLoader 仍被 MmsConfig 在岗消费,保留。
 *
 * maybeHandleSharedPrefsUpgrade:管理 legacy 键升级链(SHARED_PREFERENCES_VERSION),
 * 本批原样保留;S7b 后期 Factory 删除时随 legacy prefs 面一并裁决。
 */
@HiltAndroidApp
class BugleApplication : Application(), UncaughtExceptionHandler {
    private var sSystemUncaughtExceptionHandler: UncaughtExceptionHandler? = null

    override fun onCreate() {
        Trace.beginSection("app.onCreate")
        super.onCreate()

        // S11/T11.4:环形诊断日志挂存储(发送链/通知取证流;跨进程死亡的证据在文件)。
        RingLog.attach(applicationContext)

        // X2 ownership handover (ADR-0001): Room is the sole opener/creator of bugle_db.
        // Bootstrap it before anything that could touch the database; the legacy
        // DatabaseHelper/DatabaseWrapper pair keeps running its SQL unchanged on the Room-owned
        // connection handed over through LegacyDatabaseBridge.
        bootstrapRoomDatabase()

        FactoryImpl.register(applicationContext, this)

        sSystemUncaughtExceptionHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(this)
        Trace.endSection()
    }

    /**
     * X2: opens the Room-owned bugle_db on a background thread and hands its raw connection to
     * [LegacyDatabaseBridge]. Room's first open creates the file (with room_master_table
     * and the Room-flavored schema, x1-report D1-D4), so its identity check always passes; the
     * legacy helper never creates the file in a wired run, which is exactly why Room can take
     * over without a pre-packaged-database migration.
     *
     * Y1 (deterministic startup barrier): the barrier lives at the first DB access —
     * `DatabaseHelper.getDatabase()` blocks on [LegacyDatabaseBridge.awaitHandle] until this
     * thread lands the Room connection.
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
            QueueEngineAccess.wireQueueInfrastructureAtStartup(context)

            // Phase 6 收敛:legacy 写连接不触发 Room 失效(SQLite 临时触发器仅对本连接
            // 生效)——挂"写入 → refreshVersionsAsync"监听,让旧链路的每次成功事务
            // 都驱动新栈 Flow 重放(已读/自发消息的可见性依赖此链)。
            DatabaseWrapper.setWriteListener {
                QueueEngineAccess.refreshInvalidations(context)
            }

            // S4(收口):注册现代通知实现——legacy BugleNotifications.update 从此
            // 转发到 MessagingNotifierImpl(防双通知的唯一来源切换)。
            NotifierAccess.wireModernNotifierAtStartup(context)
        }, "RoomDatabaseBootstrap")
        roomBootstrap.start()
        return roomBootstrap
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
    }

    // Called by the "real" factory from FactoryImpl.register() (i.e. not run in tests)
    fun initializeSync(factory: Factory) {
        Trace.beginSection("app.initializeSync")
        val context = factory.applicationContext
        val dataModel = factory.dataModel

        // S7a/P6: one-time legacy-prefs -> DataStore migration (idempotent, version-marked in
        // DataStore). Must precede any settings/widget DataStore read; synchronous by design so
        // no reader can race the migration (first launch = a few tiny xml reads + ~12 writes).
        PrefsMigrator.migrate(this)

        updateAppConfig(context)

        // Fixup messages in flight if we crashed and send any pending
        // (旧 initMmsLib 死注册行删除,见类 KDoc)。
        dataModel.onApplicationCreated()
        // Register carrier config change receiver
        registerCarrierConfigChangeReceiver(context)

        Trace.endSection()
    }

    // Called from thread started in FactoryImpl.register() (i.e. not run in tests)
    fun initializeAsync(factory: Factory) {
        // Handle shared prefs upgrade & Load MMS Configuration
        Trace.beginSection("app.initializeAsync")
        maybeHandleSharedPrefsUpgrade(factory)
        MmsConfig.load()
        Trace.endSection()
    }

    override fun onLowMemory() {
        super.onLowMemory()

        if (LogUtil.isLoggable(TAG, LogUtil.DEBUG)) {
            LogUtil.d(TAG, "BugleApplication.onLowMemory")
        }
        Factory.get().reclaimMemory()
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

    private fun maybeHandleSharedPrefsUpgrade(factory: Factory) {
        val existingVersion = factory.applicationPrefs.getInt(
            BuglePrefsKeys.SHARED_PREFERENCES_VERSION,
            BuglePrefsKeys.SHARED_PREFERENCES_VERSION_DEFAULT
        )
        val targetVersion = getString(R.string.pref_version).toInt()
        if (targetVersion > existingVersion) {
            LogUtil.i(LogUtil.BUGLE_TAG, "Upgrading shared prefs from $existingVersion" +
                " to $targetVersion")
            try {
                // Perform upgrade on application-wide prefs.
                factory.applicationPrefs.onUpgrade(existingVersion, targetVersion)
                // Perform upgrade on each subscription's prefs.
                PhoneUtils.forEachActiveSubscription { subId ->
                    factory.getSubscriptionPrefs(subId)
                        .onUpgrade(existingVersion, targetVersion)
                }
                factory.applicationPrefs.putInt(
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
                        MmsConfig.loadAsync()
                    }
                }, IntentFilter(CarrierConfigManager.ACTION_CARRIER_CONFIG_CHANGED),
                    RECEIVER_EXPORTED /* UNAUDITED */)
            } else {
                context.registerReceiver(object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        LogUtil.i(TAG, "Carrier config changed. Reloading MMS config.")
                        MmsConfig.loadAsync()
                    }
                }, IntentFilter(CarrierConfigManager.ACTION_CARRIER_CONFIG_CHANGED),
                    0/* UNAUDITED */)
            }
        }
    }
}
