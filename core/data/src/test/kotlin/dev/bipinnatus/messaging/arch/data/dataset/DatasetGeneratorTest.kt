package dev.bipinnatus.messaging.arch.data.dataset

import dev.bipinnatus.messaging.arch.data.db.ValidationDatabase
import dev.bipinnatus.messaging.arch.data.store.MessageStore
import dev.bipinnatus.messaging.arch.data.store.ReadQueries
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DatasetGeneratorTest {

    private val db = ValidationDatabase.inMemory(RuntimeEnvironment.getApplication())
    private val store = MessageStore(db)
    private val queries = ReadQueries(db)
    private val now = 1_700_000_000_000L
    private val generator = DatasetGenerator(db, store, now)

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun rowCount(table: String): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { c ->
            c.moveToFirst()
            c.getInt(0)
        }

    private fun expectedMessages(preset: DatasetPreset): Int {
        var total = 0
        for (c in 0 until preset.conversations) {
            total += preset.messagesPerConversation + (if (c % 7 == 0) 5 else 0)
        }
        return total
    }

    @Test
    fun smallPresetHasRealisticShape() = runBlocking {
        val stats = generator.generate(DatasetPreset.SMALL, seed = 42)
        val expected = expectedMessages(DatasetPreset.SMALL)
        assertEquals(20, stats.conversations)
        assertEquals(expected, stats.messages)
        assertEquals(expected, rowCount("messages"))
        assertEquals(20, rowCount("conversations"))
        assertTrue("expected unread rows", stats.unread > 0)
        assertTrue("expected failed rows", stats.failed > 0)
        assertTrue("expected MMS placeholders", stats.mms > 0)
        assertTrue("expected spam intercepted rows", rowCount("messages") > 0)

        // Keyset pagination covers every conversation once.
        val page1 = queries.conversationsPage(limit = 10)
        assertEquals(10, page1.size)
        val last = page1.last()
        val page2 = queries.conversationsPage(
            beforeTimestamp = last.sortTimestamp,
            beforeId = last.id,
            limit = 10,
        )
        assertEquals(10, page2.size)
        assertTrue((page1.map { it.id } + page2.map { it.id }).toSet().size == 20)

        // Bigram search hits generated Chinese content.
        val hits = queries.search("验证码", limit = 200)
        assertTrue("search should hit OTP templates", hits.isNotEmpty())
        assertTrue(hits.all { it.text?.contains("验证码") == true })
        val singleChar = queries.search("会", limit = 200)
        assertTrue("single-char LIKE fallback should work", singleChar.isNotEmpty())
    }

    @Test
    fun sameSeedIsDeterministic() = runBlocking {
        val first = generator.generate(DatasetPreset.SMALL, seed = 7)
        val conversationsFirst = queries.conversationsPage(limit = 100).map { it.title to it.snippet }
        val hitsFirst = queries.search("验证码", limit = 500).map { it.text }

        val second = generator.generate(DatasetPreset.SMALL, seed = 7)
        val conversationsSecond = queries.conversationsPage(limit = 100).map { it.title to it.snippet }
        val hitsSecond = queries.search("验证码", limit = 500).map { it.text }

        assertEquals(first.messages, second.messages)
        assertEquals(first.unread, second.unread)
        assertEquals(first.failed, second.failed)
        assertEquals(first.mms, second.mms)
        assertEquals(conversationsFirst, conversationsSecond)
        assertEquals(hitsFirst, hitsSecond)
    }

    @Test
    fun realisticAndLargePresetsGenerateExpectedCounts() = runBlocking {
        val realistic = generator.generate(DatasetPreset.REALISTIC, seed = 42)
        assertEquals(200, realistic.conversations)
        assertEquals(expectedMessages(DatasetPreset.REALISTIC), realistic.messages)
        assertEquals(realistic.messages, rowCount("messages"))
        assertEquals(200, rowCount("conversations"))

        val large = generator.generate(DatasetPreset.LARGE, seed = 42)
        assertEquals(500, large.conversations)
        assertEquals(expectedMessages(DatasetPreset.LARGE), large.messages)
        assertEquals(large.messages, rowCount("messages"))
        assertEquals(500, rowCount("conversations"))
    }
}
