/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024-2025 The LineageOS Project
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

package com.android.messaging;

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.os.Handler;
import android.support.v7.mms.CarrierConfigValuesLoader;
import android.support.v7.mms.MmsManager;
import android.telephony.CarrierConfigManager;

import androidx.annotation.NonNull;

import com.android.messaging.datamodel.DataModel;
import com.android.messaging.receiver.SmsReceiver;
import com.android.messaging.sms.BugleApnSettingsLoader;
import com.android.messaging.sms.BugleUserAgentInfoLoader;
import com.android.messaging.sms.MmsConfig;
import com.android.messaging.ui.ConversationDrawables;
import com.android.messaging.util.BuglePrefsKeys;
import com.android.messaging.util.LogUtil;
import com.android.messaging.util.PhoneUtils;
import com.android.messaging.util.Trace;

import dagger.hilt.android.HiltAndroidApp;

import dev.bipinnatus.messaging.core.data.LegacyDatabaseBridge;
import dev.bipinnatus.messaging.core.data.di.MessagingCoreEntryPoint;
import dev.bipinnatus.messaging.core.data.di.QueueEngineAccess;

import java.lang.Thread.UncaughtExceptionHandler;

/**
 * The application object
 */
@HiltAndroidApp
public class BugleApplication extends Application implements UncaughtExceptionHandler {
    private static final String TAG = LogUtil.BUGLE_TAG;

    private UncaughtExceptionHandler sSystemUncaughtExceptionHandler;

    @Override
    public void onCreate() {
        Trace.beginSection("app.onCreate");
        super.onCreate();

        // X2 ownership handover (ADR-0001): Room is the sole opener/creator of bugle_db.
        // Bootstrap it before anything that could touch the database; the legacy
        // DatabaseHelper/DatabaseWrapper pair keeps running its SQL unchanged on the Room-owned
        // connection handed over through LegacyDatabaseBridge.
        bootstrapRoomDatabase();

        FactoryImpl.register(getApplicationContext(), this);

        sSystemUncaughtExceptionHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(this);
        Trace.endSection();
    }

    /**
     * X2: opens the Room-owned bugle_db on a background thread and hands its raw connection to
     * {@link LegacyDatabaseBridge}. Room's first open creates the file (with room_master_table
     * and the Room-flavored schema, x1-report D1-D4), so its identity check always passes; the
     * legacy helper never creates the file in a wired run, which is exactly why Room can take
     * over without a pre-packaged-database migration.
     *
     * <p>Y1 (phase-2 writeback blocker #2, deterministic startup barrier): the returned thread is
     * the handover completion signal. The barrier itself does NOT live here - it lives at the
     * first DB access: {@code DatabaseHelper.getDatabase()} blocks on
     * {@link LegacyDatabaseBridge#awaitHandle()} until this thread lands the Room connection.
     * Every legacy DB access funnels through that method, which asserts it never runs on the main
     * thread; the main thread (where {@code initializeSync} runs) only ever <i>schedules</i> work
     * onto ActionService/binder workers. So any worker's first query waits for Room, the main
     * thread is never blocked, and no DB access can precede the bootstrap. Phase-2's "Room wins
     * the race in practice" note is thereby superseded: the ordering is now guaranteed, not
     * probabilistic, and the transitional self-open fallback that made the race survivable is
     * deleted.
     *
     * <p>Y3 (phase-3, double-instance convergence registered in y1-report §6): the handed-over
     * instance is now taken FROM the Hilt graph ({@link MessagingCoreEntryPoint#bugleDatabase()})
     * instead of a fresh {@code BugleDatabase.create} — the same lazy singleton the queue engine
     * is constructed with — so graph, engine and the legacy bridge share exactly one
     * Room instance / one open. This thread also lazily constructs the {@code @Singleton} queue
     * engine (cheap: DAO handles only, no DB open) and hooks the WorkManager return path
     * {@code QueuePokeWorker.onPoke = engine::poke} (y2-report §6.2); the hook is process-lifetime
     * state and is re-armed here on every process start.
     *
     * @return the bootstrap thread, for diagnostics/tests that need to join on the handover;
     *         production startup does not join it (the awaitHandle barrier at first access makes
     *         that unnecessary and joining here would block onCreate).
     */
    private Thread bootstrapRoomDatabase() {
        final Context context = getApplicationContext();
        final Thread roomBootstrap = new Thread(() -> {
                // Y3: same-instance handover (graph singleton, not a second create()) + the WM
                // poke return-path wiring. Both live behind QueueEngineAccess so Room types
                // stay off :app's compile classpath.
                QueueEngineAccess.wireQueueInfrastructureAtStartup(context);

                // Phase 6 收敛:legacy 写连接不触发 Room 失效(SQLite 临时触发器仅对本连接
                // 生效)——挂"写入 → refreshVersionsAsync"监听,让旧 Action 的每次成功事务
                // 都驱动新栈 Flow 重放(已读/自发消息的可见性依赖此链)。
                com.android.messaging.datamodel.DatabaseWrapper.setWriteListener(() ->
                        QueueEngineAccess.refreshInvalidations(context));

                // S4(收口):注册现代通知实现——legacy BugleNotifications.update 从此
                // 转发到 MessagingNotifierImpl(防双通知的唯一来源切换)。
                com.android.messaging.datamodel.NotifierAccess
                        .wireModernNotifierAtStartup(context);
            },
            "RoomDatabaseBootstrap");
        roomBootstrap.start();
        return roomBootstrap;
    }

    @Override
    public void onConfigurationChanged(@NonNull final Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

        // Update conversation drawables when changing writing systems
        // (Right-To-Left / Left-To-Right)
        ConversationDrawables.get().updateDrawables();
    }

    // Called by the "real" factory from FactoryImpl.register() (i.e. not run in tests)
    public void initializeSync(final Factory factory) {
        Trace.beginSection("app.initializeSync");
        final Context context = factory.getApplicationContext();
        final DataModel dataModel = factory.getDataModel();
        final CarrierConfigValuesLoader carrierConfigValuesLoader =
                factory.getCarrierConfigValuesLoader();

        // S7a/P6: one-time legacy-prefs -> DataStore migration (idempotent, version-marked in
        // DataStore). Must precede any settings/widget DataStore read; synchronous by design so
        // no reader can race the migration (first launch = a few tiny xml reads + ~12 writes).
        com.android.messaging.datamodel.PrefsMigrator.migrate(this);

        BugleApplication.updateAppConfig(context);

        // Initialize MMS lib
        initMmsLib(context, carrierConfigValuesLoader);
        // Fixup messages in flight if we crashed and send any pending
        dataModel.onApplicationCreated();
        // Register carrier config change receiver
        registerCarrierConfigChangeReceiver(context);

        Trace.endSection();
    }

    private static void registerCarrierConfigChangeReceiver(final Context context) {
        context.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                LogUtil.i(TAG, "Carrier config changed. Reloading MMS config.");
                MmsConfig.loadAsync();
            }
        }, new IntentFilter(CarrierConfigManager.ACTION_CARRIER_CONFIG_CHANGED),
        Context.RECEIVER_EXPORTED/*UNAUDITED*/);
    }

    private static void initMmsLib(final Context context,
            final CarrierConfigValuesLoader carrierConfigValuesLoader) {
        MmsManager.setApnSettingsLoader(new BugleApnSettingsLoader(context));
        MmsManager.setCarrierConfigValuesLoader(carrierConfigValuesLoader);
        MmsManager.setUserAgentInfoLoader(new BugleUserAgentInfoLoader(context));
    }

    public static void updateAppConfig(final Context context) {
        // Make sure we set the correct state for the SMS/MMS receivers
        SmsReceiver.updateSmsReceiveHandler(context);
    }

    // Called from thread started in FactoryImpl.register() (i.e. not run in tests)
    public void initializeAsync(final Factory factory) {
        // Handle shared prefs upgrade & Load MMS Configuration
        Trace.beginSection("app.initializeAsync");
        maybeHandleSharedPrefsUpgrade(factory);
        MmsConfig.load();
        Trace.endSection();
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();

        if (LogUtil.isLoggable(TAG, LogUtil.DEBUG)) {
            LogUtil.d(TAG, "BugleApplication.onLowMemory");
        }
        Factory.get().reclaimMemory();
    }

    @Override
    public void uncaughtException(@NonNull final Thread thread, @NonNull final Throwable ex) {
        final boolean background = getMainLooper().getThread() != thread;
        if (background) {
            LogUtil.e(TAG, "Uncaught exception in background thread " + thread, ex);

            final Handler handler = new Handler(getMainLooper());
            handler.post(() -> sSystemUncaughtExceptionHandler.uncaughtException(thread, ex));
        } else {
            sSystemUncaughtExceptionHandler.uncaughtException(thread, ex);
        }
    }

    private void maybeHandleSharedPrefsUpgrade(final Factory factory) {
        final int existingVersion = factory.getApplicationPrefs().getInt(
                BuglePrefsKeys.SHARED_PREFERENCES_VERSION,
                BuglePrefsKeys.SHARED_PREFERENCES_VERSION_DEFAULT);
        final int targetVersion = Integer.parseInt(getString(R.string.pref_version));
        if (targetVersion > existingVersion) {
            LogUtil.i(LogUtil.BUGLE_TAG, "Upgrading shared prefs from " + existingVersion +
                    " to " + targetVersion);
            try {
                // Perform upgrade on application-wide prefs.
                factory.getApplicationPrefs().onUpgrade(existingVersion, targetVersion);
                // Perform upgrade on each subscription's prefs.
                PhoneUtils.forEachActiveSubscription(subId -> factory.getSubscriptionPrefs(subId)
                        .onUpgrade(existingVersion, targetVersion));
                factory.getApplicationPrefs().putInt(BuglePrefsKeys.SHARED_PREFERENCES_VERSION,
                        targetVersion);
            } catch (final Exception ex) {
                // Upgrade failed. Don't crash the app because we can always fall back to the
                // default settings.
                LogUtil.e(LogUtil.BUGLE_TAG, "Failed to upgrade shared prefs", ex);
            }
        } else if (targetVersion < existingVersion) {
            // We don't care about downgrade since real user shouldn't encounter this, so log it
            // and ignore any prefs migration.
            LogUtil.e(LogUtil.BUGLE_TAG, "Shared prefs downgrade requested and ignored. " +
                    "oldVersion = " + existingVersion + ", newVersion = " + targetVersion);
        }
    }
}
