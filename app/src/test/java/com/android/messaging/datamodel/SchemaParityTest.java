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

import android.database.Cursor;

import androidx.sqlite.db.SimpleSQLiteQuery;
import androidx.sqlite.db.SupportSQLiteDatabase;

import com.android.messaging.CharacterizationTestApplication;
import com.android.messaging.CharacterizationTestRule;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

import dev.bipinnatus.messaging.core.data.db.LegacySchemaSql;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * X2 改写(原 X1 双开库等价比对)。
 *
 * <p><b>为什么改写</b>:X1 版在同一目录双开 legacy 与 Room 两份库,逐项比对 sqlite_master
 * 与 PRAGMA。X2 所有权转移后这一设计**失效**:旧栈的"legacy 连接"经
 * {@link LegacyDatabaseBridge} 桥接后就是 Room 的连接,两侧恒为同一份 Room 建的 schema,
 * "与 legacy 对比"不再有第二方。X1 已完成的逐项等价证明(表/视图/触发器/索引/PRAGMA,
 * 差异 D1–D10 归一)沉淀在 git 历史与本文件改写前的断言里;X2 起改为对唯一所有者 Room 做
 * <b>单向</b>断言,保住接管后仍然有意义的两项不变量:
 * <ol>
 *   <li>Room 建的 bugle_db 确实带着全部 legacy 对象(表/视图/触发器/命名索引),触发器与
 *       视图 SQL 与 {@link LegacySchemaSql} 逐字节一致;</li>
 *   <li>桥接后的唯一连接 PRAGMA foreign_keys=ON(x1-report 的行为增强;legacy 恒 OFF 的
 *       表征断言随双开设计一并退役——旧栈现在跑在 Room 的连接上,断言对象已不存在)。</li>
 * </ol>
 * Room 打开即过 identity 校验本身就是另一重断言:本文件每个测试的 setup(Room 建库)若
 * schema 不完整/不一致都会在此失败。
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = CharacterizationTestApplication.class)
public class SchemaParityTest {

    @Rule
    public final CharacterizationTestRule rule = new CharacterizationTestRule();

    // S13③:DatabaseHelper.*_TABLE 常量随 DatabaseHelper 消亡换字面量(票据终态注:
    // schema 裁判保留,常量源 = 字面量;视图 SELECT 体判读仍走 :core:data LegacySchemaSql)。
    private static final List<String> EXPECTED_TABLES = List.of(
            "conversations",
            "messages",
            "parts",
            "participants",
            "conversation_participants",
            // S11/T11.1 追加:发送回执台账两表(Room @Entity;非 legacy 表,登记为
            // Room 侧合法增量——特性面 = manifest 回执结算,见 SendReceiptEntity KDoc)。
            "send_receipts",
            // u9 T2 追加:消息分析侧表(接收门禁结果;非 legacy 表,合法增量,见
            // MessageAnalysisEntity KDoc)。
            "send_receipt_expectations",
            "message_analysis",
            // u10 追加:自定义拦截规则三表(验证码规则/垃圾规则/发件人白黑;非 legacy
            // 表,合法增量,见 InterceptRuleEntities KDoc)。
            "intercept_code_rules",
            "intercept_spam_rules",
            "intercept_sender_rules",
            // u11 追加:分析反馈流水表(误报/漏报修正回流;非 legacy 表,合法增量,
            // 见 AnalysisFeedbackEntity KDoc)。
            "analysis_feedback",
            // u12/03 追加:RCS 消息映射表(Provider 消息 id ↔ 本地消息行;非 legacy 表,
            // 合法增量,DB v8,见 RcsMessageMapEntity KDoc)。
            "rcs_message_map");

    private static final List<String> EXPECTED_VIEW_NAMES = List.of(
            "conversation_list_view",
            "conversation_image_parts_view",
            "draft_parts_view");

    private static final List<String> EXPECTED_TRIGGER_NAMES = List.of(
            "parts_TRIGGER",
            "messages_TRIGGER");

    private static final List<String> EXPECTED_LEGACY_NAMED_INDEXES = List.of(
            "index_conversations_sms_thread_id",
            "index_conversations_archive_status",
            "index_conversations_sort_timestamp",
            "index_messages_sort",
            "index_messages_status_seen",
            "index_parts_message_id",
            "index_conversation_participants_conversation_id");

    /** 1) 五张业务表齐全(排除 room_master_table / android_metadata / sqlite_ 内部表)。 */
    @Test
    public void roomOwnedSchemaHasAllLegacyTables() throws Exception {
        final TreeSet<String> tables = querySqliteNames("table");
        assertEquals("Room-created bugle_db must contain exactly the legacy business tables",
                new TreeSet<>(EXPECTED_TABLES), tables);
    }

    /** 2) 三个视图存在,SELECT 体与 LegacySchemaSql 逐字节一致。 */
    @Test
    public void roomOwnedViewsMatchLegacySelectBodiesByteForByte() throws Exception {
        final TreeSet<String> viewNames = querySqliteNames("view");
        assertEquals(new TreeSet<>(EXPECTED_VIEW_NAMES), viewNames);

        final SupportSQLiteDatabase room = rule.runOffMainThread(() -> helper());
        assertSelectBody(room, "conversation_list_view",
                LegacySchemaSql.CONVERSATION_LIST_VIEW_SELECT);
        assertSelectBody(room, "conversation_image_parts_view",
                LegacySchemaSql.CONVERSATION_IMAGE_PARTS_VIEW_SELECT);
        assertSelectBody(room, "draft_parts_view", LegacySchemaSql.DRAFT_PARTS_VIEW_SELECT);
    }

    /** 3) 两个触发器存在,sqlite_master.sql 与 LegacySchemaSql 一致(仅语句终结符差异,见下)。 */
    @Test
    public void roomOwnedTriggersAreByteIdenticalToLegacy() throws Exception {
        final TreeSet<String> triggerNames = querySqliteNames("trigger");
        assertEquals(new TreeSet<>(EXPECTED_TRIGGER_NAMES), triggerNames);

        final SupportSQLiteDatabase room = rule.runOffMainThread(() -> helper());
        for (final String name : EXPECTED_TRIGGER_NAMES) {
            final String constant = "parts_TRIGGER".equals(name)
                    ? LegacySchemaSql.CREATE_PARTS_TRIGGER_SQL
                    : LegacySchemaSql.CREATE_MESSAGES_TRIGGER_SQL;
            // sqlite_master 存储的 CREATE 语句**不含语句终结分号**(SQLite 入库时剥掉末尾
            // ";");X1 的双开比对两侧同经此归一,故恒字节相等,未曾暴露。此处对常量剥一个
            // 尾分号后比对,其余字节必须严格一致。
            final String expected = constant.endsWith(";")
                    ? constant.substring(0, constant.length() - 1) : constant;
            assertEquals("trigger sql must match the legacy text: " + name,
                    expected, readSqliteObjectSql(room, "trigger", name));
        }
    }

    /** 4) 七个 legacy 命名索引齐全(名字沿用旧名;唯一索引差异见 x1-report D1,不再比对)。 */
    @Test
    public void roomOwnedSchemaCarriesAllLegacyNamedIndexes() throws Exception {
        final TreeSet<String> indexNames = querySqliteNames("index");
        assertTrue("legacy-named indexes missing: "
                        + minus(EXPECTED_LEGACY_NAMED_INDEXES, indexNames),
                indexNames.containsAll(EXPECTED_LEGACY_NAMED_INDEXES));
    }

    /**
     * 5) 默认 self 行(sub_id=-1)在 Room 建库时插入(Callback 照抄旧 INSERT)。
     */
    @Test
    public void defaultSelfParticipantRowExists() throws Exception {
        rule.runOffMainThread(() -> {
            try (Cursor cursor = helper().query(
                    "SELECT COUNT(*) FROM participants WHERE sub_id = -1")) {
                cursor.moveToFirst();
                assertEquals("Room onCreate must seed the default self participant", 1,
                        cursor.getInt(0));
            }
            return null;
        });
    }

    /**
     * 6) 桥接后的唯一连接 FK=ON。legacy "恒 OFF" 的表征断言(X1 legacyForeignKeysPragmaIsOff)
     * 随双开设计退役:旧栈已跑在 Room 连接上,没有第二条连接可断言。
     */
    @Test
    public void bridgedConnectionRunsForeignKeysOn() throws Exception {
        rule.runOffMainThread(() -> {
            try (Cursor cursor = helper().query("PRAGMA foreign_keys")) {
                cursor.moveToFirst();
                assertEquals("the sole bugle_db connection (Room-owned, legacy-bridged) must "
                        + "enable FK per connection via onOpen", 1, cursor.getInt(0));
            }
            return null;
        });
    }

    // ---------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------

    /** Room 打开的底层连接;只能在 worker 线程内(rule.runOffMainThread)调用。 */
    private SupportSQLiteDatabase helper() {
        return rule.getRoomDatabase().getOpenHelper().getWritableDatabase();
    }

    /** sqlite_master 里指定 type 的对象名集合(排除 room_master_table/android_metadata/sqlite_)。 */
    private TreeSet<String> querySqliteNames(final String type) throws Exception {
        return rule.runOffMainThread(() -> {
            final TreeSet<String> names = new TreeSet<>();
            try (Cursor cursor = helper().query(new SimpleSQLiteQuery(
                    "SELECT name FROM sqlite_master WHERE type = '" + type + "'"))) {
                while (cursor.moveToNext()) {
                    final String name = cursor.getString(0);
                    if (name.equals("room_master_table") || name.equals("android_metadata")
                            || name.startsWith("sqlite_")) {
                        continue;
                    }
                    names.add(name);
                }
            }
            return names;
        });
    }

    private static String readSqliteObjectSql(final SupportSQLiteDatabase db, final String type,
            final String name) {
        try (Cursor cursor = db.query(new SimpleSQLiteQuery(
                "SELECT sql FROM sqlite_master WHERE type = '" + type + "' AND name = '" + name
                        + "'"))) {
            assertTrue("object not found: " + type + "/" + name, cursor.moveToFirst());
            return cursor.getString(0);
        }
    }

    /** 视图按"第一个 " AS " 之后的 SELECT 体"逐字节比对(Room 包装差异,x1-report D8)。 */
    private static void assertSelectBody(final SupportSQLiteDatabase db, final String viewName,
            final String expectedSelectBody) {
        final String createSql = readSqliteObjectSql(db, "view", viewName);
        final int idx = createSql.indexOf(" AS ");
        assertTrue("view sql is not a CREATE VIEW ... AS <select>: " + viewName, idx >= 0);
        if (!expectedSelectBody.equals(createSql.substring(idx + " AS ".length()))) {
            throw new AssertionError(String.format(Locale.US,
                    "view SELECT body mismatch: %s%nexpected: %s%nactual:   %s",
                    viewName, expectedSelectBody, createSql.substring(idx + " AS ".length())));
        }
    }

    private static List<String> minus(final List<String> expected, final TreeSet<String> actual) {
        final List<String> missing = new ArrayList<>(expected);
        missing.removeAll(actual);
        return missing;
    }
}
