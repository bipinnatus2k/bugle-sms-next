package dev.bipinnatus.messaging.feature.conversation.port.util

import android.content.Context
import android.content.res.Resources
import android.view.accessibility.AccessibilityManager
import dev.bipinnatus.messaging.feature.conversation.R

/**
 * 移植兼容:上游 `AccessibilityUtil` 中页面实际使用的两个静态方法。
 */
internal object AccessibilityUtil {
    fun isTouchExplorationEnabled(context: Context): Boolean {
        val manager = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        return manager.isTouchExplorationEnabled
    }

    fun getVocalizedPhoneNumber(res: Resources, phoneNumber: String?): String {
        if (phoneNumber.isNullOrEmpty()) {
            return ""
        }

        val builder = StringBuilder()
        for (c in phoneNumber) {
            val resId = when (c) {
                '0' -> R.string.port_content_description_for_number_zero
                '1' -> R.string.port_content_description_for_number_one
                '2' -> R.string.port_content_description_for_number_two
                '3' -> R.string.port_content_description_for_number_three
                '4' -> R.string.port_content_description_for_number_four
                '5' -> R.string.port_content_description_for_number_five
                '6' -> R.string.port_content_description_for_number_six
                '7' -> R.string.port_content_description_for_number_seven
                '8' -> R.string.port_content_description_for_number_eight
                '9' -> R.string.port_content_description_for_number_nine
                else -> null
            }

            if (resId == null) {
                builder.append(c)
            } else {
                builder.append(res.getString(resId)).append(' ')
            }
        }
        return builder.toString()
    }
}
