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
package dev.bipinnatus.messaging.core.data

import android.content.Context
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * v3→v4 纯数据迁移裁判(2026-10-08 头像修复的存量收口):1:1 会话 `icon` 列的存量
 * messaging:// tile URI(及 NULL)回填为参与者行 `profile_photo_uri`;已有照片 URI、
 * 群发、无照片参与者三类行不动。SQL 语义见 [BugleDatabase.MIGRATION_3_4] KDoc。
 * (纯数据迁移,直接对现开库执行 migrate 验证 UPDATE 语义。)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IconBackfillMigrationTest {

    private lateinit var db: BugleDatabase

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        db = BugleDatabase.create(context, "icon-mig-${System.nanoTime()}")
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun exec(sql: String) = db.openHelper.writableDatabase.execSQL(sql)

    private fun iconOf(convId: Long): String? =
        db.openHelper.writableDatabase
            .query("SELECT icon FROM conversations WHERE _id = $convId")
            .use { if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null }

    private fun insertConversation(id: Long, icon: String?) {
        exec(
            "INSERT INTO conversations (_id, sort_timestamp, archive_status, name, icon) " +
                "VALUES ($id, 1000, 0, 'n', ${icon?.let { "'$it'" } ?: "NULL"})",
        )
    }

    private fun insertParticipant(id: Long, photoUri: String?) {
        exec(
            "INSERT INTO participants (_id, sub_id, subscription_name, profile_photo_uri) " +
                "VALUES ($id, -2, 'p', ${photoUri?.let { "'$it'" } ?: "NULL"})",
        )
    }

    private fun link(convId: Long, participantId: Long) {
        exec(
            "INSERT INTO conversation_participants (conversation_id, participant_id) " +
                "VALUES ($convId, $participantId)",
        )
    }

    @Test
    fun oneToOne_staleTileIcon_backfillsParticipantPhoto() = runTest {
        insertConversation(1, "messaging://avatar/l?n=Alice&i=a")
        insertParticipant(11, "content://com.android.contacts/contacts/photo/5")
        link(1, 11)

        BugleDatabase.MIGRATION_3_4.migrate(db.openHelper.writableDatabase)

        assertEquals("content://com.android.contacts/contacts/photo/5", iconOf(1))
    }

    @Test
    fun oneToOne_nullIcon_backfillsWhenPhotoExists() = runTest {
        insertConversation(2, null)
        insertParticipant(12, "content://com.android.contacts/display_photo/7")
        link(2, 12)

        BugleDatabase.MIGRATION_3_4.migrate(db.openHelper.writableDatabase)

        assertEquals("content://com.android.contacts/display_photo/7", iconOf(2))
    }

    @Test
    fun oneToOne_existingPhotoIcon_untouched() = runTest {
        insertConversation(3, "content://com.android.contacts/contacts/photo/9")
        insertParticipant(13, "content://com.android.contacts/contacts/photo/5")
        link(3, 13)

        BugleDatabase.MIGRATION_3_4.migrate(db.openHelper.writableDatabase)

        assertEquals("content://com.android.contacts/contacts/photo/9", iconOf(3))
    }

    @Test
    fun oneToOne_noParticipantPhoto_keepsTile() = runTest {
        insertConversation(4, "messaging://avatar/d?i=%2B861000")
        insertParticipant(14, null)
        link(4, 14)

        BugleDatabase.MIGRATION_3_4.migrate(db.openHelper.writableDatabase)

        assertEquals("messaging://avatar/d?i=%2B861000", iconOf(4))
    }

    @Test
    fun groupConversation_twoParticipants_untouched() = runTest {
        insertConversation(5, "messaging://avatar/g?p=a&p=b")
        insertParticipant(15, "content://com.android.contacts/contacts/photo/1")
        insertParticipant(16, "content://com.android.contacts/contacts/photo/2")
        link(5, 15)
        link(5, 16)

        BugleDatabase.MIGRATION_3_4.migrate(db.openHelper.writableDatabase)

        assertEquals("messaging://avatar/g?p=a&p=b", iconOf(5))
    }

    @Test
    fun oneToOne_noPhoto_keepsNull() = runTest {
        insertConversation(6, null)
        insertParticipant(17, null)
        link(6, 17)

        BugleDatabase.MIGRATION_3_4.migrate(db.openHelper.writableDatabase)

        assertNull(iconOf(6))
    }
}
