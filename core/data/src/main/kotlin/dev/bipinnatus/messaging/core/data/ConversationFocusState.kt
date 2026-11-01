/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package dev.bipinnatus.messaging.core.data

/**
 * S13③:legacy DataModel 的两个进程内存态(焦点会话 / 列表停最新)的纯内存承接地
 * (DataModel.kt:35-36 两字段 + DataModel.kt:79-82 复合谓词的整体移植)。
 *
 * 无图依赖(object 直取,比 Access 三段式更薄);纯进程内存、无跨进程语义(与
 * DataModel 原状一致)。读写经 @Volatile 对齐原字段的可见性面(原字段无同步器,
 * UI 线程写 / 通知线程读)。
 *
 * 消费面:LegacyConversationUiBridgeImpl(ConversationUiReads/FocusWrites 缝实现)、
 * MessagingNotifierImpl(注入 ConversationUiReads)、AppNavHost(滚动回调写)、
 * DebugActivity(诊断读)。
 */
object ConversationFocusState {

    @Volatile
    private var focusedConversation: String? = null

    @Volatile
    private var conversationListScrolledToNewestConversation = false

    /** 旧 DataModel.setFocusedConversation(DataModel.kt:55-57):null = 离开页面清抑制。 */
    @JvmStatic
    fun setFocusedConversation(conversationId: String?) {
        focusedConversation = conversationId
    }

    /** 旧 DataModel.isFocusedConversation(DataModel.kt:59-62):TextUtils.equals 空安全语义。 */
    @JvmStatic
    fun isFocusedConversation(conversationId: String?): Boolean =
        !focusedConversation.isNullOrEmpty() && focusedConversation == conversationId

    /** 旧 DataModel.setConversationListScrolledToNewestConversation(DataModel.kt:64-68)。 */
    @JvmStatic
    fun setConversationListScrolledToNewestConversation(scrolledToNewest: Boolean) {
        conversationListScrolledToNewestConversation = scrolledToNewest
    }

    /** 旧 DataModel.isConversationListScrolledToNewestConversation(DataModel.kt:70-72)。 */
    @JvmStatic
    fun isConversationListScrolledToNewestConversation(): Boolean =
        conversationListScrolledToNewestConversation

    /**
     * 旧 DataModel.isNewMessageObservable(DataModel.kt:79-82)的**整体移植**(勿拆散):
     * 列表停在最新 ∨ 会话聚焦 → 新消息可被应用内 UI 观察到。
     */
    @JvmStatic
    fun isNewMessageObservable(conversationId: String?): Boolean =
        isConversationListScrolledToNewestConversation() || isFocusedConversation(conversationId)

    /**
     * 测试复位(纯进程内存态跨 Robolectric 沙箱存活)。public 而非 internal::app 的
     * CharacterizationTestRule(跨模块消费方)在 tearDown 调用——生产无调用点,语义 =
     * QueueEngineAccess.testOverride 的 finally 复位纪律。
     */
    @JvmStatic
    fun resetForTest() {
        focusedConversation = null
        conversationListScrolledToNewestConversation = false
    }
}
