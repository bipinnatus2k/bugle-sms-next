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
package dev.bipinnatus.messaging.feature.conversationlist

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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * BlockedParticipantsViewModel 交互语义测试(S7a P3;记录型委托面):装载 = blocked=1
 * 流投影 + loaded 标志(空态自动关屏的判定前提,旧 BlockedParticipantsFragment
 * .onBlockedParticipantsCursorUpdated :98-103);解拉黑 = setDestinationBlocked
 * (destination, false, **null**)——会话 id 传 null 与旧行 unblock 同形
 * (ParticipantListItemData.java:90-94)。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BlockedParticipantsViewModelTest {

    private class FakeConversationRepository : ConversationRepository {
        val blockedFlow = MutableStateFlow<List<Participant>>(emptyList())
        val blockedCalls = mutableListOf<Triple<String, Boolean, String?>>()

        override fun observeBlockedParticipants(): Flow<List<Participant>> = blockedFlow
        override suspend fun setDestinationBlocked(
            destination: String,
            blocked: Boolean,
            conversationId: String?,
        ) {
            blockedCalls += Triple(destination, blocked, conversationId)
        }

        override fun observeConversations(archiveMode: ArchiveMode): Flow<List<Conversation>> =
            flowOf(emptyList())
        override fun observeConversationListItems(archiveMode: ArchiveMode):
            Flow<List<ConversationListItem>> = flowOf(emptyList())
        // S10/T10.1 补接口新成员(分页读面;非分页测试 fake 发空 PagingData)。
    override fun observeConversationListItemsPaged(
        archiveMode: dev.bipinnatus.messaging.core.domain.ArchiveMode,
    ): kotlinx.coroutines.flow.Flow<PagingData<dev.bipinnatus.messaging.core.domain.ConversationListItem>> =
        kotlinx.coroutines.flow.flowOf(PagingData.empty())

    // S10/T10.2 补接口新成员(消息流分页读面;非分页测试 fake 发空 PagingData)。
    override suspend fun readMessageStreamOrder(
        conversationId: String,
    ): List<dev.bipinnatus.messaging.core.domain.MessageStreamOrder> = emptyList()

    override fun observeMessagesPaged(
        conversationId: String,
    ): kotlinx.coroutines.flow.Flow<androidx.paging.PagingData<dev.bipinnatus.messaging.core.domain.Message>> =
        kotlinx.coroutines.flow.flowOf(androidx.paging.PagingData.empty())


    override fun observeMessages(conversationId: String): Flow<List<Message>> =
            flowOf(emptyList())
        override fun observeDraft(conversationId: String): Flow<Draft?> = flowOf(null)
        override fun observeConversationTitle(conversationId: String): Flow<String?> = flowOf(null)
        override fun observeActiveSelfSubscriptions(): Flow<List<SelfSubscription>> =
            flowOf(emptyList())
        override fun observeConversationParticipants(conversationId: String):
            Flow<List<Participant>> = flowOf(emptyList())
        override fun observeConversationSelfParticipants(conversationId: String):
            Flow<List<Participant>> = flowOf(emptyList())
        override fun observeConversationOptions(conversationId: String):
            Flow<ConversationOptions?> = flowOf(null)
        override suspend fun archiveConversation(conversationId: String) = Unit
        override suspend fun unarchiveConversation(conversationId: String) = Unit
        override suspend fun deleteConversations(conversations: List<ConversationDeletion>) = Unit
        override suspend fun markConversationRead(conversationId: String) = Unit
        // S13② 接口新成员(本 fake 不触达)。
        override suspend fun markAllMessagesSeen() = Unit
        override suspend fun markConversationMessagesSeen(conversationId: String) = Unit
        override suspend fun setConversationFocus(conversationId: String) = Unit
        override suspend fun unsetConversationFocus() = Unit
        override suspend fun getOrCreateConversation(recipients: List<String>): String = "conv-x"
    }

    private val repository = FakeConversationRepository()
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun participant(id: String, destination: String) = Participant(
        id = id,
        normalizedDestination = destination,
        displayDestination = null,
        fullName = null,
        subscriptionId = -2,
        blocked = true,
    )

    @Test
    fun loadsBlockedRowsWithLoadedFlag() = runTest(dispatcher) {
        val viewModel = BlockedParticipantsViewModel(repository)
        // Eagerly 协程已入队但未被测试调度器执行 → 初始态未装载。
        assertEquals(false, viewModel.uiState.value.loaded)
        runCurrent()
        // 首个发射即装载(空列表也算 loaded:Room 流的首个发射 = 查询结果本身,
        // 无"先空后实"两段发射——空态自动关屏判定依赖这一点)。
        assertEquals(true, viewModel.uiState.value.loaded)

        repository.blockedFlow.value =
            listOf(participant("1", "+8610001"), participant("2", "+8610002"))
        runCurrent()

        assertEquals(true, viewModel.uiState.value.loaded)
        assertEquals(listOf("1", "2"), viewModel.uiState.value.items.map { it.id })
    }

    @Test
    fun unblockDelegatesWithNullConversationId() = runTest(dispatcher) {
        val viewModel = BlockedParticipantsViewModel(repository)
        runCurrent()

        viewModel.unblock(participant("9", "+8610009"))
        runCurrent()

        assertEquals(listOf(Triple("+8610009", false, null)), repository.blockedCalls)
    }
}
