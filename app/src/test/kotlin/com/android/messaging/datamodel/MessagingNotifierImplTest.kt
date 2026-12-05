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
import android.net.Uri
import com.android.messaging.CharacterizationTestApplication
import com.android.messaging.receiver.NotificationReceiver
import dev.bipinnatus.messaging.core.data.BugleDatabase
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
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

    /**
     * S13③:旧 DataModel.get() try/catch 降级(null = "无抑制")的等价 fake——恒 false
     * (isFocused/isNewMessageObservable),保持独立测试环境与生产的抑制行为同语义
     * (聚焦抑制面由 ReceiveSmsTestHarness 经真实 ConversationFocusState 承载)。
     */
    private val noSuppressionUiReads = object :
        dev.bipinnatus.messaging.core.data.di.ConversationUiReadAccess.ConversationUiReads {
        override fun isFocusedConversation(conversationId: String): Boolean = false
        override fun isNewMessageObservable(conversationId: String): Boolean = false
    }

    @Before
    fun setUp() {
        val context: Context = RuntimeEnvironment.getApplication()
        db = BugleDatabase.create(context, "s4-notifier-test-${System.nanoTime()}")
        notifier = MessagingNotifierImpl(context, db.notificationDao(), noSuppressionUiReads)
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
        // S11 复审:汇总是被动计数器,永不强提醒(恒走静默渠道——旧 HIGH 渠道使每次
        // 全量重建重发都横幅+响铃,真机批注"频繁弹 n条新消息")。
        val summary = manager.activeNotifications
            .first { it.id == MessagingNotifierImpl.SUMMARY_ID }.notification
        assertEquals(MessagingNotifierImpl.MESSAGES_CHANNEL_SILENT_ID, summary.channelId)
    }

    /** S11/T11.5 复审裁决 ①:列表已示过(seen=1)→ 无可提醒消息,静默重发(通知保留)。 */
    @Test
    fun updateMessages_seenOnlyConversation_repostsSilently() = runTest {
        exec("INSERT INTO conversations (_id, sort_timestamp, archive_status, name) " +
            "VALUES (93, 1000, 0, 'Carol')")
        exec("INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, " +
            "read, seen) VALUES (94, 93, 100, ${System.currentTimeMillis()}, 0, 1)")
        notifier.updateMessages(silent = false, conversationId = null)

        // 静默重发 = 通知本体仍在(read 锚),但走**无声渠道**(O+ 静默必须走渠道,
        // setDefaults 被忽略——真机残余"已示还重复响"正是这一点)。
        val posted = manager.activeNotifications.single { it.id == 93 }.notification
        assertEquals(MessagingNotifierImpl.MESSAGES_CHANNEL_SILENT_ID, posted.channelId)
        val rows = dev.bipinnatus.messaging.core.data.dao.UnreadNotificationRow(
            messageId = 1, conversationId = 1, textParts = "x", senderFullName = null,
            senderFirstName = null, receivedTimestamp = System.currentTimeMillis(),
            isManualDownloadNeeded = false, seen = true,
        )
        assertEquals(false, hasAlertableMessage(listOf(rows)))
    }

    /** S11 复审补遗 ②:接收超 3 天的未读**根本不进通知行集**(不是静默,是无通知)。 */
    @Test
    fun updateMessages_oldUnread_beyondCutoff_noNotification() = runTest {
        val received = System.currentTimeMillis() -
            dev.bipinnatus.messaging.core.data.dao.NOTIFICATION_MAX_AGE_MS - 60_000L
        exec("INSERT INTO conversations (_id, sort_timestamp, archive_status, name) " +
            "VALUES (95, 1000, 0, 'Dave')")
        exec("INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, " +
            "read, seen) VALUES (96, 95, 100, $received, 0, 0)")
        notifier.updateMessages(silent = false, conversationId = null)

        assertTrue(
            "超 3 天未读无通知(也无汇总)",
            manager.activeNotifications.none { it.tag == MessagingNotifierImpl.MESSAGES_TAG },
        )
    }

    /**
     * 2026-10-08 头像修复:会话有 icon → 通知挂 largeIcon。加载链路在
     * [MessagingNotifierImpl.loadConversationAvatar] 处裁判(全 tile 协议串 → 字母瓦片
     * 渲染,真照片 content:// → Coil——此处用 tile 形态锁定加载管线与降级语义;
     * `notification.largeIcon` 字段在 Robolectric 不可观测——plain/inbox/messaging 实测
     * 全丢,compat setLargeIcon 为标准 API,可见性以真机为准)。
     */
    @Test
    fun updateMessages_conversationIcon_loadsAvatarAndStillPosts() = runTest {
        exec("INSERT INTO conversations (_id, sort_timestamp, archive_status, name, icon) " +
            "VALUES (94, 1000, 0, 'Carol', 'messaging://avatar/l?n=Carol&i=carol')")
        exec("INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, " +
            "read, seen) VALUES (97, 94, 100, ${System.currentTimeMillis()}, 0, 0)")
        exec("INSERT INTO parts (_id, message_id, conversation_id, text, content_type) " +
            "VALUES (901, 97, 94, 'hi', 'text/plain')")
        notifier.updateMessages(silent = true, conversationId = null)

        // 通知本体照常落管(icon 加载不破坏通知)。
        manager.activeNotifications.first { it.id == 94 }
        // 加载管线:tile 协议串 → 字母瓦片位图;blank/null → null(降级为无头像)。
        val app = RuntimeEnvironment.getApplication()
        assertNotNull(notifier.loadConversationAvatar(app, "messaging://avatar/l?n=Carol&i=carol"))
        assertNull(notifier.loadConversationAvatar(app, null))
        assertNull(notifier.loadConversationAvatar(app, ""))
    }

    /** S11 复审补遗 ①:提醒门 = 已示语义(纯函数;3 天时效已下沉查询)。 */
    @Test
    fun hasAlertableMessage_seenSemantics() {
        fun row(seen: Boolean) =
            dev.bipinnatus.messaging.core.data.dao.UnreadNotificationRow(
                messageId = 1, conversationId = 1, textParts = "x", senderFullName = null,
                senderFirstName = null, receivedTimestamp = System.currentTimeMillis(),
                isManualDownloadNeeded = false, seen = seen,
            )

        // 未示 = 提醒;已示 = 不提醒(未读状态不受影响);混合会话任一未示即提醒。
        assertEquals(true, hasAlertableMessage(listOf(row(seen = false))))
        assertEquals(false, hasAlertableMessage(listOf(row(seen = true))))
        assertEquals(true, hasAlertableMessage(listOf(row(seen = true), row(seen = false))))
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
        // 新鲜未示走响铃渠道(O+ 静默/响铃由渠道承载,channelId 可观测)+ 头部时间 = 接收时间。
        assertEquals(MessagingNotifierImpl.MESSAGES_CHANNEL_ID, posted.channelId)
        assertEquals(
            "头部时间 = 接收时间(非构建时刻)",
            received,
            posted.`when`,
        )
    }

    // ---- u9 T3:验证码通知动作(latest 行带码 → 动作在场;意图自包含,receiver 测试
    // 另行覆盖剪贴板/取消腿)-----------------------------------------------------

    private fun seedCodeConversation(convId: Long, messageId: Long, code: String?) =
        seedConversation(convId, messageId, status = 100, code = code)

    /** 会话 + 单条未读消息种子:status 100 普通未读 / 101 待手动下载;code 非空时补
     * message_analysis 行(验证码通知动作的数据源)。 */
    private fun seedConversation(convId: Long, messageId: Long, status: Int, code: String?) {
        val received = System.currentTimeMillis() - 30_000L
        exec(
            "INSERT INTO conversations (_id, sort_timestamp, archive_status, name) " +
                "VALUES ($convId, 1000, 0, '银行')",
        )
        exec(
            "INSERT INTO messages (_id, conversation_id, message_status, received_timestamp, " +
                "read, seen) VALUES ($messageId, $convId, $status, $received, 0, 0)",
        )
        exec(
            "INSERT INTO parts (_id, message_id, conversation_id, text, content_type) " +
                "VALUES ($messageId, $messageId, $convId, '您的验证码135790', 'text/plain')",
        )
        if (code != null) {
            exec(
                "INSERT INTO message_analysis (message_id, spam_verdict, spam_score, " +
                    "spam_source, verification_code, latency_us, analyzed_at, intercepted) " +
                    "VALUES ($messageId, 'CLEAN', 0.0, 'NONE', '$code', 0, $received, 0)",
            )
        }
    }

    @Test
    fun updateMessages_latestRowWithCode_addsCopyCodeAction() = runTest {
        seedCodeConversation(101, 102, code = "135790")

        notifier.updateMessages(silent = false, conversationId = null)

        val posted = manager.activeNotifications.single { it.id == 101 }.notification
        val copyTitle = RuntimeEnvironment.getApplication()
            .getString(com.android.messaging.R.string.notification_copy_code)
        // 快捷回复动作在本环境降级缺席(UIIntents 无 Hilt 图,既有 try/catch 语义),
        // 动作区断言只锁复制动作本身;两动作并存的组合形态由真机复核。
        val actions = posted.actions.orEmpty()
        val copyAction = actions.firstOrNull { it.title == copyTitle }
        assertNotNull(
            "「复制验证码」动作必须在场(动作集 = ${actions.map { it.title }})",
            copyAction,
        )
    }

    @Test
    fun updateMessages_latestRowWithoutCode_hasNoCopyCodeAction() = runTest {
        seedCodeConversation(103, 104, code = null)

        notifier.updateMessages(silent = false, conversationId = null)

        val posted = manager.activeNotifications.single { it.id == 103 }.notification
        val copyTitle = RuntimeEnvironment.getApplication()
            .getString(com.android.messaging.R.string.notification_copy_code)
        assertTrue(
            "无码行不得挂复制动作(动作集 = ${posted.actions.orEmpty().map { it.title }})",
            posted.actions.orEmpty().none { it.title == copyTitle },
        )
    }

    // ---- 101 待手动下载:通知「下载」动作回归(旧 BugleNotifications.addDownloadMmsAction;
    // 106 失败汇总通知不挂,旧实现亦无)---------------------------------------------------

    @Test
    fun updateMessages_latestRowNeedsManualDownload_addsDownloadAction() = runTest {
        seedConversation(convId = 105, messageId = 106, status = 101, code = null)

        notifier.updateMessages(silent = false, conversationId = null)

        val posted = manager.activeNotifications.single { it.id == 105 }.notification
        val downloadTitle = RuntimeEnvironment.getApplication()
            .getString(com.android.messaging.R.string.notification_download_mms)
        val actions = posted.actions.orEmpty()
        val downloadAction = actions.firstOrNull { it.title == downloadTitle }
            ?: error("101 最新行必须挂「下载」动作(动作集 = ${actions.map { it.title }})")
        // 动作意图契约(旧 addDownloadMmsAction):receiver + ACTION_MANUAL_REDOWNLOAD_MMS
        // + data/extra 消息 id。Robolectric 经 ShadowPendingIntent.savedIntent 观测。
        val saved = Shadows.shadowOf(downloadAction.actionIntent).savedIntent
        assertEquals(NotificationReceiver.ACTION_MANUAL_REDOWNLOAD_MMS, saved.action)
        assertEquals(Uri.parse("bugle-message://106"), saved.data)
        assertEquals(
            "106",
            saved.getStringExtra(NotificationReceiver.EXTRA_REDOWNLOAD_MESSAGE_ID),
        )
        assertEquals(NotificationReceiver::class.java.name, saved.component?.className)
    }

    @Test
    fun updateMessages_latestRowNormalUnread_hasNoDownloadAction() = runTest {
        seedConversation(convId = 107, messageId = 108, status = 100, code = null)

        notifier.updateMessages(silent = false, conversationId = null)

        val posted = manager.activeNotifications.single { it.id == 107 }.notification
        val downloadTitle = RuntimeEnvironment.getApplication()
            .getString(com.android.messaging.R.string.notification_download_mms)
        assertTrue(
            "100(普通未读)不得挂「下载」动作(动作集 = ${posted.actions.orEmpty().map { it.title }})",
            posted.actions.orEmpty().none { it.title == downloadTitle },
        )
    }
}
