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
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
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
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 冒烟:People & Options 屏在 Robolectric + Compose 下可渲染(S7a P4):两分区排布
 * (常规行 + 参与者行,旧 people_and_options_fragment 的 CompositeAdapter 语义)、
 * 一对一拉黑行的确认对话框 → 确认入队(旧 PeopleAndOptionsFragment.java:149-160)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PeopleAndOptionsScreenSmokeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val participants = MutableStateFlow<List<Participant>>(emptyList())
    private val options = MutableStateFlow<ConversationOptions?>(null)

    private inner class FakeRepo : ConversationRepository {
        val blockedCalls = mutableListOf<Triple<String, Boolean, String?>>()

        override fun observeConversationParticipants(conversationId: String) = participants
        override fun observeConversationSelfParticipants(conversationId: String) =
            kotlinx.coroutines.flow.flowOf(emptyList<dev.bipinnatus.messaging.core.domain.Participant>())
        override fun observeConversationOptions(conversationId: String) = options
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
        override fun observeBlockedParticipants(): Flow<List<Participant>> = flowOf(emptyList())
        override suspend fun archiveConversation(conversationId: String) = Unit
        override suspend fun unarchiveConversation(conversationId: String) = Unit
        override suspend fun deleteConversations(conversations: List<ConversationDeletion>) = Unit
        override suspend fun markConversationRead(conversationId: String) = Unit
        // S13② 接口新成员(本 fake 不触达)。
        override suspend fun markAllMessagesSeen() = Unit
        override suspend fun markConversationMessagesSeen(conversationId: String) = Unit
        override suspend fun setConversationFocus(conversationId: String) = Unit
        override suspend fun unsetConversationFocus() = Unit
        override suspend fun getOrCreateConversation(recipients: List<String>) = "conv-x"
        override suspend fun setDestinationBlocked(
            destination: String,
            blocked: Boolean,
            conversationId: String?,
        ) {
            blockedCalls += Triple(destination, blocked, conversationId)
        }
    }

    private val fakeRepo = FakeRepo()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun oneOnOneParticipant() = Participant(
        id = "2",
        normalizedDestination = "+8613800138000",
        displayDestination = "+86 138 0013 8000",
        fullName = null,
        subscriptionId = -2,
    )

    private fun setContent() {
        composeRule.setContent {
            PeopleAndOptionsScreen(
                // S14/T14.2:VM 手工 factory 随入图删除,测试直调构造器(settings smoke 同款)。
                viewModel = PeopleAndOptionsViewModel(fakeRepo, "7"),
                onBack = {},
                onAddParticipants = {},
                onBlockConfirmed = {},
                onOpenNotifications = {},
            )
        }
    }

    @Test
    fun rendersSectionsAndParticipantRows() {
        setContent()
        participants.value = listOf(
            Participant(
                id = "2",
                normalizedDestination = "+8613800138000",
                displayDestination = null,
                fullName = "Alice",
                subscriptionId = -2,
            ),
        )
        options.value = ConversationOptions("7", archived = false, sortTimestamp = 1_000L)
        composeRule.waitForIdle()

        composeRule.onNodeWithText("General").assertExists()
        composeRule.onNodeWithText("People in this conversation").assertExists()
        // 参与者行在视口外(LazyColumn 虚拟化,S1 纪律:performScrollToNode 后断言)。
        composeRule.onNodeWithTag("people_and_options_list")
            .performScrollToNode(hasTestTag("people_participant_2"))
        composeRule.onNodeWithText("Alice").assertExists()
        composeRule.onNodeWithText("Add more participants").assertExists()
        composeRule.onNodeWithTag("people_options_archive").assertExists()
        composeRule.onNodeWithTag("people_options_delete").assertExists()
    }

    @Test
    fun blockRowShowsConfirmationDialog_thenConfirmEnqueuesBlock() {
        setContent()
        participants.value = listOf(oneOnOneParticipant())
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("people_options_block").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("people_options_block_confirm").performClick()
        composeRule.waitForIdle()

        assertEquals(
            listOf(Triple("+8613800138000", true, "7")),
            fakeRepo.blockedCalls,
        )
    }
}
