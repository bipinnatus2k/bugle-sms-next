package dev.bipinnatus.messaging.feature.conversation.port.sms

import android.util.Patterns

/**
 * 移植兼容:上游 `MmsSmsUtils` 中 UI 侧实际使用的 `isPhoneNumber`。
 *
 * 实现与上游一致:`Patterns.PHONE` 全串匹配,或星号开头的短号(`*20` 之类)。
 */
internal object MmsSmsUtils {
    private val STAR_NUMBER = Regex("\\*[0-9]+")

    fun isPhoneNumber(number: String?): Boolean {
        if (number.isNullOrEmpty()) {
            return false
        }

        return Patterns.PHONE.matcher(number).matches() || STAR_NUMBER.matches(number)
    }
}
