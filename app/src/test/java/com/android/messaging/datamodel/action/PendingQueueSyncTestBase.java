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
import android.os.Parcel;

import com.android.messaging.CharacterizationTestRule;
import com.android.messaging.datamodel.DataModel;
import com.android.messaging.datamodel.DatabaseHelper;
import com.android.messaging.datamodel.DatabaseHelper.MessageColumns;
import com.android.messaging.datamodel.DatabaseHelper.ParticipantColumns;
import com.android.messaging.datamodel.DatabaseWrapper;
import com.android.messaging.datamodel.SyncManager;
import com.android.messaging.datamodel.data.ParticipantData;

import org.junit.Before;
import org.junit.Rule;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Shared plumbing for the W1d pending-queue + Sync characterization tests.
 *
 * <p>Inherits the W1a bootstrap (TestFactory + real bugle_db + CharacterizationWorker) via
 * {@link CharacterizationTestRule} and adds helpers specific to ProcessPendingMessagesAction /
 * FixupMessageStatusOnStartupAction / SyncManager:
 * <ul>
 *   <li>direct row seeding into bugle_db (participants / conversations / messages),</li>
 *   <li>reflection entry points into the private static core of
 *       ProcessPendingMessagesAction ({@code findNextMessageToSend}, {@code getNextRetry},
 *       {@code setRetry}) — characterization-only access, src/** stays untouched,</li>
 *   <li>reset of {@link ParticipantData}'s static subId-to-participantId cache, which would
 *       otherwise leak rows from a previous test's database into the current test.</li>
 * </ul>
 */
public class PendingQueueSyncTestBase {
    /** 20 min; BugleGservicesKeys.MESSAGE_RESEND_TIMEOUT_MS_DEFAULT (BugleGservicesKeys.java:40). */
    protected static final long RESEND_WINDOW_MS = 20 * 60 * 1000L;

    /** ProcessPendingMessagesAction.KEY_SUB_ID (private constant; observed value, line 56). */
    protected static final String KEY_SUB_ID = "sub_id";

    @Rule
    public final CharacterizationTestRule rule = new CharacterizationTestRule();

    @Before
    public void resetLegacyStaticParticipantCache() throws Exception {
        // ParticipantData.sSubIdtoParticipantIdCache (ParticipantData.java:48) survives across
        // tests in the same Robolectric sandbox and would map subIds to participant ids of a
        // previous test's database. Clear it so every test resolves ids from its own rows.
        final Field field = ParticipantData.class.getDeclaredField("sSubIdtoParticipantIdCache");
        field.setAccessible(true);
        ((java.util.Map<?, ?>) field.get(null)).clear();
    }

    // ------------------------------------------------------------------ seeding

    /**
     * Makes (or creates) the self participant for {@code subId} ACTIVE, i.e. sim_slot_id != -1
     * (ParticipantData.isActiveSubscription, ParticipantData.java:463-465). The schema-default
     * self participant is created with sim_slot_id DEFAULT(-1) (DatabaseHelper.java:431-432) and
     * is therefore INACTIVE until a participant refresh writes a slot.
     *
     * @return the participant id (bugle participants._id as string)
     */
    protected String seedActiveSelf(final int subId) throws Exception {
        return rule.runOffMainThread(() -> {
            final DatabaseWrapper db = DataModel.get().getDatabase();
            final ContentValues values = new ContentValues();
            if (subId != ParticipantData.DEFAULT_SELF_SUB_ID) {
                values.put(ParticipantColumns.SUB_ID, subId);
                db.insert(DatabaseHelper.PARTICIPANTS_TABLE, null, values);
            }
            // Both branches: write an active slot onto the (freshly inserted or default) row.
            final ContentValues slot = new ContentValues();
            slot.put(ParticipantColumns.SIM_SLOT_ID, 0);
            db.update(DatabaseHelper.PARTICIPANTS_TABLE, slot,
                    ParticipantColumns.SUB_ID + " = ?",
                    new String[] { Integer.toString(subId) });
            return ParticipantData.getParticipantId(db, subId);
        });
    }

    /** Resolves the self participant id for {@code subId} without touching sim_slot_id. */
    protected String selfIdFor(final int subId) throws Exception {
        return rule.runOffMainThread(
                () -> ParticipantData.getParticipantId(DataModel.get().getDatabase(), subId));
    }

    protected void seedConversation(final long conversationId) throws Exception {
        rule.runOffMainThread(() -> {
            final ContentValues values = new ContentValues();
            values.put(DatabaseHelper.ConversationColumns._ID, conversationId);
            values.put(DatabaseHelper.ConversationColumns.SMS_THREAD_ID, conversationId * 100);
            DataModel.get().getDatabase().insert(
                    DatabaseHelper.CONVERSATIONS_TABLE, null, values);
            return null;
        });
    }

    /**
     * Directly writes a message row with the status/timestamp fields the pending-queue and
     * fixup logic reads (messages table schema: DatabaseHelper.java:255-281).
     *
     * @return the generated messages._id
     */
    protected long seedMessage(final long conversationId, final String selfId, final int status,
            final long receivedTimestamp, final long retryStartTimestamp) throws Exception {
        return rule.runOffMainThread(() -> {
            final ContentValues values = new ContentValues();
            values.put(MessageColumns.CONVERSATION_ID, conversationId);
            values.put(MessageColumns.SELF_PARTICIPANT_ID, selfId);
            values.put(MessageColumns.STATUS, status);
            values.put(MessageColumns.RECEIVED_TIMESTAMP, receivedTimestamp);
            values.put(MessageColumns.RETRY_START_TIMESTAMP, retryStartTimestamp);
            return DataModel.get().getDatabase().insert(DatabaseHelper.MESSAGES_TABLE, null,
                    values);
        });
    }

    /** Reads messages.STATUS of one row (worker thread). */
    protected int statusOf(final long messageId) throws Exception {
        return rule.runOffMainThread(() -> {
            final DatabaseWrapper db = DataModel.get().getDatabase();
            try (Cursor cursor = db.query(DatabaseHelper.MESSAGES_TABLE,
                    new String[] { MessageColumns.STATUS },
                    MessageColumns._ID + " = ?",
                    new String[] { Long.toString(messageId) }, null, null, null)) {
                assertTrue("message row missing: " + messageId, cursor.moveToFirst());
                return cursor.getInt(0);
            }
        });
    }

    // ------------------------------------------------- ProcessPendingMessagesAction core

    /**
     * Reflection entry into the private static
     * {@code ProcessPendingMessagesAction.findNextMessageToSend(DatabaseWrapper, long, String)}
     * (ProcessPendingMessagesAction.java:299). Returns the selected messages._id or null.
     */
    protected String findNextMessageToSend(final long now, final String selfId) throws Exception {
        return rule.runOffMainThread(() -> {
            final DatabaseWrapper db = DataModel.get().getDatabase();
            return invokeStatic("findNextMessageToSend",
                    new Class<?>[] { DatabaseWrapper.class, long.class, String.class },
                    db, now, selfId);
        });
    }

    /** Reflection entry into the private static getNextRetry (ProcessPendingMessagesAction.java:185). */
    protected int getNextRetry(final int subId) throws Exception {
        return invokeStatic("getNextRetry", new Class<?>[] { int.class }, subId);
    }

    /** Reflection entry into the private static setRetry (ProcessPendingMessagesAction.java:180). */
    protected void setRetry(final int retryAttempt, final int subId) throws Exception {
        invokeStatic("setRetry", new Class<?>[] { int.class, int.class }, retryAttempt, subId);
    }

    private static <T> T invokeStatic(final String name, final Class<?>[] parameterTypes,
            final Object... args) throws Exception {
        final Method method = ProcessPendingMessagesAction.class
                .getDeclaredMethod(name, parameterTypes);
        method.setAccessible(true);
        try {
            @SuppressWarnings("unchecked")
            final T result = (T) method.invoke(null, args);
            return result;
        } catch (final InvocationTargetException e) {
            final Throwable cause = e.getCause();
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            throw e;
        }
    }

    // ------------------------------------------------------------------- misc

    /** The real per-test SyncManager owned by the real DataModelImpl (DataModelImpl.java:78). */
    protected SyncManager syncManager() {
        return rule.getFactory().getDataModel().getSyncManager();
    }

    /**
     * Builds a ProcessPendingMessagesAction carrying {@code subId} through its public Parcelable
     * CREATOR — the exact shape ActionService receives over the intent bundle
     * (Action.writeActionToParcel: actionKey string then parameters bundle, Action.java:280-283).
     */
    protected static ProcessPendingMessagesAction pendingActionWithSubId(final int subId) {
        final Parcel parcel = Parcel.obtain();
        parcel.writeString("w1d:process-pending");
        final Bundle parameters = new Bundle();
        parameters.putInt(KEY_SUB_ID, subId);
        parcel.writeBundle(parameters);
        parcel.setDataPosition(0);
        final ProcessPendingMessagesAction action =
                ProcessPendingMessagesAction.CREATOR.createFromParcel(parcel);
        parcel.recycle();
        return action;
    }
}
