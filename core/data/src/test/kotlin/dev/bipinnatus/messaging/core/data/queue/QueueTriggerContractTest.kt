package dev.bipinnatus.messaging.core.data.queue

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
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
 * S16/D4:无线电恢复扳机的扫描面只含可续发行(4/7)。
 *
 * `pendingSubIds` 服务启动统一 drain(4-7 + 102-105),不能直接拿来给
 * `pokeRecoverable`；后者只该唤醒发送车道里还能再试的行，FAILED/下载退避行不复活。
 * `pokeRecoverable` 走进程内 channel(不触发 WM trigger)，外部只能观察 drain 效果；
 * 因此这里在 DAO 公开面上锁定扫描口径，`SendQueueEngine` 的接线由同一查询保证。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QueueTriggerContractTest {

    private lateinit var fixture: QueueEngineFixture

    @Before
    fun setUp() {
        fixture = QueueEngineFixture(RuntimeEnvironment.getApplication() as Context)
    }

    @After
    fun tearDown() {
        fixture.close()
    }

    @Test
    fun recoverableSubIds_onlyQueuedSendStates() = runTest {
        fixture.seedSms(subId = 1, status = 4) // YET_TO_SEND
        fixture.seedSms(subId = 2, status = 8) // FAILED：不复活
        fixture.seedSms(subId = 3, status = 102) // 下载待重试：不属发送恢复面
        fixture.seedSms(subId = 4, status = 7) // AWAITING_RETRY
        fixture.seedSms(subId = 5, status = 5) // SENDING 残骸（等 heal，不由恢复扳机复活）

        assertEquals(
            "恢复扳机只扫 4/7",
            setOf(1, 4),
            fixture.db.queueDao().recoverableSubIds().toSet(),
        )
        assertEquals(
            "启动统一 drain 仍保持 4-7 + 102-105 的既有口径",
            setOf(1, 3, 4, 5),
            fixture.db.queueDao().pendingSubIds().toSet(),
        )
    }

    @Test
    fun recoverableSubIds_multipleRowsSameSub_areDistinct() = runTest {
        fixture.seedSms(subId = 1, status = 4)
        fixture.seedSms(subId = 1, status = 7)

        assertEquals(listOf(1), fixture.db.queueDao().recoverableSubIds())
    }

    @Test
    fun pokeRecoverable_doesNotWakeDownloadOnlySub() = runTest {
        // 只有 102 的订阅：旧实现用 pendingSubIds 会 poke 它，drain 空转一轮后
        // refreshNotification 发 show:1；新实现 recoverableSubIds 为空 → 无任何事件。
        fixture.seedDownload(subId = 3, status = 102)
        val engine = fixture.newEngine(this, subscriptions = setOf(3))

        engine.pokeRecoverable()

        withContext(Dispatchers.Default) { delay(300) }
        assertTrue(
            "下载退避行不得被无线电恢复扳机唤醒发送车道",
            fixture.notifier.events.isEmpty(),
        )
    }
}
