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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Looper;
import android.os.Parcelable;
import android.provider.Telephony.Sms;
import android.telephony.SmsMessage;
import android.telephony.SubscriptionManager;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.android.messaging.CharacterizationTestApplication;
import com.android.messaging.CharacterizationTestRule;
import com.android.messaging.datamodel.BugleDatabaseOperations;
import com.android.messaging.datamodel.DatabaseHelper;
import com.android.messaging.datamodel.DatabaseHelper.ConversationColumns;
import com.android.messaging.datamodel.DatabaseHelper.MessageColumns;
import com.android.messaging.datamodel.DatabaseHelper.ParticipantColumns;
import com.android.messaging.datamodel.data.MessageData;
import com.android.messaging.datamodel.data.ParticipantData;
import com.android.messaging.receiver.SmsReceiver;
import com.android.messaging.ui.ClassZeroActivity;
import com.android.messaging.ui.UIIntents;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.fakes.BaseCursor;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowContentResolver.InsertStatement;
import org.robolectric.shadows.ShadowSubscriptionManager;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * W1c: characterization of the SMS receive chain (phase-1.md "接收 SMS" row), locking the CURRENT
 * behavior of:
 * <ul>
 *   <li>The SMS receive use case executed directly (values built exactly the way
 *       {@code SmsReceiver.deliverSmsMessages} builds them; S7b L2.3d: the
 *       ReceiveSmsMessageAction wrapper is deleted, the harness calls the use case).</li>
 *   <li>{@code BugleDatabaseOperations.updateConversationMetadataInTransaction} auto-switch
 *       selfId semantics on a two-SIM device.</li>
 *   <li>{@code SmsReceiver.deliverSmsMessages} CLASS_0 branch (no DB write, ClassZeroActivity
 *       instead).</li>
 * </ul>
 * Every assertion cites the legacy method + line in the comment above it.
 *
 * <p>Y4 (phase-3 receive flip): the action's SMS insert branch is now delegated to
 * {@code dev.bipinnatus.messaging.core.data.receive.ReceiveSmsUseCase}, which reuses the legacy
 * BugleDatabaseOperations.*InTransaction series verbatim through LegacySmsReceiveOperationsImpl.
 * All end-state assertions below are UNCHANGED from W1c (they lock the same DB/telephony/
 * notification/broadcast outcomes; the delegation is transparent to them - registration table
 * y4-report §6, category (A) with zero assertion drift). The only mechanical change is the
 * harness: Robolectric tests run without Hilt, so the real use case (real :app adapter + real
 * ContentResolver gateway) is installed into {@code ReceiveSmsAccess.testOverride} per test
 * ({@link ReceiveSmsTestHarness}, same discipline as QueueEngineTestHarness for the engine).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = CharacterizationTestApplication.class)
public class ReceiveSmsMessageActionCharacterizationTest {

    @Rule
    public final CharacterizationTestRule rule = new CharacterizationTestRule();

    @Before
    public void resetLegacyStaticParticipantCaches() throws Exception {
        // Infra gap workaround: CharacterizationTestRule rebuilds bugle_db per test, but two
        // participant-id caches are plain statics on the sandbox classloader and survive across
        // tests. Without this reset, test N+1 reuses participant ROW IDS recorded during test N,
        // so the fresh database has no such rows and the action chain dies with NPEs
        // (BugleDatabaseOperations.java:70, ParticipantData.java:48). Reflection stays in the
        // test source set: src/** is untouched.
        clearStaticMap(BugleDatabaseOperations.class
                .getDeclaredField("sNormalizedPhoneNumberToParticipantIdCache"));
        clearStaticMap(ParticipantData.class.getDeclaredField("sSubIdtoParticipantIdCache"));
        // Y4 flip: install the real use case chain into the ReceiveSmsAccess test seam.
        ReceiveSmsTestHarness.install(rule);
    }

    @After
    public void clearReceiveUseCaseOverride() {
        ReceiveSmsTestHarness.clear();
    }

    private static void clearStaticMap(final Field field) throws Exception {
        field.setAccessible(true);
        synchronized (field.get(null)) {
            ((Map<?, ?>) field.get(null)).clear();
        }
    }

    private static final String SENDER = "15557654321";
    private static final String BODY = "hello from the wire";
    // S13② re-anchor: the modern notification face reads unreadMessages with a 3-day age
    // cutoff (NotificationDao.kt:15-19, S11 registered difference) — a fixed 2025 timestamp
    // would be cut from the notification row set. A fresh receive is the behavior this
    // characterization models, so DATE is "test start minus one minute"; every assertion
    // below still compares equality against this constant, so no clock dependence enters.
    private static final long DATE = System.currentTimeMillis() - 60_000L;
    private static final long THREAD_ID = 42L;
    private static final int SUB_ID_1 = 1;
    private static final int SUB_ID_2 = 2;

    /** Telephony.Threads.getOrCreateThreadId query target (MmsSmsUtils.java:151-152). */
    private static final Uri THREAD_ID_URI = Uri.parse("content://mms-sms/threadID");

    /**
     * ContentValues built exactly like SmsReceiver.deliverSmsMessages does:
     * MmsUtils.parseReceivedSmsMessage (MmsUtils.java:986-1007) + the four puts in
     * deliverSmsMessages (SmsReceiver.java:127-132).
     */
    private static ContentValues deliverSmsMessagesStyleValues(final int subId) {
        final ContentValues messageValues = new ContentValues();
        // MmsUtils.parseReceivedSmsMessage (MmsUtils.java:991-1004)
        messageValues.put(Sms.ADDRESS, SENDER);
        messageValues.put(Sms.BODY, BODY);
        messageValues.put(Sms.DATE_SENT, DATE); // hasSmsDateSentColumn() == true in tests
        messageValues.put(Sms.PROTOCOL, 0);
        messageValues.put(Sms.REPLY_PATH_PRESENT, 0);
        messageValues.put(Sms.SERVICE_CENTER, "+15550001111");
        messageValues.put(Sms.ERROR_CODE, 0);
        // SmsReceiver.deliverSmsMessages (SmsReceiver.java:127-132)
        messageValues.put(Sms.Inbox.DATE, DATE);
        messageValues.put(Sms.Inbox.READ, 0);
        messageValues.put(Sms.Inbox.SEEN, 0);
        messageValues.put(Sms.SUBSCRIPTION_ID, subId);
        return messageValues;
    }

    /**
     * Two active subscriptions + default SMS sub id, so the receive chain behaves like the MSIM
     * device it was written for (PhoneUtils.getEffectiveSubId, PhoneUtils.java:193-198).
     */
    private void setupTwoSimDevice() {
        final ShadowSubscriptionManager shadow = Shadows.shadowOf(
                rule.getApplicationContext().getSystemService(SubscriptionManager.class));
        shadow.setActiveSubscriptionInfoList(new ArrayList<>(List.of(
                ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder()
                        .setId(SUB_ID_1).setSimSlotIndex(0).setIccId("icc1")
                        .setCountryIso("us").setNumber("+15550000001")
                        .setDisplayName("SIM1").buildSubscriptionInfo(),
                ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder()
                        .setId(SUB_ID_2).setSimSlotIndex(1).setIccId("icc2")
                        .setCountryIso("us").setNumber("+15550000002")
                        .setDisplayName("SIM2").buildSubscriptionInfo())));
        ShadowSubscriptionManager.setDefaultSmsSubscriptionId(SUB_ID_1);
    }

    /**
     * The action resolves the telephony thread id through a provider query
     * (MmsSmsUtils.Threads.getOrCreateThreadId, MmsSmsUtils.java:182-199) which throws
     * IllegalArgumentException when the cursor is null; register a single-row cursor so the
     * legacy code sees a stable thread id. The query Uri is THREAD_ID_CONTENT_URI plus a
     * "recipient" query parameter (MmsSmsUtils.java:184-192), and ShadowContentResolver keys
     * registered cursors by full Uri equality - hence the appended parameter.
     */
    private void registerThreadIdCursor(final long threadId) {
        final Uri queryUri = THREAD_ID_URI.buildUpon()
                .appendQueryParameter("recipient", SENDER).build();
        Shadows.shadowOf(rule.getApplicationContext().getContentResolver())
                .setCursor(queryUri, new SingleRowLongCursor(threadId));
    }

    private void executeReceive(final int subId) throws Exception {
        // S7b L2.3d harness note: ReceiveSmsMessageAction is deleted; the equivalent form of
        // "execute the action body" is the direct ReceiveSmsAccess.receiveSms call (the action
        // body's real leg, installed into the test seam by ReceiveSmsTestHarness). The old
        // trailing schedule leg is the dead hand-off replaced by the engine trigger in the
        // receivers (unobserved by the assertions below, which lock DB/telephony/notification
        // outcomes only). ReceiveSmsMessageAction(ContentValues) was public
        // (ReceiveSmsMessageAction.java:55-57); SmsReceiver.deliverSmsMessages starts the
        // direct form the same way (SmsReceiver.java:137-138).
        rule.runOffMainThread(() -> {
            dev.bipinnatus.messaging.core.data.di.ReceiveSmsAccess.receiveSms(
                    rule.getApplicationContext(), deliverSmsMessagesStyleValues(subId));
            return null;
        });
    }

    /**
     * 1) Full happy path: one action run inserts into the telephony inbox (recorded by
     * ShadowContentResolver), lands the bugle message with INCOMING_COMPLETE, creates the
     * conversation (snippet + sort timestamp), creates sender + default-self + message-self
     * participants, and posts the "new message" notification.
     */
    @Test
    public void receiveActionInsertsTelephonyInboxBugleMessageConversationAndNotifies()
            throws Exception {
        setupTwoSimDevice();
        registerThreadIdCursor(THREAD_ID);

        executeReceive(SUB_ID_2);

        // --- telephony inbox insert -------------------------------------------
        // ReceiveSmsMessageAction.java:117-118
        //   context.getContentResolver().insert(Sms.Inbox.CONTENT_URI, messageValues)
        final ShadowContentResolver shadowResolver =
                Shadows.shadowOf(rule.getApplicationContext().getContentResolver());
        assertEquals("the only ContentResolver insert is the telephony inbox row",
                1, shadowResolver.getInsertStatements().size());
        final InsertStatement inboxInsert = shadowResolver.getInsertStatements().get(0);
        assertEquals(Sms.Inbox.CONTENT_URI, inboxInsert.getUri());
        final ContentValues inserted = inboxInsert.getContentValues();
        // Key columns per the ticket: address / body / date / subscription_id.
        assertEquals(SENDER, inserted.getAsString(Sms.ADDRESS));
        assertEquals(BODY, inserted.getAsString(Sms.BODY));
        assertEquals(Long.valueOf(DATE), inserted.getAsLong(Sms.Inbox.DATE));
        assertEquals(Integer.valueOf(SUB_ID_2), inserted.getAsInteger(Sms.SUBSCRIPTION_ID));
        // The action computed the thread id (MmsSmsUtils.Threads.getOrCreateThreadId,
        // ReceiveSmsMessageAction.java:88-89) and threaded it into the telephony row.
        assertEquals(Long.valueOf(THREAD_ID), inserted.getAsLong(Sms.THREAD_ID));
        // Surprise (ReceiveSmsMessageAction.java:107-114): the telephony row keeps READ=0 but is
        // unconditionally marked SEEN=1 ("incoming messages are marked as seen in the telephony
        // db"), while the bugle row below records read=0/seen=0.
        assertEquals(Integer.valueOf(0), inserted.getAsInteger(Sms.Inbox.READ));
        assertEquals(Integer.valueOf(1), inserted.getAsInteger(Sms.Inbox.SEEN));

        // ShadowContentResolver.insert returns "<uri>/<1 + nextDatabaseIdForInserts>".
        final String telephonyUri = inboxInsert.getUri() + "/1";

        // --- bugle messages row ------------------------------------------------
        rule.runOffMainThread(() -> {
            try (Cursor cursor = DatabaseHelper.getInstance(rule.getApplicationContext()).getDatabase().query(
                    DatabaseHelper.MESSAGES_TABLE,
                    new String[] { MessageColumns.STATUS, MessageColumns.READ,
                            MessageColumns.SEEN, MessageColumns.CONVERSATION_ID,
                            MessageColumns.SMS_MESSAGE_URI, MessageColumns.RECEIVED_TIMESTAMP },
                    null, null, null, null, null)) {
                assertEquals("exactly one bugle message row", 1, cursor.getCount());
                assertTrue(cursor.moveToFirst());
                // MessageData.createReceivedSmsMessage (MessageData.java:288):
                // mStatus = BUGLE_STATUS_INCOMING_COMPLETE (100).
                assertEquals(MessageData.BUGLE_STATUS_INCOMING_COMPLETE,
                        cursor.getInt(cursor.getColumnIndexOrThrow(MessageColumns.STATUS)));
                // seen/read were false: not focused, not observable, not blocked
                // (ReceiveSmsMessageAction.java:107-110).
                assertEquals(0, cursor.getInt(cursor.getColumnIndexOrThrow(MessageColumns.READ)));
                assertEquals(0, cursor.getInt(cursor.getColumnIndexOrThrow(MessageColumns.SEEN)));
                // ReceiveSmsMessageAction.java:147-148 stores the telephony insert uri.
                assertEquals(telephonyUri, cursor.getString(
                        cursor.getColumnIndexOrThrow(MessageColumns.SMS_MESSAGE_URI)));
                assertEquals(DATE, cursor.getLong(
                        cursor.getColumnIndexOrThrow(MessageColumns.RECEIVED_TIMESTAMP)));
                assertEquals("1", cursor.getString(
                        cursor.getColumnIndexOrThrow(MessageColumns.CONVERSATION_ID)));
            }
        });

        // Text part stored (MessagePartData.createTextMessagePart, MessageData.java:292,
        // persisted by insertNewMessageInTransaction, BugleDatabaseOperations.java:1035).
        rule.runOffMainThread(() -> {
            try (Cursor cursor = DatabaseHelper.getInstance(rule.getApplicationContext()).getDatabase().query(
                    DatabaseHelper.PARTS_TABLE,
                    new String[] { "text" }, null, null, null, null, null)) {
                assertEquals(1, cursor.getCount());
                assertTrue(cursor.moveToFirst());
                assertEquals(BODY, cursor.getString(0));
            }
        });

        // --- conversation row ---------------------------------------------------
        rule.runOffMainThread(() -> {
            try (Cursor cursor = DatabaseHelper.getInstance(rule.getApplicationContext()).getDatabase().query(
                    DatabaseHelper.CONVERSATIONS_TABLE,
                    new String[] { ConversationColumns._ID, ConversationColumns.SMS_THREAD_ID,
                            ConversationColumns.SNIPPET_TEXT, ConversationColumns.SORT_TIMESTAMP,
                            ConversationColumns.PARTICIPANT_COUNT,
                            ConversationColumns.CURRENT_SELF_ID },
                    null, null, null, null, null)) {
                assertEquals("exactly one conversation", 1, cursor.getCount());
                assertTrue(cursor.moveToFirst());
                assertEquals(THREAD_ID, cursor.getLong(
                        cursor.getColumnIndexOrThrow(ConversationColumns.SMS_THREAD_ID)));
                // updateConversationMetadataInTransaction -> snippet
                // (addSnippetTextAndPreviewToContentValues, BugleDatabaseOperations.java:581).
                assertEquals(BODY, cursor.getString(
                        cursor.getColumnIndexOrThrow(ConversationColumns.SNIPPET_TEXT)));
                // SORT_TIMESTAMP = message received time (BugleDatabaseOperations.java:527).
                assertEquals(DATE, cursor.getLong(
                        cursor.getColumnIndexOrThrow(ConversationColumns.SORT_TIMESTAMP)));
                // Surprise: PARTICIPANT_COUNT counts SENDERS only - getOrCreateConversation
                // passes [rawSender] (BugleDatabaseOperations.java:190-192) and
                // createConversationInTransaction stores participants.size()
                // (BugleDatabaseOperations.java:359); the self id lives in CURRENT_SELF_ID.
                assertEquals(1, cursor.getInt(
                        cursor.getColumnIndexOrThrow(ConversationColumns.PARTICIPANT_COUNT)));
            }
        });

        // --- participants --------------------------------------------------------
        // Three rows after one receive: (a) the DEFAULT self participant seeded by DB bootstrap
        // (DatabaseHelper.java:778-780, sub -1, destinations NULL), (b) the raw sender
        // (sub OTHER_THAN_SELF = -2, ParticipantData.getFromRawPhone:204), created during
        // getOrCreateConversationFromRecipient (BugleDatabaseOperations.java:219-229), and
        // (c) the message self for SUB_ID_2 (ReceiveSmsMessageAction.java:144-145).
        final List<String> participants = new ArrayList<>();
        rule.runOffMainThread(() -> {
            try (Cursor cursor = DatabaseHelper.getInstance(rule.getApplicationContext()).getDatabase().query(
                    DatabaseHelper.PARTICIPANTS_TABLE,
                    new String[] { ParticipantColumns.SUB_ID,
                            ParticipantColumns.NORMALIZED_DESTINATION,
                            ParticipantColumns.SEND_DESTINATION },
                    null, null, null, null, null)) {
                while (cursor.moveToNext()) {
                    participants.add(cursor.getInt(0) + "/" + cursor.getString(1)
                            + "/" + cursor.getString(2));
                }
            }
        });
        assertEquals(3, participants.size());
        // The bootstrapped default self row only has sub_id filled in.
        assertTrue("expected default self participant, got " + participants,
                participants.contains("-1/null/null"));
        boolean sawSender = false;
        for (final String row : participants) {
            if (row.startsWith("-2/") && row.contains(SENDER)) {
                sawSender = true;
            }
        }
        assertTrue("expected sender participant " + SENDER + ", got " + participants, sawSender);
        boolean sawMessageSelf = false;
        for (final String row : participants) {
            if (row.startsWith(SUB_ID_2 + "/")) {
                sawMessageSelf = true;
            }
        }
        assertTrue("expected message self participant for sub " + SUB_ID_2 + ", got "
                + participants, sawMessageSelf);

        // --- notification ---------------------------------------------------------
        // ReceiveSmsMessageAction.java:175: BugleNotifications.update(false, conversationId,
        // UPDATE_ALL) -> NotificationManagerCompat.notify(tag, SMS_NOTIFICATION_ID, ...)
        // (BugleNotifications.java:878). S13② re-anchor: the legacy build chain is deleted
        // and the S4 choke forwards to MessagingNotifierImpl, whose notifications are
        // MessagingStyle (postConversationNotification). The forwarding is fire-and-forget
        // (LegacyNotifierBridge GlobalScope(Dispatchers.IO), MessagingNotifierImpl.kt:457-479)
        // — the legacy path posted synchronously on the action thread, the modern one adds a
        // coroutine hop, so the assertion polls instead of reading once (timing, not shape).
        final NotificationManager notificationManager = (NotificationManager)
                rule.getApplicationContext().getSystemService(Context.NOTIFICATION_SERVICE);
        awaitNotificationContaining(notificationManager, BODY);
    }

    /**
     * Observable text surface of the re-anchored (modern) notification: MessagingStyle
     * messages ride {@code EXTRA_MESSAGES} as Bundles keyed "text"; {@code EXTRA_TEXT} is
     * the flat-compat fallback. Either surface containing the body counts — this locks
     * "a notification about this message is up", the W1c end state.
     */
    private static boolean notificationTextContains(final Notification notification,
            final String body) {
        // Surface census (2026-10-27 run): EXTRA_MESSAGES bundles carry the message "text"
        // — green with the flat leg removed; EXTRA_TEXT is kept as a fallback so the lock
        // survives a future compat-surface change.
        final CharSequence flat = notification.extras.getCharSequence(Notification.EXTRA_TEXT);
        if (flat != null && String.valueOf(flat).contains(body)) {
            return true;
        }
        final Parcelable[] messages = notification.extras
                .getParcelableArray(Notification.EXTRA_MESSAGES);
        if (messages != null) {
            for (final Parcelable message : messages) {
                if (message instanceof Bundle) {
                    final CharSequence text = ((Bundle) message).getCharSequence("text");
                    if (text != null && String.valueOf(text).contains(body)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Polls up to 10s for a posted notification whose text surface contains {@code body}. */
    private static void awaitNotificationContaining(final NotificationManager notificationManager,
            final String body) throws Exception {
        final long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            for (final android.service.notification.StatusBarNotification posted
                    : Shadows.shadowOf(notificationManager).getActiveNotifications()) {
                if (notificationTextContains(posted.getNotification(), body)) {
                    return;
                }
            }
            Thread.sleep(50);
        }
        fail("expected a posted notification whose text surface contains \"" + body
                + "\"; active = "
                + java.util.Arrays.toString(
                        Shadows.shadowOf(notificationManager).getActiveNotifications()));
    }

    /**
     * 2) Auto-switch selfId semantics on a two-SIM device: receiving on SIM 2 DOES flip the
     * conversation self id to the SIM 2 self participant.
     */
    @Test
    public void incomingMessageOnSecondSimAutoSwitchesConversationSelfId() throws Exception {
        setupTwoSimDevice();
        registerThreadIdCursor(THREAD_ID);

        // Capture the local broadcast UIIntentsImpl.broadcastConversationSelfIdChange sends
        // (UIIntentsImpl.java:321-327).
        final List<Intent> selfIdBroadcasts = new ArrayList<>();
        final BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(final Context context, final Intent intent) {
                selfIdBroadcasts.add(intent);
            }
        };
        LocalBroadcastManager.getInstance(rule.getApplicationContext()).registerReceiver(
                receiver, new IntentFilter(
                        UIIntents.CONVERSATION_SELF_ID_CHANGE_BROADCAST_ACTION));

        try {
            // Message bound to SIM 2; the conversation was created on the default self (-1).
            executeReceive(SUB_ID_2);
            // LocalBroadcastManager posts deliveries on the main looper.
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        } finally {
            LocalBroadcastManager.getInstance(rule.getApplicationContext())
                    .unregisterReceiver(receiver);
        }

        // The enabling fact: getOrCreateParticipantInTransaction runs
        // ParticipantRefresh.refreshParticipant BEFORE inserting the self participant, and
        // refreshFromSelfProfile fills mSlotId from SubscriptionInfo
        // (ParticipantRefresh.java:419-425 -> ParticipantData.updateSubscriptionInfoForSelfIfChanged:402-426).
        // So the SIM 2 self row lands ACTIVE (sim_slot_id = 1, SIM 2's slot index), which is what
        // makes addSelfIdAutoSwitchInfoToContentValues proceed
        // (BugleDatabaseOperations.java:629-641): conversation effective sub (default SMS sub = 1)
        // != message sub 2 -> auto-switch.
        final AtomicReference<String> sub2SelfId = new AtomicReference<>();
        rule.runOffMainThread(() -> {
            try (Cursor cursor = DatabaseHelper.getInstance(rule.getApplicationContext()).getDatabase().query(
                    DatabaseHelper.PARTICIPANTS_TABLE,
                    new String[] { ParticipantColumns._ID, ParticipantColumns.SIM_SLOT_ID,
                            ParticipantColumns.NORMALIZED_DESTINATION },
                    ParticipantColumns.SUB_ID + "=?",
                    new String[] { Integer.toString(SUB_ID_2) }, null, null, null)) {
                assertTrue("message self participant exists", cursor.moveToFirst());
                sub2SelfId.set(cursor.getString(0));
                assertEquals("SIM 2 self is active: slot comes from SubscriptionInfo",
                        1, cursor.getInt(1));
                assertTrue("SIM 2 self number was refreshed from SubscriptionInfo",
                        cursor.getString(2) != null && cursor.getString(2).length() > 0);
            }
            try (Cursor cursor = DatabaseHelper.getInstance(rule.getApplicationContext()).getDatabase().rawQuery(
                    "SELECT p." + ParticipantColumns.SUB_ID
                            + " FROM " + DatabaseHelper.CONVERSATIONS_TABLE + " c"
                            + " JOIN " + DatabaseHelper.PARTICIPANTS_TABLE
                            + " p ON p." + ParticipantColumns._ID
                            + " = c." + ConversationColumns.CURRENT_SELF_ID,
                    null)) {
                assertTrue(cursor.moveToFirst());
                assertEquals("conversation self id auto-switched to the message SIM",
                        SUB_ID_2, cursor.getInt(0));
            }
        });

        // The switch is announced via the local broadcast (BugleDatabaseOperations.java:549-555).
        assertEquals(1, selfIdBroadcasts.size());
        assertEquals("1", selfIdBroadcasts.get(0)
                .getStringExtra(UIIntents.UI_INTENT_EXTRA_CONVERSATION_ID));
        assertEquals(sub2SelfId.get(), selfIdBroadcasts.get(0)
                .getStringExtra(UIIntents.UI_INTENT_EXTRA_CONVERSATION_SELF_ID));
    }

    /**
     * 2b) Negative control: a message bound to a subscription the system no longer reports as
     * active leaves the conversation self id untouched (the auto-switch bails at
     * "message subscription is no longer active",
     * BugleDatabaseOperations.java:629-632).
     */
    @Test
    public void incomingMessageOnDeactivatedSimKeepsDefaultConversationSelfId() throws Exception {
        // Only SIM 1 is active now; messageValues still claim SUB_ID_2 (a stale sub id).
        final ShadowSubscriptionManager shadow = Shadows.shadowOf(
                rule.getApplicationContext().getSystemService(SubscriptionManager.class));
        shadow.setActiveSubscriptionInfoList(new ArrayList<>(List.of(
                ShadowSubscriptionManager.SubscriptionInfoBuilder.newBuilder()
                        .setId(SUB_ID_1).setSimSlotIndex(0).setIccId("icc1")
                        .setCountryIso("us").setNumber("+15550000001").buildSubscriptionInfo())));
        ShadowSubscriptionManager.setDefaultSmsSubscriptionId(SUB_ID_1);
        registerThreadIdCursor(THREAD_ID);

        final List<Intent> selfIdBroadcasts = new ArrayList<>();
        final BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(final Context context, final Intent intent) {
                selfIdBroadcasts.add(intent);
            }
        };
        LocalBroadcastManager.getInstance(rule.getApplicationContext()).registerReceiver(
                receiver, new IntentFilter(
                        UIIntents.CONVERSATION_SELF_ID_CHANGE_BROADCAST_ACTION));
        try {
            executeReceive(SUB_ID_2);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
        } finally {
            LocalBroadcastManager.getInstance(rule.getApplicationContext())
                    .unregisterReceiver(receiver);
        }

        final AtomicReference<String> defaultSelfId = new AtomicReference<>();
        rule.runOffMainThread(() -> {
            try (Cursor cursor = DatabaseHelper.getInstance(rule.getApplicationContext()).getDatabase().query(
                    DatabaseHelper.PARTICIPANTS_TABLE,
                    new String[] { ParticipantColumns._ID, ParticipantColumns.SIM_SLOT_ID },
                    ParticipantColumns.SUB_ID + "=?",
                    new String[] { Integer.toString(SUB_ID_2) }, null, null, null)) {
                assertTrue("message self participant still exists", cursor.moveToFirst());
                assertEquals("but it is inactive: no SubscriptionInfo to refresh from",
                        ParticipantData.INVALID_SLOT_ID, cursor.getInt(1));
            }
            try (Cursor cursor = DatabaseHelper.getInstance(rule.getApplicationContext()).getDatabase().rawQuery(
                    "SELECT p." + ParticipantColumns._ID + ", p." + ParticipantColumns.SUB_ID
                            + " FROM " + DatabaseHelper.CONVERSATIONS_TABLE + " c"
                            + " JOIN " + DatabaseHelper.PARTICIPANTS_TABLE
                            + " p ON p." + ParticipantColumns._ID
                            + " = c." + ConversationColumns.CURRENT_SELF_ID,
                    null)) {
                assertTrue(cursor.moveToFirst());
                defaultSelfId.set(cursor.getString(0));
                assertEquals("conversation self id still the default self",
                        ParticipantData.DEFAULT_SELF_SUB_ID, cursor.getInt(1));
            }
        });

        // Quirk (BugleDatabaseOperations.java:541-543 vs 549-555): the boolean return of
        // addSelfIdAutoSwitchInfoToContentValues is IGNORED, so the broadcast still fires -
        // announcing the UNCHANGED default self id.
        assertEquals(1, selfIdBroadcasts.size());
        assertEquals(defaultSelfId.get(), selfIdBroadcasts.get(0)
                .getStringExtra(UIIntents.UI_INTENT_EXTRA_CONVERSATION_SELF_ID));
    }

    /**
     * 3) CLASS_0 branch: SmsReceiver.deliverSmsMessages routes a class-0 message to
     * ClassZeroActivity and never touches either database (SmsReceiver.java:134-135).
     */
    @Test
    public void deliverSmsMessagesRoutesClassZeroToActivityWithoutAnyDbWrite() throws Exception {
        setupTwoSimDevice();
        registerThreadIdCursor(THREAD_ID);

        // SMS-DELIVER PDU, GSM 7-bit text "hi", TP-DCS 0xF0 => message class CLASS_0.
        // Octets: SCA (07 91 + BCD digits) | first octet 0x04 (SMS-DELIVER) | TP-OA |
        // TP-PID 00 | TP-DCS F0 | TP-SCTS (7) | TP-UDL 02 | TP-UD "hi" packed.
        final byte[] pdu = hexToBytes(
                "079151552103 00F0".replace(" ", "")   // SCA: +15551230000
                        + "04"
                        + "0B915155674523F1"                    // TP-OA: +15557654321
                        + "00"                                  // TP-PID
                        + "F0"                                  // TP-DCS: class 0
                        + "61900321112233"                      // TP-SCTS
                        + "02"                                  // TP-UDL = 2 septets
                        + "E834");                              // "hi"
        final SmsMessage classZeroMessage = SmsMessage.createFromPdu(pdu);
        assertEquals("PDU must decode to CLASS_0",
                SmsMessage.MessageClass.CLASS_0, classZeroMessage.getMessageClass());

        // SmsReceiver.deliverSmsMessages (SmsReceiver.java:117-139), the static delivery path.
        SmsReceiver.deliverSmsMessages(rule.getApplicationContext(), SUB_ID_2, 0,
                new SmsMessage[] { classZeroMessage });

        // SmsReceiver.java:134-135: Factory.get().getUIIntents().launchClassZeroActivity(...)
        // -> UIIntentsImpl.java:237-241 context.startActivity(...).
        final Intent started = Shadows.shadowOf(
                (android.app.Application) rule.getApplicationContext()).getNextStartedActivity();
        assertNotNull("expected ClassZeroActivity to be started", started);
        assertEquals(ClassZeroActivity.class.getName(),
                started.getComponent().getClassName());
        // The parsed values travel with the intent (UIIntentsImpl.java:239). The display
        // originating address from the PDU is the international form (+ prefix).
        final ContentValues extras =
                started.getParcelableExtra(UIIntents.UI_INTENT_EXTRA_MESSAGE_VALUES);
        assertNotNull(extras);
        assertEquals("+" + SENDER, extras.getAsString(Sms.ADDRESS));

        // CLASS_0 never enqueues the ReceiveSmsMessageAction: no telephony insert ...
        assertTrue("no telephony inbox insert on the CLASS_0 path",
                Shadows.shadowOf(rule.getApplicationContext().getContentResolver())
                        .getInsertStatements().isEmpty());
        // ... and no bugle rows at all. (The participants table keeps exactly the ONE default
        // self row that DatabaseHelper.createDatabase seeds at bootstrap,
        // DatabaseHelper.java:778-780 - CLASS_0 must not add anything.)
        assertTableEmpty(DatabaseHelper.MESSAGES_TABLE);
        assertTableEmpty(DatabaseHelper.CONVERSATIONS_TABLE);
        rule.runOffMainThread(() -> {
            try (Cursor cursor = DatabaseHelper.getInstance(rule.getApplicationContext()).getDatabase().query(
                    DatabaseHelper.PARTICIPANTS_TABLE, null, null, null, null, null, null)) {
                assertEquals("only the bootstrapped default self participant exists",
                        1, cursor.getCount());
            }
        });
        // No notification either (BugleNotifications.update only runs from the action).
        assertEquals(0, Shadows.shadowOf((NotificationManager) rule.getApplicationContext()
                .getSystemService(Context.NOTIFICATION_SERVICE))
                .getActiveNotifications().length);
    }

    /** 4) Second message on the same thread reuses conversation and participants. */
    @Test
    public void secondMessageOnSameThreadReusesConversationAndSender() throws Exception {
        setupTwoSimDevice();
        registerThreadIdCursor(THREAD_ID);

        executeReceive(SUB_ID_2);
        executeReceive(SUB_ID_2);

        // getExistingConversation (BugleDatabaseOperations.java:248-266) matches on
        // SMS_THREAD_ID, so both messages land in the same conversation.
        rule.runOffMainThread(() -> {
            try (Cursor cursor = DatabaseHelper.getInstance(rule.getApplicationContext()).getDatabase().query(
                    DatabaseHelper.MESSAGES_TABLE,
                    new String[] { MessageColumns.CONVERSATION_ID },
                    null, null, null, null, null)) {
                assertEquals(2, cursor.getCount());
                while (cursor.moveToNext()) {
                    assertEquals("1", cursor.getString(0));
                }
            }
            try (Cursor cursor = DatabaseHelper.getInstance(rule.getApplicationContext()).getDatabase().query(
                    DatabaseHelper.PARTICIPANTS_TABLE, null, null, null, null, null, null)) {
                assertEquals("sender/self participants are reused, no new rows",
                        3, cursor.getCount());
            }
        });
    }

    private void assertTableEmpty(final String table) throws Exception {
        rule.runOffMainThread(() -> {
            try (Cursor cursor = DatabaseHelper.getInstance(rule.getApplicationContext()).getDatabase().query(
                    table, new String[] { "1" }, null, null, null, null, null)) {
                assertEquals(table + " must be empty", 0, cursor.getCount());
            }
        });
    }

    private static byte[] hexToBytes(final String hex) {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    /** Minimal single-row cursor: getOrCreateThreadId only calls moveToFirst + getLong(0). */
    private static class SingleRowLongCursor extends BaseCursor {
        private final long mValue;

        SingleRowLongCursor(final long value) {
            mValue = value;
        }

        @Override
        public int getCount() {
            return 1;
        }

        @Override
        public boolean moveToFirst() {
            return true;
        }

        @Override
        public boolean moveToNext() {
            return false;
        }

        @Override
        public boolean moveToPosition(final int position) {
            return position == 0;
        }

        @Override
        public long getLong(final int columnIndex) {
            return mValue;
        }

        @Override
        public boolean isAfterLast() {
            return false;
        }

        @Override
        public boolean isBeforeFirst() {
            return false;
        }

        @Override
        public void close() {
            // no-op: getOrCreateThreadId uses try-with-resources
            // (MmsSmsUtils.java:200-207) and BaseCursor.close throws.
        }

        @Override
        public boolean isClosed() {
            return false;
        }
    }
}
