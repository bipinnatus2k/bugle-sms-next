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
package dev.bipinnatus.messaging.feature.conversation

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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/**
 * PeopleAndOptionsViewModel 交互语义测试(S7a P4;记录型委托面):
 *  - otherParticipant 判定 = 非自身参与者恰一个(旧 PeopleAndOptionsFragment.java:119-121);
 *  - 拉黑/解拉黑 = setDestinationBlocked(目的地, 态, 会话 id)(旧
 *    PeopleAndOptionsData.setDestinationBlocked :175-185);
 *  - 归档/取消归档 = 委托缝直通(旧 ConversationData :636-641);
 *  - 删除 = cutoff 取元数据行 sort_timestamp(旧 ConversationData.java:624-632),
 *    行缺失回退"当前时刻"(以 options 为 null 断言调用发生即可)。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PeopleAndOptionsViewModelTest {

    private class FakeConversationRepository : ConversationRepository {
        val participantsFlow = MutableStateFlow<List<Participant>>(emptyList())
        val optionsFlow = MutableStateFlow<ConversationOptions?>(null)
        val blockedCalls = mutableListOf<Triple<String, Boolean, String?>>()
        val archived = mutableListOf<String>()
        val unarchived = mutableListOf<String>()
        val deleted = mutableListOf<List<ConversationDeletion>>()

        override fun observeConversationParticipants(conversationId: String):
            Flow<List<Participant>> = participantsFlow
        override fun observeBlockedParticipants(): Flow<List<Participant>> = flowOf(emptyList())
        override fun observeConversationSelfParticipants(conversationId: String):
            Flow<List<Participant>> = flowOf(emptyList())
        override fun observeConversationOptions(conversationId: String):
            Flow<ConversationOptions?> = optionsFlow
        override suspend fun setDestinationBlocked(
            destination: String,
            blocked: Boolean,
            conversationId: String?,
        ) {
            blockedCalls += Triple(destination, blocked, conversationId)
        }
        override suspend fun archiveConversation(conversationId: String) {
            archived += conversationId
        }
        override suspend fun unarchiveConversation(conversationId: String) {
            unarchived += conversationId
        }
        override suspend fun deleteConversations(conversations: List<ConversationDeletion>) {
            deleted += conversations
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

    private fun participant(id: String, destination: String, blocked: Boolean = false) =
        Participant(
            id = id,
            normalizedDestination = destination,
            displayDestination = null,
            fullName = null,
            subscriptionId = -2,
            blocked = blocked,
        )

    private val options = ConversationOptions(
        conversationId = "7",
        archived = false,
        sortTimestamp = 5_000L,
    )

    @Test
    fun otherParticipant_onlyWhenExactlyOneNonSelfRow() = runTest(dispatcher) {
        val viewModel = PeopleAndOptionsViewModel(repository, "7")
        runCurrent()
        assertNull(viewModel.state.value.otherParticipant)

        repository.participantsFlow.value =
            listOf(participant("1", "+8610001"), participant("2", "+8610002"))
        runCurrent()
        assertNull(viewModel.state.value.otherParticipant)

        repository.participantsFlow.value = listOf(participant("1", "+8610001"))
        runCurrent()
        assertEquals("+8610001", viewModel.state.value.otherParticipant?.normalizedDestination)
    }

    @Test
    fun blockDelegatesWithConversationId() = runTest(dispatcher) {
        val viewModel = PeopleAndOptionsViewModel(repository, "7")
        repository.participantsFlow.value = listOf(participant("1", "+8610001"))
        runCurrent()

        viewModel.setOtherParticipantBlocked(true)
        runCurrent()

        assertEquals(listOf(Triple("+8610001", true, "7")), repository.blockedCalls)
    }

    @Test
    fun archiveAndUnarchiveDelegates() = runTest(dispatcher) {
        val viewModel = PeopleAndOptionsViewModel(repository, "7")
        runCurrent()

        viewModel.archiveConversation()
        viewModel.unarchiveConversation()
        runCurrent()

        assertEquals(listOf("7"), repository.archived)
        assertEquals(listOf("7"), repository.unarchived)
    }

    @Test
    fun deleteUsesMetadataSortTimestampAsCutoff() = runTest(dispatcher) {
        val viewModel = PeopleAndOptionsViewModel(repository, "7")
        repository.optionsFlow.value = options
        runCurrent()

        viewModel.deleteConversation()
        runCurrent()

        assertEquals(
            listOf(listOf(ConversationDeletion("7", 5_000L))),
            repository.deleted,
        )
    }

    @Test
    fun archivedFlagMirrorsOptions() = runTest(dispatcher) {
        val viewModel = PeopleAndOptionsViewModel(repository, "7")
        repository.optionsFlow.value = options.copy(archived = true)
        runCurrent()

        assertEquals(true, viewModel.state.value.archived)
    }
}
