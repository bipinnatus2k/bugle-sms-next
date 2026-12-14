package dev.bipinnatus.messaging.core.analysis

import dev.bipinnatus.messaging.core.domain.MessageTag
import dev.bipinnatus.messaging.core.domain.MessageTagsJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T5 异步打标分类器(u15):FBS 14 类原样,词面计分取最高类;
 * 无命中 = null(失败安全 = tags 空,不臆造类别)。
 */
class MessageTagClassifierTest {

    private val classifier = MessageTagClassifier()

    @Test
    fun loanAd_classifiesAsLoan() {
        val tags = classifier.classify("急需用钱当天放款,无抵押信用贷款,点击详情")!!
        assertTrue(tags.contains(MessageTag.AD_LOAN))
    }

    @Test
    fun gambling_classifiesAsGambling() {
        val tags = classifier.classify("澳门威尼斯人百家乐在线,幸运飞艇开奖结果")!!
        assertEquals(MessageTag.IL_GAMBLING, tags.firstOrNull())
    }

    @Test
    fun bankPhishing_classifiesAsPhishingBank() {
        val tags = classifier.classify("【建设银行】尾号1234账户异常,请登录官网验证")!!
        assertEquals(MessageTag.FR_PHISHING_BANK, tags.firstOrNull())
    }

    @Test
    fun retailPromo_classifiesAsRetail() {
        val tags = classifier.classify("双11全场五折促销,优惠券满减,回T退订")!!
        assertEquals(MessageTag.AD_RETAIL, tags.firstOrNull())
    }

    @Test
    fun cleanFamilyMessage_hasNoTags() {
        assertNull(classifier.classify("妈,今晚我回家吃饭,不用等我"))
    }

    @Test
    fun verificationMessage_hasNoTags() {
        assertNull(classifier.classify("【银行】您的验证码123456,请勿告知他人"))
    }

    @Test
    fun blankBody_hasNoTags() {
        assertNull(classifier.classify(""))
        assertNull(classifier.classify("   "))
    }

    // ---- rev.1:其余 10 类样句 + 并列序 + JSON 容错 -----------------------------

    @Test
    fun remainingCategories_classify() {
        val cases = listOf(
            "宽带续费流量包资费调整,5G套餐月包" to MessageTag.AD_NETWORK_SERVICE,
            "点击链接免费领取,立即下载" to MessageTag.AD_OTHER,
            "新楼盘开盘特价房,认筹首付" to MessageTag.AD_REAL_ESTATE,
            "信用卡提额分期理财推荐" to MessageTag.FR_FINANCIAL,
            "恭喜您幸运用户中奖兑奖" to MessageTag.FR_OTHER,
            "账号异常密码过期,请更新信息" to MessageTag.FR_PHISHING_OTHER,
            "同城约会特殊服务上门" to MessageTag.IL_ESCORT_SERVICE,
            "代开发票办证刻章" to MessageTag.IL_FAKE_ID_AND_INVOICE,
            "揭露内幕集会声讨" to MessageTag.IL_POLITICAL_PROPAGANDA,
            "兼职刷单高薪返现" to MessageTag.OTHER,
        )
        for ((body, expected) in cases) {
            assertEquals(body, expected, classifier.classify(body)?.firstOrNull())
        }
    }

    @Test
    fun tieBreak_followsEnumOrder() {
        // 各一命中并列:枚举序在前者胜(AD_LOAN 在 AD_RETAIL 之前)。
        val tags = classifier.classify("放款优惠券")!!
        assertEquals(MessageTag.AD_LOAN, tags.firstOrNull())
    }

    @Test
    fun tagsJson_roundTripAndTolerance() {
        assertEquals(listOf(MessageTag.AD_LOAN), MessageTagsJson.decode("[\"AD_LOAN\"]"))
        assertEquals(emptyList<MessageTag>(), MessageTagsJson.decode(null))
        assertEquals(emptyList<MessageTag>(), MessageTagsJson.decode(""))
        assertEquals(emptyList<MessageTag>(), MessageTagsJson.decode("not json"))
        assertEquals(listOf(MessageTag.AD_LOAN), MessageTagsJson.decode("[\"AD_LOAN\",\"UNKNOWN_X\"]"))
        assertNull(MessageTagsJson.encode(emptyList()))
    }
}
