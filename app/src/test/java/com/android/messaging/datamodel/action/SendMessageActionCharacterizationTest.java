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

import android.app.PendingIntent;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;
import android.provider.Telephony;
import android.telephony.SmsManager;

import com.android.messaging.CharacterizationTestApplication;
import com.android.messaging.CharacterizationTestRule;
import com.android.messaging.datamodel.DataModel;
import com.android.messaging.datamodel.DatabaseHelper;
import com.android.messaging.datamodel.DatabaseHelper.MessageColumns;
import com.android.messaging.datamodel.DatabaseWrapper;
import com.android.messaging.datamodel.data.MessageData;
import com.android.messaging.datamodel.data.ParticipantData;
import com.android.messaging.receiver.SendStatusReceiver;
import com.android.messaging.sms.MmsConfig;
import com.android.messaging.sms.MmsUtils;
import com.android.messaging.sms.SmsSender;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowSmsManager;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * W1b characterization of the send chain past insertion: SendMessageAction.queueForSendInBackground
 * (SendMessageAction.java:60-179) + doBackgroundWork (lines 195-268) + the sent-receipt semantics
 * of ProcessSentMessageAction (ProcessSentMessageAction.java:102-289) as they actually behave in
 * this environment. src/** untouched: same-package direct invocation on the rule worker thread.
 *
 * <p>Environment-fidelity note: the platform receipt comes back through
 * SendStatusReceiver -> SmsSender.setResult (SmsSender.java:140-168) in production. Here the
 * shadow SmsManager never fires PendingIntents, so each test delivers the receipt through the
 * public {@link SmsSender#setResult} while doBackgroundWork blocks in its 5-minute wait
 * (SmsSender.sendMessage lines 222-238, SMS_SEND_TIMEOUT_IN_MILLIS_DEFAULT = 5 min). The DB
 * outcome of the receipt is produced by invoking the package-private terminal logic
 * {@link ProcessSentMessageAction#processResult} directly (processMessageSentFastFailed ->
 * ActionService -> executeAction -> processResult, ProcessSentMessageAction.java:102-117/188-193);
 * Robolectric enqueues but never runs the ActionService job, so the dispatch hop is the only
 * skipped step and is called out at each use.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = CharacterizationTestApplication.class)
public class SendMessageActionCharacterizationTest {
    private static final long THREAD_ID = 42L;
    private static final String RECIPIENT = "5550001";
    private static final String TEXT = "please send me";

    /** Observed (private, stable) SendMessageAction bundle keys, SendMessageAction.java:70-78. */
    private static final String KEY_MESSAGE_ID = "message_id";
    private static final String KEY_RECIPIENT = "recipient";
    private static final String KEY_SUB_ID = "sub_id";
    private static final String KEY_SMS_SERVICE_CENTER = "sms_service_center";

    /** Observed (private, stable) ProcessSentMessageAction bundle keys, lines 58-78. */
    private static final String KEY_SMS = "is_sms";
    private static final String KEY_SENT_BY_PLATFORM = "sent_by_platform";
    private static final String KEY_MESSAGE_URI = "message_uri";
    private static final String KEY_UPDATED_MESSAGE_URI = "updated_message_uri";
    private static final String KEY_STATUS = "status";
    private static final String KEY_RAW_STATUS = "raw_status";

    @Rule
    public final CharacterizationTestRule rule = new CharacterizationTestRule();

    private interface DbWork<T> {
        T run(final DatabaseWrapper db) throws Exception;
    }

    private <T> T onDb(final DbWork<T> work) throws Exception {
        return rule.runOffMainThread(() -> work.run(DataModel.get().getDatabase()));
    }

    /** Minimal Action accepted as the "processing action" by queueForSendInBackground (line 61). */
    private static final class NoopProcessingAction extends Action implements Parcelable {
        NoopProcessingAction() {
            super("w1b:noop-processing");
        }

        @Override
        public void writeToParcel(final Parcel parcel, final int flags) {
            writeActionToParcel(parcel, flags);
        }

        public static final Parcelable.Creator<NoopProcessingAction> CREATOR =
                new Parcelable.Creator<>() {
                    @Override
                    public NoopProcessingAction createFromParcel(final Parcel in) {
                        return new NoopProcessingAction();
                    }

                    @Override
                    public NoopProcessingAction[] newArray(final int size) {
                        return new NoopProcessingAction[size];
                    }
                };
    }

    /** BackgroundWorker stand-in capturing actions handed over by sendBackgroundActions. */
    private static final class CapturingWorker extends BackgroundWorker {
        final List<Action> queuedActions = new ArrayList<>();

        @Override
        public void queueBackgroundWork(final List<Action> backgroundActions) {
            queuedActions.addAll(backgroundActions);
        }
    }

    /** One produced legacy send chain state: the YET_TO_SEND row left by InsertNewMessageAction. */
    private static final class Seed {
        String messageId;
        String messageUri; // telephony content://sms/N synthesized by ShadowContentResolver
        String conversationId;
        int subId;
    }

    /**
     * Runs the real InsertNewMessageAction (SMS, single recipient) to produce a natural
     * YET_TO_SEND row, then reads back what the send stage needs. The app holds no SMS role and
     * the default self sits on an active SIM slot, so the insert's embedded pending pass neither
     * queues a send nor fast-fails the row (the two opposite behaviors are locked in by
     * InsertNewMessageActionCharacterizationTest).
     */
    private Seed seedYetToSendMessage() throws Exception {
        final Seed seed = new Seed();
        SendChainTestSupport.resetParticipantIdCaches();
        SendChainTestSupport.setAppHoldsSmsRole(rule.getApplicationContext(), false);
        rule.runOffMainThread(() -> {
            final DatabaseWrapper db = DataModel.get().getDatabase();
            SendChainTestSupport.activateDefaultSelf(db);
            final String conversationId = SendChainTestSupport.createConversation(
                    db, THREAD_ID, RECIPIENT);
            final String selfId = SendChainTestSupport.defaultSelfId(db);
            final MessageData draft =
                    MessageData.createDraftSmsMessage(conversationId, selfId, TEXT);
            final MessageData returned =
                    (MessageData) SendChainTestSupport.parcelInsertAction(draft).executeAction();
            // Single-recipient insert: the caller's draft object is untouched (no id assigned),
            // so the produced row is read back via its conversation.
            final Map<String, Object> row = SendChainTestSupport.queryFirst(db,
                    DatabaseHelper.MESSAGES_TABLE,
                    MessageColumns.CONVERSATION_ID + "=?",
                    new String[] { conversationId },
                    new String[] { MessageColumns._ID, MessageColumns.SMS_MESSAGE_URI,
                            MessageColumns.STATUS, MessageColumns.SELF_PARTICIPANT_ID });
            seed.messageId = SendChainTestSupport.stringValue(row, MessageColumns._ID);
            seed.messageUri = SendChainTestSupport.stringValue(row, MessageColumns.SMS_MESSAGE_URI);
            seed.conversationId = conversationId;
            final Map<String, Object> self = SendChainTestSupport.queryFirst(db,
                    DatabaseHelper.PARTICIPANTS_TABLE,
                    DatabaseHelper.ParticipantColumns._ID + "=?",
                    new String[] { SendChainTestSupport.stringValue(row,
                            MessageColumns.SELF_PARTICIPANT_ID) },
                    new String[] { DatabaseHelper.ParticipantColumns.SUB_ID });
            seed.subId = (int) SendChainTestSupport.longValue(self,
                    DatabaseHelper.ParticipantColumns.SUB_ID);
            assertEquals(MessageData.BUGLE_STATUS_OUTGOING_YET_TO_SEND,
                    SendChainTestSupport.longValue(row, MessageColumns.STATUS));
            return null;
        });
        return seed;
    }

    private void clearShadowSmsRecords(final int subId) {
        final ShadowSmsManager shadow = Shadows.shadowOf(
                SendChainTestSupport.productionSmsManager(subId));
        shadow.clearLastSentTextMessageParams();
        shadow.clearLastSentMultipartTextMessageParams();
    }

    /**
     * Delivers a sent receipt through the public production entry point once the shadow SmsManager
     * has recorded the send (SmsSender.put of the pending map happens BEFORE sendInternal,
     * SmsSender.java:217, so observing the send implies the map is populated; the
     * hasPending() re-check at SmsSender.java:230 makes the delivery race-free).
     */
    /**
     * Runs {@code sendAction.doBackgroundWork()} on a dedicated thread (a plain thread passes the
     * legacy Assert.isNotMainThread guards just like the characterization worker) and delivers the
     * sent receipt through the public production entry point
     * {@link SmsSender#setResult} as soon as THIS test's pending entry shows up in
     * SmsSender.sPendingMessageMap (registered at SmsSender.java:217, before the platform send).
     * Polling happens on the test thread with the real wall clock - Robolectric shadows
     * SystemClock, so its sleep/elapsedRealtime cannot be used for wall-clock deadlines. Returns
     * true when the receipt was delivered; the worker is joined with a bounded timeout so a
     * broken delivery fails the test in seconds instead of hanging through the legacy 5-minute
     * SMS send timeout (SMS_SEND_TIMEOUT_IN_MILLIS_DEFAULT).
     */
    private boolean runSendAndDeliverReceipt(final SendMessageAction sendAction,
            final Uri messageUri, final int resultCode, final int subId) throws Exception {
        final java.util.concurrent.atomic.AtomicBoolean delivered =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        final Exception[] workerError = new Exception[1];
        final Thread sendWorker = new Thread(() -> {
            try {
                sendAction.doBackgroundWork();
            } catch (final Exception e) {
                workerError[0] = e;
            }
        }, "w1b-send-worker");
        sendWorker.setDaemon(true);
        sendWorker.start();
        try {
            final long deadline = System.nanoTime() + 20_000_000_000L;
            while (System.nanoTime() < deadline) {
                if (SendChainTestSupport.sendPendingFor(messageUri)) {
                    // partId 0 == single-part convention, sendInternal SmsSender.java:257.
                    SmsSender.setResult(messageUri, resultCode,
                            SendStatusReceiver.NO_ERROR_CODE, 0, subId);
                    delivered.set(true);
                    break;
                }
                Thread.sleep(20);
            }
        } finally {
            sendWorker.join(30_000);
        }
        if (workerError[0] != null) {
            throw workerError[0];
        }
        assertTrue("receipt was never delivered (pending entry not observed)", delivered.get());
        return delivered.get();
    }

    /**
     * queueForSendInBackground on a YET_TO_SEND row: status -> SENDING (in DB + telephony update
     * to MESSAGE_TYPE_SENT), the SendMessageAction is handed to the background worker with fully
     * resolved parameters, and doBackgroundWork then calls the platform
     * sendMultipartTextMessage with one part for a short text (default carrier config sends
     * multipart SMS as one call - MmsConfig fallback,
     * CONFIG_SEND_MULTIPART_SMS_AS_SEPARATE_MESSAGES_DEFAULT = false).
     */
    @Test
    public void queueForSendMovesYetToSendToSendingThenPlatformSendIsRecorded() throws Exception {
        final Seed seed = seedYetToSendMessage();
        final SmsManager platformSmsManager = SendChainTestSupport.productionSmsManager(seed.subId);
        clearShadowSmsRecords(seed.subId);
        final int updatesBefore =
                Shadows.shadowOf(rule.getApplicationContext().getContentResolver())
                        .getUpdateStatements().size();

        // Phase 1: queue (what ProcessPendingMessagesAction.queueActions triggers,
        // ProcessPendingMessagesAction.java:256).
        final CapturingWorker worker = new CapturingWorker();
        final boolean queued = rule.runOffMainThread(() -> {
            final NoopProcessingAction processing = new NoopProcessingAction();
            final boolean result =
                    SendMessageAction.queueForSendInBackground(seed.messageId, processing);
            // requestBackgroundWork(this) was called inside queueAction (SendMessageAction.java:156)
            // only if the queueing succeeded.
            assertTrue(processing.hasBackgroundActions() == result);
            processing.sendBackgroundActions(worker);
            return result;
        });
        assertTrue("expected the message to be queued for sending", queued);
        assertEquals(1, worker.queuedActions.size());
        final SendMessageAction sendAction = (SendMessageAction) worker.queuedActions.get(0);

        // DB: YET_TO_SEND -> SENDING. queueAction line 122 markMessageSending
        // (receivedTimestamp == retryStartTimestamp -> initial send) + line 131
        // updateMessageAndStatus -> local update (lines 389-418).
        final int statusAfterQueue = onDb(db -> {
            final Map<String, Object> row = SendChainTestSupport.queryFirst(db,
                    DatabaseHelper.MESSAGES_TABLE,
                    MessageColumns._ID + "=?",
                    new String[] { seed.messageId },
                    new String[] { MessageColumns.STATUS });
            return (int) SendChainTestSupport.longValue(row, MessageColumns.STATUS);
        });
        assertEquals(MessageData.BUGLE_STATUS_OUTGOING_SENDING, statusAfterQueue);

        // Telephony: first-telephony-then-bugle (updateMessageAndStatus lines 359-377 then
        // 388-418): type MESSAGE_TYPE_SENT + fresh DATE written to the stored message uri
        // (MmsUtils.updateSmsMessageSendingStatus, MmsUtils.java:874-894).
        final ShadowContentResolver shadowResolver =
                Shadows.shadowOf(rule.getApplicationContext().getContentResolver());
        assertEquals(updatesBefore + 1, shadowResolver.getUpdateStatements().size());
        final ShadowContentResolver.UpdateStatement update =
                shadowResolver.getUpdateStatements().get(updatesBefore);
        assertEquals(Uri.parse(seed.messageUri), update.getUri());
        assertEquals(Telephony.Sms.MESSAGE_TYPE_SENT,
                ((Number) update.getContentValues().get(Telephony.Sms.TYPE)).intValue());

        // The action carries everything doBackgroundWork needs (queueAction lines 139-154):
        assertEquals(RECIPIENT, sendAction.actionParameters.getString(KEY_RECIPIENT));
        assertEquals(seed.subId, sendAction.actionParameters.getInt(KEY_SUB_ID));
        assertEquals(Uri.parse(seed.messageUri),
                sendAction.actionParameters.getParcelable(KEY_MESSAGE_URI, Uri.class));
        // getSmsServiceCenterForConversation returns null for a conversation with no service
        // center column (BugleDatabaseOperations.java:854-869) and the value is propagated.
        assertNull(sendAction.actionParameters.getString(KEY_SMS_SERVICE_CENTER));
        assertNotNull(sendAction.actionParameters.getString(KEY_MESSAGE_ID));

        // Phase 2: platform send. doBackgroundWork (lines 195-268) -> MmsUtils.sendSmsMessage
        // (MmsUtils.java:2121-2159) -> SmsSender.sendMessage -> sendInternal: shadow records the
        // call, then the watcher delivers Activity.RESULT_OK so the 5-minute wait ends.
        runSendAndDeliverReceipt(sendAction, Uri.parse(seed.messageUri),
                android.app.Activity.RESULT_OK, seed.subId);

        final ShadowSmsManager shadowSms = Shadows.shadowOf(platformSmsManager);
        final ShadowSmsManager.TextMultipartParams params =
                shadowSms.getLastSentMultipartTextMessageParams();
        assertNotNull("expected sendMultipartTextMessage to be recorded", params);
        // Default carrier config: multipart NOT split into separate messages
        // (SmsSender.sendInternal lines 278-290 branches on
        // MmsConfig.getSendMultipartSmsAsSeparateMessages(); fallback default false).
        assertEquals(1, params.getParts().size());
        assertEquals(TEXT, params.getParts().get(0));
        // Destination is the separator-stripped recipient (SmsSender.sendMessage line 204).
        assertEquals(RECIPIENT, params.getDestinationAddress());
        assertNull(params.getScAddress()); // sms service center was null
        // One immutable sent PendingIntent per part (sendInternal lines 270-275), targeting
        // SendStatusReceiver with the message uri as intent data plus part/sub extras
        // (getSendStatusIntent, SmsSender.java:296-303) - the exact wiring SendStatusReceiver
        // needs to route receipts back into SmsSender.setResult.
        final List<PendingIntent> sentIntents = params.getSentIntents();
        assertEquals(1, sentIntents.size());
        assertNotNull(sentIntents.get(0));
        final org.robolectric.shadows.ShadowPendingIntent sentIntentShadow =
                Shadows.shadowOf(sentIntents.get(0));
        assertTrue(sentIntentShadow.isImmutable());
        assertTrue(sentIntentShadow.isBroadcastIntent());
        assertEquals(Uri.parse(seed.messageUri), sentIntentShadow.getSavedIntent().getData());
        assertEquals(0, sentIntentShadow.getSavedIntent().getIntExtra(
                SendStatusReceiver.EXTRA_PART_ID, -1));
        assertEquals(seed.subId, sentIntentShadow.getSavedIntent().getIntExtra(
                SendStatusReceiver.EXTRA_SUB_ID, -1));
        // Delivery reports are off by default (delivery_reports_pref_default=false ->
        // MmsUtils.isDeliveryReportRequired false -> sendInternal lines 258-269 add null).
        assertNull(params.getDeliveryIntents().get(0));

        // Environment reality: the fast-fail dispatch (processMessageSentFastFailed line 265-266)
        // goes through ActionService, which Robolectric enqueues but never runs, so the DB row is
        // STILL SENDING right after doBackgroundWork returns.
        final int statusAfterSend = onDb(db -> {
            final Map<String, Object> row = SendChainTestSupport.queryFirst(db,
                    DatabaseHelper.MESSAGES_TABLE,
                    MessageColumns._ID + "=?",
                    new String[] { seed.messageId },
                    new String[] { MessageColumns.STATUS });
            return (int) SendChainTestSupport.longValue(row, MessageColumns.STATUS);
        });
        assertEquals(MessageData.BUGLE_STATUS_OUTGOING_SENDING, statusAfterSend);
    }

    /**
     * The OK-receipt outcome: OUTGOING_COMPLETE, seen untouched, second telephony update still
     * MESSAGE_TYPE_SENT, and the pending-processor alarm cancelled (chain finished, nothing
     * pending). The receipt is executed via direct processResult - see class doc.
     */
    @Test
    public void sentReceiptMarksMessageComplete() throws Exception {
        final Seed seed = runSendChainWithReceipt(android.app.Activity.RESULT_OK);

        // processResult success branch (ProcessSentMessageAction.java:239-241
        // markMessageSent -> BUGLE_STATUS_OUTGOING_COMPLETE) persisted through
        // SendMessageAction.updateMessageAndStatus (lines 271, 389-418).
        final Map<String, Object> row = onDb(db -> SendChainTestSupport.queryFirst(db,
                DatabaseHelper.MESSAGES_TABLE,
                MessageColumns._ID + "=?",
                new String[] { seed.messageId },
                new String[] { MessageColumns.STATUS, MessageColumns.SEEN,
                        MessageColumns.READ, MessageColumns.RAW_TELEPHONY_STATUS }));
        assertEquals((long) MessageData.BUGLE_STATUS_OUTGOING_COMPLETE,
                SendChainTestSupport.longValue(row, MessageColumns.STATUS));
        // failed=false -> clearSeen=false (updateMessageAndStatus line 271/316-317): the user has
        // "seen" the success, no error notification row.
        assertEquals(1, SendChainTestSupport.longValue(row, MessageColumns.SEEN));
        assertEquals(1, SendChainTestSupport.longValue(row, MessageColumns.READ));
        assertEquals((long) MessageData.RAW_TELEPHONY_STATUS_UNDEFINED,
                SendChainTestSupport.longValue(row, MessageColumns.RAW_TELEPHONY_STATUS));

        // Telephony history: queue update (TYPE_SENT) + receipt update (still TYPE_SENT,
        // success branch SendMessageAction.updateMessageAndStatus lines 334-336).
        final List<ShadowContentResolver.UpdateStatement> updates =
                Shadows.shadowOf(rule.getApplicationContext().getContentResolver())
                        .getUpdateStatements();
        assertEquals(2, updates.size());
        for (final ShadowContentResolver.UpdateStatement update : updates) {
            assertEquals(Uri.parse(seed.messageUri), update.getUri());
            assertEquals(Telephony.Sms.MESSAGE_TYPE_SENT,
                    ((Number) update.getContentValues().get(Telephony.Sms.TYPE)).intValue());
        }

        // Chain finished: scheduleProcessPendingMessagesAction with failed=false and nothing
        // pending -> unregister cancelled the insert-phase alarm and no new one is armed
        // (ProcessPendingMessagesAction.java:105-134 else branch, line 132 setRetry(0)).
        assertEquals(0, Shadows.shadowOf(rule.getApplicationContext()
                .getSystemService(android.app.AlarmManager.class)).getScheduledAlarms().size());
    }

    /**
     * The permanent-failure receipt (radio off): OUTGOING_FAILED, seen reset so the error row is
     * eligible for the failure notification, telephony flipped to MESSAGE_TYPE_FAILED.
     */
    @Test
    public void radioOffReceiptMarksMessageFailedAndClearsSeen() throws Exception {
        final Seed seed = runSendChainWithReceipt(SmsManager.RESULT_ERROR_RADIO_OFF);

        // processResult: MANUAL_RETRY matches neither SUCCEEDED (line 239) nor AUTO_RETRY
        // (line 242) -> else branch lines 247-252: markMessageFailed + rawStatus + seen=false.
        // Recipient is not an emergency number -> no FAILED_EMERGENCY override (lines 254-268).
        final Map<String, Object> row = onDb(db -> SendChainTestSupport.queryFirst(db,
                DatabaseHelper.MESSAGES_TABLE,
                MessageColumns._ID + "=?",
                new String[] { seed.messageId },
                new String[] { MessageColumns.STATUS, MessageColumns.SEEN,
                        MessageColumns.READ }));
        assertEquals((long) MessageData.BUGLE_STATUS_OUTGOING_FAILED,
                SendChainTestSupport.longValue(row, MessageColumns.STATUS));
        assertEquals(0, SendChainTestSupport.longValue(row, MessageColumns.SEEN));
        assertEquals(1, SendChainTestSupport.longValue(row, MessageColumns.READ));

        // Telephony: FAILED messages update to MESSAGE_TYPE_FAILED
        // (updateMessageAndStatus switch lines 349-353 -> MmsUtils lines 874-894).
        final List<ShadowContentResolver.UpdateStatement> updates =
                Shadows.shadowOf(rule.getApplicationContext().getContentResolver())
                        .getUpdateStatements();
        assertEquals(2, updates.size());
        final ShadowContentResolver.UpdateStatement receiptUpdate = updates.get(1);
        assertEquals(Uri.parse(seed.messageUri), receiptUpdate.getUri());
        assertEquals(Telephony.Sms.MESSAGE_TYPE_FAILED,
                ((Number) receiptUpdate.getContentValues().get(Telephony.Sms.TYPE)).intValue());
    }

    /**
     * The temporary-failure receipt (no service): inside the 20-minute resend window the message
     * becomes AWAITING_RETRY with rawStatus preserved (auto-retry branch).
     */
    @Test
    public void noServiceReceiptWithinWindowMarksMessageAwaitingRetry() throws Exception {
        final Seed seed = runSendChainWithReceipt(SmsManager.RESULT_ERROR_NO_SERVICE);

        // processResult: status == MMS_REQUEST_AUTO_RETRY (SmsSender failure level TEMPORARY ->
        // MmsUtils.java:2143-2145) and the message is inside the resend window
        // (getInResendWindow, MessageData.java:564-568; retryStart was just set) ->
        // markMessageNotSent -> BUGLE_STATUS_OUTGOING_AWAITING_RETRY with rawStatus
        // (ProcessSentMessageAction.java:242-246).
        final Map<String, Object> row = onDb(db -> SendChainTestSupport.queryFirst(db,
                DatabaseHelper.MESSAGES_TABLE,
                MessageColumns._ID + "=?",
                new String[] { seed.messageId },
                new String[] { MessageColumns.STATUS, MessageColumns.SEEN }));
        assertEquals((long) MessageData.BUGLE_STATUS_OUTGOING_AWAITING_RETRY,
                SendChainTestSupport.longValue(row, MessageColumns.STATUS));
        // failed=false -> seen untouched (updateMessageAndStatus line 271 -> clearSeen=false).
        assertEquals(1, SendChainTestSupport.longValue(row, MessageColumns.SEEN));
    }

    /**
     * Fast-fail at queue time: a message that is not YET_TO_SEND/AWAITING_RETRY
     * (canSendMessage()==false, MessageData.java:627-631) is a complete no-op: no state change,
     * no telephony write, nothing handed to the background worker, no platform send.
     */
    @Test
    public void cannotSendMessageLeavesEverythingUntouched() throws Exception {
        final Seed seed = seedYetToSendMessage();
        // Move the row to SENDING to simulate a message that is already being processed.
        rule.runOffMainThread(() -> {
            final DatabaseWrapper db = DataModel.get().getDatabase();
            final ContentValues values = new ContentValues();
            values.put(MessageColumns.STATUS, MessageData.BUGLE_STATUS_OUTGOING_SENDING);
            db.update(DatabaseHelper.MESSAGES_TABLE, values,
                    MessageColumns._ID + "=?", new String[] { seed.messageId });
            return null;
        });
        clearShadowSmsRecords(seed.subId);
        final ShadowContentResolver shadowResolver =
                Shadows.shadowOf(rule.getApplicationContext().getContentResolver());
        // Baselines include the SEEDING traffic (the insert step's one telephony Sms insert);
        // the failed queue attempt must add NOTHING on top of it.
        final int updatesBefore = shadowResolver.getUpdateStatements().size();
        final int insertsBefore = shadowResolver.getInsertStatements().size();

        final CapturingWorker worker = new CapturingWorker();
        final boolean queued = rule.runOffMainThread(() -> {
            final NoopProcessingAction processing = new NoopProcessingAction();
            final boolean result =
                    SendMessageAction.queueForSendInBackground(seed.messageId, processing);
            processing.sendBackgroundActions(worker);
            return result;
        });

        // queueAction line 105: canSendMessage()==false -> falls through to return false
        // (line 178) with zero side effects.
        assertFalse(queued);
        assertTrue(worker.queuedActions.isEmpty());
        assertEquals(updatesBefore, shadowResolver.getUpdateStatements().size());
        assertEquals(insertsBefore, shadowResolver.getInsertStatements().size());
        final int status = onDb(db -> {
            final Map<String, Object> row = SendChainTestSupport.queryFirst(db,
                    DatabaseHelper.MESSAGES_TABLE,
                    MessageColumns._ID + "=?",
                    new String[] { seed.messageId },
                    new String[] { MessageColumns.STATUS });
            return (int) SendChainTestSupport.longValue(row, MessageColumns.STATUS);
        });
        assertEquals(MessageData.BUGLE_STATUS_OUTGOING_SENDING, status);
        assertNull(Shadows.shadowOf(SendChainTestSupport.productionSmsManager(seed.subId))
                .getLastSentMultipartTextMessageParams());
        assertNull(Shadows.shadowOf(SendChainTestSupport.productionSmsManager(seed.subId))
                .getLastSentTextMessageParams());
    }

    /**
     * Carrier-configured split sending: with sendMultipartSmsAsSeparateMessages=true the same
     * 2-part message is delivered as TWO independent sendTextMessage calls instead of one
     * sendMultipartTextMessage (SmsSender.sendInternal lines 278-290). The config is fed through
     * MmsConfig's per-subId map via reflection (test-source-only; restored afterwards) because the
     * fallback config bundle is not injectable without touching src.
     */
    @Test
    public void carrierConfigSeparateMessagesSplitsPlatformCalls() throws Exception {
        final Object restoredMap = injectSeparateMultipartConfig();
        try {
            final Seed seed = seedYetToSendMessage();
            // 200 chars -> divideMessage (real framework SmsMessage.fragmentText) yields 2 parts.
            final StringBuilder longText = new StringBuilder();
            for (int i = 0; i < 200; i++) {
                longText.append('x');
            }
            rewriteMessageText(seed.messageId, longText.toString());
            clearShadowSmsRecords(seed.subId);

            final CapturingWorker worker = new CapturingWorker();
            rule.runOffMainThread(() -> {
                final NoopProcessingAction processing = new NoopProcessingAction();
                assertTrue(SendMessageAction.queueForSendInBackground(seed.messageId, processing));
                processing.sendBackgroundActions(worker);
                return null;
            });
            final SendMessageAction sendAction = (SendMessageAction) worker.queuedActions.get(0);

            runSendAndDeliverReceipt(sendAction, Uri.parse(seed.messageUri),
                    android.app.Activity.RESULT_OK, seed.subId);

            // Receipt outcome - direct processResult (same substitution as
            // runSendChainWithReceipt): the OK receipt maps to MMS_REQUEST_SUCCEEDED
            // (MmsUtils.java:2140-2141).
            rule.runOffMainThread(() -> {
                final NoopProcessingAction processing = new NoopProcessingAction();
                ProcessSentMessageAction.processResult(
                        seed.messageId,
                        null /* updatedMessageUri */,
                        MmsUtils.MMS_REQUEST_SUCCEEDED,
                        MessageData.RAW_TELEPHONY_STATUS_UNDEFINED,
                        true /* isSms */,
                        processing,
                        seed.subId,
                        MessageData.UNKNOWN_RESULT_CODE,
                        0 /* httpStatusCode */);
                return null;
            });

            // The separate-messages branch (sendInternal lines 280-286): one sendTextMessage per
            // part, each with its own sent intent.
            final ShadowSmsManager shadowSms = Shadows.shadowOf(
                    SendChainTestSupport.productionSmsManager(seed.subId));
            final ShadowSmsManager.TextSmsParams params =
                    shadowSms.getLastSentTextMessageParams();
            assertNotNull("expected the last sendTextMessage call", params);
            assertEquals(RECIPIENT, params.getDestinationAddress());
            assertNull(shadowSms.getLastSentMultipartTextMessageParams());
            // The receipt delivery resolved the 2-part SendResult either way (SmsSender.java:216
            // SendResult(messages.size())), so the chain still completes.
            final Map<String, Object> row = onDb(db -> SendChainTestSupport.queryFirst(db,
                    DatabaseHelper.MESSAGES_TABLE,
                    MessageColumns._ID + "=?",
                    new String[] { seed.messageId },
                    new String[] { MessageColumns.STATUS }));
            assertEquals((long) MessageData.BUGLE_STATUS_OUTGOING_COMPLETE,
                    SendChainTestSupport.longValue(row, MessageColumns.STATUS));
        } finally {
            restoreMmsConfigMap(restoredMap);
        }
    }

    // --------------------------------------------------------------------------------------------

    /**
     * Full chain: seed via InsertNewMessageAction -> queueForSendInBackground -> doBackgroundWork
     * with a delivered receipt (via SmsSender.setResult) -> direct-executed
     * ProcessSentMessageAction.processResult with the status that MmsUtils.sendSmsMessage would
     * have produced for that resultCode (MmsUtils.java:2139-2150: OK -> MMS_REQUEST_SUCCEEDED,
     * RADIO_OFF -> FAILURE_LEVEL_PERMANENT -> MMS_REQUEST_MANUAL_RETRY, NO_SERVICE ->
     * FAILURE_LEVEL_TEMPORARY -> MMS_REQUEST_AUTO_RETRY).
     */
    private Seed runSendChainWithReceipt(final int receiptResultCode) throws Exception {
        final Seed seed = seedYetToSendMessage();
        clearShadowSmsRecords(seed.subId);
        // Belt and braces: runSendChainWithReceipt is itself called mid-class, where instance
        // shadow state from an earlier test could otherwise look like an already-observed send.
        SendChainTestSupport.resetParticipantIdCaches();

        final CapturingWorker worker = new CapturingWorker();
        rule.runOffMainThread(() -> {
            final NoopProcessingAction processing = new NoopProcessingAction();
            assertTrue(SendMessageAction.queueForSendInBackground(seed.messageId, processing));
            processing.sendBackgroundActions(worker);
            return null;
        });
        final SendMessageAction sendAction = (SendMessageAction) worker.queuedActions.get(0);

        runSendAndDeliverReceipt(sendAction, Uri.parse(seed.messageUri), receiptResultCode,
                seed.subId);

        final int sendStatus;
        if (receiptResultCode == android.app.Activity.RESULT_OK) {
            sendStatus = MmsUtils.MMS_REQUEST_SUCCEEDED;
        } else if (receiptResultCode == SmsManager.RESULT_ERROR_NO_SERVICE) {
            sendStatus = MmsUtils.MMS_REQUEST_AUTO_RETRY;
        } else {
            sendStatus = MmsUtils.MMS_REQUEST_MANUAL_RETRY;
        }

        // Receipt outcome - direct processResult (see class doc): mirrors
        // processMessageSentFastFailed params (ProcessSentMessageAction.java:102-117) as built by
        // doBackgroundWork lines 265-266 (sms fast-fail: updatedMessageUri=null,
        // resultCode=UNKNOWN_RESULT_CODE, rawStatus=UNDEFINED).
        rule.runOffMainThread(() -> {
            final NoopProcessingAction processing = new NoopProcessingAction();
            ProcessSentMessageAction.processResult(
                    seed.messageId,
                    null /* updatedMessageUri */,
                    sendStatus,
                    MessageData.RAW_TELEPHONY_STATUS_UNDEFINED,
                    true /* isSms */,
                    processing,
                    seed.subId,
                    MessageData.UNKNOWN_RESULT_CODE,
                    0 /* httpStatusCode */);
            return null;
        });
        return seed;
    }

    /** Rewrites the part text of a seeded message (simulating a longer draft before queueing). */
    private void rewriteMessageText(final String messageId, final String text) throws Exception {
        rule.runOffMainThread(() -> {
            final DatabaseWrapper db = DataModel.get().getDatabase();
            final ContentValues values = new ContentValues();
            values.put(DatabaseHelper.PartColumns.TEXT, text);
            db.update(DatabaseHelper.PARTS_TABLE, values,
                    DatabaseHelper.PartColumns.MESSAGE_ID + "=?",
                    new String[] { messageId });
            return null;
        });
    }

    /**
     * Injects a per-subId MmsConfig with sendMultipartSmsAsSeparateMessages=true through the
     * private static map. Returns the previous map contents for {@link #restoreMmsConfigMap}.
     */
    private Object injectSeparateMultipartConfig() throws Exception {
        final Field mapField = MmsConfig.class.getDeclaredField("sSubIdToMmsConfigMap");
        mapField.setAccessible(true);
        final Map<Integer, Object> original =
                (Map<Integer, Object>) mapField.get(null);
        final Map<Integer, Object> snapshot = new java.util.HashMap<>(original);
        final java.lang.reflect.Constructor<?> constructorCtor = MmsConfig.class.getDeclaredConstructor(int.class,
                Bundle.class);
        constructorCtor.setAccessible(true);
        final int effectiveSubId = ParticipantData.DEFAULT_SELF_SUB_ID;
        final Bundle config = new Bundle();
        config.putBoolean("sendMultipartSmsAsSeparateMessages", true);
        final Object injected = constructorCtor.newInstance(effectiveSubId, config);
        synchronized (original) {
            original.put(effectiveSubId, injected);
        }
        return snapshot;
    }

    private void restoreMmsConfigMap(final Object snapshotObj) throws Exception {
        final Field mapField = MmsConfig.class.getDeclaredField("sSubIdToMmsConfigMap");
        mapField.setAccessible(true);
        final Map<Integer, Object> map = (Map<Integer, Object>) mapField.get(null);
        final Map<Integer, Object> snapshot = (Map<Integer, Object>) snapshotObj;
        synchronized (map) {
            map.clear();
            map.putAll(snapshot);
        }
    }
}
