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

import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.Draft
import dev.bipinnatus.messaging.core.domain.Message
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * ConversationListViewModel 交互语义测试(U1;fake 仓库 + 记录型委托面):点击路由
 * (长按/多选点击 = 翻选、非多选点击 = 回调导航)、多选动作(归档/取消归档逐会话、
 * 删除逐条目带选中时刻 cutoff)与 legacy 对齐(锚点 AbstractConversationListActivity
 * .java:132-157/229-252)。渲染面由 ConversationListScreenTest(Robolectric Compose)裁判。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConversationListViewModelTest {

    private lateinit var repository: FakeConversationRepository
    private lateinit var viewModel: ConversationListViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        repository = FakeConversationRepository()
        viewModel = ConversationListViewModel(
            repository,
            // 首同步标志替身:恒已完成(本类只测交互语义;占位文案归 ScreenTest 面)。
            object : dev.bipinnatus.messaging.core.domain.SyncService {
                override fun observeInitialSyncPending() = kotlinx.coroutines.flow.flowOf(false)
                override suspend fun sync(full: Boolean, startTimestamp: Long) =
                    dev.bipinnatus.messaging.core.domain.SyncResult(started = false)
                override suspend fun shouldSync(full: Boolean, startTimestamp: Long) = false
                override fun startSyncBatch(upperBoundTimestamp: Long) = Unit
                override fun onNewMessageInserted(timestamp: Long) = Unit
                override fun isBatchDirty(lowerBoundTimestamp: Long) = false
                override fun complete() = Unit
                override fun isSyncing() = false
                override fun isSyncing(upperBoundTimestamp: Long) = false
                override suspend fun delayUntilFullSync(startTimestamp: Long) = 0L
                override suspend fun hasFirstSyncCompleted() = false
                override suspend fun resetLastSyncTimestamps() = Unit
            },
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun uiStateEmitsItemsBoundByArchiveMode() = runTest {
        viewModel.bind(ArchiveMode.ARCHIVED)
        // Eagerly 启动(stateIn):advanceUntilIdle 让 flatMapLatest 重挂后直接读值即可,
        // 无需 UI 订阅者。
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value

        assertEquals(listOf("a2"), state.items.map { it.id }) // 仅归档桶
        assertFalse(state.selectionMode)
    }

    @Test
    fun selectionTogglesAndEmptiesBack() {
        viewModel.toggleSelection("a1")
        assertEquals(setOf("a1"), viewModel.selectedIds.value)
        viewModel.toggleSelection("a2")
        assertEquals(setOf("a1", "a2"), viewModel.selectedIds.value)
        viewModel.toggleSelection("a1")
        assertEquals(setOf("a2"), viewModel.selectedIds.value)
        viewModel.clearSelection()
        assertTrue(viewModel.selectedIds.value.isEmpty())
    }

    @Test
    fun archiveSelectedDelegatesPerConversationAndClearsSelection() = runTest {
        viewModel.toggleSelection("a1")
        viewModel.toggleSelection("a2")

        viewModel.archiveSelected(isToArchive = true)

        assertEquals(listOf("a1", "a2"), repository.archived) // 逐会话入队,顺序照旧
        assertTrue(viewModel.selectedIds.value.isEmpty())
    }

    @Test
    fun unarchiveSelectedUsesUnarchiveOperation() = runTest {
        viewModel.toggleSelection("a2")

        viewModel.archiveSelected(isToArchive = false)

        assertEquals(listOf("a2"), repository.unarchived)
        assertTrue(repository.archived.isEmpty())
    }

    @Test
    fun deleteSelectedCarriesEachItemsOwnTimestampAsCutoff() = runTest {
        // 主列表(ACTIVE 桶):选中 a1 → cutoff = a1 的 sort_timestamp。
        viewModel.bind(ArchiveMode.ACTIVE)
        testScheduler.advanceUntilIdle()
        viewModel.toggleSelection("a1")

        viewModel.deleteSelected()

        assertEquals(
            listOf(ConversationDeletion("a1", 100L)),
            repository.deleted,
        )

        // 归档桶:选中 a2 → cutoff = a2 自己的 sort_timestamp
        // (AbstractConversationListActivity.java:134-137 逐条目传 conversation.timestamp)。
        viewModel.bind(ArchiveMode.ARCHIVED)
        testScheduler.advanceUntilIdle()
        viewModel.toggleSelection("a2")

        viewModel.deleteSelected()

        assertEquals(
            listOf(
                ConversationDeletion("a1", 100L),
                ConversationDeletion("a2", 200L),
            ),
            repository.deleted,
        )
        assertTrue(viewModel.selectedIds.value.isEmpty())
    }
}

/** 文件级测试行构造(供 fake 仓库使用;嵌套类不可见外部类实例成员,故提升到顶层)。 */
private fun testItem(
    id: String,
    timestamp: Long,
    archived: Boolean,
) = ConversationListItem(
    id = id,
    name = "name-$id",
    timestamp = timestamp,
    archived = archived,
)

/** fake 仓库:ACTIVE/ARCHIVED 两桶固定数据,写操作记录不落库。 */
private class FakeConversationRepository : ConversationRepository {
    val archived = mutableListOf<String>()
    val unarchived = mutableListOf<String>()
    val deleted = mutableListOf<ConversationDeletion>()
    val markedRead = mutableListOf<String>()
    val focused = mutableListOf<String>()

    private val rows = listOf(
        testItem("a1", 100L, archived = false),
        testItem("a2", 200L, archived = true),
    )

    private fun rowsFor(archiveMode: ArchiveMode): List<ConversationListItem> =
        rows.filter { it.archived == (archiveMode == ArchiveMode.ARCHIVED) }

        override fun observeConversations(archiveMode: ArchiveMode): Flow<List<dev.bipinnatus.messaging.core.domain.Conversation>> =
            flowOf(rowsFor(archiveMode).map { item ->
                dev.bipinnatus.messaging.core.domain.Conversation(
                    id = item.id,
                    timestamp = item.timestamp,
                    archived = item.archived,
                )
            })

    override fun observeConversationListItems(archiveMode: ArchiveMode): Flow<List<ConversationListItem>> =
        flowOf(rowsFor(archiveMode))

    override fun observeMessages(conversationId: String): Flow<List<Message>> =
        flowOf(emptyList())

    override fun observeDraft(conversationId: String): Flow<Draft?> = flowOf(null)
    override fun observeConversationTitle(conversationId: String): Flow<String?> = flowOf(null)
    override fun observeActiveSelfSubscriptions():
        Flow<List<dev.bipinnatus.messaging.core.domain.SelfSubscription>> = flowOf(emptyList())

    override suspend fun archiveConversation(conversationId: String) {
        archived += conversationId
    }

    override suspend fun unarchiveConversation(conversationId: String) {
        unarchived += conversationId
    }

    override suspend fun deleteConversations(conversations: List<ConversationDeletion>) {
        deleted += conversations
    }

    override suspend fun getOrCreateConversation(recipients: List<String>): String = "conv-created"

    override suspend fun markConversationRead(conversationId: String) {
        markedRead += conversationId
    }

    override suspend fun setConversationFocus(conversationId: String) {
        focused += conversationId
    }

    override suspend fun unsetConversationFocus() {
        focused.clear()
    }
    // S7a P3/P4 补接口新成员(拉黑委托记录;不参与本测试断言)。
    val blockedCalls = mutableListOf<Triple<String, Boolean, String?>>()
    override fun observeConversationParticipants(conversationId: String):
        Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> = flowOf(emptyList())
    override fun observeConversationSelfParticipants(conversationId: String):
        Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> = flowOf(emptyList())
    override fun observeBlockedParticipants():
        Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> = flowOf(emptyList())
    override fun observeConversationOptions(conversationId: String):
        Flow<dev.bipinnatus.messaging.core.domain.ConversationOptions?> = flowOf(null)
    override suspend fun setDestinationBlocked(
        destination: String,
        blocked: Boolean,
        conversationId: String?,
    ) { blockedCalls += Triple(destination, blocked, conversationId) }
}
