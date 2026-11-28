package dev.bipinnatus.messaging.core.analysis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 验证码提取器表驱动测试(u9 T1):中文码式 / 守卫负例(金额/尾号/年份)/ 英文码式 /
 * 多候选取优(SmsCodeHelper 打分规则的移植裁判)。期望值全部显式;年份判定注入
 * currentYear 锚定(默认构造走真时钟的用例均不依赖当年取值)。
 */
class VerificationCodeExtractorTest {

    private val extractor = VerificationCodeExtractor()

    @Test
    fun chineseCodeAfterKeyword() {
        assertEquals(
            "1234",
            extractor.extract("【支付宝】你的校验码1234,请勿泄露"),
        )
    }

    @Test
    fun amountPrefixGuarded() {
        // "金额为5000" 的 5000 被数字分支 lookbehind 挡掉;候选只剩 8765。
        assertEquals(
            "8765",
            extractor.extract("您支付金额为5000.00元,验证码是8765"),
        )
    }

    @Test
    fun cardTailGuarded() {
        // "尾号4488" 被守卫挡掉;候选只剩 6620。
        assertEquals(
            "6620",
            extractor.extract("您的银行卡尾号4488消费提醒,验证码6620"),
        )
    }

    @Test
    fun yearSuffixGuarded() {
        // "2026年" 被后守卫挡掉;候选只剩 3344。
        assertEquals(
            "3344",
            extractor.extract("2026年度对账单已生成,验证码3344"),
        )
    }

    @Test
    fun englishCodeAfterPhrase() {
        assertEquals(
            "AB12CD",
            extractor.extract("Your verification code is AB12CD"),
        )
    }

    @Test
    fun carrierGPrefixedCode() {
        // 数字分支的 (G-)? 前缀组:运营商动态码形态整串提取(上游同行为)。
        assertEquals(
            "G-8812",
            extractor.extract("您的动态码为G-8812,十分钟内有效"),
        )
    }

    @Test
    fun multiCandidatePrefersCodeWordPrefix() {
        // 两候选:6688(前缀 口令,+2)/1357(前缀 验证码为,触发 +1 + 码类 +2 +
        // 非年份 +1)→ 取 1357;打分裁判用例。
        assertEquals(
            "1357",
            extractor.extract("口令6688,验证码为1357,请勿泄露"),
        )
    }

    @Test
    fun yearWindowScoringAnchored() {
        // 注入 currentYear=2026:2026 是数字候选但落在年份窗口内(不加"非年份"分,
        // 前缀 验证码 +2 = 2 分),4455 拿满 3 分(码类 +2 + 非年份 +1)→ 取 4455。
        val anchored = VerificationCodeExtractor(currentYear = { 2026 })
        assertEquals(
            "4455",
            anchored.extract("验证码2026与动态码4455均有效"),
        )
    }

    @Test
    fun noKeywordGateReturnsNull() {
        assertNull(extractor.extract("明天下午三点在公司会议室开会"))
    }

    @Test
    fun barePasswordWordNoKeywordCombo() {
        // "密码" 是码类词,但缺验证类词前缀 → 关键词门不中(上游组合式语义)。
        assertNull(extractor.extract("您的密码已修改,请注意保管"))
    }

    // ---- u10:自定义规则先试(规则优先于内置管线;正则编译失败跳过)-------------

    private fun codeRule(
        keyword: String,
        regex: String,
        sender: String? = null,
    ) = dev.bipinnatus.messaging.core.domain.CustomCodeRule(
        id = 1,
        keyword = keyword,
        candidateRegex = regex,
        senderPattern = sender,
    )

    @Test
    fun customRuleTriedFirst_withoutSenderLimitation() {
        val custom = VerificationCodeExtractor(
            customRules = { listOf(codeRule(keyword = "动态口令", regex = "\\d{6}")) },
        )
        // 内置关键词门不中(「动态口令」不在内置词表),自定义规则直接提取。
        assertEquals("654321", custom.extract("您的动态口令为654321"))
    }

    @Test
    fun customRuleSenderLimitation_matchesAndMismatches() {
        val custom = VerificationCodeExtractor(
            customRules = {
                listOf(codeRule(keyword = "验证码", regex = "\\d{4}", sender = "10086"))
            },
        )
        // 发件人限定命中:自定义正则生效。
        assertEquals("1234", custom.extract("验证码1234", sender = "10086"))
        // 发件人不匹配:自定义规则跳过,内置管线接管(有内置命中)。
        assertEquals("9999", custom.extract("验证码9999", sender = "10010"))
    }

    @Test
    fun customRuleRegexCompileFailure_skipsGracefully() {
        val custom = VerificationCodeExtractor(
            customRules = { listOf(codeRule(keyword = "验证码", regex = "[非法正则")) },
        )
        // 无效正则按「规则无效」跳过,内置管线照常工作。
        assertEquals(
            "5678",
            custom.extract("您的验证码5678"),
        )
    }

    @Test
    fun customRuleMisses_fallsBackToBuiltin() {
        val custom = VerificationCodeExtractor(
            customRules = { listOf(codeRule(keyword = "不出现的关键词", regex = "\\d{4}")) },
        )
        // 关键词门不中 → 内置管线接管(正常提取,含 G- 前缀形态)。
        assertEquals("G-8812", custom.extract("您的动态码为G-8812,十分钟内有效"))
    }
}
