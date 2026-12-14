package dev.bipinnatus.messaging.core.analysis

import dev.bipinnatus.messaging.core.domain.MessageAnalysis
import dev.bipinnatus.messaging.core.domain.SpamSource
import dev.bipinnatus.messaging.core.domain.SpamVerdict
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 分析器组合面测试(u9 T1):验证码守卫(码在身永不拦)/ verdict-source 组合 /
 * 失败策略(超时 → unknown;分析体异常 → unknown)。引擎以 lambda 替身驱动,
 * 组合逻辑与真实引擎的接线由 AnalysisModule 的方法引用装配保证。
 */
class SmsContentAnalyzerImplTest {

    private fun analyzer(
        code: (sender: String, body: String) -> String? = { _, _ -> null },
        spam: SpamEvaluation = SpamEvaluation(0, false, 0f),
        modelScore: (String) -> Float? = { null },
        exempt: (String) -> Boolean = { false },
        timeoutMillis: Long = DEFAULT_TEST_TIMEOUT_MILLIS,
    ): SmsContentAnalyzerImpl =
        SmsContentAnalyzerImpl(code, { spam }, modelScore, exempt, timeoutMillis)

    @Test
    fun spamVerdictPassesThroughWithRulesSource() = runTest {
        val result = analyzer(spam = SpamEvaluation(2, true, 1f))
            .analyze("1065710", "双11大促回T退订", 4)
        assertEquals(SpamVerdict.SPAM, result.spamVerdict)
        assertEquals(SpamSource.RULES, result.spamSource)
        assertEquals(1f, result.spamScore, 0.001f)
        assertEquals(null, result.verificationCode)
    }

    @Test
    fun cleanWithNoRulesHasNoneSource() = runTest {
        val result = analyzer().analyze("13800138000", "明天开会", 4)
        assertEquals(SpamVerdict.CLEAN, result.spamVerdict)
        assertEquals(SpamSource.NONE, result.spamSource)
        assertEquals(0f, result.spamScore, 0.001f)
    }

    @Test
    fun verificationCodeGuardsAgainstSpamVerdict() = runTest {
        // 码守卫:规则判 SPAM 但验证码在身 → CLEAN,码与计分保留(观测)。
        val result = analyzer(
            code = { _, _ -> "4321" },
            spam = SpamEvaluation(2, true, 1f),
        ).analyze("10690", "验证码4321,回T退订", 4)
        assertEquals(SpamVerdict.CLEAN, result.spamVerdict)
        assertEquals("4321", result.verificationCode)
        assertEquals(SpamSource.RULES, result.spamSource)
        assertEquals(1f, result.spamScore, 0.001f)
    }

    @Test
    fun timeoutYieldsUnknown() = runTest {
        // timeoutMillis = 0:预算为零,块不可执行 → unknown(超时路径裁判)。
        val result = analyzer(timeoutMillis = 0).analyze("10086", "验证码9988", 4)
        assertEquals(MessageAnalysis.unknown(), result)
    }

    @Test
    fun analysisExceptionYieldsUnknown() = runTest {
        val result = analyzer(
            code = { _, _ -> throw IllegalStateException("rules engine exploded") },
        ).analyze("10086", "验证码9988", 4)
        assertEquals(MessageAnalysis.unknown(), result)
    }

    // ---- u11:模型晋升缝(规则 CLEAN 时模分 ≥ 阈值晋升 SPAM,source=MODEL)------

    @Test
    fun modelScorePromotesCleanToSpam() = runTest {
        val result = analyzer(
            spam = SpamEvaluation(0, false, 0f),
            modelScore = { 0.95f },
        ).analyze("10086", "规则漏网的垃圾正文", 4)
        assertEquals(SpamVerdict.SPAM, result.spamVerdict)
        assertEquals(SpamSource.MODEL, result.spamSource)
        assertEquals(0.95f, result.spamScore, 0.001f)
    }

    @Test
    fun modelScoreBelowThreshold_doesNotPromote() = runTest {
        val result = analyzer(
            modelScore = { 0.5f },
        ).analyze("10086", "普通消息", 4)
        assertEquals(SpamVerdict.CLEAN, result.spamVerdict)
    }

    @Test
    fun modelScoreNull_doesNotPromote() = runTest {
        val result = analyzer(modelScore = { null }).analyze("10086", "普通消息", 4)
        assertEquals(SpamVerdict.CLEAN, result.spamVerdict)
    }

    @Test
    fun rulesSpam_takesPrecedenceOverModel_sourceStaysRules() = runTest {
        // 规则 SPAM 时模型不改变 source(RULES 是显式判定,模型分并进 score)。
        val result = analyzer(
            spam = SpamEvaluation(2, true, 1f),
            modelScore = { 0.5f },
        ).analyze("10086", "回T退订", 4)
        assertEquals(SpamVerdict.SPAM, result.spamVerdict)
        assertEquals(SpamSource.RULES, result.spamSource)
        assertEquals(1f, result.spamScore, 0.001f)
    }

    @Test
    fun unknownVerdict_notPromotedByModel() = runTest {
        // UNKNOWN = 分析失败(超时/异常),失败安全语义不允许模型晋升。
        val result = analyzer(timeoutMillis = 0).analyze("10086", "任何正文", 4)
        assertEquals(MessageAnalysis.unknown(), result)
    }

    // ---- u14:负规则强豁免(命中豁免词一票否决;仅次于码守卫)-----------------

    @Test
    fun exemptOverridesRulesSpam() = runTest {
        // 豁免命中:规则 SPAM 被压回 CLEAN;计分保留观测,source 仍 RULES(命中事实)。
        val result = analyzer(
            spam = SpamEvaluation(2, true, 1f),
            exempt = { true },
        ).analyze("10690", "银行回T退订通知", 4)
        assertEquals(SpamVerdict.CLEAN, result.spamVerdict)
        assertEquals(SpamSource.RULES, result.spamSource)
        assertEquals(1f, result.spamScore, 0.001f)
    }

    @Test
    fun exemptBlocksModelPromotion() = runTest {
        // 豁免同时挡模型晋升(强豁免 = 用户意志,规则/模型双双不得拦)。
        val result = analyzer(
            spam = SpamEvaluation(0, false, 0f),
            modelScore = { 0.99f },
            exempt = { true },
        ).analyze("10086", "含豁免词的正文", 4)
        assertEquals(SpamVerdict.CLEAN, result.spamVerdict)
    }

    @Test
    fun codeGuardStillWinsWithExempt() = runTest {
        // 码守卫与豁免同命中:仍 CLEAN 且验证码保留(守卫优先,豁免不吞码)。
        val result = analyzer(
            code = { _, _ -> "4321" },
            spam = SpamEvaluation(2, true, 1f),
            exempt = { true },
        ).analyze("10690", "验证码4321回T退订", 4)
        assertEquals(SpamVerdict.CLEAN, result.spamVerdict)
        assertEquals("4321", result.verificationCode)
    }

    @Test
    fun exemptMissFallsThroughToRules() = runTest {
        val result = analyzer(
            spam = SpamEvaluation(2, true, 1f),
            exempt = { false },
        ).analyze("10690", "回T退订", 4)
        assertEquals(SpamVerdict.SPAM, result.spamVerdict)
    }

    private companion object {
        const val DEFAULT_TEST_TIMEOUT_MILLIS = 1000L
    }
}
