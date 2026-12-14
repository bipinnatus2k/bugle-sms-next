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

    // ---- u10:自定义规则合并计分(关键词/正则/强弱档;与内置同阈值)-------------

    private fun customEngine(vararg rules: dev.bipinnatus.messaging.core.domain.CustomSpamRule) =
        SpamRulesEngine(customSpamRules = { rules.toList() })

    @Test
    fun customKeywordWeakRule_needsPairToBlock() {
        // 自定义弱规则单发不拦,叠加内置弱词即达阈值(同管线同阈值)。
        val evaluation = customEngine(
            dev.bipinnatus.messaging.core.domain.CustomSpamRule(
                id = 1,
                pattern = "放大镜",
                isRegex = false,
                weight = 1,
            ),
        ).evaluate("放大镜热卖,优惠券立减")
        assertTrue(evaluation.isSpam)
        assertTrue(evaluation.hits.contains("自定义:放大镜×1"))
    }

    @Test
    fun customRegexStrongRule_blocksAlone() {
        val evaluation = customEngine(
            dev.bipinnatus.messaging.core.domain.CustomSpamRule(
                id = 1,
                pattern = "加微信\\w{4,}",
                isRegex = true,
                weight = 2,
            ),
        ).evaluate("老朋友,加微信abcd1234详聊")
        assertTrue(evaluation.isSpam)
        assertTrue(evaluation.hits.contains("自定义:加微信\\w{4,}×2"))
    }

    @Test
    fun customInvalidRegex_skippedGracefully() {
        val evaluation = customEngine(
            dev.bipinnatus.messaging.core.domain.CustomSpamRule(
                id = 1,
                pattern = "[坏正则",
                isRegex = true,
                weight = 2,
            ),
        ).evaluate("正常消息内容")
        assertFalse(evaluation.isSpam)
        assertEquals(0, evaluation.points)
    }

    @Test
    fun customRulesMisses_builtinScoringUnaffected() {
        val evaluation = customEngine(
            dev.bipinnatus.messaging.core.domain.CustomSpamRule(
                id = 1,
                pattern = "不出现",
                isRegex = false,
                weight = 2,
            ),
        ).evaluate("妈,今晚我回家吃饭,不用等我")
        assertFalse(evaluation.isSpam)
        assertEquals(0, evaluation.points)
    }

    // ---- u14:负规则豁免谓词(强豁免独立面;不进计分)-------------------------

    private fun exemptEngine(vararg rules: dev.bipinnatus.messaging.core.domain.CustomExemptRule) =
        SpamRulesEngine(customExemptRules = { rules.toList() })

    @Test
    fun exemptKeywordHit_returnsTrue() {
        val engine = exemptEngine(
            dev.bipinnatus.messaging.core.domain.CustomExemptRule(id = 1, pattern = "还款提醒"),
        )
        assertTrue(engine.exemptHits("您的还款提醒:本期账单全额"))
        assertFalse(engine.exemptHits("双11回T退订"))
    }

    @Test
    fun exemptRegexHit_returnsTrue_badRegexSkipped() {
        val engine = exemptEngine(
            dev.bipinnatus.messaging.core.domain.CustomExemptRule(id = 1, pattern = "尾号\\d{4}", isRegex = true),
            dev.bipinnatus.messaging.core.domain.CustomExemptRule(id = 2, pattern = "[坏", isRegex = true),
        )
        assertTrue(engine.exemptHits("工行尾号1234"))
        assertFalse(engine.exemptHits("正常正文"))
    }

    @Test
    fun exemptEmptyTable_neverHits() {
        assertFalse(SpamRulesEngine().exemptHits("回T退订"))
    }
}
