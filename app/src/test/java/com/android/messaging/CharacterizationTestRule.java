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

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import com.android.messaging.datamodel.BugleDatabaseOperations;
import com.android.messaging.datamodel.DatabaseHelper;
import com.android.messaging.datamodel.DatabaseWrapper;
import com.android.messaging.datamodel.action.SyncAccessTestDouble;
import com.android.messaging.datamodel.data.ParticipantData;

import org.junit.rules.TestRule;
import org.junit.runner.Description;
import org.junit.runners.model.Statement;
import org.robolectric.RuntimeEnvironment;

import java.io.File;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import dev.bipinnatus.messaging.core.data.BugleDatabase;
import dev.bipinnatus.messaging.core.data.LegacyDatabaseBridge;

/**
 * JUnit rule that wires the legacy code under test for Robolectric characterization tests.
 *
 * <p>Per test it:
 * <ol>
 *   <li>grabs the Robolectric application context,</li>
 *   <li>closes and clears the {@link DatabaseHelper} singleton via reflection (the sandbox
 *       classloader — and therefore that static — can be reused across tests),</li>
 *   <li>clears the {@link LegacyDatabaseBridge} and deletes any leftover bugle_db files, so
 *       every test starts from an empty database,</li>
 *   <li><b>X2 ownership handover:</b> opens the Room {@link BugleDatabase} on the worker
 *       thread first — Room is now the sole opener/creator of bugle_db, so the file is born
 *       with the Room schema (identity check passes) — and hands the raw connection to the
 *       bridge,</li>
 *   <li>registers a fresh {@link TestFactory} (real {@link com.android.messaging.datamodel.DataModelImpl}),
 *       then eagerly opens the legacy wrapper (DatabaseHelper.getDatabase) off the main thread: with the bridge
 *       in place this returns a {@link DatabaseWrapper} wrapping the Room-owned connection
 *       (the legacy SQLiteOpenHelper path is never taken),</li>
 *   <li>exposes {@link #runOffMainThread}: a single-worker executor used to run actions and DB
 *       work. Legacy {@code Assert.isNotMainThread()} guards fire on Robolectric's main (test)
 *       thread, so all Action/DB execution MUST go through this.</li>
 * </ol>
 *
 * <p>The intended action execution strategy is <b>synchronous direct execution</b>: tests in the
 * {@code com.android.messaging.datamodel.action} package call the {@code protected}
 * {@code Action.executeAction()} directly, bypassing ActionService/JobIntentService entirely.
 */
public class CharacterizationTestRule implements TestRule {
    private static final String[] DB_FILE_SUFFIXES = {"", "-journal", "-wal", "-shm"};

    private Context mAppContext;
    private TestFactory mFactory;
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
        // S6/C3: install the SyncAccess double FIRST — the Room-create callback can reach
        // onCreateTables (sync watermark reset) before the factory/DB exist.
        SyncAccessTestDouble.INSTANCE.install();
        resetDatabaseHelperSingleton();
        resetStaticParticipantIdCaches();
        // Defensive: a stale handle from a previous test in this sandbox would wrap a closed
        // connection (the bridge static survives the sandbox classloader, like sHelperInstance).
        LegacyDatabaseBridge.clearHandle();
        // Same file name as production: Room and the legacy helper both mean bugle_db, and the
        // whole point of the handover is that they share one file, one owner.
        deleteDatabaseFiles(DatabaseHelper.DATABASE_NAME);

        mExecutor = Executors.newSingleThreadExecutor(runnable -> {
            final Thread thread = new Thread(runnable, "CharacterizationWorker");
            thread.setDaemon(true);
            return thread;
        });

        // X2: Room opens (and, on a fresh file, creates) bugle_db on the worker thread BEFORE
        // any legacy access; the raw framework connection is handed to the bridge.
        runOffMainThread(() -> {
            mRoomDatabase = BugleDatabase.create(mAppContext, BugleDatabase.DATABASE_NAME);
            LegacyDatabaseBridge.openAndSetHandle(mRoomDatabase);
            return null;
        });

        mFactory = TestFactory.register(mAppContext);

        // Eagerly obtain the DatabaseWrapper on the worker thread: goes through the bridge and
        // fails loudly here if the handover is broken. (The legacy SQLiteOpenHelper bootstrap
        // that used to run at this point is gone - Room owns schema creation now.)
        runOffMainThread(() -> {
            DatabaseHelper.getInstance(mAppContext).getDatabase();
            return null;
        });
    }

    private void tearDown() throws Exception {
        SyncAccessTestDouble.INSTANCE.clear();
        if (mExecutor != null) {
            mExecutor.shutdownNow();
            mExecutor = null;
        }
        // Close the Room database (owner of the connection) before dropping the bridge handle,
        // then clear the legacy helper singleton so the next test in this sandbox constructs a
        // DatabaseHelper bound to its own context.
        if (mRoomDatabase != null) {
            mRoomDatabase.close();
            mRoomDatabase = null;
        }
        LegacyDatabaseBridge.clearHandle();
        resetDatabaseHelperSingleton();
    }

    /** The Robolectric application context for the current test. */
    public Context getApplicationContext() {
        return mAppContext;
    }

    /** The per-test registered factory. */
    public TestFactory getFactory() {
        return mFactory;
    }

    /**
     * The Room {@link BugleDatabase} opened for this test (the owner of the bridged bugle_db
     * connection). Room-side access must also stay off the main thread - wrap usage in
     * {@link #runOffMainThread}.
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

    /**
     * Convenience accessor for the real {@link DatabaseWrapper} (must be consumed on the worker
     * thread only — wrap usage in {@link #runOffMainThread}).
     */
    public DatabaseWrapper getDatabase() throws Exception {
        return runOffMainThread(() -> DatabaseHelper.getInstance(mAppContext).getDatabase());
    }

    /** Functional interface so worker lambdas may throw checked exceptions. */
    public interface ThrowingRunnable {
        void run() throws Exception;
    }

    /**
     * Closes and nulls out {@code DatabaseHelper.sHelperInstance} via reflection. The field is
     * private static; reflection is the only reset path that leaves src/** untouched.
     */
    private static void resetDatabaseHelperSingleton() throws Exception {
        final Field field = DatabaseHelper.class.getDeclaredField("sHelperInstance");
        field.setAccessible(true);
        final Object oldHelper = field.get(null);
        if (oldHelper instanceof SQLiteOpenHelper) {
            // close() is idempotent and safe even if the DB file is already gone. With the X2
            // bridge in place the helper typically never opened its own handle, so this is a
            // no-op; it only matters for the transitional no-bridge fallback.
            ((SQLiteOpenHelper) oldHelper).close();
        }
        field.set(null, null);
    }

    private void deleteDatabaseFiles(final String name) {
        for (final String suffix : DB_FILE_SUFFIXES) {
            final File dbFile = mAppContext.getDatabasePath(name + suffix);
            if (dbFile.exists() && !dbFile.delete()) {
                throw new IllegalStateException("Unable to delete leftover db file " + dbFile);
            }
        }
    }

    /**
     * Clears {@code BugleDatabaseOperations.sNormalizedPhoneNumberToParticipantIdCache} and
     * {@code ParticipantData.sSubIdtoParticipantIdCache}. Both survive across tests in the same
     * Robolectric sandbox: stale hits make legacy inserts skip the participants row, so a fresh
     * database would end up with phantom participants (W1b/W1c/W1d each hit this independently;
     * W1d's own copy missed the phone-number cache). Done here so every test starts clean even
     * if a test class forgets its own reset.
     */
    private static void resetStaticParticipantIdCaches() throws Exception {
        final Field byPhone = BugleDatabaseOperations.class.getDeclaredField(
                "sNormalizedPhoneNumberToParticipantIdCache");
        byPhone.setAccessible(true);
        ((Map<?, ?>) byPhone.get(null)).clear();
        final Field bySubId = ParticipantData.class.getDeclaredField("sSubIdtoParticipantIdCache");
        bySubId.setAccessible(true);
        ((Map<?, ?>) bySubId.get(null)).clear();
    }
}
