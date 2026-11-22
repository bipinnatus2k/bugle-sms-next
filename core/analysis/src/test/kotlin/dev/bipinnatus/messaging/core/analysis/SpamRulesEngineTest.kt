package dev.bipinnatus.messaging.core.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 垃圾规则包表驱动测试(u9 T1):强弱分档(强信号单发即拦 / 弱信号双发才拦)、
 * 阈值边缘、正常消息与验证码短信零计分。期望值全部显式。
 */
class SpamRulesEngineTest {

    private val engine = SpamRulesEngine()

    @Test
    fun marketingUnsubscribeTailIsSpam() {
        // 回T退订(强信号,权重 2)单发即拦。
        val evaluation = engine.evaluate("双11狂欢全场好物五折起,回T退订")
        assertTrue(evaluation.isSpam)
        assertEquals(2, evaluation.points)
        assertEquals(1f, evaluation.normalizedScore, 0.001f)
    }

    @Test
    fun twoWeakHitsReachThreshold() {
        // 优惠券 + 满减(两条弱信号)= 2 分 → 拦。
        val evaluation = engine.evaluate("您的专属优惠券已到账,满减叠加更划算")
        assertTrue(evaluation.isSpam)
        assertEquals(2, evaluation.points)
    }

    @Test
    fun singleWeakHitStaysClean() {
        // 单条弱信号(常见于正常通知)不拦;计分与 0.5 归一保留观测。
        val evaluation = engine.evaluate("您有一张优惠券即将过期")
        assertFalse(evaluation.isSpam)
        assertEquals(1, evaluation.points)
        assertEquals(0.5f, evaluation.normalizedScore, 0.001f)
    }

    @Test
    fun invoicePitchIsSpam() {
        // 代开(强)+ 税点 + 发票 = 4 分,归一封顶 1f。
        val evaluation = engine.evaluate("代开发票,税点低,可验真伪")
        assertTrue(evaluation.isSpam)
        assertEquals(4, evaluation.points)
        assertEquals(1f, evaluation.normalizedScore, 0.001f)
    }

    @Test
    fun familyMessageScoresZero() {
        val evaluation = engine.evaluate("妈,今晚我回家吃饭,不用等我")
        assertFalse(evaluation.isSpam)
        assertEquals(0, evaluation.points)
        assertEquals(0f, evaluation.normalizedScore, 0.001f)
    }

    @Test
    fun verificationCodeMessageScoresZero() {
        val evaluation = engine.evaluate("【银行】您的验证码123456,请勿告知他人")
        assertFalse(evaluation.isSpam)
        assertEquals(0, evaluation.points)
    }

    @Test
    fun hitsListCarriesPhraseAndWeight() {
        // u9 补充交付:命中明细(词条×权重,词表序)——D1 分析预览/补词回路的依据。
        val evaluation = engine.evaluate("代开发票,税点低")
        assertEquals(listOf("代开×2", "税点×1", "发票×1"), evaluation.hits)
    }

    @Test
    fun blindExpandedDictionaryCatchesLoanSharkingSpam() {
        // 盲扩词条(真机反馈:常见垃圾形态缺必命中词)——放款黑话强词(秒批/黑户)叠加拦截。
        val evaluation = engine.evaluate("【急速放贷】黑户秒批,当天放款,详情回1")
        assertTrue(evaluation.isSpam)
        assertTrue(evaluation.hits.any { it.startsWith("秒批") || it.startsWith("黑户") })
    }

    @Test
    fun blindExpandedDictionaryCatchesGamblingSpam() {
        // 博彩变体强词单发即拦。
        val evaluation = engine.evaluate("【澳门威尼斯人】百家乐在线,幸运飞艇开奖")
        assertTrue(evaluation.isSpam)
        assertTrue(evaluation.hits.contains("百家乐×2"))
    }
}
