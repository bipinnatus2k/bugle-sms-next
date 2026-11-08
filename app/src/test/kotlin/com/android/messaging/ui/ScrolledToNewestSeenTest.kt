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
package com.android.messaging.ui

import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.paging.PagingData
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.Conversation
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.ConversationOptions
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.Draft
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.Participant
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * S13② 冒烟级断言(testPlan):AppNavHost 的"列表滚到最新"回调经 [ScrolledToNewestSeen]
 * 收口后,每次触发恰好调一次 [ConversationRepository.markAllMessagesSeen](SEEN-only 全局
 * 写 + refreshAfterMarkAllSeen 静默刷新捆绑面,写/刷新腿的行为对照在 :core:data
 * RoomConversationRepositoryLifecycleTest 裁判)。:app 测试无 Hilt 图,走 testOverride 缝
 * (EntryPoint 直取腿由 Hilt 编译门与 NotifierAccess 同款纪律保证);回调接线本身在
 * AppNavHost 组合内编译期闭合,此处不重组 Nav3(无 Hilt 不可行,登记差异)。
 */
@RunWith(RobolectricTestRunner::class)
// application = CharacterizationTestApplication(PermissionCheckScreenSmokeTest 同款):
// 显式 application 避开 manifest BugleApplication 的 FactoryImpl.register 断言——同 sandbox
// 沙箱里上一个测试类残留的 Factory 单例会让应用 onCreate 即炸(Expected object to be null,
// 2026-10-27 全模块实测)。本测试只走 testOverride 缝,不需要 BugleApplication 引导。
@Config(sdk = [34], application = com.android.messaging.CharacterizationTestApplication::class)
class ScrolledToNewestSeenTest {

    @After
    fun tearDown() {
        ScrolledToNewestSeen.testOverride = null
    }

    @Test
    fun markAllMessagesSeen_reachesRepositoryOncePerCallback() {
        val recording = RecordingSeenRepository()
        ScrolledToNewestSeen.testOverride = recording
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val activity: ComponentActivity = controller.get()
            ScrolledToNewestSeen.markAllMessagesSeen(activity)
            awaitUntil("repository reached once") { recording.calls == 1 }

            // 第二次触发(滚离再滚回的列表形态):各触发各一次,不合并、不积压。
            ScrolledToNewestSeen.markAllMessagesSeen(activity)
            awaitUntil("repository reached twice") { recording.calls == 2 }
        } finally {
            controller.destroy()
        }
        assertEquals(2, recording.calls)
    }

    /** 轮询到条件成立(执行器为 fire-and-forget 异步,断言同步等价于旧链同线程形态)。 */
    private fun awaitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(20)
        }
        throw AssertionError("timed out waiting for $what")
    }
}

/** 记录型仓库:仅 markAllMessagesSeen 计数;其余面本测试不触达。 */
private class RecordingSeenRepository : ConversationRepository {
    var calls = 0

    override suspend fun markAllMessagesSeen() {
        calls += 1
    }

    override fun observeConversations(archiveMode: ArchiveMode): Flow<List<Conversation>> =
        flowOf(emptyList())

    override fun observeMessages(conversationId: String): Flow<List<Message>> =
        flowOf(emptyList())

    override suspend fun readMessageStreamOrder(
        conversationId: String,
    ): List<dev.bipinnatus.messaging.core.domain.MessageStreamOrder> = emptyList()

    override fun observeMessagesPaged(conversationId: String): Flow<PagingData<Message>> =
        flowOf(PagingData.empty())

    override fun observeDraft(conversationId: String): Flow<Draft?> = flowOf(null)

    override fun observeConversationListItems(
        archiveMode: ArchiveMode,
    ): Flow<List<ConversationListItem>> = flowOf(emptyList())

    override fun observeConversationListItemsPaged(
        archiveMode: ArchiveMode,
    ): Flow<PagingData<ConversationListItem>> = flowOf(PagingData.empty())

    override suspend fun archiveConversation(conversationId: String) = Unit

    override suspend fun unarchiveConversation(conversationId: String) = Unit

    override suspend fun deleteConversations(conversations: List<ConversationDeletion>) = Unit

    override suspend fun markConversationRead(conversationId: String) = Unit

    override suspend fun markConversationMessagesSeen(conversationId: String) = Unit

    override suspend fun setConversationFocus(conversationId: String) = Unit

    override suspend fun unsetConversationFocus() = Unit

    override fun observeConversationTitle(conversationId: String): Flow<String?> = flowOf(null)

    override fun observeActiveSelfSubscriptions(): Flow<List<SelfSubscription>> =
        flowOf(emptyList())

    override suspend fun getOrCreateConversation(recipients: List<String>): String = "1"

    override fun observeConversationParticipants(
        conversationId: String,
    ): Flow<List<Participant>> = flowOf(emptyList())

    override fun observeConversationSelfParticipants(
        conversationId: String,
    ): Flow<List<Participant>> = flowOf(emptyList())

    override fun observeBlockedParticipants(): Flow<List<Participant>> = flowOf(emptyList())

    override fun observeConversationOptions(
        conversationId: String,
    ): Flow<ConversationOptions?> = flowOf(null)

    override suspend fun setDestinationBlocked(
        destination: String,
        blocked: Boolean,
        conversationId: String?,
    ) = Unit
}
