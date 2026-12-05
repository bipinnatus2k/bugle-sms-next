/*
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
package com.android.messaging;

import android.app.NotificationManager;
import android.content.Context;

import com.android.messaging.datamodel.action.SyncAccessTestDouble;

import org.junit.rules.TestRule;
import org.junit.runner.Description;
import org.junit.runners.model.Statement;
import org.robolectric.RuntimeEnvironment;

import java.io.File;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import dev.bipinnatus.messaging.core.data.BugleDatabase;
import dev.bipinnatus.messaging.core.data.ConversationFocusState;
import dev.bipinnatus.messaging.core.data.di.ConversationSelfIdNotifierAccess;
import dev.bipinnatus.messaging.core.data.di.ConversationUiReadAccess;
import dev.bipinnatus.messaging.core.data.di.QueueEngineAccess;
import dev.bipinnatus.messaging.core.data.di.ReceiveMmsAccess;
import dev.bipinnatus.messaging.core.data.di.ReceiveSmsAccess;
import dev.bipinnatus.messaging.core.data.di.SyncAccess;
import com.android.messaging.ui.UIIntents;
import com.android.messaging.util.BuglePrefs;
import com.android.messaging.util.BugleStaticContext;
import com.android.messaging.util.PhoneUtils;

/**
 * JUnit rule that wires the code under test for Robolectric characterization tests.
 *
 * <p>S13③ seam-extinction slim-down. Per test it:
 * <ol>
 *   <li>grabs the Robolectric application context,</li>
 *   <li>installs the bootstrap static context ({@link BugleStaticContext}, the replacement of
 *       the deleted {@code FactoryImpl.register} wiring) and resets every static that survives
 *       the sandbox classloader across tests (PhoneUtils per-subId cache, BuglePrefs caches,
 *       ConversationFocusState, {@code UIIntents.testOverride} and the other Access test
 *       overrides) — each with the same finally-reset discipline the existing
 *       {@code testOverride} seams follow,</li>
 *   <li>clears and deletes any leftover bugle_db files, so every test starts from an empty
 *       database,</li>
 *   <li>opens the Room {@link BugleDatabase} on the worker thread (Room is the sole
 *       opener/creator of bugle_db) and exposes it via {@link #getRoomDatabase()} — the legacy
 *       wrapper/bridge handover is gone with the S13③ deletions, so the Room open IS the
 *       bootstrap,</li>
 *   <li>installs the SyncAccess double (the Room-create callback can reach the sync watermark
 *       reset path before anything else exists),</li>
 *   <li>exposes {@link #runOffMainThread}: a single-worker executor used to run actions and DB
 *       work. Legacy {@code Assert.isNotMainThread()} guards (now only on paths that still carry
 *       them) fire on Robolectric's main (test) thread, so Action/DB execution MUST go through
 *       this.</li>
 * </ol>
 */
public class CharacterizationTestRule implements TestRule {
    private static final String[] DB_FILE_SUFFIXES = {"", "-journal", "-wal", "-shm"};

    private Context mAppContext;
    private ExecutorService mExecutor;
    private BugleDatabase mRoomDatabase;

    @Override
    public Statement apply(final Statement base, final Description description) {
        return new Statement() {
            @Override
            public void evaluate() throws Throwable {
                setUp();
                try {
                    base.evaluate();
                } finally {
                    tearDown();
                }
            }
        };
    }

    private void setUp() throws Exception {
        mAppContext = RuntimeEnvironment.getApplication();
        // S13③:statics reset FIRST (it clears every Access testOverride), THEN install the
        // SyncAccess double — S6/C3's "double first" ordering means first among the doubles,
        // after the reset pass (the reset wiping a just-installed double was measured: the
        // receive chain's SyncAccess.syncService fell through to EntryPointAccessors and
        // fast-failed in a no-Hilt sandbox).
        resetSandboxStatics();
        SyncAccessTestDouble.INSTANCE.install();
        // Same file name as production: Room owns bugle_db.
        deleteDatabaseFiles(BugleDatabase.DATABASE_NAME);

        mExecutor = Executors.newSingleThreadExecutor(runnable -> {
            final Thread thread = new Thread(runnable, "CharacterizationWorker");
            thread.setDaemon(true);
            return thread;
        });

        // S13③: Room opens (and, on a fresh file, creates) bugle_db on the worker thread BEFORE
        // any access; the legacy bridge handover is gone — the Room open is the bootstrap.
        runOffMainThread(() -> {
            mRoomDatabase = BugleDatabase.create(mAppContext, BugleDatabase.DATABASE_NAME);
            return null;
        });
    }

    private void tearDown() throws Exception {
        // S16 flake fix: normal-receive tests post notifications from background work; if the
        // post lands after this test returns it surfaces inside the NEXT test method (measured:
        // CLASS_0 "no notification" assertion failed ~1/3 of full runs). Drain the effect while
        // this test's NotificationManager is still the current one, before closing the DB and
        // resetting statics.
        awaitNotificationQuiescence();
        SyncAccessTestDouble.INSTANCE.clear();
        if (mExecutor != null) {
            mExecutor.shutdownNow();
            mExecutor = null;
        }
        // Close the Room database (owner of the connection) and reset every static that the
        // next test in this sandbox must not inherit (stale context, stale caches, focus state).
        if (mRoomDatabase != null) {
            mRoomDatabase.close();
            mRoomDatabase = null;
        }
        resetSandboxStatics();
        BugleStaticContext.resetForTest();
    }

    /**
     * S13③:每测试装配/复位静态面(BugleStaticContext 装配 + 全部静态缓存的 finally 复位
     * 纪律,与既有 testOverride 同款)。新增静态装配(notifier 注入位/上下文持有)的
     * 复位职责逐项落在这里与各 harness 的 clear()。
     */
    private void resetSandboxStatics() {
        BugleStaticContext.install(mAppContext);
        PhoneUtils.resetInstanceCacheForTest();
        BuglePrefs.resetForTest();
        ConversationFocusState.resetForTest();
        UIIntents.Companion.setTestOverride(null);
        clearAccessOverrides();
    }

    /** Access 对象的 testOverride 复位(rule 侧兜底;各 harness 仍须在自己的 finally 清除)。 */
    private static void clearAccessOverrides() {
        ReceiveSmsAccess.INSTANCE.setTestOverride(null);
        ReceiveMmsAccess.INSTANCE.setTestOverride(null);
        SyncAccess.INSTANCE.setTestOverride(null);
        QueueEngineAccess.INSTANCE.setTestOverride(null);
        ConversationUiReadAccess.INSTANCE.setTestOverride(null);
        ConversationSelfIdNotifierAccess.INSTANCE.setTestOverride(null);
    }

    /**
     * Wait until the active-notification count stops changing (or 2s), so asynchronous
     * notification posts triggered by the current test are observed and settled here instead
     * of leaking into the next Robolectric sandbox.
     */
    private void awaitNotificationQuiescence() throws InterruptedException {
        final NotificationManager manager = (NotificationManager) mAppContext
                .getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) {
            return;
        }
        final long deadline = System.currentTimeMillis() + 2_000L;
        int lastCount = -1;
        int stableRounds = 0;
        while (System.currentTimeMillis() < deadline) {
            final int currentCount = manager.getActiveNotifications().length;
            if (currentCount == lastCount) {
                stableRounds++;
                if (stableRounds >= 4) {
                    return;
                }
            } else {
                stableRounds = 0;
                lastCount = currentCount;
            }
            Thread.sleep(25L);
        }
    }

    /** The Robolectric application context for the current test. */
    public Context getApplicationContext() {
        return mAppContext;
    }

    /**
     * The Room {@link BugleDatabase} opened for this test (the sole owner of bugle_db).
     * Room-side access must stay off the main thread - wrap usage in {@link #runOffMainThread}.
     */
    public BugleDatabase getRoomDatabase() {
        return mRoomDatabase;
    }

    /**
     * Runs {@code work} on the single background worker and returns its result, rethrowing any
     * exception thrown inside the worker on the test thread.
     */
    public <T> T runOffMainThread(final Callable<T> work) throws Exception {
        if (mExecutor == null) {
            throw new IllegalStateException("Rule is not set up yet");
        }
        final Future<T> future = mExecutor.submit(work);
        try {
            return future.get();
        } catch (final ExecutionException e) {
            final Throwable cause = e.getCause();
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            throw e;
        }
    }

    /** Runnable overload of {@link #runOffMainThread(Callable)}. */
    public void runOffMainThread(final ThrowingRunnable work) throws Exception {
        runOffMainThread(() -> {
            work.run();
            return null;
        });
    }

    /** Functional interface so worker lambdas may throw checked exceptions. */
    public interface ThrowingRunnable {
        void run() throws Exception;
    }

    private void deleteDatabaseFiles(final String name) {
        for (final String suffix : DB_FILE_SUFFIXES) {
            final File dbFile = mAppContext.getDatabasePath(name + suffix);
            if (dbFile.exists() && !dbFile.delete()) {
                throw new IllegalStateException("Unable to delete leftover db file " + dbFile);
            }
        }
    }
}
