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

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * S13③:ConversationFocusState 复合谓词两分支小测试(旧 DataModel.isNewMessageObservable
 * DataModel.kt:79-82 的锁定——`scrolledToNewest || isFocused` 整体移植,勿拆散)。
 * 纯 JVM 内存态,Robolectric runner 仅沿仓内 @Config(sdk=[34]) 惯例。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConversationFocusStateTest {

    @After
    fun tearDown() {
        ConversationFocusState.resetForTest()
    }

    /** 分支 ①:列表停在最新 → 任意会话(含 null/未聚焦)可观察。 */
    @Test
    fun isNewMessageObservable_scrolledToNewestDominates() {
        ConversationFocusState.setConversationListScrolledToNewestConversation(true)
        assertTrue(ConversationFocusState.isNewMessageObservable("conv-1"))
        assertTrue(ConversationFocusState.isNewMessageObservable(null))
    }

    /** 分支 ②:仅聚焦态 → 聚焦会话可观察、其余不可;null 写入清抑制(空安全语义)。 */
    @Test
    fun isNewMessageObservable_focusedConversationBranch() {
        ConversationFocusState.setConversationListScrolledToNewestConversation(false)
        ConversationFocusState.setFocusedConversation("conv-7")
        assertTrue(ConversationFocusState.isNewMessageObservable("conv-7"))
        assertFalse(ConversationFocusState.isNewMessageObservable("conv-8"))
        assertFalse(ConversationFocusState.isNewMessageObservable(null))
        // 旧 TextUtils.equals(mFocusedConversation, null) == false:非空焦点对 null 恒 false,
        // 且空串焦点与"未聚焦"同义(!isNullOrEmpty 门)。
        ConversationFocusState.setFocusedConversation(null)
        assertFalse(ConversationFocusState.isFocusedConversation("conv-7"))
        ConversationFocusState.setFocusedConversation("")
        assertFalse(ConversationFocusState.isFocusedConversation(""))
    }

    /** 列表停最新的写读回环(旧 DataModel.kt:64-72;AppNavHost 滚动回调的写点语义)。 */
    @Test
    fun scrolledToNewest_roundTrip() {
        assertFalse(ConversationFocusState.isConversationListScrolledToNewestConversation())
        ConversationFocusState.setConversationListScrolledToNewestConversation(true)
        assertTrue(ConversationFocusState.isConversationListScrolledToNewestConversation())
        ConversationFocusState.setConversationListScrolledToNewestConversation(false)
        assertFalse(ConversationFocusState.isConversationListScrolledToNewestConversation())
        assertEquals(
            false,
            ConversationFocusState.isNewMessageObservable("conv-1"),
        )
    }
}
