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

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcel;
import android.telephony.SmsManager;
import android.os.Process;
import android.app.role.RoleManager;

import com.android.messaging.datamodel.BugleDatabaseOperations;
import com.android.messaging.sms.SmsSender;
import com.android.messaging.datamodel.DatabaseHelper;
import com.android.messaging.datamodel.DatabaseWrapper;
import com.android.messaging.datamodel.data.MessageData;
import com.android.messaging.datamodel.data.ParticipantData;

import org.robolectric.shadows.ShadowContentResolver;
import org.robolectric.shadows.ShadowRoleManager;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.lang.reflect.Field;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Shared helpers for the W1b send-chain characterization tests. Must be used on the
 * {@link com.android.messaging.CharacterizationTestRule} worker thread wherever legacy
 * {@code Assert.isNotMainThread()} guards are on the path.
 */
final class SendChainTestSupport {
    /**
     * InsertNewMessageAction keeps KEY_MESSAGE private (InsertNewMessageAction.java:90); the value
     * below is the observed, stable bundle key written by its private constructors (line 97/102).
     */
    static final String KEY_MESSAGE = "message";

    private SendChainTestSupport() {
    }

    /**
     * Builds an {@link InsertNewMessageAction} carrying {@code draft} through the public Parcelable
     * CREATOR path - exactly the shape ActionService receives over the intent bundle (the String
     * constructors are private). No KEY_SUB_ID is set, mirroring
     * {@code insertNewMessage(MessageData)} (InsertNewMessageAction.java:61-64), so the action
     * resolves the self participant from the message self id (line 204-238).
     */
    static InsertNewMessageAction parcelInsertAction(final MessageData draft) {
        final Parcel parcel = Parcel.obtain();
        parcel.writeString("w1b:insert-new-message"); // Action.actionKey
        final Bundle parameters = new Bundle();
        parameters.putParcelable(KEY_MESSAGE, draft);
        parcel.writeBundle(parameters);
        parcel.setDataPosition(0);
        final InsertNewMessageAction action =
                InsertNewMessageAction.CREATOR.createFromParcel(parcel);
        parcel.recycle();
        return action;
    }

    /**
     * Creates a conversation (plus participant + conversation_participants rows) through the
     * production helper {@link BugleDatabaseOperations#getOrCreateConversation} (lines 205-237),
     * so the seeded rows are production-shaped.
     */
    static String createConversation(final DatabaseWrapper db, final long threadId,
            final String... recipients) {
        final ArrayList<ParticipantData> participants = new ArrayList<>();
        for (final String recipient : recipients) {
            participants.add(ParticipantData.getFromRawPhoneBySimLocale(recipient,
                    ParticipantData.DEFAULT_SELF_SUB_ID));
        }
        return BugleDatabaseOperations.getOrCreateConversation(db, threadId, false, participants);
    }

    /** The _id of the default self participant seeded by DatabaseHelper.createDatabase (line 780). */
    static String defaultSelfId(final DatabaseWrapper db) {
        final Map<String, Object> row = queryFirst(db, DatabaseHelper.PARTICIPANTS_TABLE,
                DatabaseHelper.ParticipantColumns.SUB_ID + "=?",
                new String[] { Integer.toString(ParticipantData.DEFAULT_SELF_SUB_ID) },
                new String[] { DatabaseHelper.ParticipantColumns._ID });
        if (row == null) {
            throw new IllegalStateException("Default self participant missing from bugle_db");
        }
        return stringValue(row, DatabaseHelper.ParticipantColumns._ID);
    }

    /**
     * Marks the default self participant as belonging to an ACTIVE SIM slot. The bootstrap row is
     * created with sim_slot_id = INVALID_SLOT_ID (DatabaseHelper.java:431-432), so
     * {@link ParticipantData#isActiveSubscription()} (ParticipantData.java:464-466, slot id based)
     * reports "inactive" until either a subscription refresh runs or this update lands.
     * ProcessPendingMessagesAction.findNextMessageToSend (lines 338-355) fast-fails every pending
     * message of an inactive self, so send-chain tests activate the self to simulate a live SIM.
     */
    static void activateDefaultSelf(final DatabaseWrapper db) {
        final ContentValues values = new ContentValues();
        values.put(DatabaseHelper.ParticipantColumns.SIM_SLOT_ID, 0);
        db.update(DatabaseHelper.PARTICIPANTS_TABLE, values,
                DatabaseHelper.ParticipantColumns.SUB_ID + "=?",
                new String[] { Integer.toString(ParticipantData.DEFAULT_SELF_SUB_ID) });
    }

    /**
     * Controls {@code PhoneUtils.isDefaultSmsApp()} (PhoneUtils.java:576-580 = RoleManager
     * ROLE_SMS available AND held) through the shadow RoleManager's static per-user role state.
     * This decides which branch ProcessPendingMessagesAction.scheduleProcessPendingMessagesAction
     * takes after an insert (ProcessPendingMessagesAction.java:81-104): held = queue-and-send
     * immediately, not held = arm the retry alarm only.
     */
    static void setAppHoldsSmsRole(final Context applicationContext, final boolean held) {
        final String packageName = applicationContext.getPackageName();
        if (held) {
            ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, packageName,
                    Process.myUserHandle());
        } else {
            // isRoleAvailable == the shadow's role state holds ANY holder for the role; the
            // shadow's removeRoleHolder throws when the role was never added (fresh sandbox).
            final RoleManager roleManager = applicationContext.getSystemService(RoleManager.class);
            if (roleManager.isRoleAvailable(RoleManager.ROLE_SMS)) {
                ShadowRoleManager.removeRoleHolder(RoleManager.ROLE_SMS, packageName,
                        Process.myUserHandle());
            }
        }
    }

    /**
     * Clears the legacy static participant-id caches. They map to participant ROW IDS of the
     * previous test's database file ({@code ParticipantData.sSubIdtoParticipantIdCache},
     * {@code BugleDatabaseOperations.sNormalizedPhoneNumberToParticipantIdCache}), while each
     * characterization test starts from a fresh bugle_db whose ids start at 1 again - stale
     * entries make the seeding resolve phantom participants and the recipient join comes back
     * empty (ParticipantData.java:287-306, BugleDatabaseOperations.java:1505-1510). Robolectric
     * only resets framework statics, not app statics, so this must run before every test's
     * seeding.
     */
    static void resetParticipantIdCaches() {
        clearStaticMap(ParticipantData.class, "sSubIdtoParticipantIdCache");
        clearStaticMap(BugleDatabaseOperations.class,
                "sNormalizedPhoneNumberToParticipantIdCache");
    }

    private static void clearStaticMap(final Class<?> owner, final String fieldName) {
        try {
            final Field field = owner.getDeclaredField(fieldName);
            field.setAccessible(true);
            final Object map = field.get(null);
            synchronized (map) {
                ((Map<?, ?>) map).clear();
            }
        } catch (final ReflectiveOperationException e) {
            throw new IllegalStateException(
                    "Cannot clear " + owner.getSimpleName() + "." + fieldName, e);
        }
    }

    /**
     * The exact {@link android.telephony.SmsManager} instance the production send path uses for
     * {@code subId}, mirroring {@code TestFactory.getPhoneUtils} / FactoryImpl normalization:
     * DEFAULT_SELF_SUB_ID resolves through {@code SmsManager.getDefaultSmsSubscriptionId()}
     * (shadow default 0), negatives fall back to DEFAULT_SELF_SUB_ID. SmsManager instances are
     * cached per (context, subId) in a framework static map, so send observations must target
     * THIS instance - not the raw-subId one.
     */
    static SmsManager productionSmsManager(final int subId) {
        int effectiveSubId = subId;
        if (effectiveSubId == ParticipantData.DEFAULT_SELF_SUB_ID) {
            effectiveSubId = SmsManager.getDefaultSmsSubscriptionId();
        }
        if (effectiveSubId < 0) {
            effectiveSubId = ParticipantData.DEFAULT_SELF_SUB_ID;
        }
        return SmsManager.getSmsManagerForSubscriptionId(effectiveSubId);
    }

    /**
     * Whether {@code SmsSender.sPendingMessageMap} currently holds the in-flight send registered
     * under {@code messageUri}. SmsSender.sendMessage puts the entry (line 217) BEFORE calling the
     * platform send and removes it when the receipt is resolved, so this is the exact condition
     * under which a {@code SmsSender.setResult} delivery reaches this test's own SendResult -
     * immune to stale shadow records from earlier tests in the same sandbox.
     */
    static boolean sendPendingFor(final Uri messageUri) {
        try {
            final Field field = SmsSender.class.getDeclaredField("sPendingMessageMap");
            field.setAccessible(true);
            final Map<?, ?> map = (Map<?, ?>) field.get(null);
            synchronized (map) {
                return map.containsKey(messageUri);
            }
        } catch (final ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot read SmsSender pending map", e);
        }
    }

    /**
     * Generic row reader: returns each matching row as an ordered column-name to value map
     * (INTEGER as Long, TEXT as String, NULL as Java null).
     */
    static List<Map<String, Object>> queryRows(final DatabaseWrapper db, final String table,
            final String selection, final String[] args, final String[] columns) {
        final List<Map<String, Object>> rows = new ArrayList<>();
        try (Cursor cursor = db.query(table, columns, selection, args, null, null, null)) {
            while (cursor.moveToNext()) {
                final Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 0; i < cursor.getColumnCount(); i++) {
                    row.put(cursor.getColumnName(i), readValue(cursor, i));
                }
                rows.add(row);
            }
        }
        return rows;
    }

    /** First matching row of {@link #queryRows}, or null. */
    static Map<String, Object> queryFirst(final DatabaseWrapper db, final String table,
            final String selection, final String[] args, final String[] columns) {
        final List<Map<String, Object>> rows = queryRows(db, table, selection, args, columns);
        return rows.isEmpty() ? null : rows.get(0);
    }

    static long longValue(final Map<String, Object> row, final String column) {
        return row.get(column) == null ? 0L : (Long) row.get(column);
    }

    static String stringValue(final Map<String, Object> row, final String column) {
        final Object value = row.get(column);
        return value == null ? null : value.toString();
    }

    private static Object readValue(final Cursor cursor, final int index) {
        if (cursor.isNull(index)) {
            return null;
        }
        switch (cursor.getType(index)) {
            case Cursor.FIELD_TYPE_INTEGER:
                return cursor.getLong(index);
            case Cursor.FIELD_TYPE_FLOAT:
                return cursor.getDouble(index);
            case Cursor.FIELD_TYPE_STRING:
                return cursor.getString(index);
            default:
                return null;
        }
    }

    /**
     * Registers a stub provider for the {@code content://mms-sms} authority so that
     * {@code MmsSmsUtils.Threads.getOrCreateThreadId} (MmsSmsUtils.java:182-213) resolves each
     * lookup to a deterministic, incrementing thread id instead of failing on the shadow
     * ContentResolver (which returns null for unregistered queries). Mirrors what the real
     * telephony provider does: allocate a fresh thread per new recipient set.
     */
    static void registerThreadAllocator(final long firstThreadId) {
        final AtomicLong nextThreadId = new AtomicLong(firstThreadId);
        ShadowContentResolver.registerProviderInternal("mms-sms", new ContentProvider() {
            @Override
            public boolean onCreate() {
                return true;
            }

            @Override
            public Cursor query(final Uri uri, final String[] projection,
                    final String selection, final String[] selectionArgs,
                    final String sortOrder) {
                final MatrixCursor cursor = new MatrixCursor(new String[] { "_id" });
                cursor.addRow(new Object[] { nextThreadId.getAndIncrement() });
                return cursor;
            }

            @Override
            public Cursor query(final Uri uri, final String[] projection,
                    final Bundle queryArgs, final android.os.CancellationSignal cancellationSignal) {
                return query(uri, projection, null, null, null);
            }

            @Override
            public String getType(final Uri uri) {
                return null;
            }

            @Override
            public Uri insert(final Uri uri, final ContentValues values) {
                return null;
            }

            @Override
            public int delete(final Uri uri, final String selection, final String[] selectionArgs) {
                return 0;
            }

            @Override
            public int update(final Uri uri, final ContentValues values, final String selection,
                    final String[] selectionArgs) {
                return 0;
            }
        });
    }
}
