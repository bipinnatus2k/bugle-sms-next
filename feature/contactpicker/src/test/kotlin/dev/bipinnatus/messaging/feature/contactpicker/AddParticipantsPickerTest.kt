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
package dev.bipinnatus.messaging.feature.contactpicker

import androidx.paging.PagingData
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.Conversation
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.ConversationOptions
import dev.bipinnatus.messaging.core.domain.ContactEntry
import dev.bipinnatus.messaging.core.domain.ContactRepository
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.Draft
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.Participant
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import app.cash.turbine.test
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 加参与者模式(S7a P4;旧 ContactPickerFragment 的 MODE_PICK_MORE/MAX 挂账补齐):
 *  - 既有参与者预载 chips(可移除,S2 同款 chips 编辑语义);
 *  - 确认 = getOrCreateConversation(既有 + 新选**全量**)——合并集建新群发会话
 *    (GetOrCreateConversationAction.java:95-121),不只有新增量;
 *  - 上限判定按 chips 总数(含预载,旧 isTooManyParticipants 同一口径)。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AddParticipantsPickerTest {

    private class FakeContacts : ContactRepository {
        override suspend fun frequentContacts(): List<ContactEntry> = emptyList()
        // S10/T10.3 补接口新成员(联系人分页读面;fake 全量单页)。
        override fun allContactsPaged(): kotlinx.coroutines.flow.Flow<PagingData<ContactEntry>> =
            staticPagedFlow(
                listOf(ContactEntry(1, "lk-1", "Alice", "+8610001", null)),
            )

        override fun searchContactsPaged(query: String): kotlinx.coroutines.flow.Flow<PagingData<ContactEntry>> =
            staticPagedFlow(emptyList())
        override fun isPossibleDestination(raw: String): Boolean = raw.startsWith("+")
        override fun recipientLimit(): Int = 3
    }

    private class FakeConversations : ConversationRepository {
        val created = mutableListOf<List<String>>()
        var nextId = "conv-added"
        override suspend fun getOrCreateConversation(recipients: List<String>): String {
            created += recipients
            return nextId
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
        override fun observeBlockedParticipants(): Flow<List<Participant>> = flowOf(emptyList())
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
        override suspend fun setDestinationBlocked(
            destination: String,
            blocked: Boolean,
            conversationId: String?,
        ) = Unit
    }

    private val contacts = FakeContacts()
    private val conversations = FakeConversations()
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(initialChips: List<RecipientChip>) =
        ContactPickerViewModel(contacts, conversations, initialChips)

    private fun chip(destination: String) = RecipientChip(destination, destination, null)

    @Test
    fun initialChipsArePreloaded_andConfirmCarriesFullSet() = runTest(dispatcher) {
        val vm = viewModel(listOf(chip("+8610000"), chip("+8610001")))
        runCurrent()

        assertEquals(listOf("+8610000", "+8610001"), vm.state.value.chips.map { it.destination })

        vm.addContact(ContactEntry(1, "lk-1", "Alice", "+8610001", null)) // 重复,幂等忽略
        vm.addContact(ContactEntry(2, "lk-2", "Carol", "+8610002", null))
        vm.events.test {
            vm.confirmCreate()
            runCurrent()

            // 确认带的是既有 + 新选的**全量**(旧加参与者的 getOrCreate 语义)。
            assertEquals(
                listOf(listOf("+8610000", "+8610001", "+8610002")),
                conversations.created,
            )
            assertEquals(
                ContactPickerEvent.ConversationCreated("conv-added"),
                awaitItem(),
            )
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun recipientLimitCountsPreloadedChips() = runTest(dispatcher) {
        // 上限 3:预载 2 个后,只能再加 1 个。
        val vm = viewModel(listOf(chip("+8610000"), chip("+8610001")))
        runCurrent()

        vm.addContact(ContactEntry(2, "lk-2", "Carol", "+8610002", null))
        vm.addContact(ContactEntry(3, "lk-3", "Dan", "+8610003", null))

        assertEquals(listOf("+8610000", "+8610001", "+8610002"), vm.state.value.chips.map { it.destination })
    }
}
