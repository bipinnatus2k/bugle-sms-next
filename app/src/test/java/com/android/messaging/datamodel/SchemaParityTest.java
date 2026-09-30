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

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import androidx.sqlite.db.SupportSQLiteDatabase;

import com.android.messaging.CharacterizationTestApplication;
import com.android.messaging.TestFactory;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import dev.bipinnatus.messaging.core.data.BugleDatabase;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * X1 schema 等价测试:同一应用数据库目录(Robolectric 每用例的沙箱临时目录)里双开库——
 * legacy {@link DatabaseHelper} 一份、Room {@link BugleDatabase} 一份,均在非主线程打开——
 * 然后逐项比对两侧 sqlite_master 与各表 PRAGMA:
 *
 * <ol>
 *   <li>table/view/trigger/index 的 name 集合(表排除 room_master_table、android_metadata
 *       与 sqlite_ 内部表);</li>
 *   <li>view:视图名 + SELECT 体字节一致(包装差异见类注释);trigger:sqlite_master.sql
 *       字节一致(callback 原样执行旧文);index:归一化 SQL 一致;</li>
 *   <li>逐表 PRAGMA table_info 的 (name, type, notnull, dflt_value, pk) 集合,忽略列序;
 *       type 按亲和性归一(旧 `INT`/`STRING` 与 Room 的 `INTEGER`/`TEXT` 亲和相同);
 *       dflt_value 做空白/外层括号归一;</li>
 *   <li>逐表 PRAGMA foreign_key_list 的 (table, from, to, on_update, on_delete) 集合;</li>
 *   <li>逐表唯一约束的列集合(PRAGMA index_list unique=1 + index_info;名字与 origin 差异
 *       已登记,不参与断言);</li>
 *   <li>PRAGMA foreign_keys 表征:legacy 连接为 0(旧 onCreate 在事务内执行该 PRAGMA 是
 *       no-op,DatabaseWrapper 从不重设——legacy 实际从不启用外键),Room 连接为 1
 *       (onOpen 逐连接开启,行为增强)。</li>
 * </ol>
 *
 * <p>包装差异说明:Room 2.8 的 @DatabaseView.value 只接受 SELECT 体,运行时由 Room 包裹
 * `CREATE VIEW IF NOT EXISTS \`名\` AS <体>`;因此视图按"名 + 第一个 " AS " 之后的 SELECT
 * 体字节一致"断言(别名处均为小写 `as`,不会误切)。表与索引的 CREATE 语句 Room 一律带
 * IF NOT EXISTS 与反引号,故按归一化比对(去反引号、去 IF NOT EXISTS、去全部空白);
 * 表级 UNIQUE 内联约束是 Room 结构上表达不了的(以等列唯一索引替代),因此唯一约束按
 * 列集合断言而非 origin/name。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = CharacterizationTestApplication.class)
public class SchemaParityTest {
    private static final String[] DB_FILE_SUFFIXES = {"", "-journal", "-wal", "-shm"};
    /** Room 侧文件名(与 legacy 同目录、不同文件,避免互相覆盖)。 */
    private static final String ROOM_DB_NAME = "bugle_db_room";

    private Context mContext;
    private ExecutorService mExecutor;
    private BugleDatabase mRoomDatabase;
    private SupportSQLiteDatabase mRoomDb;
    private SQLiteDatabase mLegacyDb;

    @Before
    public void setUp() throws Exception {
        mContext = RuntimeEnvironment.getApplication();
        // 与 CharacterizationTestRule 相同的引导:注册真实 DataModel,重置 legacy 单例,
        // 清残留文件,然后在单工作线程上打开两库(legacy 的 Assert.isNotMainThread 要求)。
        final TestFactory factory = TestFactory.register(mContext);
        resetDatabaseHelperSingleton();
        deleteDatabaseFiles(DatabaseHelper.DATABASE_NAME);
        deleteDatabaseFiles(ROOM_DB_NAME);

        mExecutor = Executors.newSingleThreadExecutor(runnable -> {
            final Thread thread = new Thread(runnable, "SchemaParityWorker");
            thread.setDaemon(true);
            return thread;
        });

        runOffMainThread(() -> {
            mLegacyDb = factory.getDataModel().getDatabase().getDatabase();
            return null;
        });

        mRoomDatabase = BugleDatabase.create(mContext, ROOM_DB_NAME);
        runOffMainThread(() -> {
            mRoomDb = mRoomDatabase.getOpenHelper().getWritableDatabase();
            return null;
        });
    }

    @After
    public void tearDown() throws Exception {
        if (mExecutor != null) {
            mExecutor.shutdownNow();
            mExecutor = null;
        }
        if (mRoomDatabase != null) {
            mRoomDatabase.close();
            mRoomDatabase = null;
        }
        resetDatabaseHelperSingleton();
    }

    // -------------------------------------------------------------------------
    // 1) 对象名集合
    // -------------------------------------------------------------------------

    @Test
    public void tableNamesAreEquivalent() throws Exception {
        final Set<String> legacy = readSqliteObjectNames(mLegacyDb, "table");
        final Set<String> room = readSqliteObjectNames(mRoomDb, "table");
        assertStringSetsEqual("tables", legacy, room);
    }

    @Test
    public void viewNamesAndSelectBodiesAreEquivalent() throws Exception {
        final Map<String, String> legacy = readSqliteObjects(mLegacyDb, "view");
        final Map<String, String> room = readSqliteObjects(mRoomDb, "view");
        assertStringSetsEqual("view names", legacy.keySet(), room.keySet());
        for (final String name : legacy.keySet()) {
            final String legacyBody = selectBodyOf(name, legacy.get(name));
            final String roomBody = selectBodyOf(name, room.get(name));
            if (!legacyBody.equals(roomBody)) {
                failWithSideBySide("view body mismatch: " + name,
                        name + " => " + legacy.get(name), name + " => " + room.get(name));
            }
        }
    }

    @Test
    public void triggerNamesAndSqlAreByteIdentical() throws Exception {
        final Map<String, String> legacy = readSqliteObjects(mLegacyDb, "trigger");
        final Map<String, String> room = readSqliteObjects(mRoomDb, "trigger");
        assertStringSetsEqual("trigger names", legacy.keySet(), room.keySet());
        for (final String name : legacy.keySet()) {
            if (!legacy.get(name).equals(room.get(name))) {
                failWithSideBySide("trigger sql mismatch: " + name,
                        name + " => " + legacy.get(name), name + " => " + room.get(name));
            }
        }
    }

    @Test
    public void legacyIndexesExistInRoomWithSameDefinition() throws Exception {
        final Map<String, String> legacy = readSqliteObjects(mLegacyDb, "index");
        final Map<String, String> room = readSqliteObjects(mRoomDb, "index");
        // Room 侧额外持有两个唯一索引(旧表级 UNIQUE 的等列替代,名字/origin 差异已登记,
        // 由 uniqueConstraintsAreEquivalent 按列集合断言),因此这里断言 legacy ⊆ room。
        final Set<String> missing = new TreeSet<>(legacy.keySet());
        missing.removeAll(room.keySet());
        if (!missing.isEmpty()) {
            failWithSideBySide("indexes missing on Room side: " + missing,
                    formatAll(legacy), formatAll(room));
        }
        for (final String name : legacy.keySet()) {
            final String legacyNorm = normalizeIndexSql(legacy.get(name));
            final String roomNorm = normalizeIndexSql(room.get(name));
            if (!legacyNorm.equals(roomNorm)) {
                failWithSideBySide("index sql mismatch: " + name,
                        name + " => " + legacy.get(name), name + " => " + room.get(name));
            }
        }
        // 唯一约束列集合(含 Room 侧两个唯一索引)。
        uniqueConstraintsAreEquivalent();
    }

    // -------------------------------------------------------------------------
    // 2) 逐表结构:table_info / foreign_key_list
    // -------------------------------------------------------------------------

    @Test
    public void tableColumnsAreEquivalent() throws Exception {
        for (final String table : readSqliteObjectNames(mLegacyDb, "table")) {
            final Set<String> legacy = readTableInfo(mLegacyDb, table);
            final Set<String> room = readTableInfo(mRoomDb, table);
            if (!legacy.equals(room)) {
                failWithSideBySide("table_info mismatch: " + table,
                        String.join("\n", legacy), String.join("\n", room));
            }
        }
    }

    @Test
    public void foreignKeysAreEquivalent() throws Exception {
        for (final String table : readSqliteObjectNames(mLegacyDb, "table")) {
            final Set<String> legacy = readForeignKeyList(mLegacyDb, table);
            final Set<String> room = readForeignKeyList(mRoomDb, table);
            if (!legacy.equals(room)) {
                failWithSideBySide("foreign_key_list mismatch: " + table,
                        String.join("\n", legacy), String.join("\n", room));
            }
        }
    }

    // -------------------------------------------------------------------------
    // 3) PRAGMA foreign_keys 表征(legacy 现实 vs Room 行为增强)
    // -------------------------------------------------------------------------

    @Test
    public void legacyForeignKeysPragmaIsOff() throws Exception {
        final int value = runOffMainThread(
                () -> pragmaForeignKeys(mLegacyDb));
        // 表征断言:legacy 的 "PRAGMA foreign_keys=ON"(DatabaseHelper.createDatabase)运行在
        // SQLiteOpenHelper.onCreate 的事务内 → no-op;DatabaseWrapper 从不重设 → 恒 OFF。
        assertEquals("legacy bugle_db runs with foreign_keys OFF (onCreate PRAGMA was a no-op "
                + "inside the SQLiteOpenHelper transaction; never re-set per connection)", 0, value);
    }

    @Test
    public void roomForeignKeysPragmaIsOn() throws Exception {
        final int value = runOffMainThread(() -> pragmaForeignKeys(mRoomDb));
        // 行为增强断言:Room 侧 onOpen 逐连接开启(见 BugleDatabase 类注释)。
        assertEquals("Room bugle_db must enable foreign_keys per connection (onOpen PRAGMA)",
                1, value);
    }

    // -------------------------------------------------------------------------
    // helpers
    // -------------------------------------------------------------------------

    /** 唯一约束按列集合断言(名字与 origin 的差异已登记,不参与断言)。 */
    private void uniqueConstraintsAreEquivalent() throws Exception {
        for (final String table : readSqliteObjectNames(mLegacyDb, "table")) {
            final Set<Set<String>> legacy = readUniqueIndexColumnSets(mLegacyDb, table);
            final Set<Set<String>> room = readUniqueIndexColumnSets(mRoomDb, table);
            if (!legacy.equals(room)) {
                failWithSideBySide("unique constraint column sets mismatch: " + table,
                        String.join("\n", toSortedStrings(legacy)),
                        String.join("\n", toSortedStrings(room)));
            }
        }
    }

    private static String selectBodyOf(final String viewName, final String createSql) {
        final int idx = createSql == null ? -1 : createSql.indexOf(" AS ");
        if (idx < 0) {
            throw new AssertionError(
                    "view sql is not a CREATE VIEW ... AS <select> statement: " + viewName);
        }
        return createSql.substring(idx + " AS ".length());
    }

    private static String normalizeIndexSql(final String sql) {
        if (sql == null) {
            return null;
        }
        return sql.replace("`", "").replaceAll("(?i)if\\s+not\\s+exists", "")
                .replaceAll("\\s+", "");
    }

    /** table_info 行 → "name|affinity|notnull|default|pk" 归一化字符串集合。 */
    private static Set<String> readTableInfo(final SQLiteDatabase db, final String table)
            throws Exception {
        return collectRows(db.rawQuery("PRAGMA table_info(" + table + ")", null), cursor -> {
            final String name = cursor.getString(1);
            final String type = cursor.getString(2);
            final int notNull = cursor.getInt(3);
            final String dflt = cursor.getString(4);
            final int pk = cursor.getInt(5);
            final String affinity = isAffinityExempt(table, name)
                    ? "exempt" : affinityOf(type);
            return name + "|" + affinity + "|" + normalizeNotNull(notNull, pk) + "|"
                    + normalizeDefault(dflt) + "|" + pk;
        });
    }

    private static Set<String> readTableInfo(final SupportSQLiteDatabase db, final String table)
            throws Exception {
        return collectRows(db.query("PRAGMA table_info(`" + table + "`)"), cursor -> {
            final String name = cursor.getString(1);
            final String type = cursor.getString(2);
            final int notNull = cursor.getInt(3);
            final String dflt = cursor.getString(4);
            final int pk = cursor.getInt(5);
            final String affinity = isAffinityExempt(table, name)
                    ? "exempt" : affinityOf(type);
            return name + "|" + affinity + "|" + normalizeNotNull(notNull, pk) + "|"
                    + normalizeDefault(dflt) + "|" + pk;
        });
    }

    /**
     * 主键列的 notnull 标志不做断言(以 "pk" 表达):SQLite 对 `INTEGER PRIMARY KEY` 恒报告
     * notnull=0(NULL 插入会自动生成 rowid,本就不可空),Room 则显式声明 NOT NULL → 报告 1。
     * 行为无差,仅 DDL 显式性差异,已登记于 x1-report。
     */
    private static String normalizeNotNull(final int notNull, final int pk) {
        return pk > 0 ? "pk" : Integer.toString(notNull);
    }

    /**
     * 已登记的亲和性豁免:participants.lookup_key 旧类型 `STRING`(SQLite 亲和性规则落到
     * NUMERIC),Room 的 typeAffinity 不支持 NUMERIC,以 TEXT 承载(lookup key 恒为非数字串,
     * 两者存储类别无差;差异登记于 x1-report)。
     */
    private static boolean isAffinityExempt(final String table, final String column) {
        return "participants".equals(table) && "lookup_key".equals(column);
    }

    private static Set<String> readForeignKeyList(final SQLiteDatabase db, final String table)
            throws Exception {
        return collectRows(db.rawQuery("PRAGMA foreign_key_list(" + table + ")", null), cursor ->
                cursor.getString(2) + "|" + cursor.getString(3) + "|" + cursor.getString(4)
                        + "|" + cursor.getString(5) + "|" + cursor.getString(6));
    }

    private static Set<String> readForeignKeyList(final SupportSQLiteDatabase db, final String table)
            throws Exception {
        return collectRows(db.query("PRAGMA foreign_key_list(`" + table + "`)"), cursor ->
                cursor.getString(2) + "|" + cursor.getString(3) + "|" + cursor.getString(4)
                        + "|" + cursor.getString(5) + "|" + cursor.getString(6));
    }

    private static Set<Set<String>> readUniqueIndexColumnSets(
            final SQLiteDatabase db, final String table) throws Exception {
        final Set<Set<String>> result = new TreeSet<>((a, b) -> String.join(",", a)
                .compareTo(String.join(",", b)));
        try (Cursor cursor = db.rawQuery("PRAGMA index_list(" + table + ")", null)) {
            while (cursor.moveToNext()) {
                if (cursor.getInt(2) == 1) { // unique
                    result.add(readIndexColumns(db, cursor.getString(1)));
                }
            }
        }
        return result;
    }

    private static Set<Set<String>> readUniqueIndexColumnSets(
            final SupportSQLiteDatabase db, final String table) throws Exception {
        final Set<Set<String>> result = new TreeSet<>((a, b) -> String.join(",", a)
                .compareTo(String.join(",", b)));
        try (Cursor cursor = db.query("PRAGMA index_list(`" + table + "`)")) {
            while (cursor.moveToNext()) {
                if (cursor.getInt(2) == 1) { // unique
                    result.add(readIndexColumns(db, cursor.getString(1)));
                }
            }
        }
        return result;
    }

    private static Set<String> readIndexColumns(final SQLiteDatabase db, final String indexName)
            throws Exception {
        return collectRows(db.rawQuery("PRAGMA index_info(" + indexName + ")", null),
                cursor -> cursor.getString(2));
    }

    private static Set<String> readIndexColumns(final SupportSQLiteDatabase db,
            final String indexName) throws Exception {
        return collectRows(db.query("PRAGMA index_info(`" + indexName + "`)"),
                cursor -> cursor.getString(2));
    }

    private static int pragmaForeignKeys(final SQLiteDatabase db) throws Exception {
        try (Cursor cursor = db.rawQuery("PRAGMA foreign_keys", null)) {
            cursor.moveToFirst();
            return cursor.getInt(0);
        }
    }

    private static int pragmaForeignKeys(final SupportSQLiteDatabase db) throws Exception {
        try (Cursor cursor = db.query("PRAGMA foreign_keys")) {
            cursor.moveToFirst();
            return cursor.getInt(0);
        }
    }

    private static Set<String> readSqliteObjectNames(final SQLiteDatabase db, final String type)
            throws Exception {
        return readSqliteObjects(db, type).keySet();
    }

    private static Set<String> readSqliteObjectNames(final SupportSQLiteDatabase db,
            final String type) throws Exception {
        return readSqliteObjects(db, type).keySet();
    }

    private static Map<String, String> readSqliteObjects(final SQLiteDatabase db, final String type)
            throws Exception {
        try (Cursor cursor = db.rawQuery(
                "SELECT name, sql FROM sqlite_master WHERE type = ?", new String[]{type})) {
            return readSqliteObjectRows(cursor);
        }
    }

    private static Map<String, String> readSqliteObjects(final SupportSQLiteDatabase db,
            final String type) throws Exception {
        try (Cursor cursor = db.query(
                "SELECT name, sql FROM sqlite_master WHERE type = '" + type + "'")) {
            return readSqliteObjectRows(cursor);
        }
    }

    private static Map<String, String> readSqliteObjectRows(final Cursor cursor) {
        final Map<String, String> result = new HashMap<>();
        while (cursor.moveToNext()) {
            final String name = cursor.getString(0);
            // room_master_table(Room 的版本标记)与 android_metadata(框架)不属于旧 schema;
            // sqlite_% 为 SQLite 内部对象(auto-index 不入 sqlite_master,但按惯例排除)。
            if (name.equals("room_master_table") || name.equals("android_metadata")
                    || name.startsWith("sqlite_")) {
                continue;
            }
            result.put(name, cursor.getString(1));
        }
        return result;
    }

    private interface RowMapper {
        String map(Cursor cursor);
    }

    private static Set<String> collectRows(final Cursor cursor, final RowMapper mapper)
            throws Exception {
        final Set<String> rows = new TreeSet<>();
        try (cursor) {
            while (cursor.moveToNext()) {
                rows.add(mapper.map(cursor));
            }
        }
        return rows;
    }

    /** SQLite §3.1 亲和性规则:INT/INTEGER 同亲和,TEXT/STRING 同亲和。 */
    private static String affinityOf(final String declaredType) {
        final String t = declaredType == null ? "" : declaredType.toUpperCase(Locale.US);
        if (t.contains("INT")) {
            return "INTEGER";
        }
        if (t.contains("CHAR") || t.contains("CLOB") || t.contains("TEXT")) {
            return "TEXT";
        }
        if (t.isEmpty() || t.contains("BLOB")) {
            return "BLOB";
        }
        if (t.contains("REAL") || t.contains("FLOA") || t.contains("DOUB")) {
            return "REAL";
        }
        return "NUMERIC";
    }

    /** 归一 DEFAULT 表达:去首尾空白、去一层外括号、去内部空白(登记过的书写差异)。 */
    private static String normalizeDefault(final String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.length() >= 2 && s.startsWith("(") && s.endsWith(")")) {
            s = s.substring(1, s.length() - 1).trim();
        }
        return s.replaceAll("\\s+", "");
    }

    private static Set<String> toSortedStrings(final Set<Set<String>> sets) {
        final Set<String> out = new TreeSet<>();
        for (final Set<String> set : sets) {
            out.add(String.join(",", new TreeSet<>(set)));
        }
        return out;
    }

    private static String formatAll(final Map<String, String> objects) {
        final Set<String> out = new TreeSet<>();
        for (final Map.Entry<String, String> e : objects.entrySet()) {
            out.add(e.getKey() + " => " + e.getValue());
        }
        return String.join("\n", out);
    }

    private static void assertStringSetsEqual(final String what, final Set<String> legacy,
            final Set<String> room) {
        if (!legacy.equals(room)) {
            final Set<String> onlyLegacy = new TreeSet<>(legacy);
            onlyLegacy.removeAll(room);
            final Set<String> onlyRoom = new TreeSet<>(room);
            onlyRoom.removeAll(legacy);
            failWithSideBySide(what + " mismatch (only-legacy=" + onlyLegacy
                    + ", only-room=" + onlyRoom + ")", String.join("\n", legacy),
                    String.join("\n", room));
        }
    }

    private static void failWithSideBySide(final String title, final String legacySide,
            final String roomSide) {
        final List<String> lines = new ArrayList<>();
        lines.add("=== SCHEMA PARITY FAILURE ===");
        lines.add(title);
        lines.add("--- legacy bugle_db ---");
        lines.add(legacySide);
        lines.add("--- Room bugle_db ---");
        lines.add(roomSide);
        throw new AssertionError(String.join("\n", lines));
    }

    private <T> T runOffMainThread(final Callable<T> work) throws Exception {
        final Future<T> future = mExecutor.submit(work);
        try {
            return future.get();
        } catch (final ExecutionException e) {
            final Throwable cause = e.getCause();
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            throw e;
        }
    }

    private void deleteDatabaseFiles(final String name) {
        for (final String suffix : DB_FILE_SUFFIXES) {
            final File dbFile = mContext.getDatabasePath(name + suffix);
            if (dbFile.exists() && !dbFile.delete()) {
                throw new IllegalStateException("Unable to delete leftover db file " + dbFile);
            }
        }
    }

    /** 关闭并清空 DatabaseHelper 单例(反射,保持 src/** 零改动)。 */
    private static void resetDatabaseHelperSingleton() throws Exception {
        final Field field = DatabaseHelper.class.getDeclaredField("sHelperInstance");
        field.setAccessible(true);
        final Object oldHelper = field.get(null);
        if (oldHelper instanceof SQLiteOpenHelper) {
            ((SQLiteOpenHelper) oldHelper).close();
        }
        field.set(null, null);
    }
}
