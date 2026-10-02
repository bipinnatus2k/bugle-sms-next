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
package com.android.messaging.datamodel.action;

import android.content.ContentValues;
import android.database.Cursor;
import android.os.Bundle;

import com.android.messaging.CharacterizationTestApplication;
import com.android.messaging.datamodel.DataModel;
import com.android.messaging.datamodel.DatabaseHelper;
import com.android.messaging.datamodel.DatabaseHelper.MessageColumns;
import com.android.messaging.datamodel.DatabaseWrapper;
import com.android.messaging.datamodel.data.MessageData;
import com.android.messaging.util.BuglePrefs;
import com.android.messaging.util.BuglePrefsKeys;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * S6/C1 characterization of the FULL sync loop — the part W1d explicitly did not start
 * (SyncManagerCharacterizationTest javadoc: "the full SyncMessagesAction service loop
 * (background worker + telephony cursor scan) is NOT started").
 *
 * <p>Drives the real three-phase action (executeAction → doBackgroundWork →
 * processBackgroundResponse) directly on the worker thread against the real bugle_db and a
 * fake telephony provider ({@link FakeTelephonyProvider}) — so the legacy semantics this
 * locks are exactly what RoomSyncService must reproduce in C2:
 * <ul>
 *   <li>first-run full batch imports remote messages and advances BOTH watermarks
 *       (SyncMessagesAction.java:446-452),</li>
 *   <li>delete convergence: a remote-side delete removes the local row and then the emptied
 *       conversation (SyncCursorPair.java:174-185 → SyncMessageBatch.java:93-107,325-327),</li>
 *   <li>incremental sync pulls only the new window and leaves LAST_FULL_SYNC_TIME alone
 *       (SyncMessagesAction.java:446-448),</li>
 *   <li>a second scan over an in-sync window is a no-op and still advances LAST_SYNC_TIME,</li>
 *   <li>a dirty batch (message inserted while scanning, SyncManager.java:149-161) is redone
 *       WITHOUT advancing the watermark (SyncMessagesAction.java:372-382),</li>
 *   <li>a failed scan throttles BOTH watermarks and closes the batch
 *       (SyncMessagesAction.java:361-371).</li>
 * </ul>
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = CharacterizationTestApplication.class)
public class SyncLoopCharacterizationTest extends PendingQueueSyncTestBase {

    private static final long T_FULL = 1_000_000L;   // first (full) sync start/upper bound
    private static final long T_INC = 2_000_000L;    // second (incremental) sync bound
    private static final long THREAD_ID = 100L;
    private static final String REMOTE_NUMBER = "+15550001111";

    private FakeTelephonyProvider mSms;
    private FakeTelephonyProvider mMms;
    private FakeTelephonyProvider mThreads;

    @Before
    public void setUpFakeTelephony() {
        mSms = FakeTelephonyProvider.create("sms");
        mMms = FakeTelephonyProvider.create("mms");
        mThreads = FakeTelephonyProvider.create("mms-sms");
        seedThread(THREAD_ID, 1L, REMOTE_NUMBER);
    }

    /** Full sync on a fresh install: every remote message lands locally; both watermarks set. */
    @Test
    public void firstRunHistoryBatchImportsRemoteAndAdvancesBothWatermarks() throws Exception {
        seedRemoteSms(1L, 900_000L, 1 /* inbox */, 0 /* status */);
        seedRemoteSms(2L, 950_000L, 2 /* sent */, 0 /* status */);

        runSyncLoop(newSyncAction(-1L, T_FULL, T_FULL));

        assertEquals("both remote messages imported", 2, countLocalSms());
        assertEquals("inbox message synced as INCOMING_COMPLETE (SyncMessageBatch.java:214-216)",
                MessageData.BUGLE_STATUS_INCOMING_COMPLETE, statusOfSmsUri("content://sms/1"));
        assertEquals("LAST_SYNC_TIME = startTimestamp (SyncMessagesAction.java:448)",
                T_FULL, lastSyncTime());
        assertEquals("full sync also records LAST_FULL_SYNC_TIME (:451)",
                T_FULL, lastFullSyncTime());
        assertTrue(syncManager().getHasFirstSyncCompleted());
    }

    /**
     * System-side delete converges: the local row goes, then the emptied conversation too.
     * Legacy-faithful timing: an immediate second sync is REFUSED inside the 1 h full-sync
     * backoff (shouldSync, SyncManager.java:173-182); convergence happens when the backoff
     * has passed - the pre-window in-sync check detects the mismatch and PROMOTES the sync to
     * full (SyncMessagesAction.java:153-169).
     */
    @Test
    public void deleteConvergenceRemovesLocalRowThenEmptiedConversation() throws Exception {
        seedRemoteSms(1L, 900_000L, 1, 0);
        runSyncLoop(newSyncAction(-1L, T_FULL, T_FULL));
        assertEquals(1, countLocalSms());

        // The message disappears on the telephony side; convergence runs after the 1 h
        // full-sync backoff has elapsed.
        final long tAfterBackoff = T_FULL + 60 * 60 * 1000L;
        mSms.db().delete("sms", "_id = 1", null);
        runSyncLoop(newSyncAction(-1L, tAfterBackoff, tAfterBackoff));

        assertEquals("local-only message deleted (SyncCursorPair.java:174-185, "
                + "SyncMessageBatch.java:97-98)", 0, countLocalSms());
        assertEquals("emptied conversation cleaned up (SyncMessageBatch.java:325-327)",
                0, countConversations());
        assertEquals(tAfterBackoff, lastSyncTime());
    }

    /** Incremental sync pulls only the new window; the full-sync watermark stays untouched. */
    @Test
    public void incrementalSyncPullsOnlyNewWindowKeepsFullSyncWatermark() throws Exception {
        seedRemoteSms(1L, 900_000L, 1, 0);
        seedRemoteSms(2L, 950_000L, 2, 0);
        runSyncLoop(newSyncAction(-1L, T_FULL, T_FULL));

        seedRemoteSms(3L, 1_999_000L, 1, 0);
        runSyncLoop(newSyncAction(T_FULL, T_INC, T_INC));

        assertEquals("only the new message added (pre-window counts matched, "
                + "SyncMessagesAction.java:153-175)", 3, countLocalSms());
        assertEquals("LAST_SYNC_TIME advanced to the new start (:448)", T_INC, lastSyncTime());
        assertEquals("incremental sync must NOT touch LAST_FULL_SYNC_TIME (:449-452 guard)",
                T_FULL, lastFullSyncTime());
    }

    /** Rescanning an in-sync window is a no-op for the database but still moves the watermark. */
    @Test
    public void repeatScanOverSyncedWindowIsIdempotent() throws Exception {
        seedRemoteSms(1L, 900_000L, 1, 0);
        seedRemoteSms(2L, 950_000L, 2, 0);
        runSyncLoop(newSyncAction(-1L, T_FULL, T_FULL));

        runSyncLoop(newSyncAction(T_FULL, T_INC, T_INC));

        assertEquals("no duplicates added on the identical window", 2, countLocalSms());
        assertEquals(T_INC, lastSyncTime());
        assertEquals(T_FULL, lastFullSyncTime());
        assertFalse("sync completed and released the single flight",
                syncManager().isSyncing());
    }

    /**
     * A message inserted while the batch is scanning marks the batch dirty; legacy then redoes
     * the SAME window (SyncMessagesAction.java:372-382) without advancing LAST_SYNC_TIME.
     */
    @Test
    public void dirtyBatchIsRedoneWithoutAdvancingWatermark() throws Exception {
        rule.runOffMainThread(() -> {
            final SyncMessagesAction action = newSyncAction(0L, 10_000L, 10_000L);
            action.executeAction();
            assertTrue("batch opened and background scan queued (:179-182)",
                    action.hasBackgroundActions());

            // Receive-during-sync simulation: an insert inside the batch window.
            syncManager().onNewMessageInserted(9_000L);

            final Bundle response = action.doBackgroundWork();
            action.processBackgroundResponse(response);

            assertTrue("dirty batch redone via requestBackgroundWork(nextBatch) (:376-382)",
                    action.hasBackgroundActions());
            return null;
        });
        assertEquals("redone batch must not advance LAST_SYNC_TIME", -1L, lastSyncTime());
        assertTrue("batch re-opened for the redo round (:381)", syncManager().isSyncing());
    }

    /** A failed scan writes BOTH watermarks as a throttle and closes the batch (:361-371). */
    @Test
    public void failedSyncThrottlesBothWatermarksAndClosesBatch() throws Exception {
        mSms.setFailQueries(true);

        runSyncLoop(newSyncAction(-1L, T_FULL, T_FULL));

        assertEquals("nothing imported on failure", 0, countLocalSms());
        assertEquals("failed sync stamps LAST_SYNC_TIME = startTimestamp (:367)",
                T_FULL, lastSyncTime());
        assertEquals("... and LAST_FULL_SYNC_TIME so the retry is throttled (:369)",
                T_FULL, lastFullSyncTime());
        assertFalse("batch closed on failure", syncManager().isSyncing());
    }

    // ------------------------------------------------------------------ plumbing

    /**
     * Builds a SyncMessagesAction via its private 4-arg constructor — the exact shape the
     * static entry points create (SyncMessagesAction.java:85/123).
     */
    private static SyncMessagesAction newSyncAction(final long lower, final long upper,
            final long startTimestamp) throws Exception {
        final Constructor<SyncMessagesAction> ctor = SyncMessagesAction.class
                .getDeclaredConstructor(long.class, long.class, int.class, long.class);
        ctor.setAccessible(true);
        return ctor.newInstance(lower, upper, 0, startTimestamp);
    }

    /**
     * Drives the three-phase action to convergence. Round 0 runs executeAction (the only
     * round that passes the shouldSync gate, SyncMessagesAction.java:179-182 — it queues the
     * action itself via requestBackgroundWork()); every follow-up batch (redo or next window)
     * runs doBackgroundWork + processBackgroundResponse DIRECTLY, exactly like
     * BackgroundWorkerService does — the gate is never re-entered. Bounded.
     */
    private void runSyncLoop(final SyncMessagesAction action) throws Exception {
        rule.runOffMainThread(() -> {
            action.executeAction();
            if (!action.hasBackgroundActions()) {
                return null; // refused by the sync gate (throttled / already running)
            }
            SyncMessagesAction current = action;
            for (int round = 0; round < 8; round++) {
                final List<Action> queued = captureQueued(current);
                current = (SyncMessagesAction) queued.get(0);
                final Bundle response = current.doBackgroundWork();
                current.processBackgroundResponse(response);
                if (!current.hasBackgroundActions()) {
                    return null; // completed (or failed + throttled)
                }
            }
            throw new IllegalStateException("Sync loop did not converge in 8 rounds");
        });
    }

    /** Captures the queued follow-up actions like BackgroundWorkerService would. */
    private static List<Action> captureQueued(final Action action) {
        final List<Action> queued = new ArrayList<>();
        action.sendBackgroundActions(new BackgroundWorker() {
            @Override
            public void queueBackgroundWork(final List<Action> backgroundActions) {
                queued.addAll(backgroundActions);
            }
        });
        assertFalse("expected a queued follow-up batch", queued.isEmpty());
        return queued;
    }

    private void seedThread(final long threadId, final long canonicalId, final String address) {
        final ContentValues thread = new ContentValues();
        thread.put("_id", threadId);
        thread.put("recipient_ids", Long.toString(canonicalId));
        mThreads.db().insertWithOnConflict("threads", null, thread,
                android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE);
        final ContentValues canonical = new ContentValues();
        canonical.put("_id", canonicalId);
        canonical.put("address", address);
        mThreads.db().insertWithOnConflict("canonical_addresses", null, canonical,
                android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE);
    }

    private void seedRemoteSms(final long id, final long dateMillis, final int type,
            final int status) {
        final ContentValues values = new ContentValues();
        values.put("_id", id);
        values.put("thread_id", THREAD_ID);
        values.put("address", REMOTE_NUMBER);
        values.put("body", "sync " + id);
        values.put("date", dateMillis);
        values.put("date_sent", dateMillis);
        values.put("read", 1);
        values.put("seen", 1);
        values.put("status", status);
        values.put("type", type);
        values.put("sub_id", -1);
        mSms.db().insertWithOnConflict("sms", null, values,
                android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE);
    }

    private int countLocalSms() throws Exception {
        return countLocalRows(MessageColumns.SMS_MESSAGE_URI + " NOTNULL");
    }

    private int countConversations() throws Exception {
        return countLocalRows(null);
    }

    private int countLocalRows(final String selection) throws Exception {
        return rule.runOffMainThread(() -> {
            final DatabaseWrapper db = DataModel.get().getDatabase();
            final String table = selection == null
                    ? DatabaseHelper.CONVERSATIONS_TABLE : DatabaseHelper.MESSAGES_TABLE;
            try (Cursor cursor = db.query(table, new String[] {"count()"},
                    selection, null, null, null, null)) {
                assertTrue(cursor.moveToFirst());
                return cursor.getInt(0);
            }
        });
    }

    private int statusOfSmsUri(final String smsUri) throws Exception {
        return rule.runOffMainThread(() -> {
            final DatabaseWrapper db = DataModel.get().getDatabase();
            try (Cursor cursor = db.query(DatabaseHelper.MESSAGES_TABLE,
                    new String[] {MessageColumns.STATUS},
                    MessageColumns.SMS_MESSAGE_URI + " = ?",
                    new String[] {smsUri}, null, null, null)) {
                assertTrue("no local row for " + smsUri, cursor.moveToFirst());
                return cursor.getInt(0);
            }
        });
    }

    private long lastSyncTime() {
        return BuglePrefs.getApplicationPrefs()
                .getLong(BuglePrefsKeys.LAST_SYNC_TIME, -1L);
    }

    private long lastFullSyncTime() {
        return BuglePrefs.getApplicationPrefs()
                .getLong(BuglePrefsKeys.LAST_FULL_SYNC_TIME, -1L);
    }
}
