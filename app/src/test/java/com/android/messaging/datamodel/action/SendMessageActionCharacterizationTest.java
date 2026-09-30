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
import android.net.Uri;
import android.os.Parcel;
import android.os.Parcelable;
import android.provider.Telephony;

import com.android.messaging.CharacterizationTestApplication;
import com.android.messaging.CharacterizationTestRule;
import com.android.messaging.datamodel.DataModel;
import com.android.messaging.datamodel.DatabaseHelper;
import com.android.messaging.datamodel.DatabaseHelper.MessageColumns;
import com.android.messaging.datamodel.DatabaseWrapper;
import com.android.messaging.datamodel.data.MessageData;
import com.android.messaging.datamodel.data.ParticipantData;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowSmsManager;

import java.util.List;
import java.util.Map;

import dev.bipinnatus.messaging.core.domain.SendOutcome;
import dev.bipinnatus.messaging.core.domain.SmsSendRequest;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * W1b characterization of the send chain past insertion, Y3 edition: since the strangle flip
 * (phase-3, ADR-0002) the SMS chain past the YET_TO_SEND row is owned by SendQueueEngine.
 * SendMessageAction.queueForSendInBackground keeps its signature but <b>delegates</b> SMS to the
 * engine (SendMessageAction.java "Y3 STRANGLE FLIP"); the terminal-state outcomes that used to be
 * produced by the legacy chain (doBackgroundWork -> MmsUtils.sendSmsMessage ->
 * ProcessSentMessageAction.processResult) are produced by the engine now, so each outcome is
 * re-locked THROUGH the engine path (QueueEngineTestHarness drives the real engine on the rule's
 * Room database with a scripted transport).
 *
 * <p>Equivalence mapping locked here (the legacy chain's outcomes, W1b report §3.6/§3.7):
 * platform RESULT_OK -> SendOutcome.SENT -> OUTGOING_COMPLETE (seen untouched);
 * RADIO_OFF/GENERIC/unknown -> FAILED_PERMANENT -> OUTGOING_FAILED (seen=0, telephony
 * MESSAGE_TYPE_FAILED); NO_SERVICE -> FAILED_RETRY -> OUTGOING_AWAITING_RETRY within the resend
 * window (seen untouched, exponential backoff poke armed).
 *
 * <p>The platform call shapes (multipart vs separate, dest stripping, immutable sent
 * PendingIntents) moved into PlatformSmsTransport and are locked by PlatformSmsTransportTest in
 * :core:data (the carrier-split test moved there with the code).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = CharacterizationTestApplication.class)
public class SendMessageActionCharacterizationTest {
    private static final long THREAD_ID = 42L;
    private static final String RECIPIENT = "5550001";
    private static final String TEXT = "please send me";

    @Rule
    public final CharacterizationTestRule rule = new CharacterizationTestRule();

    /** Belt and braces: no engine override may leak across tests in this sandbox. */
    @After
    public void clearEngineOverride() {
        QueueEngineTestHarness.clear();
    }

    private interface DbWork<T> {
        T run(final DatabaseWrapper db) throws Exception;
    }

    private <T> T onDb(final DbWork<T> work) throws Exception {
        return rule.runOffMainThread(() -> work.run(DataModel.get().getDatabase()));
    }

    /** Minimal Action accepted as the "processing action" by queueForSendInBackground. */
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
        final List<Action> queuedActions = new java.util.ArrayList<>();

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
     * queues a send nor fast-fails the row.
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
     * Engine-driven chain: seeds the YET_TO_SEND row, installs the engine override with a
     * scripted transport outcome, queues the send through the legacy entry point (now a
     * delegation) and waits for the engine to settle the row.
     */
    private Seed runEngineSendWithOutcome(final SendOutcome outcome) throws Exception {
        QueueEngineTestHarness.install(rule,
                java.util.Collections.singleton(ParticipantData.DEFAULT_SELF_SUB_ID));
        final Seed seed = seedYetToSendMessage();
        QueueEngineTestHarness.pushOutcome(outcome);

        final CapturingWorker worker = new CapturingWorker();
        final boolean queued = rule.runOffMainThread(() -> {
            final NoopProcessingAction processing = new NoopProcessingAction();
            final boolean result =
                    SendMessageAction.queueForSendInBackground(seed.messageId, processing);
            processing.sendBackgroundActions(worker);
            return result;
        });
        assertTrue("expected the SMS send to be delegated to the engine", queued);
        // SWAP: nothing is handed to the background worker for SMS anymore.
        assertTrue(worker.queuedActions.isEmpty());
        return seed;
    }

    /**
     * Y3 SWAP REWRITE (replaces queueForSendMovesYetToSendToSendingThenPlatformSendIsRecorded):
     * queueForSendInBackground on a YET_TO_SEND SMS row delegates to the queue engine - no
     * background action is handed over (no requestBackgroundWork) - and the engine drains the
     * row asynchronously: SENDING (telephony-first TYPE_SENT update) then COMPLETE, with exactly
     * one recorded send request carrying the row's data. The platform call shape itself is
     * locked by PlatformSmsTransportTest (:core:data).
     */
    @Test
    public void queueForSendDelegatesSmsToEngineWhichDrainsToComplete() throws Exception {
        QueueEngineTestHarness.install(rule,
                java.util.Collections.singleton(ParticipantData.DEFAULT_SELF_SUB_ID));
        try {
            final Seed seed = seedYetToSendMessage();

            final CapturingWorker worker = new CapturingWorker();
            final boolean queued = rule.runOffMainThread(() -> {
                final NoopProcessingAction processing = new NoopProcessingAction();
                final boolean result =
                        SendMessageAction.queueForSendInBackground(seed.messageId, processing);
                processing.sendBackgroundActions(worker);
                return result;
            });
            assertTrue("expected the SMS send to be delegated to the engine", queued);
            // SWAP: no requestBackgroundWork on the SMS path (was SendMessageAction.java:156).
            assertTrue(worker.queuedActions.isEmpty());

            // Engine drains asynchronously to the terminal COMPLETE state.
            assertTrue("engine did not complete the message in time",
                    QueueEngineTestHarness.awaitRowStatus(rule, seed.messageId,
                            MessageData.BUGLE_STATUS_OUTGOING_COMPLETE));

            // Exactly one send request, built from the row (recipient / text / uri / subId),
            // sms service center null for a conversation without one.
            assertEquals(1, QueueEngineTestHarness.recordedRequests.size());
            final SmsSendRequest request = QueueEngineTestHarness.recordedRequests.get(0);
            assertEquals(RECIPIENT, request.getRecipient());
            assertEquals(TEXT, request.getText());
            assertEquals(seed.subId, request.getSubId());
            assertEquals(seed.messageUri, request.getSmsMessageUri());
            assertNull(request.getServiceCenter());

            // Telephony-first updates from the engine: one for SENDING, one for COMPLETE, both
            // MESSAGE_TYPE_SENT (TelephonySmsGatewayImpl.updateSmsSendingStatus mapping).
            final ShadowContentResolver shadowResolver =
                    Shadows.shadowOf(rule.getApplicationContext().getContentResolver());
            assertEquals(2, shadowResolver.getUpdateStatements().size());
            for (final ShadowContentResolver.UpdateStatement update
                    : shadowResolver.getUpdateStatements()) {
                assertEquals(Uri.parse(seed.messageUri), update.getUri());
                assertEquals(Telephony.Sms.MESSAGE_TYPE_SENT,
                        ((Number) update.getContentValues().get(Telephony.Sms.TYPE)).intValue());
            }
        } finally {
            QueueEngineTestHarness.clear();
        }
    }

    /**
     * Y3 SWAP REWRITE (replaces sentReceiptMarksMessageComplete): the OK outcome through the
     * engine path - OUTGOING_COMPLETE with seen untouched (failed=false equivalence), second
     * telephony update still MESSAGE_TYPE_SENT.
     */
    @Test
    public void engineSentOutcomeMarksMessageCompleteWithSeenUntouched() throws Exception {
        final Seed seed = runEngineSendWithOutcome(SendOutcome.SENT);

        assertTrue("engine did not complete the message in time",
                QueueEngineTestHarness.awaitRowStatus(rule, seed.messageId,
                        MessageData.BUGLE_STATUS_OUTGOING_COMPLETE));
        final Map<String, Object> row = onDb(db -> SendChainTestSupport.queryFirst(db,
                DatabaseHelper.MESSAGES_TABLE,
                MessageColumns._ID + "=?",
                new String[] { seed.messageId },
                new String[] { MessageColumns.STATUS, MessageColumns.SEEN,
                        MessageColumns.READ, MessageColumns.RAW_TELEPHONY_STATUS }));
        assertEquals((long) MessageData.BUGLE_STATUS_OUTGOING_COMPLETE,
                SendChainTestSupport.longValue(row, MessageColumns.STATUS));
        // seen untouched (old failed=false -> clearSeen=false equivalence, W1b §3.7).
        assertEquals(1, SendChainTestSupport.longValue(row, MessageColumns.SEEN));
        assertEquals(1, SendChainTestSupport.longValue(row, MessageColumns.READ));
        assertEquals((long) MessageData.RAW_TELEPHONY_STATUS_UNDEFINED,
                SendChainTestSupport.longValue(row, MessageColumns.RAW_TELEPHONY_STATUS));

        // Telephony history: SENDING update + COMPLETE update, both MESSAGE_TYPE_SENT.
        final List<ShadowContentResolver.UpdateStatement> updates =
                Shadows.shadowOf(rule.getApplicationContext().getContentResolver())
                        .getUpdateStatements();
        assertEquals(2, updates.size());
        for (final ShadowContentResolver.UpdateStatement update : updates) {
            assertEquals(Uri.parse(seed.messageUri), update.getUri());
            assertEquals(Telephony.Sms.MESSAGE_TYPE_SENT,
                    ((Number) update.getContentValues().get(Telephony.Sms.TYPE)).intValue());
        }
    }

    /**
     * Y3 SWAP REWRITE (replaces radioOffReceiptMarksMessageFailedAndClearsSeen): the permanent
     * failure outcome through the engine path - OUTGOING_FAILED, seen reset (error-notification
     * eligibility), telephony flipped to MESSAGE_TYPE_FAILED.
     */
    @Test
    public void enginePermanentFailureMarksMessageFailedAndClearsSeen() throws Exception {
        final Seed seed = runEngineSendWithOutcome(SendOutcome.FAILED_PERMANENT);

        assertTrue("engine did not settle the message in time",
                QueueEngineTestHarness.awaitRowStatus(rule, seed.messageId,
                        MessageData.BUGLE_STATUS_OUTGOING_FAILED));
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

        // Telephony: SENDING update (TYPE_SENT) then the failure update (MESSAGE_TYPE_FAILED,
        // SendMessageAction.updateMessageAndStatus lines 349-353 mapping, now in the gateway).
        final List<ShadowContentResolver.UpdateStatement> updates =
                Shadows.shadowOf(rule.getApplicationContext().getContentResolver())
                        .getUpdateStatements();
        assertEquals(2, updates.size());
        assertEquals(Telephony.Sms.MESSAGE_TYPE_SENT,
                ((Number) updates.get(0).getContentValues().get(Telephony.Sms.TYPE)).intValue());
        assertEquals(Telephony.Sms.MESSAGE_TYPE_FAILED,
                ((Number) updates.get(1).getContentValues().get(Telephony.Sms.TYPE)).intValue());
        assertEquals(Uri.parse(seed.messageUri), updates.get(1).getUri());
    }

    /**
     * Y3 SWAP REWRITE (replaces noServiceReceiptWithinWindowMarksMessageAwaitingRetry): the
     * temporary failure outcome through the engine path - inside the 20-minute resend window the
     * message becomes AWAITING_RETRY with seen untouched, and the engine arms the exponential
     * backoff poke (first attempt = 5s initial delay, QueueEngineLimits.backoffDelayMs).
     */
    @Test
    public void engineTemporaryFailureWithinWindowMarksMessageAwaitingRetry() throws Exception {
        final Seed seed = runEngineSendWithOutcome(SendOutcome.FAILED_RETRY);

        assertTrue("engine did not settle the message in time",
                QueueEngineTestHarness.awaitRowStatus(rule, seed.messageId,
                        MessageData.BUGLE_STATUS_OUTGOING_AWAITING_RETRY));
        final Map<String, Object> row = onDb(db -> SendChainTestSupport.queryFirst(db,
                DatabaseHelper.MESSAGES_TABLE,
                MessageColumns._ID + "=?",
                new String[] { seed.messageId },
                new String[] { MessageColumns.STATUS, MessageColumns.SEEN }));
        assertEquals((long) MessageData.BUGLE_STATUS_OUTGOING_AWAITING_RETRY,
                SendChainTestSupport.longValue(row, MessageColumns.STATUS));
        // failed=false -> seen untouched (W1b §3.7 equivalence).
        assertEquals(1, SendChainTestSupport.longValue(row, MessageColumns.SEEN));

        // The retry is armed on the WM trigger with the 5s initial backoff (old
        // getNextRetry -> register 5s, now QueueEngineLimits.backoffDelayMs(1)).
        assertEquals(1, QueueEngineTestHarness.pokesAfter.size());
        assertEquals(5000L, (long) QueueEngineTestHarness.pokesAfter.get(0));
        assertEquals(seed.subId, (int) QueueEngineTestHarness.pokedAfterSubIds.get(0));
    }

    /**
     * Fast-fail at queue time (unchanged legacy guard): a message that is not
     * YET_TO_SEND/AWAITING_RETRY (canSendMessage()==false, MessageData.java:627-631) is a
     * complete no-op: no state change, no telephony write, nothing handed to the background
     * worker, and - new with the swap - the engine is NOT triggered either.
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

        // canSendMessage()==false -> return false with zero side effects (legacy guard kept in
        // front of the engine delegation).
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
        // The engine was never triggered (no recorded send request, no telephony send).
        assertTrue(QueueEngineTestHarness.recordedRequests.isEmpty());
        assertNull(Shadows.shadowOf(SendChainTestSupport.productionSmsManager(seed.subId))
                .getLastSentMultipartTextMessageParams());
        assertNull(Shadows.shadowOf(SendChainTestSupport.productionSmsManager(seed.subId))
                .getLastSentTextMessageParams());
    }
}
