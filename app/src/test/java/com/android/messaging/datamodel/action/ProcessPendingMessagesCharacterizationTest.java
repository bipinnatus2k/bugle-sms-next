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

import android.app.AlarmManager;
import android.content.Context;
import android.os.SystemClock;

import com.android.messaging.CharacterizationTestApplication;
import com.android.messaging.Factory;
import com.android.messaging.datamodel.DatabaseHelper;
import com.android.messaging.datamodel.DatabaseHelper.MessageColumns;
import com.android.messaging.datamodel.DataModel;
import com.android.messaging.datamodel.data.MessageData;
import com.android.messaging.datamodel.data.ParticipantData;
import com.android.messaging.util.BuglePrefsKeys;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlarmManager;
import org.robolectric.shadows.ShadowContentResolver;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * W1d characterization of the pending (outgoing) message queue: the legacy
 * ProcessPendingMessagesAction core, observed as-is.
 *
 * <p>Locked behaviors under test (docs/tickets/phase-1.md, "待处理队列" row):
 * FIFO selection per selfId, resend window, exponential backoff of the retry alarm,
 * per-subscription retry counter, expiry -> FAILED.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = CharacterizationTestApplication.class)
public class ProcessPendingMessagesCharacterizationTest extends PendingQueueSyncTestBase {

    private static final int YET_TO_SEND = MessageData.BUGLE_STATUS_OUTGOING_YET_TO_SEND;
    private static final int SENDING = MessageData.BUGLE_STATUS_OUTGOING_SENDING;
    private static final int RESENDING = MessageData.BUGLE_STATUS_OUTGOING_RESENDING;
    private static final int AWAITING_RETRY = MessageData.BUGLE_STATUS_OUTGOING_AWAITING_RETRY;
    private static final int FAILED = MessageData.BUGLE_STATUS_OUTGOING_FAILED;

    /** Oldest candidate wins; nothing is mutated while it is selected. */
    @Test
    public void oldestInWindowCandidateIsSelectedFirstComeFirstServed() throws Exception {
        final long now = System.currentTimeMillis();
        final String self = seedActiveSelf(ParticipantData.DEFAULT_SELF_SUB_ID);
        seedConversation(1);
        final long oldest = seedMessage(1, self, YET_TO_SEND, now - 300000, now);
        final long middle = seedMessage(1, self, AWAITING_RETRY, now - 200000, now);
        final long newest = seedMessage(1, self, YET_TO_SEND, now - 100000, now);

        // findNextMessageToSend orders candidates by received_timestamp ASC and stops at the
        // first in-window one (ProcessPendingMessagesAction.java:319-330, 357-362).
        final String chosen = findNextMessageToSend(now, self);

        assertEquals("oldest pending message must be selected",
                Long.toString(oldest), chosen);
        // The selection path does not mutate any row (357-362 only read + break).
        assertEquals(YET_TO_SEND, statusOf(oldest));
        assertEquals(AWAITING_RETRY, statusOf(middle));
        assertEquals(YET_TO_SEND, statusOf(newest));
    }

    /** The pending queue is per selfId: an older message of another selfId never blocks. */
    @Test
    public void selectionIsIsolatedPerSelfId() throws Exception {
        final long now = System.currentTimeMillis();
        final String self1 = seedActiveSelf(ParticipantData.DEFAULT_SELF_SUB_ID);
        final String self2 = seedActiveSelf(5);
        seedConversation(1);
        seedConversation(2);
        final long newerOnSelf1 = seedMessage(1, self1, YET_TO_SEND, now - 100000, now);
        final long olderOnSelf2 = seedMessage(2, self2, YET_TO_SEND, now - 900000, now);

        // The candidate query filters on self_id = ? (ProcessPendingMessagesAction.java:319-327),
        // so each selfId sees only its own queue.
        assertEquals(Long.toString(newerOnSelf1), findNextMessageToSend(now, self1));
        assertEquals(Long.toString(olderOnSelf2), findNextMessageToSend(now, self2));
    }

    /**
     * An already-sending message serializes the queue: no second message is selected, and the
     * blocked candidate is left pending (not failed).
     */
    @Test
    public void inFlightMessageBlocksSendingAndLeavesCandidatePending() throws Exception {
        final long now = System.currentTimeMillis();
        final String self = seedActiveSelf(ParticipantData.DEFAULT_SELF_SUB_ID);
        seedConversation(1);
        final long inFlight = seedMessage(1, self, RESENDING, now - 200000, now);
        final long candidate = seedMessage(1, self, YET_TO_SEND, now - 100000, now);

        // sendingCnt counts status IN (SENDING, RESENDING) for this selfId
        // (ProcessPendingMessagesAction.java:309-316); with sendingCnt > 0 the loop breaks
        // WITHOUT selecting and without failing (357-362).
        assertNull("no second send while one is RESENDING", findNextMessageToSend(now, self));
        assertEquals("candidate must stay YET_TO_SEND, untouched", YET_TO_SEND, statusOf(candidate));

        // The blocking set is (SENDING, RESENDING) - same result when the in-flight row is
        // exactly BUGLE_STATUS_OUTGOING_SENDING.
        setRowStatus(inFlight, SENDING);
        assertNull("no second send while one is SENDING", findNextMessageToSend(now, self));
        assertEquals(YET_TO_SEND, statusOf(candidate));
    }

    /** Expired candidates are failed and skipped; scanning continues to the next candidate. */
    @Test
    public void expiredCandidateIsMarkedFailedAndScanContinues() throws Exception {
        final long now = System.currentTimeMillis();
        final String self = seedActiveSelf(ParticipantData.DEFAULT_SELF_SUB_ID);
        seedConversation(1);
        final long expired = seedMessage(1, self, AWAITING_RETRY,
                now - 2000000, now - RESEND_WINDOW_MS - 60000);
        final long fresh = seedMessage(1, self, YET_TO_SEND, now - 1000000, now);

        // Outside the 20 min resend window the row is updated to FAILED and the loop CONTINUES
        // to the next candidate (ProcessPendingMessagesAction.java:344-362).
        assertEquals(Long.toString(fresh), findNextMessageToSend(now, self));

        assertEquals("expired candidate must be marked FAILED in the db",
                FAILED, statusOf(expired));
        assertEquals("selected message itself is not mutated", YET_TO_SEND, statusOf(fresh));

        // The failure path notifies the UI (notifyMessagesChanged, line 355 -> MessagingContentProvider).
        boolean sawConversationNotification = false;
        final ShadowContentResolver shadowResolver = Shadows.shadowOf(
                rule.getApplicationContext().getContentResolver());
        for (final ShadowContentResolver.NotifiedUri notified : shadowResolver.getNotifiedUris()) {
            if (notified.uri.toString().contains("messages/conversation/1")) {
                sawConversationNotification = true;
            }
        }
        assertTrue("expected a messages-changed notification for the failed message's conversation",
                sawConversationNotification);
    }

    /**
     * The resend window is measured from retry_start_timestamp, not received_timestamp: a
     * message with the schema-default retry_start_timestamp=0 is instantly "expired" while a
     * much older received_timestamp with a fresh retry_start is still sendable.
     */
    @Test
    public void resendWindowIsMeasuredFromRetryStartTimestampOnly() throws Exception {
        final long now = System.currentTimeMillis();
        final String self = seedActiveSelf(ParticipantData.DEFAULT_SELF_SUB_ID);
        seedConversation(1);
        // Oldest by received (scanned first), received 30 min ago, but retry_start never set
        // (schema DEFAULT(0), DatabaseHelper.java:274): age = now - 0 >> 20 min => expired.
        final long neverRetried = seedMessage(1, self, YET_TO_SEND, now - 1800000, 0);
        // Received only 1 min ago and retry_start current: in window => selected.
        final long recentlyRetried = seedMessage(1, self, YET_TO_SEND, now - 60000, now);

        // getInResendWindow: (now - retry_start_timestamp) < 20 min
        // (MessageData.java:564-568 + BugleGservicesKeys.java:40), evaluated at line 350.
        assertEquals(Long.toString(recentlyRetried), findNextMessageToSend(now, self));

        assertEquals("a never-retried row with retry_start=0 is auto-failed: the window"
                        + " is measured from retry_start, not from the receipt",
                FAILED, statusOf(neverRetried));
    }

    /**
     * Y3 ADR-0002 UPDATE (was inactiveSelfParticipantFailsAllItsPendingMessages; ADR-0002
     * "Phase 3 确认" item 1, the queue-black-hole fix): a self whose participant has no sim slot
     * (including the bootstrap default participant, sim_slot_id DEFAULT(-1)) is NOT executed
     * any more. The selector stops without selecting and without failing
     * (ProcessPendingMessagesAction.findNextMessageToSend, "Y3" comment block): every pending
     * message for it stays YET_TO_SEND, left in the queue for SendQueueEngine whose readiness
     * judges by subscription validity (sub_id in the active subscription list) rather than the
     * slot column.
     */
    @Test
    public void inactiveSelfParticipantLeavesItsPendingMessagesQueuedUndispatched()
            throws Exception {
        final long now = System.currentTimeMillis();
        // Deliberately NOT activating: schema-default self participant stays sim_slot_id = -1
        // (DatabaseHelper.java:431-432) => isActiveSubscription() false
        // (ParticipantData.java:463-465).
        final String self = selfIdFor(ParticipantData.DEFAULT_SELF_SUB_ID);
        seedConversation(1);
        final long pending = seedMessage(1, self, YET_TO_SEND, now - 60000, now);

        // isActiveSubscription false => nothing is selected, nothing is failed
        // (old behavior 337-355 marked every candidate FAILED).
        assertNull("inactive self must not be selected for sending",
                findNextMessageToSend(now, self));
        assertEquals("pending message must stay queued (black-hole fix)",
                YET_TO_SEND, statusOf(pending));
    }

    /** The retry attempt counter lives in per-subscription prefs, isolated by subId. */
    @Test
    public void retryCounterIsStoredPerSubscriptionInBugleSubscriptionPrefs()
            throws Exception {
        // getNextRetry reads buglesub_<subId>, increments and writes back
        // (ProcessPendingMessagesAction.java:185-191 -> Factory.get().getSubscriptionPrefs).
        assertEquals(1, getNextRetry(5));
        assertEquals(2, getNextRetry(5));
        // A second subscription starts at its own 0 (per-subId BugleSubscriptionPrefs file
        // "buglesub_<subId>", BugleSubscriptionPrefs.java:37-40).
        assertEquals(1, getNextRetry(1));

        // setRetry overwrites only the addressed subscription (lines 180-183).
        setRetry(0, 5);
        assertEquals(0, Factory.get().getSubscriptionPrefs(5)
                .getInt(BuglePrefsKeys.PROCESS_PENDING_MESSAGES_RETRY_COUNT, -1));
        assertEquals("other subscription's counter is untouched", 1,
                Factory.get().getSubscriptionPrefs(1)
                        .getInt(BuglePrefsKeys.PROCESS_PENDING_MESSAGES_RETRY_COUNT, -1));

        // Ground truth: the counters really sit in the per-subscription preference files.
        final Context context = rule.getApplicationContext();
        assertEquals(0, context.getSharedPreferences("buglesub_5", Context.MODE_PRIVATE)
                .getInt(BuglePrefsKeys.PROCESS_PENDING_MESSAGES_RETRY_COUNT, -1));
        assertEquals(1, context.getSharedPreferences("buglesub_1", Context.MODE_PRIVATE)
                .getInt(BuglePrefsKeys.PROCESS_PENDING_MESSAGES_RETRY_COUNT, -1));
    }

    /**
     * Scheduling a retry bumps the per-sub counter and registers the exact-wakeup backoff alarm
     * with requestCode PENDING_INTENT_BASE_REQUEST_CODE(103) + subId.
     */
    @Test
    public void retrySchedulingIncrementsCounterAndSetsBackoffAlarmPerSubId() throws Exception {
        final long now = System.currentTimeMillis();
        final String self = seedActiveSelf(5);
        seedConversation(2);
        seedMessage(2, self, YET_TO_SEND, now - 1000, now);

        final AlarmManager alarmManager =
                (AlarmManager) rule.getApplicationContext().getSystemService(Context.ALARM_SERVICE);

        // First scheduling: retry attempt #1 -> INITIAL_MESSAGE_RESEND_DELAY_MS_DEFAULT = 5 s
        // (ProcessPendingMessagesAction.java:124, 149-158; BugleGservicesKeys.java:30).
        // Run on the worker thread: the getHavePendingMessages() leg touches the DB and
        // BugleDatabaseOperations.getExistingParticipant asserts isNotMainThread (line 873).
        long beforeElapsed = SystemClock.elapsedRealtime();
        scheduleOnWorker(5);
        long afterElapsed = SystemClock.elapsedRealtime();

        assertEquals("counter for subId 5 after first failure", 1, getNextRetryObserved(5));
        final ShadowAlarmManager.ScheduledAlarm first = singleScheduledAlarm(alarmManager);
        assertEquals("alarm is exact ELAPSED_REALTIME_WAKEUP (line 164)",
                AlarmManager.ELAPSED_REALTIME_WAKEUP, first.getType());
        assertEquals("requestCode = 103 + subId, unique per subscription (lines 53-54, 163)",
                103 + 5, Shadows.shadowOf(first.operation).getRequestCode());
        assertTrue("trigger = elapsedRealtime + 5s (line 165)",
                first.getTriggerAtMs() >= beforeElapsed + 5000
                        && first.getTriggerAtMs() <= afterElapsed + 5000);
        assertEquals("alarm intent re-enters ActionServiceImpl as OP_START_ACTION(200)",
                200, Shadows.shadowOf(first.operation).getSavedIntent()
                        .getIntExtra("op", -1));

        // Second scheduling: exponential backoff doubles to 10 s (do-while at 153-158).
        beforeElapsed = SystemClock.elapsedRealtime();
        scheduleOnWorker(5);
        afterElapsed = SystemClock.elapsedRealtime();

        assertEquals(2, getNextRetryObserved(5));
        final ShadowAlarmManager.ScheduledAlarm second = singleScheduledAlarm(alarmManager);
        assertTrue("retry #2 backs off 10 s",
                second.getTriggerAtMs() >= beforeElapsed + 10000
                        && second.getTriggerAtMs() <= afterElapsed + 10000);
    }

    /**
     * When nothing is pending any more, scheduling clears the retry counter and no alarm
     * remains registered (the entry unregister() cancels the pending alarm).
     */
    @Test
    public void drainedQueueResetsRetryCounterAndClearsAlarm() throws Exception {
        final long now = System.currentTimeMillis();
        final String self = seedActiveSelf(5);
        seedConversation(2);
        final long pending = seedMessage(2, self, YET_TO_SEND, now - 1000, now);

        final AlarmManager alarmManager =
                (AlarmManager) rule.getApplicationContext().getSystemService(Context.ALARM_SERVICE);
        scheduleOnWorker(5);
        assertEquals(1, getNextRetryObserved(5));
        assertNotNull(singleScheduledAlarm(alarmManager));

        // Drain the queue behind the legacy code's back (plain row update).
        setRowStatus(pending, MessageData.BUGLE_STATUS_OUTGOING_COMPLETE);

        // Now the "no more pending messages" branch runs: setRetry(0, subId) (line 132) and the
        // unregister() at the method entry (line 79 -> schedule(Long.MAX_VALUE) -> mgr.cancel,
        // lines 166-178 + PendingActionReceiver.scheduleAlarm 163-168) removed the alarm.
        scheduleOnWorker(5);
        assertEquals("counter reset to 0 when queue drained", 0, getNextRetryObserved(5));
        assertTrue("no retry alarm left registered",
                Shadows.shadowOf(alarmManager).getScheduledAlarms().isEmpty());
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Runs the public scheduling entry on the worker thread: its getHavePendingMessages() leg
     * reads the DB through BugleDatabaseOperations.getExistingParticipant, which asserts
     * isNotMainThread (BugleDatabaseOperations.java:873).
     */
    private void scheduleOnWorker(final int subId) throws Exception {
        rule.runOffMainThread(() -> {
            ProcessPendingMessagesAction.scheduleProcessPendingMessagesAction(
                    true /* failed */, pendingActionWithSubId(subId));
            return null;
        });
    }

    private int getNextRetryObserved(final int subId) throws Exception {
        return rule.getFactory().getSubscriptionPrefs(subId)
                .getInt(BuglePrefsKeys.PROCESS_PENDING_MESSAGES_RETRY_COUNT, -1);
    }

    private ShadowAlarmManager.ScheduledAlarm singleScheduledAlarm(final AlarmManager alarmManager) {
        final List<ShadowAlarmManager.ScheduledAlarm> alarms =
                Shadows.shadowOf(alarmManager).getScheduledAlarms();
        assertEquals("exactly one retry alarm expected, got " + alarms.size(), 1, alarms.size());
        return alarms.get(0);
    }

    private void setRowStatus(final long messageId, final int status) throws Exception {
        rule.runOffMainThread(() -> {
            final android.content.ContentValues values = new android.content.ContentValues();
            values.put(MessageColumns.STATUS, status);
            DataModel.get().getDatabase().update(DatabaseHelper.MESSAGES_TABLE, values,
                    MessageColumns._ID + " = ?",
                    new String[] { Long.toString(messageId) });
            return null;
        });
    }
}
