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

import android.content.ContentResolver;
import android.content.ContentValues;
import android.database.Cursor;
import android.provider.Telephony;
import android.telephony.SmsManager;

import com.android.messaging.CharacterizationTestApplication;
import com.android.messaging.CharacterizationTestRule;
import com.android.messaging.datamodel.DatabaseHelper;
import com.android.messaging.datamodel.DatabaseHelper.ConversationColumns;
import com.android.messaging.datamodel.DatabaseHelper.MessageColumns;
import com.android.messaging.datamodel.DatabaseWrapper;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowSmsManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * W1a smoke proof: the legacy engine (bugle_db + Action + shadows) runs end-to-end in plain JVM
 * unit tests, with ActionService/JobIntentService bypassed via synchronous direct execution of
 * {@code Action.executeAction()} from the {@code com.android.messaging.datamodel.action} package.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = CharacterizationTestApplication.class)
public class SmokeCharacterizationTest {

    @Rule
    public final CharacterizationTestRule rule = new CharacterizationTestRule();

    /** 1) The rule bootstrapped a real bugle_db with the five legacy tables. */
    @Test
    public void bugleDbBootstrapsAllFiveTables() throws Exception {
        final List<String> tables = rule.runOffMainThread(() -> {
            final DatabaseWrapper db = DatabaseHelper.getInstance(rule.getApplicationContext()).getDatabase();
            final List<String> names = new ArrayList<>();
            try (Cursor cursor = db.query("sqlite_master", new String[] { "name" },
                    "type='table'", null, null, null, null)) {
                while (cursor.moveToNext()) {
                    names.add(cursor.getString(0));
                }
            }
            return names;
        });
        assertTrue(tables.containsAll(Arrays.asList(
                DatabaseHelper.CONVERSATIONS_TABLE,
                DatabaseHelper.MESSAGES_TABLE,
                DatabaseHelper.PARTS_TABLE,
                DatabaseHelper.PARTICIPANTS_TABLE,
                DatabaseHelper.CONVERSATION_PARTICIPANTS_TABLE)));
    }

    /**
     * 2) A real chain runs against the real database and the telephony side effects show up in
     * ShadowContentResolver. The repository mark-conversation-read path is used because
     * it walks the whole chain (its MarkAsReadAction origin, deleted in S7b L2.3b; seam
     * retired in S12 for the RoomConversationRepository direct chain):
     * bugle_db read (thread id lookup) -> telephony Sms/Mms update -> bugle_db update ->
     * notification refresh.
     */
    @Test
    public void markAsReadActionExecutesAgainstRealDbAndTelephony() throws Exception {
        // Seed: conversation 1 bound to telephony thread 42, holding one unread+unseen message.
        rule.runOffMainThread(() -> {
            final DatabaseWrapper db = DatabaseHelper.getInstance(rule.getApplicationContext()).getDatabase();
            final ContentValues conversation = new ContentValues();
            conversation.put(ConversationColumns._ID, 1L);
            conversation.put(ConversationColumns.SMS_THREAD_ID, 42L);
            db.insert(DatabaseHelper.CONVERSATIONS_TABLE, null, conversation);

            final ContentValues message = new ContentValues();
            message.put(MessageColumns.CONVERSATION_ID, 1L);
            message.put(MessageColumns.READ, 0);
            message.put(MessageColumns.SEEN, 0);
            message.put(MessageColumns.RECEIVED_TIMESTAMP, System.currentTimeMillis());
            db.insert(DatabaseHelper.MESSAGES_TABLE, null, message);
        });

        // S12 harness note: the LegacyConversationOperationsImpl seam is retired; the same
        // "synchronous direct execution bypassing ActionService" form now runs the real
        // RoomConversationRepository chain (Room direct write + real TelephonySmsGatewayImpl,
        // notification/UI faces are bridge no-ops judged in core/data). The call runs via
        // runBlocking on the rule worker thread; the repository's internal withContext(IO)
        // reproduces the action-thread execution. The db-state / telephony assertions below
        // are unchanged.
        final dev.bipinnatus.messaging.core.domain.ConversationRepository repository =
                SmokeTestCoroutinesBridgeKt.buildMarkReadChainForCharacterization(
                        rule.getRoomDatabase(), rule.getApplicationContext());
        rule.runOffMainThread(() -> {
            SmokeTestCoroutinesBridgeKt.runBlockingMarkConversationRead(repository, "1");
            return null;
        });

        // bugle_db: the message is now read+seen.
        rule.runOffMainThread(() -> {
            try (Cursor cursor = DatabaseHelper.getInstance(rule.getApplicationContext()).getDatabase().query(
                    DatabaseHelper.MESSAGES_TABLE,
                    new String[] { MessageColumns.READ, MessageColumns.SEEN },
                    MessageColumns.CONVERSATION_ID + "=1", null, null, null, null)) {
                assertTrue(cursor.moveToFirst());
                assertEquals(1, cursor.getInt(cursor.getColumnIndexOrThrow(MessageColumns.READ)));
                assertEquals(1, cursor.getInt(cursor.getColumnIndexOrThrow(MessageColumns.SEEN)));
            }
        });

        // telephony: MmsUtils.updateSmsReadStatus updated both the Sms and the Mms provider.
        final ShadowContentResolver shadowResolver =
                Shadows.shadowOf(rule.getApplicationContext().getContentResolver());
        boolean sawSmsUpdate = false;
        boolean sawMmsUpdate = false;
        for (ShadowContentResolver.UpdateStatement statement
                : shadowResolver.getUpdateStatements()) {
            if (Telephony.Sms.CONTENT_URI.equals(statement.getUri())) {
                sawSmsUpdate = true;
            }
            if (Telephony.Mms.CONTENT_URI.equals(statement.getUri())) {
                sawMmsUpdate = true;
            }
        }
        assertTrue("expected an update statement against Telephony.Sms", sawSmsUpdate);
        assertTrue("expected an update statement against Telephony.Mms", sawMmsUpdate);

        // S7b L2.2 harness note: the original flow also notified the per-conversation messages
        // URI on MessagingContentProvider. The provider and its notify broadcasts are deleted
        // in L2.2 (readers migrated to the Room invalidation bridge), so the
        // ShadowContentResolver notified-uri observation that asserted on that broadcast was
        // removed with the dead infrastructure. The db-state and telephony assertions above
        // are unchanged.
    }

    /** 3) The telephony shadows accept seed data and expose it for assertions. */
    @Test
    public void telephonyShadowsCanBeFedAndRecorded() {
        // ShadowSmsManager records outgoing sends.
        final SmsManager smsManager = SmsManager.getDefault();
        smsManager.sendTextMessage("5551234", null, "hello shadows", null, null);
        assertEquals("hello shadows",
                Shadows.shadowOf(smsManager).getLastSentTextMessageParams().getText());

        // ShadowContentResolver records raw provider updates and change notifications.
        final ContentResolver resolver = rule.getApplicationContext().getContentResolver();
        final ContentValues values = new ContentValues();
        values.put("read", 1);
        resolver.update(Telephony.Sms.CONTENT_URI, values, "thread_id=7", null);
        resolver.notifyChange(Telephony.Sms.CONTENT_URI, null);

        final ShadowContentResolver shadow = Shadows.shadowOf(resolver);
        assertFalse(shadow.getUpdateStatements().isEmpty());
        assertFalse(shadow.getNotifiedUris().isEmpty());
        assertNotNull(Shadows.shadowOf(smsManager));
    }
}
