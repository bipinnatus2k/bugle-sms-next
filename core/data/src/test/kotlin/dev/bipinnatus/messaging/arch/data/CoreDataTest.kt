package dev.bipinnatus.messaging.arch.data

import androidx.room.withTransaction
import dev.bipinnatus.messaging.arch.data.db.ConversationEntity
import dev.bipinnatus.messaging.arch.data.db.MessageEntity
import dev.bipinnatus.messaging.arch.data.db.PartEntity
import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.store.IncomingSms
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.data.store.ReadQueries
import dev.bipinnatus.messaging.arch.model.Message
import dev.bipinnatus.messaging.arch.model.MessageProtocol
import dev.bipinnatus.messaging.arch.model.MessageState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CoreDataTest {

    private lateinit var db: ValidationDatabase
    private lateinit var store: MessageStore
    private lateinit var queries: ReadQueries

    @Before
    fun setUp() {
        db = ValidationDatabase.inMemory(RuntimeEnvironment.getApplication())
        store = MessageStore(db)
        queries = ReadQueries(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun plan(sql: String): String {
        val cursor = db.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN $sql")
        val sb = StringBuilder()
        cursor.use { c ->
            val idx = c.getColumnIndex("detail")
            while (c.moveToNext()) {
                if (idx >= 0) sb.append(c.getString(idx)).append('\n')
                else for (i in 0 until c.columnCount) sb.append(c.getString(i)).append(' ')
            }
        }
        return sb.toString().lowercase()
    }

    @Test
    fun data1_conversationKeysetPagination() = runBlocking {
        db.withTransaction {
            repeat(25) { i ->
                db.conversationDao().insert(
                    ConversationEntity(
                        threadId = i.toLong(),
                        title = "Conv $i",
                        snippet = "snippet $i",
                        sortTimestamp = 1_000L + i,
                    ),
                )
            }
        }
        val page1 = queries.conversationsPage(limit = 10)
        val page2 = queries.conversationsPage(
            beforeTimestamp = page1.last().sortTimestamp,
            beforeId = page1.last().id,
            limit = 10,
        )
        val page3 = queries.conversationsPage(
            beforeTimestamp = page2.last().sortTimestamp,
            beforeId = page2.last().id,
            limit = 10,
        )
        assertEquals(10, page1.size)
        assertEquals(10, page2.size)
        assertEquals(5, page3.size)
        assertEquals((1_024L downTo 1_015L).toList(), page1.map { it.sortTimestamp })
        assertEquals((1_014L downTo 1_005L).toList(), page2.map { it.sortTimestamp })
        assertEquals((1_004L downTo 1_000L).toList(), page3.map { it.sortTimestamp })
        val allIds = (page1 + page2 + page3).map { it.id }
        assertEquals(25, allIds.toSet().size)
    }

    @Test
    fun data2_messageWindowBoundsAndParts() = runBlocking {
        val convId = db.withTransaction {
            db.conversationDao().insert(
                ConversationEntity(threadId = 77, title = "win", sortTimestamp = 5_000),
            )
        }
        val base = 1_000L
        val ids = ArrayList<Long>()
        db.withTransaction {
            for (i in 0 until 100) {
                val id = db.messageDao().insertMessage(
                    MessageEntity(
                        conversationId = convId,
                        protocol = 0,
                        status = 100,
                        read = 0,
                        seen = 0,
                        receivedTimestamp = base + i,
                        smsMessageUri = "content://sms/win/$i",
                        sender = "+1",
                        threadId = 77,
                    ),
                )
                db.messageDao().insertPart(PartEntity(messageId = id, text = "body $i"))
                store.insertBigrams(id, "body $i")
                ids.add(id)
            }
        }
        val newest = queries.messageWindowNewest(convId, 20)
        assertEquals(20, newest.size)
        assertEquals(base + 99, newest.first().receivedAt)
        assertEquals(base + 80, newest.last().receivedAt)
        assertEquals("body 99", newest.first().text)

        val older = queries.messageWindowOlder(convId, newest.last().receivedAt, newest.last().id, 20)
        assertEquals(20, older.size)
        assertEquals(base + 79, older.first().receivedAt)
        assertEquals(base + 60, older.last().receivedAt)
        assertTrue(older.map { it.id }.intersect(newest.map { it.id }.toSet()).isEmpty())

        val newer = queries.messageWindowNewer(convId, base + 9, ids[9], 20)
        assertEquals(20, newer.size)
        assertEquals(base + 10, newer.first().receivedAt)
        assertEquals(base + 29, newer.last().receivedAt)

        // drafts are not part of the conversation stream
        db.withTransaction {
            db.messageDao().insertMessage(
                MessageEntity(
                    conversationId = convId,
                    protocol = 0,
                    status = 3,
                    receivedTimestamp = base + 200,
                    smsMessageUri = "content://sms/win/draft",
                ),
            )
        }
        assertEquals(base + 99, queries.messageWindowNewest(convId, 5).first().receivedAt)
    }

    @Test
    fun data3_bigramSearchCjkAndLikeFallback() = runBlocking {
        val c1 = store.ingestIncoming(
            IncomingSms(1, "+1", "您的验证码是 8848", 1_000, 0, "content://sms/1"),
        )
        store.ingestIncoming(IncomingSms(2, "+2", "验证完成", 2_000, 0, "content://sms/2"))
        store.ingestIncoming(IncomingSms(3, "+3", "Hello World", 3_000, 0, "content://sms/3"))
        store.ingestIncoming(IncomingSms(4, "+4", "验证X证码插入", 4_000, 0, "content://sms/4"))

        val hits = queries.search("验证码")
        assertEquals(1, hits.size)
        assertEquals("您的验证码是 8848", hits[0].text)
        assertEquals(c1.conversationId, hits[0].conversationId)

        val single = queries.search("码")
        assertTrue(single.size >= 2)
        assertTrue(single.all { it.text?.contains("码") == true })

        val latin = queries.search("hello")
        assertEquals(1, latin.size)
        assertEquals("Hello World", latin[0].text)
    }

    @Test
    fun data4_singleWritePathAndMetadata() = runBlocking {
        val first = store.ingestIncoming(
            IncomingSms(10, "+111", "first body", 1_000, 0, "content://sms/10"),
        )
        assertTrue(first.inserted)
        val dup = store.ingestIncoming(
            IncomingSms(10, "+111", "first body", 1_000, 0, "content://sms/10"),
        )
        assertFalse(dup.inserted)
        assertEquals(first.messageId, dup.messageId)

        val conv = queries.conversation(first.conversationId)!!
        assertEquals("first body", conv.snippet)
        assertTrue(conv.unread)
        val msg = queries.message(first.messageId)!!
        assertEquals("first body", msg.text)
        assertEquals(MessageState.INCOMING_COMPLETE, msg.state)
        assertFalse(msg.read)

        // intercepted rows are invisible in the message stream and do not advance the snippet
        val blocked = store.ingestIncoming(
            IncomingSms(11, "+222", "spam text", 2_000, 0, "content://sms/11", intercepted = true),
        )
        assertTrue(blocked.inserted)
        assertTrue(queries.messageWindowNewest(blocked.conversationId, 10).isEmpty())

        val second = store.ingestIncoming(
            IncomingSms(10, "+111", "second body", 3_000, 0, "content://sms/12"),
        )
        val updated = queries.conversation(first.conversationId)!!
        assertEquals("second body", updated.snippet)
        assertEquals(3_000L, updated.sortTimestamp)

        store.markConversationRead(first.conversationId)
        val afterRead = queries.conversation(first.conversationId)!!
        assertFalse(afterRead.unread)
        val readMsg = queries.message(second.messageId)!!
        assertTrue(readMsg.read)
        assertTrue(readMsg.seen)

        val outId = store.createOutgoing(
            conversationId = first.conversationId,
            body = "outgoing",
            subId = 0,
            simId = "simA",
            now = 4_000,
            recipient = "+111",
        )
        assertNotNull(outId)
        val out = queries.message(outId!!)!!
        assertEquals(MessageState.OUTGOING_YET_TO_SEND, out.state)
        assertEquals(MessageProtocol.SMS, out.protocol)
        assertEquals(0, out.epoch)
        assertEquals(0, out.budgetUsed)
        assertEquals(4_000L, queries.conversation(first.conversationId)!!.sortTimestamp)

        db.outboxDao().markFailed(outId, 4_100, MessageState.OUTGOING_FAILED.code, "NO_SERVICE")
        val failed = queries.message(outId)!!
        assertEquals(MessageState.OUTGOING_FAILED, failed.state)
        assertEquals("NO_SERVICE", failed.failureReason!!.name)

        assertTrue(store.resend(outId, 4_200))
        val resent = queries.message(outId)!!
        assertEquals(MessageState.OUTGOING_YET_TO_SEND, resent.state)
        assertEquals(1, resent.epoch)
        assertEquals(0, resent.attemptId)
        assertEquals(0, resent.budgetUsed)
        assertNull(resent.failureReason)
        assertFalse(store.resend(outId, 4_300))

        // deleting a provider-synced row cleans empty conversations
        store.deleteByUri("content://sms/10")
        store.deleteByUri("content://sms/12")
        store.deleteMessage(outId)
        assertNull(queries.conversation(first.conversationId))
    }

    @Test
    fun data5_queryPlansUseIndexes() = runBlocking {
        // open the DB so EXPLAIN runs against the created schema
        assertEquals(0, queries.conversationsPage(limit = 1).size)

        val convPlan = plan(
            "SELECT * FROM conversations WHERE archive_status = 0 " +
                "AND (sort_timestamp < 999 OR (sort_timestamp = 999 AND id < 999)) " +
                "ORDER BY sort_timestamp DESC, id DESC LIMIT 20",
        )
        assertTrue("conversation plan: $convPlan", convPlan.contains("using index"))
        assertFalse("conversation plan sorts in memory: $convPlan", convPlan.contains("temp b-tree for order by"))

        val msgPlan = plan(
            "SELECT * FROM messages WHERE conversation_id = 1 AND status <> 3 AND intercepted = 0 " +
                "ORDER BY received_timestamp DESC, id DESC LIMIT 20",
        )
        assertTrue("message window plan: $msgPlan", msgPlan.contains("using index"))
        assertFalse("message window plan sorts in memory: $msgPlan", msgPlan.contains("temp b-tree for order by"))

        val bigramPlan = plan(
            "SELECT message_id FROM message_bigrams WHERE gram IN ('aa', 'bb') " +
                "GROUP BY message_id HAVING COUNT(DISTINCT gram) = 2",
        )
        assertTrue("bigram plan: $bigramPlan", bigramPlan.contains("index"))
    }

    @Test
    fun perf1_seededReadBaseline() = runBlocking {
        // 80 conversations x 10 messages = 800 rows; enough to expose accidental full scans
        val base = 10_000L
        db.withTransaction {
            for (c in 0 until 80) {
                val convId = db.conversationDao().insert(
                    ConversationEntity(
                        threadId = c.toLong(),
                        title = "Perf $c",
                        snippet = "snippet $c",
                        sortTimestamp = base + c * 100,
                    ),
                )
                for (m in 0 until 10) {
                    val text = if (c == 7 && m == 9) "测试验证码 1234" else "message $c-$m"
                    val id = db.messageDao().insertMessage(
                        MessageEntity(
                            conversationId = convId,
                            protocol = 0,
                            status = 100,
                            read = 0,
                            seen = 0,
                            receivedTimestamp = base + c * 100 + m,
                            smsMessageUri = "content://sms/perf/$c/$m",
                            sender = "+1$c",
                            threadId = c.toLong(),
                        ),
                    )
                    db.messageDao().insertPart(PartEntity(messageId = id, text = text))
                    store.insertBigrams(id, text)
                }
            }
        }

        val t0 = System.nanoTime()
        val page = queries.conversationsPage(limit = 20)
        val listMs = (System.nanoTime() - t0) / 1_000_000
        assertEquals(20, page.size)

        val t1 = System.nanoTime()
        val window = queries.messageWindowNewest(page.first().id, 20)
        val windowMs = (System.nanoTime() - t1) / 1_000_000
        assertEquals(10, window.size)

        val t2 = System.nanoTime()
        val hits = queries.search("验证码")
        val searchMs = (System.nanoTime() - t2) / 1_000_000
        assertEquals(1, hits.size)

        println("PERF1 list=${listMs}ms window=${windowMs}ms search=${searchMs}ms")
        assertTrue("list took ${listMs}ms", listMs < 3_000)
        assertTrue("window took ${windowMs}ms", windowMs < 3_000)
        assertTrue("search took ${searchMs}ms", searchMs < 3_000)
    }
}
