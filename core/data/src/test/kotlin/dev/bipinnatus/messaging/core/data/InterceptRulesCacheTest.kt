package dev.bipinnatus.messaging.core.data

import dev.bipinnatus.messaging.core.data.entity.InterceptExemptRuleEntity
import dev.bipinnatus.messaging.core.data.entity.InterceptSenderRuleEntity
import dev.bipinnatus.messaging.core.domain.InterceptRulesSource
import dev.bipinnatus.messaging.core.domain.SenderVerdict
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Locale

/**
 * u10 后置收尾:[InterceptRulesCache] 读面归一化匹配(写路径落 E164,接收链
 * 原始串格式变体也能命中)+ 跨形态白优先。三流 collector 异步,用轮询等待。
 */
class InterceptRulesCacheTest {

    private lateinit var previousLocale: Locale

    @Before
    fun setUp() {
        previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.CHINA)
    }

    @After
    fun tearDown() {
        Locale.setDefault(previousLocale)
    }

    @Test
    fun senderVerdict_matchesRuleAcrossFormatVariants() {
        val dao = RecordingInterceptRuleDao()
        dao.senders.value = listOf(
            InterceptSenderRuleEntity(id = 1, destination = "+8613800138000", allow = false),
        )
        val cache = InterceptRulesCache(dao)

        awaitVerdict(cache, "13800138000", SenderVerdict.DENY)

        assertEquals(SenderVerdict.DENY, cache.senderVerdict("+86 138-0013-8000"))
        assertEquals(SenderVerdict.NEUTRAL, cache.senderVerdict("13900139000"))
    }

    @Test
    fun senderVerdict_allowWinsAcrossStoredVariants() {
        // u10 前落库的原始串(allow)+ 收尾后写入的归一化串(deny):跨形态重复,
        // 合并处白优先(票面 §0.3)。
        val dao = RecordingInterceptRuleDao()
        dao.senders.value = listOf(
            InterceptSenderRuleEntity(id = 1, destination = "13800138000", allow = true),
            InterceptSenderRuleEntity(id = 2, destination = "+8613800138000", allow = false),
        )
        val cache = InterceptRulesCache(dao)

        awaitVerdict(cache, "+8613800138000", SenderVerdict.ALLOW)

        assertEquals(SenderVerdict.ALLOW, cache.senderVerdict("13800138000"))
    }

    @Test
    fun exemptRules_collectedIntoSnapshot() {
        // u14:豁免第四流进快照(独立协程,不饿死名单流——两流同表验证)。
        val dao = RecordingInterceptRuleDao()
        dao.exempts.value = listOf(
            InterceptExemptRuleEntity(id = 1, pattern = "还款提醒", isRegex = false),
        )
        dao.senders.value = listOf(
            InterceptSenderRuleEntity(id = 1, destination = "+8613800138000", allow = false),
        )
        val cache = InterceptRulesCache(dao)

        runBlocking {
            withTimeout(5_000) {
                while (cache.exemptRules().isEmpty() || cache.senderVerdict("13800138000") != SenderVerdict.DENY) {
                    delay(10)
                }
            }
        }
        assertEquals("还款提醒", cache.exemptRules().single().pattern)
    }

    private fun awaitVerdict(
        source: InterceptRulesSource,
        destination: String,
        expected: SenderVerdict,
    ) = runBlocking {
        withTimeout(5_000) {
            while (source.senderVerdict(destination) != expected) delay(10)
        }
    }
}
