package dev.bipinnatus.messaging.core.data

import android.content.Context
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.domain.MessagingNotifier
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * S16/D2:仓库层必须 poke 编排器返回的 subId。
 *
 * 只影响外部 `ACTION_RESPOND_VIA_MESSAGE` 的“仅收件人”路径（应用内通知快捷回复走
 * conversationId 分支，已经由 sendMessage poke）。修复前返回值被丢弃，消息行停在
 * YET_TO_SEND 等下次进程启动的 pokePending。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomMessageRepositoryTest {

    private lateinit var db: BugleDatabase
    private lateinit var repository: RoomMessageRepository
    private var pokedSubId: Int? = null

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication() as Context
        db = BugleDatabase.create(context, "s16-repo-${System.nanoTime()}")
        val gateway = object : TelephonySmsGateway by FakeTelephonyGateway() {
            override suspend fun getOrCreateThreadId(recipients: List<String>): Long = 42L

            override suspend fun insertSentMessage(
                message: TelephonySmsGateway.SentSmsInsert,
            ): String = "content://sms/tele-${message.subId}"
        }
        val ops = SyncConversationOrchestrator(
            database = db,
            gateway = gateway,
            simCountryForSub = { null },
            defaultSmsSubscriptionId = { 1 },
        )
        repository = RoomMessageRepository(
            ops = ops,
            dao = db.conversationDao(),
            notifier = NoopNotifier(),
            queuePoke = { pokedSubId = it },
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private class NoopNotifier : MessagingNotifier {
        override suspend fun updateMessages(silent: Boolean, conversationId: String?) = Unit
        override suspend fun updateErrors(silent: Boolean) = Unit
        override suspend fun refreshAfterMarkRead(conversationId: String) = Unit
        override suspend fun refreshAfterMarkAllSeen() = Unit
        override suspend fun deleteConversationChannel(conversationId: String) = Unit
    }

    private fun pendingRowCount(): Int =
        db.openHelper.writableDatabase.query(
            "SELECT COUNT(*) FROM messages WHERE message_status = 4",
        ).use { c ->
            c.moveToFirst()
            c.getInt(0)
        }

    @Test
    fun sendMessageToRecipients_pokesReturnedSubId() = runTest {
        repository.sendMessageToRecipients(
            recipientsJoined = "+15550001111",
            body = "external quick reply",
            subject = null,
            subId = -1, // 系统默认 = 1；poke 的应是编排器解析后的 lane
        )

        assertNotNull("必须触发队列扳机", pokedSubId)
        assertEquals("poke 编排器返回的 subId，而非入参 -1", 1, pokedSubId)
        assertEquals("消息行仍待发（引擎负责排水）", 1, pendingRowCount())
    }
}
