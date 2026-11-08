package dev.bipinnatus.messaging.feature.search

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * 消息搜索目的地的类型化 NavKey(U7;ADR-0004:浏览型页面归 Nav3 返回栈,搜索屏
 * 交宿主导航)。`@Serializable` data object 与 conversationListNavKeys 同形。
 */
@Serializable
data object MessageSearchKey : NavKey
