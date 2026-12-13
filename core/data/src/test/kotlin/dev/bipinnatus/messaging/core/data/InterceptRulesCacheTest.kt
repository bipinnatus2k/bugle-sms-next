package dev.bipinnatus.messaging.core.data

import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import dev.bipinnatus.messaging.core.data.entity.InterceptCodeRuleEntity
import dev.bipinnatus.messaging.core.data.entity.InterceptSenderRuleEntity
import dev.bipinnatus.messaging.core.data.entity.InterceptSpamRuleEntity
import dev.bipinnatus.messaging.core.domain.InterceptRulesSource
import dev.bipinnatus.messaging.core.domain.SenderVerdict
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * u10 后置收尾:[InterceptRulesCache] 读面归一化匹配(写路径落 E164,接收链
 * 原始串格式变体也能命中)+ 跨形态白优先。三流 collector 异步,用轮询等待。
 * 总开关用例需要真实 DataStore(文件),故整类跑 Robolectric(sdk=[34] 仓内惯例,
 * 旧两条归一化用例在 Robolectric 下行为不变)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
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

    private fun awaitVerdict(
        source: InterceptRulesSource,
        destination: String,
        expected: SenderVerdict,
    ) = runBlocking {
        withTimeout(5_000) {
            while (source.senderVerdict(destination) != expected) delay(10)
        }
    }

    // ---- 两域总开关(u10 收尾):关 intercepted 域时名单+垃圾规则不进快照 ----

    private fun masterDataStore() = MessagingDataStore.createNamed(
        org.robolectric.RuntimeEnvironment.getApplication(),
        "intercept_cache_test_${System.nanoTime()}",
    )

    private fun awaitCodeRules(source: InterceptRulesSource) = runBlocking {
        withTimeout(5_000) { while (source.codeRules().isEmpty()) delay(10) }
    }

    private fun awaitSpamRules(source: InterceptRulesSource) = runBlocking {
        withTimeout(5_000) { while (source.spamRules().isEmpty()) delay(10) }
    }

    private fun awaitUntil(timeoutMs: Long = 5_000, condition: () -> Boolean) = runBlocking {
        withTimeout(timeoutMs) { while (!condition()) delay(10) }
    }

    @Test
    fun interceptMasterOff_clearsSpamRulesAndSenderList_codeRulesUntouched() {
        val dao = RecordingInterceptRuleDao()
        dao.codeRulesFlow.value = listOf(
            InterceptCodeRuleEntity(id = 1, keyword = "验证码", candidateRegex = "\\d{6}"),
        )
        dao.spamRulesFlow.value = listOf(
            InterceptSpamRuleEntity(id = 1, pattern = "中奖", isRegex = false, weight = 2),
        )
        dao.senders.value = listOf(
            InterceptSenderRuleEntity(id = 1, destination = "+8613800138000", allow = false),
        )
        val dataStore = masterDataStore()
        val cache = InterceptRulesCache(dao, dataStore)

        // 开(缺键默认开):三面齐。
        awaitCodeRules(cache)
        awaitSpamRules(cache)
        awaitVerdict(cache, "13800138000", SenderVerdict.DENY)
        assertEquals(1, cache.codeRules().size)
        assertEquals(1, cache.spamRules().size)

        runBlocking { dataStore.setInterceptRulesEnabled(false) }

        // 拦截域清空(名单恒 NEUTRAL),验证码域不受影响。
        awaitUntil { cache.spamRules().isEmpty() && cache.senderVerdict("13800138000") == SenderVerdict.NEUTRAL }
        assertEquals(1, cache.codeRules().size)

        runBlocking { dataStore.setInterceptRulesEnabled(true) }
        awaitSpamRules(cache)
        awaitVerdict(cache, "13800138000", SenderVerdict.DENY)
    }

    @Test
    fun codeMasterOff_clearsCodeRules_spamSideUntouched() {
        val dao = RecordingInterceptRuleDao()
        dao.codeRulesFlow.value = listOf(
            InterceptCodeRuleEntity(id = 1, keyword = "验证码", candidateRegex = "\\d{6}"),
        )
        dao.spamRulesFlow.value = listOf(
            InterceptSpamRuleEntity(id = 1, pattern = "中奖", isRegex = false, weight = 2),
        )
        dao.senders.value = listOf(
            InterceptSenderRuleEntity(id = 1, destination = "+8613800138000", allow = true),
        )
        val dataStore = masterDataStore()
        val cache = InterceptRulesCache(dao, dataStore)

        awaitCodeRules(cache)
        awaitSpamRules(cache)
        awaitVerdict(cache, "13800138000", SenderVerdict.ALLOW)

        runBlocking { dataStore.setCodeRulesEnabled(false) }

        awaitUntil { cache.codeRules().isEmpty() }
        assertEquals(1, cache.spamRules().size)
        assertEquals(SenderVerdict.ALLOW, cache.senderVerdict("13800138000"))
    }
}
