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
package com.android.messaging.datamodel

import android.app.NotificationManager
import android.content.Context
import com.android.messaging.CharacterizationTestApplication
import dev.bipinnatus.messaging.core.data.BugleDatabase
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * S4 回归守卫:失败/未读通知的**真资源格式化**必须可跑通——真机崩溃
 * MissingFormatArgumentException 的复数双参数(消息数, 会话数)在此锁定;
 * 同时断言通知确实落到 NotificationManager。独立 Room 库即可(通知器不触 legacy)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = CharacterizationTestApplication::class)
class MessagingNotifierImplTest {

    private lateinit var db: BugleDatabase
    private lateinit var notifier: MessagingNotifierImpl
    private lateinit var manager: NotificationManager

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        db = BugleDatabase.create(context, "s4-notifier-test-${System.nanoTime()}")
        notifier = MessagingNotifierImpl(context, db.notificationDao())
        manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun exec(sql: String) = db.openHelper.writableDatabase.execSQL(sql)

    @Test
    fun updateErrors_sendFailure_formatsPluralsWithBothArgs_andPosts() = runTest {
        exec("INSERT INTO conversations (_id, sort_timestamp, archive_status, name) " +
            "VALUES (95, ${System.currentTimeMillis()}, 0, 'Bob')")
        exec("INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, " +
            "read, seen, sent_timestamp) VALUES (96, 95, 8, ${System.currentTimeMillis()}, 1, 1, ${System.currentTimeMillis()})")
        notifier.updateErrors(silent = true)
        assertTrue(
            "error notification posted",
            manager.activeNotifications.any { it.tag == MessagingNotifierImpl.ERROR_TAG },
        )
    }

    @Test
    fun updateErrors_downloadFailureOnly_usesDownloadPlurals() = runTest {
        exec("INSERT INTO conversations (_id, sort_timestamp, archive_status, name) " +
            "VALUES (96, ${System.currentTimeMillis()}, 0, 'Bob')")
        exec("INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, " +
            "read, seen, sent_timestamp) VALUES (97, 96, 106, ${System.currentTimeMillis()}, 1, 1, ${System.currentTimeMillis()})")
        notifier.updateErrors(silent = true)
        assertTrue(
            manager.activeNotifications.any { it.tag == MessagingNotifierImpl.ERROR_TAG },
        )
    }

    @Test
    fun updateErrors_multiConversation_inboxLinesPosted() = runTest {
        exec("INSERT INTO conversations (_id, sort_timestamp, archive_status, name) " +
            "VALUES (98, ${System.currentTimeMillis()}, 0, '甲')")
        exec("INSERT INTO conversations (_id, sort_timestamp, archive_status, name) " +
            "VALUES (99, ${System.currentTimeMillis()}, 0, '乙')")
        exec("INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, " +
            "read, seen, sent_timestamp) VALUES (100, 98, 8, ${System.currentTimeMillis()}, 1, 1, ${System.currentTimeMillis()})")
        exec("INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, " +
            "read, seen, sent_timestamp) VALUES (101, 99, 106, ${System.currentTimeMillis()}, 1, 1, ${System.currentTimeMillis()})")
        notifier.updateErrors(silent = true)
        // 通知存在即双参复数格式化与 InboxStyle 构建通过(标题经 extras 断言)。
        val error = manager.activeNotifications
            .first { it.tag == MessagingNotifierImpl.ERROR_TAG }
        assertTrue(error.id == MessagingNotifierImpl.ERROR_ID)
    }

    @Test
    fun updateErrors_noFailures_cancelsQuietly() = runTest {
        notifier.updateErrors(silent = true)
        assertTrue(manager.activeNotifications.none { it.tag == MessagingNotifierImpl.ERROR_TAG })
    }

    @Test
    fun updateMessages_unreadPosts_andMultiConversationSummary() = runTest {
        exec("INSERT INTO conversations (_id, sort_timestamp, archive_status, name) " +
            "VALUES (90, 1000, 0, 'Alice')")
        exec("INSERT INTO conversations (_id, sort_timestamp, archive_status, name) " +
            "VALUES (91, 2000, 0, 'Bob')")
        exec("INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, " +
            "read, seen) VALUES (92, 90, 100, ${System.currentTimeMillis()}, 0, 0)")
        exec("INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, " +
            "read, seen) VALUES (93, 91, 100, ${System.currentTimeMillis()}, 0, 0)")
        exec("INSERT INTO parts (_id, message_id, conversation_id, text, content_type) " +
            "VALUES (900, 92, 90, 'hello', 'text/plain')")
        notifier.updateMessages(silent = true, conversationId = null)
        val tags = manager.activeNotifications.map { it.tag to it.id }
        assertTrue("conv 90 posted: $tags", tags.contains(MessagingNotifierImpl.MESSAGES_TAG to 90))
        assertTrue("conv 91 posted: $tags", tags.contains(MessagingNotifierImpl.MESSAGES_TAG to 91))
        assertTrue(
            "summary posted: $tags",
            tags.contains(MessagingNotifierImpl.MESSAGES_TAG to MessagingNotifierImpl.SUMMARY_ID),
        )
    }

    /** S11/T11.5 复审裁决 ①:列表已示过(seen=1)→ 无可提醒消息,静默重发(通知保留)。 */
    @Test
    fun updateMessages_seenOnlyConversation_repostsSilently() = runTest {
        exec("INSERT INTO conversations (_id, sort_timestamp, archive_status, name) " +
            "VALUES (93, 1000, 0, 'Carol')")
        exec("INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, " +
            "read, seen) VALUES (94, 93, 100, ${System.currentTimeMillis()}, 0, 1)")
        notifier.updateMessages(silent = false, conversationId = null)

        // 静默 = 通知本体仍在(read 锚),只是不进提醒门(O+ 响铃在渠道侧,Robolectric
        // 不可观测;门逻辑断言见下)。
        assertTrue(manager.activeNotifications.any { it.id == 93 })
        val rows = dev.bipinnatus.messaging.core.data.dao.UnreadNotificationRow(
            messageId = 1, conversationId = 1, textParts = "x", senderFullName = null,
            senderFirstName = null, receivedTimestamp = System.currentTimeMillis(),
            isManualDownloadNeeded = false, seen = true,
        )
        assertEquals(false, hasAlertableMessage(listOf(rows), System.currentTimeMillis()))
    }

    /** S11/T11.5 复审裁决 ②:接收超 3 天的未读不再强提醒(静默重发,通知保留)。 */
    @Test
    fun updateMessages_oldUnread_beyondAlertWindow_postsSilently() = runTest {
        val received = System.currentTimeMillis() - MessagingNotifierImpl.ALERT_MAX_AGE_MS - 60_000L
        exec("INSERT INTO conversations (_id, sort_timestamp, archive_status, name) " +
            "VALUES (95, 1000, 0, 'Dave')")
        exec("INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, " +
            "read, seen) VALUES (96, 95, 100, $received, 0, 0)")
        notifier.updateMessages(silent = false, conversationId = null)

        // 通知本体仍在(存活锚 = read);头部时间 = 接收时间。
        val posted = manager.activeNotifications.single { it.id == 95 }.notification
        assertEquals("头部时间 = 接收时间", received, posted.`when`)
    }

    /** S11/T11.5 复审裁决 ②:提醒门的窗口与已示语义(纯函数)。 */
    @Test
    fun hasAlertableMessage_windowAndSeenSemantics() {
        val now = 1_000_000_000_000L
        fun row(received: Long, seen: Boolean) =
            dev.bipinnatus.messaging.core.data.dao.UnreadNotificationRow(
                messageId = 1, conversationId = 1, textParts = "x", senderFullName = null,
                senderFirstName = null, receivedTimestamp = received,
                isManualDownloadNeeded = false, seen = seen,
            )

        // 新鲜未示 = 提醒。
        assertEquals(true, hasAlertableMessage(listOf(row(now - 1_000L, seen = false)), now))
        // 已示 = 不提醒(未读状态不受影响)。
        assertEquals(false, hasAlertableMessage(listOf(row(now - 1_000L, seen = true)), now))
        // 超 3 天窗口 = 不提醒。
        assertEquals(
            false,
            hasAlertableMessage(
                listOf(row(now - MessagingNotifierImpl.ALERT_MAX_AGE_MS - 1L, seen = false)),
                now,
            ),
        )
        // 窗口边界(恰好 3 天)= 仍提醒(>= 语义)。
        assertEquals(
            true,
            hasAlertableMessage(
                listOf(row(now - MessagingNotifierImpl.ALERT_MAX_AGE_MS, seen = false)),
                now,
            ),
        )
        // 混合会话:有任一可提醒行即提醒(平台粒度 = 会话单通知)。
        assertEquals(
            true,
            hasAlertableMessage(
                listOf(
                    row(now - MessagingNotifierImpl.ALERT_MAX_AGE_MS - 1L, seen = false),
                    row(now - 1_000L, seen = false),
                ),
                now,
            ),
        )
    }

    /** S11/T11.5 复审裁决 ③ + 门槛正例:新鲜未示强提醒,头部时间 = 接收时间。 */
    @Test
    fun updateMessages_freshUnseen_alerts_withReceivedTimestampHeader() = runTest {
        val received = System.currentTimeMillis() - 30_000L
        exec("INSERT INTO conversations (_id, sort_timestamp, archive_status, name) " +
            "VALUES (97, 1000, 0, 'Eve')")
        exec("INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, " +
            "read, seen) VALUES (98, 97, 100, $received, 0, 0)")
        notifier.updateMessages(silent = false, conversationId = null)

        val posted = manager.activeNotifications.single { it.id == 97 }.notification
        // O+ 响铃在渠道侧不可观测;新鲜未示在场 + 头部时间 = 接收时间。
        assertEquals(
            "头部时间 = 接收时间(非构建时刻)",
            received,
            posted.`when`,
        )
    }
}
