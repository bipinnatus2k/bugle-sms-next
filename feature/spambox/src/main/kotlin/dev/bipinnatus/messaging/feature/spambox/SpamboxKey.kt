package dev.bipinnatus.messaging.feature.spambox

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * 垃圾箱目的地的类型化 NavKey(u9 T4;ADR-0004:浏览型页面归 Nav3 返回栈)。
 * `@Serializable` data object 与 messageSearchNavKeys 同形。
 */
@Serializable
data object SpamboxKey : NavKey
