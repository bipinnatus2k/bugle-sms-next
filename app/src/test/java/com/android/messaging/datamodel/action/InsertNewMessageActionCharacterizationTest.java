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
import android.content.ContentValues;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.SmsManager;

import com.android.messaging.CharacterizationTestApplication;
import com.android.messaging.CharacterizationTestRule;
import com.android.messaging.datamodel.DataModel;
import com.android.messaging.datamodel.DatabaseHelper;
import com.android.messaging.datamodel.DatabaseHelper.ConversationColumns;
import com.android.messaging.datamodel.DatabaseHelper.MessageColumns;
import com.android.messaging.datamodel.DatabaseHelper.PartColumns;
import com.android.messaging.datamodel.DatabaseHelper.ParticipantColumns;
import com.android.messaging.datamodel.DatabaseWrapper;
import com.android.messaging.datamodel.data.MessageData;
import com.android.messaging.datamodel.data.ParticipantData;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlarmManager;
import org.robolectric.shadows.ShadowContentResolver;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * W1b characterization of {@link InsertNewMessageAction#executeAction()}
 * (src/com/android/messaging/datamodel/action/InsertNewMessageAction.java:122-196) as it actually
 * behaves under this environment. Every assertion cites the legacy method + line it locks in.
 * src/** is untouched: the action is executed synchronously on the rule's worker thread via
 * {@code Action.executeAction()} (same package), bypassing ActionService/JobIntentService.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = CharacterizationTestApplication.class)
public class InsertNewMessageActionCharacterizationTest {
    private static final long THREAD_ID = 42L;
    private static final String RECIPIENT_1 = "5550001";
    private static final String RECIPIENT_2 = "5550002";
    private static final String SMS_TEXT = "hello send chain";
    private static final String MMS_TEXT = "mms body text";
    private static final String MMS_SUBJECT = "mms subject";

    @Rule
    public final CharacterizationTestRule rule = new CharacterizationTestRule();

    private interface DbWork<T> {
        T run(final DatabaseWrapper db) throws Exception;
    }

    private <T> T onDb(final DbWork<T> work) throws Exception {
        return rule.runOffMainThread(() -> work.run(DataModel.get().getDatabase()));
    }

    /**
     * Environment for "insert only" observations: the app holds no SMS role
     * (ProcessPendingMessagesAction.scheduleProcessPendingMessagesAction takes the
     * getHavePendingMessages/register branch, lines 105-125, no immediate queueing) and the
     * default self belongs to an active SIM slot (otherwise findNextMessageToSend instant-fails
     * the pending row, ProcessPendingMessagesAction.java:338-355).
     */
    private void envInsertOnlyObservation() {
        SendChainTestSupport.resetParticipantIdCaches();
        SendChainTestSupport.setAppHoldsSmsRole(rule.getApplicationContext(), false);
    }

    /**
     * Locks in the single-recipient SMS flow: telephony Sms insert (with exact values) happens
     * first, then the bugle_db message lands in ONE transaction as YET_TO_SEND and the
     * conversation metadata points at it. The action does NOT send - the row stays YET_TO_SEND and
     * a ProcessPendingMessagesAction alarm is armed as the hand-off (line 193).
     */
    @Test
    public void insertSmsSingleRecipientDualWritesAndStopsAtYET_TO_SEND() throws Exception {
        final long before = System.currentTimeMillis();
        envInsertOnlyObservation();

        // Seed conversation + participants through the production helper, then execute the action
        // synchronously (InsertNewMessageAction.executeAction runs entirely on the caller's
        // "action service thread" in production - here the characterization worker thread).
        final String[] conversationHolder = new String[1];
        final MessageData returned = onDb(db -> {
            SendChainTestSupport.activateDefaultSelf(db);
            final String conversationId = SendChainTestSupport.createConversation(
                    db, THREAD_ID, RECIPIENT_1);
            conversationHolder[0] = conversationId;
            final String selfId = SendChainTestSupport.defaultSelfId(db);
            // createDraftSmsMessage sets protocol=PROTOCOL_SMS, status=DRAFT, participant=self
            // (MessageData.java:243-254).
            final MessageData draft =
                    MessageData.createDraftSmsMessage(conversationId, selfId, SMS_TEXT);
            return (MessageData) SendChainTestSupport.parcelInsertAction(draft).executeAction();
        });
        final long after = System.currentTimeMillis();
        final String conversationId = conversationHolder[0];

        // The action returns the CALLER's MessageData (executeAction line 195). For the
        // single-recipient path insertSendingSmsMessage (lines 388-395) builds its OWN copy for
        // the DB insert, so the caller's object is an UNTOUCHED draft: no message id, status
        // DRAFT, conversation id bound.
        assertNotNull(returned);
        assertNull(returned.getMessageId());
        assertEquals(MessageData.BUGLE_STATUS_OUTGOING_DRAFT, returned.getStatus());
        assertEquals(conversationId, returned.getConversationId());

        // ---- bugle_db: the messages row (queried by conversation; the inserted row gets its id
        // inside the insert transaction) ----
        final Map<String, Object> message = onDb(db ->
                SendChainTestSupport.queryFirst(db, DatabaseHelper.MESSAGES_TABLE,
                        MessageColumns.CONVERSATION_ID + "=?",
                        new String[] { conversationId },
                        new String[] {
                                MessageColumns._ID, MessageColumns.STATUS, MessageColumns.PROTOCOL,
                                MessageColumns.READ, MessageColumns.SEEN,
                                MessageColumns.SMS_MESSAGE_URI, MessageColumns.SELF_PARTICIPANT_ID,
                                MessageColumns.SENDER_PARTICIPANT_ID, MessageColumns.SENT_TIMESTAMP,
                                MessageColumns.RECEIVED_TIMESTAMP,
                                MessageColumns.RETRY_START_TIMESTAMP }));
        assertNotNull("expected exactly the inserted message row", message);
        // status YET_TO_SEND (insertSendingSmsMessage line 391-393: createDraftSmsMessage then
        // updateSendingMessage -> BUGLE_STATUS_OUTGOING_YET_TO_SEND, MessageData.java:747).
        assertEquals((long) MessageData.BUGLE_STATUS_OUTGOING_YET_TO_SEND,
                SendChainTestSupport.longValue(message, MessageColumns.STATUS));
        // protocol stays SMS (draft created with PROTOCOL_SMS, insertSendingSmsMessage line 391).
        assertEquals((long) MessageData.PROTOCOL_SMS,
                SendChainTestSupport.longValue(message, MessageColumns.PROTOCOL));
        // updateSendingMessage marks the message read+seen (MessageData.java:743-744).
        assertEquals(1, SendChainTestSupport.longValue(message, MessageColumns.READ));
        assertEquals(1, SendChainTestSupport.longValue(message, MessageColumns.SEEN));
        // sent == received == retry start timestamps (MessageData.java:745-748), inside window.
        final long receivedTs = SendChainTestSupport.longValue(message,
                MessageColumns.RECEIVED_TIMESTAMP);
        assertTrue(receivedTs >= before && receivedTs <= after);
        assertEquals(receivedTs,
                SendChainTestSupport.longValue(message, MessageColumns.SENT_TIMESTAMP));
        assertEquals(receivedTs,
                SendChainTestSupport.longValue(message, MessageColumns.RETRY_START_TIMESTAMP));

        // ---- telephony: exactly one Sms insert, recorded BEFORE the bugle row could reference it.
        // ShadowContentResolver synthesizes "content://sms/<n>" for provider-less inserts, and the
        // bugle row stores exactly that uri (updateSendingMessage(conversationId, messageUri, ts)
        // at InsertNewMessageAction.java:393). The uri data-dependency is the observable proof of
        // the telephony-first / bugle-after order (MmsUtils.insertSmsMessage call at
        // InsertNewMessageAction.java:378-385, then the bugle transaction at lines 389-406).
        final ShadowContentResolver shadowResolver =
                Shadows.shadowOf(rule.getApplicationContext().getContentResolver());
        assertEquals("expected exactly one telephony insert", 1,
                shadowResolver.getInsertStatements().size());
        assertEquals(Telephony.Sms.CONTENT_URI,
                shadowResolver.getInsertStatements().get(0).getUri());
        final String synthesizedUri =
                Telephony.Sms.CONTENT_URI + "/1";
        assertEquals(synthesizedUri, SendChainTestSupport.stringValue(message,
                MessageColumns.SMS_MESSAGE_URI));

        final ContentValues values =
                shadowResolver.getInsertStatements().get(0).getContentValues();
        // addMessageToUri (MmsUtils.java:827-852) via insertSmsMessage (lines 855-871):
        assertEquals(RECIPIENT_1, values.get(Telephony.Sms.ADDRESS));
        assertEquals(SMS_TEXT, values.get(Telephony.Sms.BODY));
        // TYPE = MESSAGE_TYPE_SENT even though the message was NOT sent
        // (InsertNewMessageAction.java:385 - see also the TODO comment in
        // SendMessageAction.updateMessageAndStatus lines 321-328 acknowledging the mislabeled box).
        assertEquals(Telephony.Sms.MESSAGE_TYPE_SENT,
                ((Number) values.get(Telephony.Sms.TYPE)).intValue());
        // STATUS_NONE (-1) is NOT written: addMessageToUri line 842-844 skips it.
        assertFalse(values.containsKey(Telephony.Sms.STATUS));
        assertEquals(1L, ((Number) values.get(Telephony.Sms.READ)).longValue());
        assertEquals(1L, ((Number) values.get(Telephony.Sms.SEEN)).longValue());
        assertEquals(THREAD_ID, ((Number) values.get(Telephony.Sms.THREAD_ID)).longValue());
        final long selfSubId = onDb(db -> {
            final Map<String, Object> self = SendChainTestSupport.queryFirst(db,
                    DatabaseHelper.PARTICIPANTS_TABLE,
                    ParticipantColumns._ID + "=?",
                    new String[] { SendChainTestSupport.stringValue(message,
                            MessageColumns.SELF_PARTICIPANT_ID) },
                    new String[] { ParticipantColumns.SUB_ID });
            return SendChainTestSupport.longValue(self, ParticipantColumns.SUB_ID);
        });
        assertEquals(selfSubId,
                ((Number) values.get(Telephony.Sms.SUBSCRIPTION_ID)).longValue()); // line 841
        final long telephonyDate = ((Number) values.get(Telephony.Sms.DATE)).longValue();
        assertTrue(telephonyDate >= before && telephonyDate <= after);

        // self + participant bindings: self_id bound to the default self participant
        // (executeAction line 139 bindSelfId), participant defaults to self id (lines 143-145).
        assertEquals(onDb(db -> SendChainTestSupport.defaultSelfId(db)),
                SendChainTestSupport.stringValue(message, MessageColumns.SELF_PARTICIPANT_ID));
        assertEquals(SendChainTestSupport.stringValue(message, MessageColumns.SELF_PARTICIPANT_ID),
                SendChainTestSupport.stringValue(message, MessageColumns.SENDER_PARTICIPANT_ID));

        // ---- bugle_db: exactly one text part row (insertNewMessageInTransaction
        // BugleDatabaseOperations.java:1048-1051 inserts one row per MessagePartData).
        final Map<String, Object> part = onDb(db -> SendChainTestSupport.queryFirst(db,
                DatabaseHelper.PARTS_TABLE,
                PartColumns.MESSAGE_ID + "=?",
                new String[] { SendChainTestSupport.stringValue(message, MessageColumns._ID) },
                new String[] { PartColumns.MESSAGE_ID, PartColumns.TEXT,
                        PartColumns.CONVERSATION_ID }));
        assertNotNull(part);
        assertEquals(SMS_TEXT, SendChainTestSupport.stringValue(part, PartColumns.TEXT));
        assertEquals(returned.getConversationId(),
                SendChainTestSupport.stringValue(part, PartColumns.CONVERSATION_ID));

        // ---- bugle_db: conversation metadata updated in the same transaction
        // (updateConversationMetadataInTransaction, InsertNewMessageAction.java:399-402 ->
        // BugleDatabaseOperations.java:518-556 + addSnippetTextAndPreviewToContentValues
        // lines 578-596).
        final Map<String, Object> conversation = onDb(db -> SendChainTestSupport.queryFirst(db,
                DatabaseHelper.CONVERSATIONS_TABLE,
                ConversationColumns._ID + "=?",
                new String[] { returned.getConversationId() },
                new String[] { ConversationColumns.SNIPPET_TEXT,
                        ConversationColumns.LATEST_MESSAGE_ID,
                        ConversationColumns.SORT_TIMESTAMP }));
        assertEquals(SMS_TEXT,
                SendChainTestSupport.stringValue(conversation, ConversationColumns.SNIPPET_TEXT));
        assertEquals(SendChainTestSupport.stringValue(message, MessageColumns._ID),
                SendChainTestSupport.stringValue(conversation,
                        ConversationColumns.LATEST_MESSAGE_ID));
        assertEquals(receivedTs,
                SendChainTestSupport.longValue(conversation, ConversationColumns.SORT_TIMESTAMP));

        // ---- participants: exactly one non-self recipient participant was created with the
        // conversation (production seeding op, BugleDatabaseOperations.java:205-237). Non-self
        // participants carry OTHER_THAN_SELF_SUB_ID (probe: sub_id=-2), self participants carry
        // DEFAULT_SELF_SUB_ID.
        final String selfIdFinal = onDb(db -> SendChainTestSupport.defaultSelfId(db));
        final List<Map<String, Object>> recipients = onDb(db -> SendChainTestSupport.queryRows(db,
                DatabaseHelper.PARTICIPANTS_TABLE,
                ParticipantColumns._ID + "<>?" + " AND "
                        + ParticipantColumns.SEND_DESTINATION + " IS NOT NULL",
                new String[] { selfIdFinal },
                new String[] { ParticipantColumns.SEND_DESTINATION }));
        assertEquals(1, recipients.size());
        assertEquals(RECIPIENT_1, SendChainTestSupport.stringValue(recipients.get(0),
                ParticipantColumns.SEND_DESTINATION));

        // ---- hand-off: executeAction line 193 schedules the pending-message pass. With no
        // pending processor running (ActionService bypassed) the row is still YET_TO_SEND and a
        // retry alarm is armed (ProcessPendingMessagesAction.register lines 137-164,
        // initial backoff BugleGservicesKeys.INITIAL_MESSAGE_RESEND_DELAY_MS_DEFAULT = 5s).
        final Map<String, Object> rowAfter = onDb(db -> SendChainTestSupport.queryFirst(db,
                DatabaseHelper.MESSAGES_TABLE,
                MessageColumns._ID + "=?",
                new String[] { SendChainTestSupport.stringValue(message, MessageColumns._ID) },
                new String[] { MessageColumns.STATUS }));
        assertEquals((long) MessageData.BUGLE_STATUS_OUTGOING_YET_TO_SEND,
                SendChainTestSupport.longValue(rowAfter, MessageColumns.STATUS));
        final ShadowAlarmManager shadowAlarmManager = Shadows.shadowOf(
                rule.getApplicationContext().getSystemService(AlarmManager.class));
        assertEquals(1, shadowAlarmManager.getScheduledAlarms().size());
    }

    /**
     * Locks in the MMS insert flow: unlike SMS, NO telephony write happens here (class doc
     * InsertNewMessageAction.java:47-52 - SendMessageAction owns the MMS telephony insert). The
     * placeholder row is written with a null sms_message_uri and a second-rounded timestamp.
     */
    @Test
    public void insertMmsMessageWritesBugleOnlyWithRoundedTimestamp() throws Exception {
        envInsertOnlyObservation();
        final MessageData returned = onDb(db -> {
            SendChainTestSupport.activateDefaultSelf(db);
            final String conversationId = SendChainTestSupport.createConversation(
                    db, THREAD_ID, RECIPIENT_1);
            final String selfId = SendChainTestSupport.defaultSelfId(db);
            // createDraftMmsMessage: protocol=MMS, status=DRAFT, subject set
            // (MessageData.java:259-273).
            final MessageData draft = MessageData.createDraftMmsMessage(
                    conversationId, selfId, MMS_TEXT, MMS_SUBJECT);
            return (MessageData) SendChainTestSupport.parcelInsertAction(draft).executeAction();
        });

        assertNotNull(returned);
        // executeAction line 159: isSms==false -> insertSendingMmsMessage branch (lines 182-191).
        // Timestamp rounding to whole seconds: line 182: 1000 * ((ts + 500) / 1000) - verified on
        // the persisted row below.

        // MMS: not one byte written to telephony at insert time (insertSendingMmsMessage
        // lines 425-457 contains no telephony call; the TODO comment at line 158-160 defers the
        // sms/mms decision and the MMS telephony write happens in SendMessageAction.doBackgroundWork
        // -> MmsUtils.insertSendingMmsMessage).
        final ShadowContentResolver shadowResolver =
                Shadows.shadowOf(rule.getApplicationContext().getContentResolver());
        assertEquals("MMS insert must not touch telephony", 0,
                shadowResolver.getInsertStatements().size());

        final Map<String, Object> message = onDb(db -> SendChainTestSupport.queryFirst(db,
                DatabaseHelper.MESSAGES_TABLE,
                MessageColumns._ID + "=?",
                new String[] { returned.getMessageId() },
                new String[] { MessageColumns.STATUS, MessageColumns.PROTOCOL,
                        MessageColumns.SMS_MESSAGE_URI, MessageColumns.READ, MessageColumns.SEEN,
                        MessageColumns.MMS_SUBJECT, MessageColumns.RECEIVED_TIMESTAMP,
                        MessageColumns.SENT_TIMESTAMP }));
        assertNotNull(message);
        // updateSendingMessage with a null uri (line 435): status YET_TO_SEND, uri NULL.
        assertEquals((long) MessageData.BUGLE_STATUS_OUTGOING_YET_TO_SEND,
                SendChainTestSupport.longValue(message, MessageColumns.STATUS));
        assertEquals((long) MessageData.PROTOCOL_MMS,
                SendChainTestSupport.longValue(message, MessageColumns.PROTOCOL));
        assertNull(SendChainTestSupport.stringValue(message, MessageColumns.SMS_MESSAGE_URI));
        assertEquals(1, SendChainTestSupport.longValue(message, MessageColumns.READ));
        assertEquals(1, SendChainTestSupport.longValue(message, MessageColumns.SEEN));
        assertEquals(MMS_SUBJECT,
                SendChainTestSupport.stringValue(message, MessageColumns.MMS_SUBJECT));
        // sent == received == rounded timestamp (updateSendingMessage MessageData.java:745-746).
        assertEquals(SendChainTestSupport.longValue(message, MessageColumns.RECEIVED_TIMESTAMP),
                SendChainTestSupport.longValue(message, MessageColumns.SENT_TIMESTAMP));
        assertEquals(0L,
                SendChainTestSupport.longValue(message, MessageColumns.RECEIVED_TIMESTAMP) % 1000);

        // Text part row written alongside (insertNewMessageInTransaction, line 438).
        final Map<String, Object> part = onDb(db -> SendChainTestSupport.queryFirst(db,
                DatabaseHelper.PARTS_TABLE,
                PartColumns.MESSAGE_ID + "=?",
                new String[] { returned.getMessageId() },
                new String[] { PartColumns.TEXT }));
        assertNotNull(part);
        assertEquals(MMS_TEXT, SendChainTestSupport.stringValue(part, PartColumns.TEXT));

        // Conversation summary carries both snippet and subject
        // (addSnippetTextAndPreviewToContentValues BugleDatabaseOperations.java:581-582).
        final Map<String, Object> conversation = onDb(db -> SendChainTestSupport.queryFirst(db,
                DatabaseHelper.CONVERSATIONS_TABLE,
                ConversationColumns._ID + "=?",
                new String[] { returned.getConversationId() },
                new String[] { ConversationColumns.SNIPPET_TEXT,
                        ConversationColumns.SUBJECT_TEXT }));
        assertEquals(MMS_TEXT,
                SendChainTestSupport.stringValue(conversation, ConversationColumns.SNIPPET_TEXT));
        assertEquals(MMS_SUBJECT,
                SendChainTestSupport.stringValue(conversation, ConversationColumns.SUBJECT_TEXT));
    }

    /**
     * Locks in the multi-recipient SMS "broadcast" split (executeAction lines 161-176): one
     * aggregate share row goes straight to OUTGOING_COMPLETE in the ORIGINAL conversation, while
     * each recipient gets an individual YET_TO_SEND row in a freshly created 1:1 conversation
     * whose summary metadata is deliberately NOT updated (line 397-402).
     */
    @Test
    public void insertSmsMultiRecipientSplitsBroadcastSharePlusPerRecipientRows() throws Exception {
        envInsertOnlyObservation();
        // Deterministic telephony thread allocation for the two per-recipient 1:1 conversations
        // (insertSendingSmsMessage lines 363-368 -> MmsUtils.getOrCreateSmsThreadId).
        SendChainTestSupport.registerThreadAllocator(1001L);

        final MessageData returned = onDb(db -> {
            SendChainTestSupport.activateDefaultSelf(db);
            final String conversationId = SendChainTestSupport.createConversation(
                    db, THREAD_ID, RECIPIENT_1, RECIPIENT_2);
            final String selfId = SendChainTestSupport.defaultSelfId(db);
            final MessageData draft =
                    MessageData.createDraftSmsMessage(conversationId, selfId, SMS_TEXT);
            return (MessageData) SendChainTestSupport.parcelInsertAction(draft).executeAction();
        });
        final String originalConversationId = returned.getConversationId();

        // Production lookup, same list the action used (executeAction lines 148-149 ->
        // BugleDatabaseOperations.getRecipientsForConversation lines 839-851).
        final List<String> recipients = onDb(db ->
                com.android.messaging.datamodel.BugleDatabaseOperations
                        .getRecipientsForConversation(db, originalConversationId));
        assertEquals(2, recipients.size());

        final ShadowContentResolver shadowResolver =
                Shadows.shadowOf(rule.getApplicationContext().getContentResolver());
        // 3 telephony inserts: 1 broadcast share + 2 per-recipient rows
        // (insertBroadcastSmsMessage line 307 + insertSendingSmsMessage line 378, once per
        // recipient).
        assertEquals(3, shadowResolver.getInsertStatements().size());

        // ---- the broadcast share row ----
        // insertBroadcastSmsMessage (lines 290-343): telephony insert with STATUS_COMPLETE +
        // MESSAGE_TYPE_SENT (lines 307-314), then bugle row with
        // updateSendingMessage + markMessageSent -> OUTGOING_COMPLETE (lines 318-321).
        final Map<String, Object> broadcast = onDb(db -> SendChainTestSupport.queryFirst(db,
                DatabaseHelper.MESSAGES_TABLE,
                MessageColumns.CONVERSATION_ID + "=?",
                new String[] { originalConversationId },
                new String[] { MessageColumns._ID, MessageColumns.STATUS,
                        MessageColumns.SMS_MESSAGE_URI }));
        assertNotNull(broadcast);
        assertEquals((long) MessageData.BUGLE_STATUS_OUTGOING_COMPLETE,
                SendChainTestSupport.longValue(broadcast, MessageColumns.STATUS));
        assertEquals(Telephony.Sms.CONTENT_URI + "/1",
                SendChainTestSupport.stringValue(broadcast, MessageColumns.SMS_MESSAGE_URI));

        // The share insert carries the space-joined recipients (line 303), STATUS_COMPLETE and
        // MESSAGE_TYPE_SENT.
        final ContentValues shareValues =
                shadowResolver.getInsertStatements().get(0).getContentValues();
        assertEquals(recipients.get(0) + " " + recipients.get(1),
                shareValues.get(Telephony.Sms.ADDRESS));
        assertEquals(Telephony.Sms.STATUS_COMPLETE,
                ((Number) shareValues.get(Telephony.Sms.STATUS)).intValue());
        assertEquals(Telephony.Sms.MESSAGE_TYPE_SENT,
                ((Number) shareValues.get(Telephony.Sms.TYPE)).intValue());

        // The original conversation summary points at the COMPLETE share row
        // (updateConversationMetadataInTransaction call at lines 323-325).
        final Map<String, Object> originalConversation = onDb(db ->
                SendChainTestSupport.queryFirst(db, DatabaseHelper.CONVERSATIONS_TABLE,
                        ConversationColumns._ID + "=?",
                        new String[] { originalConversationId },
                        new String[] { ConversationColumns.LATEST_MESSAGE_ID }));
        assertEquals(SendChainTestSupport.stringValue(broadcast, MessageColumns._ID),
                SendChainTestSupport.stringValue(originalConversation,
                        ConversationColumns.LATEST_MESSAGE_ID));

        // ---- per-recipient rows: one YET_TO_SEND each, in brand-new 1:1 conversations ----
        final List<Map<String, Object>> perRecipient = onDb(db -> SendChainTestSupport.queryRows(db,
                DatabaseHelper.MESSAGES_TABLE,
                MessageColumns.CONVERSATION_ID + "<>? AND " + MessageColumns.STATUS + "=?",
                new String[] { originalConversationId,
                        Integer.toString(MessageData.BUGLE_STATUS_OUTGOING_YET_TO_SEND) },
                new String[] { MessageColumns._ID, MessageColumns.CONVERSATION_ID,
                        MessageColumns.STATUS, MessageColumns.SMS_MESSAGE_URI }));
        assertEquals("expected one YET_TO_SEND row per recipient", 2, perRecipient.size());

        // The autogenerated 1:1 conversations: fresh sms_thread_ids (1001/1002), and NO summary
        // update - snippet/latest_message_id stay NULL because insertSendingSmsMessage only
        // updates the conversation metadata when sendingConversationId != null
        // (lines 397-402: "Do not update the conversation summary to reflect autogenerated 1:1
        // messages").
        final List<Map<String, Object>> generatedConversations = onDb(db ->
                SendChainTestSupport.queryRows(db, DatabaseHelper.CONVERSATIONS_TABLE,
                        ConversationColumns._ID + "<>?" + " AND "
                                + ConversationColumns.SMS_THREAD_ID + " IS NOT NULL",
                        new String[] { originalConversationId },
                        new String[] { ConversationColumns._ID,
                                ConversationColumns.SMS_THREAD_ID,
                                ConversationColumns.SNIPPET_TEXT,
                                ConversationColumns.LATEST_MESSAGE_ID }));
        assertEquals(2, generatedConversations.size());
        for (final Map<String, Object> generated : generatedConversations) {
            final long threadId = SendChainTestSupport.longValue(generated,
                    ConversationColumns.SMS_THREAD_ID);
            assertTrue("unexpected thread id " + threadId,
                    threadId == 1001L || threadId == 1002L);
            assertNull(SendChainTestSupport.stringValue(generated,
                    ConversationColumns.SNIPPET_TEXT));
            assertNull(SendChainTestSupport.stringValue(generated,
                    ConversationColumns.LATEST_MESSAGE_ID));
        }

        // Each per-recipient telephony insert targets exactly one recipient, with STATUS_NONE
        // omitted (insertSendingSmsMessage line 384 + addMessageToUri line 842-844) and
        // MESSAGE_TYPE_SENT (line 385).
        for (int i = 1; i <= 2; i++) {
            final ContentValues insertValues =
                    shadowResolver.getInsertStatements().get(i).getContentValues();
            assertTrue(insertValues.get(Telephony.Sms.ADDRESS).equals(RECIPIENT_1)
                    || insertValues.get(Telephony.Sms.ADDRESS).equals(RECIPIENT_2));
            assertFalse(insertValues.containsKey(Telephony.Sms.STATUS));
            assertEquals(Telephony.Sms.MESSAGE_TYPE_SENT,
                    ((Number) insertValues.get(Telephony.Sms.TYPE)).intValue());
        }
        // The two per-recipient bugle rows reference the synthesized uris of inserts 2 and 3.
        for (final Map<String, Object> row : perRecipient) {
            final String uri =
                    SendChainTestSupport.stringValue(row, MessageColumns.SMS_MESSAGE_URI);
            assertTrue("unexpected uri " + uri,
                    uri.equals(Telephony.Sms.CONTENT_URI + "/2")
                            || uri.equals(Telephony.Sms.CONTENT_URI + "/3"));
        }

        // The draft is gone: UPDATE_MODE_CLEAR_DRAFT (executeAction lines 179-180) deleted
        // BUGLE_STATUS_OUTGOING_DRAFT rows of the original conversation.
        final int drafts = onDb(db -> SendChainTestSupport.queryRows(db,
                DatabaseHelper.MESSAGES_TABLE,
                MessageColumns.CONVERSATION_ID + "=? AND " + MessageColumns.STATUS + "=?",
                new String[] { originalConversationId,
                        Integer.toString(MessageData.BUGLE_STATUS_OUTGOING_DRAFT) },
                new String[] { MessageColumns._ID }).size());
        assertEquals(0, drafts);

        // Sanity: the default-configuration SmsManager was not involved at insert time - the
        // actual platform send belongs to SendMessageAction.
        assertNull(Shadows.shadowOf(SendChainTestSupport.productionSmsManager(
                ParticipantData.DEFAULT_SELF_SUB_ID)).getLastSentMultipartTextMessageParams());
        assertNull(Shadows.shadowOf(SendChainTestSupport.productionSmsManager(
                ParticipantData.DEFAULT_SELF_SUB_ID)).getLastSentTextMessageParams());
    }

    /**
     * Y3 SWAP REWRITE (phase-3, ADR-0002; replaces insertSmsAsDefaultSmsAppQueuesSendInsideExecute):
     * with Bugle as the default SMS app (ROLE_SMS held) and an active subscription, the insert
     * tail scheduleProcessPendingMessagesAction(false, this) (line 193) runs
     * ProcessPendingMessagesAction.queueActions whose SMS dispatch branch now hands the row to
     * SendQueueEngine (ProcessPendingMessagesAction.java "Y3 STRANGLE FLIP") instead of queueing
     * a SendMessageAction as background work. The row is drained asynchronously by the engine:
     * YET_TO_SEND -> SENDING (telephony-first TYPE_SENT update) -> COMPLETE (second TYPE_SENT
     * update), and the caller's draft object stays an untouched draft.
     */
    @Test
    public void insertSmsAsDefaultSmsAppDelegatesToQueueEngine() throws Exception {
        // The app IS the default SMS app (the normal configuration for a messaging app) and the
        // engine's readiness catalog contains the default self's sub_id (-1).
        QueueEngineTestHarness.install(rule,
                java.util.Collections.singleton(ParticipantData.DEFAULT_SELF_SUB_ID));
        try {
            SendChainTestSupport.resetParticipantIdCaches();
            SendChainTestSupport.setAppHoldsSmsRole(rule.getApplicationContext(), true);

            final String[] conversationHolder = new String[1];
            final MessageData returned = onDb(db -> {
                SendChainTestSupport.activateDefaultSelf(db);
                final String conversationId = SendChainTestSupport.createConversation(
                        db, THREAD_ID, RECIPIENT_1);
                conversationHolder[0] = conversationId;
                final String selfId = SendChainTestSupport.defaultSelfId(db);
                final MessageData draft =
                        MessageData.createDraftSmsMessage(conversationId, selfId, SMS_TEXT);
                final InsertNewMessageAction action = SendChainTestSupport.parcelInsertAction(draft);
                final MessageData result = (MessageData) action.executeAction();
                // SWAP: nothing is handed to the background worker anymore (the engine owns the
                // send; no requestBackgroundWork on the SMS path).
                assertFalse(action.hasBackgroundActions());
                return result;
            });

            final String conversationId = conversationHolder[0];
            assertNotNull(returned);
            // The caller's draft object is untouched (no id assigned) - unchanged from before.
            assertEquals(MessageData.BUGLE_STATUS_OUTGOING_DRAFT, returned.getStatus());
            assertNull(returned.getMessageId());

            final Map<String, Object> row = onDb(db -> SendChainTestSupport.queryFirst(db,
                    DatabaseHelper.MESSAGES_TABLE,
                    MessageColumns.CONVERSATION_ID + "=?",
                    new String[] { conversationId },
                    new String[] { MessageColumns._ID, MessageColumns.SMS_MESSAGE_URI }));
            final String messageId =
                    SendChainTestSupport.stringValue(row, MessageColumns._ID);
            assertEquals(Telephony.Sms.CONTENT_URI + "/1",
                    SendChainTestSupport.stringValue(row, MessageColumns.SMS_MESSAGE_URI));

            // Engine drains asynchronously: terminal state OUTGOING_COMPLETE.
            assertTrue("engine did not complete the message in time",
                    QueueEngineTestHarness.awaitRowStatus(rule, messageId,
                            MessageData.BUGLE_STATUS_OUTGOING_COMPLETE));

            // The engine dispatched exactly one send request with the row's data (recipient from
            // the conversation participants, text from the part, telephony uri, self sub id).
            assertEquals(1, QueueEngineTestHarness.recordedRequests.size());
            final dev.bipinnatus.messaging.core.domain.SmsSendRequest sent =
                    QueueEngineTestHarness.recordedRequests.get(0);
            assertEquals(RECIPIENT_1, sent.getRecipient());
            assertEquals(SMS_TEXT, sent.getText());
            assertEquals((int) ParticipantData.DEFAULT_SELF_SUB_ID, sent.getSubId());
            assertEquals(Telephony.Sms.CONTENT_URI + "/1", sent.getSmsMessageUri());
            assertNull(sent.getServiceCenter());

            // Telephony-first updates from the engine: one for SENDING, one for COMPLETE, both
            // MESSAGE_TYPE_SENT (TelephonySmsGatewayImpl.updateSmsSendingStatus mapping).
            final ShadowContentResolver shadowResolver =
                    Shadows.shadowOf(rule.getApplicationContext().getContentResolver());
            assertEquals(1, shadowResolver.getInsertStatements().size());
            assertEquals(2, shadowResolver.getUpdateStatements().size());
            for (final ShadowContentResolver.UpdateStatement update
                    : shadowResolver.getUpdateStatements()) {
                assertEquals(Uri.parse(Telephony.Sms.CONTENT_URI + "/1"), update.getUri());
                assertEquals(Telephony.Sms.MESSAGE_TYPE_SENT,
                        ((Number) update.getContentValues().get(Telephony.Sms.TYPE)).intValue());
            }

            // queueActions succeeded -> scheduleProcessPendingMessagesAction returned with no
            // alarm registered (unregister ran first) - unchanged from the legacy inline path.
            assertEquals(0, Shadows.shadowOf(rule.getApplicationContext()
                    .getSystemService(AlarmManager.class)).getScheduledAlarms().size());
        } finally {
            QueueEngineTestHarness.clear();
        }
    }

    /**
     * Y3 ADR-0002 UPDATE (replaces insertSmsWithoutActiveSimFastFailsPendingMessage; ADR-0002
     * "Phase 3 确认" item 1, the queue-black-hole fix): with the default self participant
     * inactive (sim_slot_id = INVALID_SLOT_ID, the bootstrap state) the pending pass NO LONGER
     * executes the freshly inserted row. The legacy selector stops without selecting and without
     * failing (ProcessPendingMessagesAction.findNextMessageToSend, "Y3" comment block), the row
     * stays YET_TO_SEND for the queue engine (whose readiness is subscription validity, not the
     * slot column), and no retry alarm is armed for the inactive self.
     */
    @Test
    public void insertSmsWithoutActiveSimLeavesMessageQueuedNotFailed() throws Exception {
        SendChainTestSupport.resetParticipantIdCaches();
        final String[] conversationHolder = new String[1];
        final MessageData returned = onDb(db -> {
            // Deliberately NO activateDefaultSelf: sim_slot_id stays INVALID_SLOT_ID.
            final String conversationId = SendChainTestSupport.createConversation(
                    db, THREAD_ID, RECIPIENT_1);
            conversationHolder[0] = conversationId;
            final String selfId = SendChainTestSupport.defaultSelfId(db);
            final MessageData draft =
                    MessageData.createDraftSmsMessage(conversationId, selfId, SMS_TEXT);
            return (MessageData) SendChainTestSupport.parcelInsertAction(draft).executeAction();
        });

        assertNotNull(returned);
        // Single-recipient insert: the caller's draft object is untouched (no id assigned).
        assertNull(returned.getMessageId());
        final Map<String, Object> row = onDb(db -> SendChainTestSupport.queryFirst(db,
                DatabaseHelper.MESSAGES_TABLE,
                MessageColumns.CONVERSATION_ID + "=?",
                new String[] { conversationHolder[0] },
                new String[] { MessageColumns._ID, MessageColumns.STATUS,
                        MessageColumns.SMS_MESSAGE_URI }));
        // NEW (ADR-0002 item 1): the black-hole execution is gone - the row stays queued.
        assertEquals((long) MessageData.BUGLE_STATUS_OUTGOING_YET_TO_SEND,
                SendChainTestSupport.longValue(row, MessageColumns.STATUS));
        // The telephony identity is preserved for the engine to dispatch later.
        assertEquals(Telephony.Sms.CONTENT_URI + "/1",
                SendChainTestSupport.stringValue(row, MessageColumns.SMS_MESSAGE_URI));

        // bugle-only so far: exactly the one telephony insert from the insert step, no updates.
        final ShadowContentResolver shadowResolver =
                Shadows.shadowOf(rule.getApplicationContext().getContentResolver());
        assertEquals(1, shadowResolver.getInsertStatements().size());
        assertEquals(0, shadowResolver.getUpdateStatements().size());
        assertEquals((long) Telephony.Sms.MESSAGE_TYPE_SENT,
                ((Number) shadowResolver.getInsertStatements().get(0).getContentValues()
                        .get(Telephony.Sms.TYPE)).intValue());

        // Nothing dispatchable and no SMS role -> no retry alarm
        // (scheduleProcessPendingMessagesAction lines 126-134).
        assertEquals(0, Shadows.shadowOf(rule.getApplicationContext()
                .getSystemService(AlarmManager.class)).getScheduledAlarms().size());
    }
}
