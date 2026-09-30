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

import com.android.messaging.CharacterizationTestApplication;
import com.android.messaging.datamodel.SyncManager;
import com.android.messaging.util.BuglePrefs;
import com.android.messaging.util.BuglePrefsKeys;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * W1d characterization of the SyncManager state machine (the real instance owned by the real
 * DataModelImpl, DataModelImpl.java:78): batch window bookkeeping (isBatchDirty), the full-sync
 * throttle and the one-sync-at-a-time guard (shouldSync).
 *
 * <p>Static-state construction only: the full SyncMessagesAction service loop (background
 * worker + telephony cursor scan) is NOT started; that blocking point is recorded in the W1d
 * report.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = CharacterizationTestApplication.class)
public class SyncManagerCharacterizationTest extends PendingQueueSyncTestBase {

    /** shouldSync allows exactly one concurrent sync; complete() releases the single flight. */
    @Test
    public void shouldSyncAllowsOneFlightAtATime() {
        final SyncManager sm = syncManager();
        final long t1 = 1000L;

        assertFalse("fresh manager is not syncing (SyncManager.java:225-227)", sm.isSyncing());
        assertTrue("first incremental sync allowed (169-199)", sm.shouldSync(false, t1));
        assertTrue("start timestamp recorded as the in-progress marker (196)", sm.isSyncing());

        // Both incremental and full sync are refused while one is in flight (184-190).
        assertFalse("second incremental sync refused", sm.shouldSync(false, 2000L));
        assertFalse("full sync refused while in flight", sm.shouldSync(true, 2000L));

        sm.complete(); // 252-260
        assertFalse(sm.isSyncing());
        assertTrue("sync allowed again after complete()", sm.shouldSync(false, 3000L));
    }

    /** Full syncs are throttled through LAST_FULL_SYNC_TIME + 1 h; incremental syncs are not. */
    @Test
    public void fullSyncIsThrottledByLastFullSyncTimeButIncrementalIsNot() {
        final SyncManager sm = syncManager();
        final long hour = 60 * 60 * 1000L;

        // No LAST_FULL_SYNC_TIME recorded yet (default -1): the baseline is the requested start
        // timestamp itself, so the delay is 0 (delayUntilFullSync, SyncManager.java:206-220).
        assertEquals(0, sm.delayUntilFullSync(5000L));
        assertTrue(sm.shouldSync(true, 5000L));
        sm.complete();

        // Record a completed full sync at t=5000 (as processBackgroundResponse does,
        // SyncMessagesAction.java:451) and observe the 1 h backoff
        // (BugleGservicesKeys.SMS_FULL_SYNC_BACKOFF_TIME_MILLIS_DEFAULT).
        BuglePrefs.getApplicationPrefs().putLong(BuglePrefsKeys.LAST_FULL_SYNC_TIME, 5000L);

        assertEquals("delay = (lastFullSyncTime + 1h) - now (212-215)",
                hour, sm.delayUntilFullSync(5000L));
        assertEquals(1, sm.delayUntilFullSync(5000L + hour - 1));
        assertEquals("backoff elapsed -> immediate", 0, sm.delayUntilFullSync(5000L + hour));

        assertFalse("full sync inside the backoff window refused (173-182)",
                sm.shouldSync(true, 5000L + hour - 1));
        assertFalse("a throttled full sync did not even start the one-flight marker",
                sm.isSyncing());
        assertTrue("incremental sync ignores the full-sync throttle",
                sm.shouldSync(false, 5000L + hour - 1));
    }

    /**
     * The dirty flag only covers messages inserted inside the batch window [.., upperBound]:
     * no insert -> clean, insert at/below upper bound -> dirty above the lower bound, insert
     * past the upper bound -> ignored, lower bound is honored.
     */
    @Test
    public void isBatchDirtyTracksInsertsInsideTheBatchWindow() {
        final SyncManager sm = syncManager();
        final long upper = 10_000L;

        // Batch 1: clean batch (no onNewMessageInserted) -> not dirty (130: max is -1).
        sm.startSyncBatch(upper); // 115-119
        assertFalse(sm.isBatchDirty(0));

        // Batch 2: insert exactly at the upper bound counts as "in current sync window" (150).
        sm.startSyncBatch(upper);
        sm.onNewMessageInserted(upper);
        assertTrue("insert at upper bound dirties the batch", sm.isBatchDirty(upper - 5000));

        // Batch 3 SURPRISE: an insert BELOW the requested lower bound still dirties the batch,
        // because onNewMessageInserted clamps the marker to the upper bound
        // (line 152: mMaxRecentChangeTimestamp = Math.max(upperBound, timestamp)); any in-window
        // insert therefore makes max >= lowerBound for every sane window.
        sm.startSyncBatch(upper);
        sm.onNewMessageInserted(upper - 1000);
        assertTrue("in-window insert always dirties: marker clamped to upper bound (152)",
                sm.isBatchDirty(upper));

        // Batch 4 SURPRISE: an insert timestamped AFTER the upper bound is silently ignored
        // (150 requires timestamp <= upperBound); the current batch stays clean - such messages
        // are only caught by the "recents" re-check at the end of a sync
        // (SyncMessagesAction.java:456-469).
        sm.startSyncBatch(upper);
        sm.onNewMessageInserted(upper + 9999);
        assertFalse("insert past the upper bound does not dirty the current batch",
                sm.isBatchDirty(0));
    }

    /**
     * Batch bookkeeping is strictly single-shot: isBatchDirty consumes the batch (Assert on
     * second call) and a batch cannot be started twice without draining.
     */
    @Test
    public void batchStateIsSingleShotAndEnforcedByAsserts() {
        final SyncManager sm = syncManager();

        sm.startSyncBatch(10_000L);
        assertFalse("clean batch is not dirty; the call also drains it (130, 138-139)",
                sm.isBatchDirty(0));
        // 127: Assert.isTrue(mCurrentUpperBoundTimestamp >= 0) -> AssertionError.
        assertThrows("isBatchDirty without an open batch crashes (legacy Assert, 127)",
                AssertionError.class, () -> sm.isBatchDirty(0));

        sm.startSyncBatch(20_000L);
        // 116: Assert.isTrue(mCurrentUpperBoundTimestamp < 0) -> AssertionError.
        assertThrows("startSyncBatch while a batch is open crashes (legacy Assert, 116)",
                AssertionError.class, () -> sm.startSyncBatch(21_000L));
    }

    /** isSyncing(upperBoundTimestamp) matches the open batch and detects orphan batches. */
    @Test
    public void isSyncingByUpperBoundDetectsOrphanBatches() {
        final SyncManager sm = syncManager();
        sm.startSyncBatch(777L);

        // 234-237: used by SyncMessagesAction to detect batches orphaned from an older process.
        assertTrue("current batch upper bound matches", sm.isSyncing(777L));
        assertFalse("different upper bound -> orphan batch", sm.isSyncing(778L));

        sm.isBatchDirty(0); // drain to leave the manager idle for other tests' fresh managers
    }

    /** The "has first sync completed" flag mirrors LAST_SYNC_TIME in the application prefs. */
    @Test
    public void firstSyncCompletedFlagMirrorsLastSyncTimePref() {
        final SyncManager sm = syncManager();
        // 242-247: LAST_SYNC_TIME defaults to -1.
        assertFalse(sm.getHasFirstSyncCompleted());

        BuglePrefs.getApplicationPrefs().putLong(BuglePrefsKeys.LAST_SYNC_TIME, 12345L);
        assertTrue(sm.getHasFirstSyncCompleted());

        // 318-323: resetLastSyncTimestamps restores both defaults.
        SyncManager.resetLastSyncTimestamps();
        assertEquals(-1L, BuglePrefs.getApplicationPrefs()
                .getLong(BuglePrefsKeys.LAST_SYNC_TIME, 0L));
        assertEquals(-1L, BuglePrefs.getApplicationPrefs()
                .getLong(BuglePrefsKeys.LAST_FULL_SYNC_TIME, 0L));
        assertFalse(sm.getHasFirstSyncCompleted());
    }
}
