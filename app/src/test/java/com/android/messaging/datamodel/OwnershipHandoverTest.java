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
 * specific language governing permissions and limitations under the License.
 */
package com.android.messaging.datamodel;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import androidx.sqlite.db.SimpleSQLiteQuery;

import com.android.messaging.CharacterizationTestApplication;
import com.android.messaging.CharacterizationTestRule;
import com.android.messaging.datamodel.DatabaseHelper.ConversationColumns;
import com.android.messaging.datamodel.DatabaseHelper.MessageColumns;
import com.android.messaging.datamodel.DatabaseHelper.PartColumns;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import dev.bipinnatus.messaging.core.data.LegacyDatabaseBridge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * X2 所有权转移互证(票面验收:"新栈与旧栈同文件读写互证测试")。
 *
 * <p>{@link CharacterizationTestRule} 已完成交接:Room ({@code BugleDatabase}) 以 bugle_db
 * 之名建库并打开,底层框架连接经 {@link LegacyDatabaseBridge} 交给旧栈。本测试在**同一**
 * Room 实例上证明:
 * <ol>
 *   <li>旧栈({@link DatabaseWrapper})写 → Room 读,可见且一致(反之亦然)——同文件;</li>
 *   <li>旧栈拿到的底层 {@link SQLiteDatabase} 与桥内句柄是**同一个对象**——真桥接,非旁路;</li>
 *   <li>桥接后的连接 FK=ON(x1-report 登记的行为增强在此生效),悬挂引用插入被拒;</li>
 *   <li>旧触发器(parts_TRIGGER)在桥接连接上照常生效——旧 SQL 原样执行(ADR-0001)。</li>
 * </ol>
 *
 * <p>注:票面表述为"与 Room DAO 读一致";DAO 由 X3 交付,本票以 {@code RoomDatabase.query}
 * (DAO 的底层查询路径,同样走 Room 的 query 执行器与主线程断言)充当 Room 侧读取,
 * 互证语义不变。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = CharacterizationTestApplication.class)
public class OwnershipHandoverTest {

    @Rule
    public final CharacterizationTestRule rule = new CharacterizationTestRule();

    private static final long CONVERSATION_ID = 1L;
    private static final long SMS_THREAD_ID = 42L;
    private static final long RECEIVED_TIMESTAMP = 1234567890L;

    /** 1a) 旧栈 DatabaseWrapper 写(read-data 路径)→ Room 同实例读,一致。 */
    @Test
    public void legacyWritesAreVisibleToRoom() throws Exception {
        rule.runOffMainThread(() -> {
            // Legacy write path: the same DatabaseHelper-singleton wrapper that the retired
            // DataModel.getDatabase() used to hand to actions (S13² gate: pure-delegation seam).
            final DatabaseWrapper db = DatabaseHelper.getInstance(
                    rule.getApplicationContext()).getDatabase();
            final ContentValues conversation = new ContentValues();
            conversation.put(ConversationColumns._ID, CONVERSATION_ID);
            conversation.put(ConversationColumns.SMS_THREAD_ID, SMS_THREAD_ID);
            db.insert(DatabaseHelper.CONVERSATIONS_TABLE, null, conversation);

            final ContentValues message = new ContentValues();
            message.put(MessageColumns.CONVERSATION_ID, CONVERSATION_ID);
            message.put(MessageColumns.RECEIVED_TIMESTAMP, RECEIVED_TIMESTAMP);
            db.insert(DatabaseHelper.MESSAGES_TABLE, null, message);
            return null;
        });

        // Room read path on the SAME BugleDatabase instance (DAO底层路径 RoomDatabase.query).
        rule.runOffMainThread(() -> {
            final Cursor conversation = rule.getRoomDatabase().query(new SimpleSQLiteQuery(
                    "SELECT sms_thread_id FROM conversations WHERE _id = "
                            + CONVERSATION_ID));
            try {
                assertTrue("Room must see the legacy-written conversation", conversation.moveToNext());
                assertEquals(SMS_THREAD_ID, conversation.getLong(0));
                assertFalse(conversation.moveToNext());
            } finally {
                conversation.close();
            }

            final Cursor message = rule.getRoomDatabase().query(new SimpleSQLiteQuery(
                    "SELECT conversation_id, received_timestamp FROM messages"));
            try {
                assertTrue("Room must see the legacy-written message", message.moveToNext());
                assertEquals(CONVERSATION_ID, message.getLong(0));
                assertEquals(RECEIVED_TIMESTAMP, message.getLong(1));
            } finally {
                message.close();
            }
            return null;
        });
    }

    /** 1b) Room 写 → 旧栈 DatabaseWrapper 读,一致。 */
    @Test
    public void roomWritesAreVisibleToLegacy() throws Exception {
        rule.runOffMainThread(() -> {
            // Room write path (SupportSQLiteDatabase on the Room-owned connection).
            // CONFLICT_ABORT == plain INSERT semantics (what DatabaseWrapper.insert does).
            final ContentValues conversation = new ContentValues();
            conversation.put(ConversationColumns._ID, CONVERSATION_ID);
            conversation.put(ConversationColumns.SMS_THREAD_ID, SMS_THREAD_ID);
            rule.getRoomDatabase().getOpenHelper().getWritableDatabase()
                    .insert(DatabaseHelper.CONVERSATIONS_TABLE,
                            SQLiteDatabase.CONFLICT_ABORT, conversation);
            return null;
        });

        rule.runOffMainThread(() -> {
            final DatabaseWrapper db = DatabaseHelper.getInstance(
                    rule.getApplicationContext()).getDatabase();
            try (Cursor cursor = db.query(DatabaseHelper.CONVERSATIONS_TABLE,
                    new String[] { ConversationColumns.SMS_THREAD_ID },
                    ConversationColumns._ID + "=?",
                    new String[] { Long.toString(CONVERSATION_ID) }, null, null, null)) {
                assertTrue("Legacy must see the Room-written conversation", cursor.moveToFirst());
                assertEquals(SMS_THREAD_ID, cursor.getLong(0));
            }
            return null;
        });
    }

    /** 2) 旧栈握着的就是桥内句柄(同一个对象),不是旁路自开。 */
    @Test
    public void legacyWrapperUsesTheBridgedHandle() throws Exception {
        rule.runOffMainThread(() -> {
            final SQLiteDatabase legacyHandle = DatabaseHelper.getInstance(
                    rule.getApplicationContext()).getDatabase().unwrap();
            assertSame("DatabaseWrapper must wrap the bridged Room-owned connection",
                    LegacyDatabaseBridge.getHandle(), legacyHandle);
            return null;
        });
    }

    /**
     * 3) 桥接后连接 FK=ON(行为增强,x1-report);悬挂引用写入被拒。
     *
     * <p>可观测契约(实测 android-all 34):{@code SQLiteDatabase.insert} 对约束违例**不抛**,
     * 而是 log 后返回 -1(AOSP insertWithOnConflict 吞 SQLException 的历史行为);因此对旧栈
     * 而言 FK=ON 的表现是"静默写坏数据(行落入)"变为"静默失败(-1,零行落库)"。异常路径
     * (wrapper.execSQL / update / delete)则照常抛 SQLiteConstraintException。
     * 另实测:Room 默认 JournalMode.AUTOMATIC 下库为 WAL——写恒走主连接(PRAGMA/约束在其上
     * 生效),读连接不涉及 FK 判定。
     */
    @Test
    public void bridgedConnectionRunsForeignKeysOnAndEnforcesThem() throws Exception {
        rule.runOffMainThread(() -> {
            final DatabaseWrapper db = DatabaseHelper.getInstance(
                    rule.getApplicationContext()).getDatabase();
            final SQLiteDatabase handle = db.unwrap();
            try (Cursor cursor = handle.rawQuery("PRAGMA foreign_keys", null)) {
                cursor.moveToFirst();
                assertEquals("the bridged (Room-owned) connection must run with FK enabled",
                        1, cursor.getInt(0));
            }

            // Behavior proof: a message pointing at a nonexistent conversation must NOT land.
            final ContentValues dangling = new ContentValues();
            dangling.put(MessageColumns.CONVERSATION_ID, 999L);
            dangling.put(MessageColumns.RECEIVED_TIMESTAMP, RECEIVED_TIMESTAMP);
            assertEquals("FK enforcement must reject the dangling message insert (-1 contract)",
                    -1L, db.insert(DatabaseHelper.MESSAGES_TABLE, null, dangling));
            try (Cursor cursor = handle.rawQuery("SELECT COUNT(*) FROM messages", null)) {
                cursor.moveToFirst();
                assertEquals("no dangling row may land", 0, cursor.getInt(0));
            }
            return null;
        });
    }

    /** 4) 旧触发器在桥接连接上照常生效(旧 SQL 原样执行)。 */
    @Test
    public void legacyTriggerStillFiresThroughBridgedConnection() throws Exception {
        rule.runOffMainThread(() -> {
            final DatabaseWrapper db = DatabaseHelper.getInstance(
                    rule.getApplicationContext()).getDatabase();
            final ContentValues conversation = new ContentValues();
            conversation.put(ConversationColumns._ID, CONVERSATION_ID);
            db.insert(DatabaseHelper.CONVERSATIONS_TABLE, null, conversation);

            final ContentValues message = new ContentValues();
            message.put(MessageColumns.CONVERSATION_ID, CONVERSATION_ID);
            message.put(MessageColumns.RECEIVED_TIMESTAMP, RECEIVED_TIMESTAMP);
            db.insert(DatabaseHelper.MESSAGES_TABLE, null, message);

            final ContentValues part = new ContentValues();
            part.put(PartColumns.MESSAGE_ID, 1L);
            part.put(PartColumns.CONVERSATION_ID, CONVERSATION_ID);
            db.insert(DatabaseHelper.PARTS_TABLE, null, part);

            // parts_TRIGGER: AFTER INSERT ON parts -> timestamp := message.received_timestamp.
            try (Cursor cursor = db.query(DatabaseHelper.PARTS_TABLE,
                    new String[] { PartColumns.TIMESTAMP },
                    PartColumns.MESSAGE_ID + "=1", null, null, null, null)) {
                assertTrue(cursor.moveToFirst());
                assertEquals("parts_TRIGGER must backfill parts.timestamp on the bridged "
                        + "connection", RECEIVED_TIMESTAMP, cursor.getLong(0));
            }
            return null;
        });
    }
}
