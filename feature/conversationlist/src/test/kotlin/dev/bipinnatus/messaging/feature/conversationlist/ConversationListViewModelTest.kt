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
import androidx.paging.testing.asSnapshot
import app.cash.turbine.test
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
 * ConversationListViewModel 交互语义测试(U1;fake 仓库 + 记录型委托面):分页流
 * 归档过滤(S10/T10.1)、点击路由(长按/多选点击 = 翻选)、多选动作(归档/取消归档
 * 逐会话、删除逐条目带**选中时刻** cutoff 快照)与 legacy 对齐(锚点
 * AbstractConversationListActivity.java:132-157/229-252)。渲染面由
 * ConversationListScreenTest(Robolectric Compose)裁判。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ConversationListViewModelTest {

    private lateinit var repository: FakeConversationRepository
    private lateinit var viewModel: ConversationListViewModel
    private lateinit var settingsRepository: FakeSettingsRepository

    /** S10/T10.6 滑动偏好的活流替身(可变,验列表对设置切换的即时跟随)。 */
    private class FakeSettingsRepository : dev.bipinnatus.messaging.core.domain.SettingsRepository {
        val swipeFlow = kotlinx.coroutines.flow.MutableStateFlow(false)
        override fun observeSwipeToDelete(): kotlinx.coroutines.flow.Flow<Boolean> = swipeFlow
        override suspend fun getGeneralSettings()
            = dev.bipinnatus.messaging.core.domain.GeneralSettings(
            isDefaultSmsApp = true, defaultSmsAppLabel = "x", sendSound = false, swipeToDelete = swipeFlow.value,
        )
        override suspend fun setSwipeToDelete(enabled: Boolean) { swipeFlow.value = enabled }
        override fun observeSelfRows(): kotlinx.coroutines.flow.Flow<
            List<dev.bipinnatus.messaging.core.domain.SettingsSelfRow>> = kotlinx.coroutines.flow.flowOf(emptyList())
        override suspend fun getSubscriptionSettings(subId: Int)
            = dev.bipinnatus.messaging.core.domain.SubscriptionSettings(
            subId = subId, groupMmsAllowed = false, deliveryReportsAllowed = false, groupMmsEnabled = false,
            displayPhoneNumber = "", autoRetrieveMms = false, autoRetrieveMmsWhenRoaming = false,
            deliveryReports = false, editable = false,
        )
        override suspend fun setGroupMms(subId: Int, enabled: Boolean) = Unit
        override suspend fun setPhoneNumber(subId: Int, rawInput: String) = Unit
        override suspend fun setAutoRetrieveMms(subId: Int, enabled: Boolean) = Unit
        override suspend fun setAutoRetrieveMmsWhenRoaming(subId: Int, enabled: Boolean) = Unit
        override suspend fun setDeliveryReports(subId: Int, enabled: Boolean) = Unit

        // 补接口新成员(u9)。
        override suspend fun setSpamFilter(subId: Int, enabled: Boolean) = Unit
        override suspend fun getMmsTransportMode()
            = dev.bipinnatus.messaging.core.domain.MmsTransportPreference.AUTO
        override suspend fun setMmsTransportMode(
            mode: dev.bipinnatus.messaging.core.domain.MmsTransportPreference,
        ) = Unit
        override suspend fun setSendSound(enabled: Boolean) = Unit

        // 方向 B 搜索设置(本类不触达;接口完整性)。
        override fun observeSearchSettings() = kotlinx.coroutines.flow.flowOf(
            dev.bipinnatus.messaging.core.domain.SearchSettings(),
        )

        override suspend fun setSaveRecentSearches(enabled: Boolean) = Unit

        override suspend fun setSearchDefaultSortDesc(descending: Boolean) = Unit

        override suspend fun recordRecentSearch(keyword: String) = Unit

        override suspend fun removeRecentSearch(keyword: String) = Unit

        override suspend fun clearRecentSearches() = Unit
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        repository = FakeConversationRepository()
        settingsRepository = FakeSettingsRepository()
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
            settingsRepository,
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun pagedItemsBoundByArchiveMode() = runTest {
        viewModel.bind(ArchiveMode.ARCHIVED)
        testScheduler.advanceUntilIdle()

        val snapshot = viewModel.pagedItems.asSnapshot()

        assertEquals(listOf("a2"), snapshot.map { it.id }) // 仅归档桶
        assertFalse(viewModel.uiState.value.selectionMode)
    }

    @Test
    fun selectionTogglesAndEmptiesBack() {
        viewModel.toggleSelection("a1", 100L, null)
        assertEquals(setOf("a1"), viewModel.selectedIds.value)
        viewModel.toggleSelection("a2", 200L, null)
        assertEquals(setOf("a1", "a2"), viewModel.selectedIds.value)
        viewModel.toggleSelection("a1", 100L, null)
        assertEquals(setOf("a2"), viewModel.selectedIds.value)
        viewModel.clearSelection()
        assertTrue(viewModel.selectedIds.value.isEmpty())
    }

    @Test
    fun archiveSelectedDelegatesPerConversationAndClearsSelection() = runTest {
        viewModel.toggleSelection("a1", 100L, null)
        viewModel.toggleSelection("a2", 200L, null)

        viewModel.archiveSelected(isToArchive = true)

        assertEquals(listOf("a1", "a2"), repository.archived) // 逐会话入队,顺序照旧
        assertTrue(viewModel.selectedIds.value.isEmpty())
    }

    @Test
    fun unarchiveSelectedUsesUnarchiveOperation() = runTest {
        viewModel.toggleSelection("a2", 200L, null)

        viewModel.archiveSelected(isToArchive = false)

        assertEquals(listOf("a2"), repository.unarchived)
        assertTrue(repository.archived.isEmpty())
    }

    @Test
    fun deleteSelectedCarriesEachItemsOwnTimestampAsCutoff() = runTest {
        // 选中时刻快照:cutoff = toggle 时传入行的 sort_timestamp(分页下全量不可得,
        // 行参数由 Screen 现场携带;AbstractConversationListActivity.java:134-137
        // 逐条目传 conversation.timestamp 的语义等价迁移)。
        viewModel.toggleSelection("a1", 100L, null)

        viewModel.deleteSelected()

        assertEquals(
            listOf(ConversationDeletion("a1", 100L)),
            repository.deleted,
        )

        // 归档桶行:选中 a2 → cutoff = a2 自己的 sort_timestamp。
        viewModel.toggleSelection("a2", 200L, null)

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

    @Test
    fun selectionSnapshotCarriesDestinationForBlock() {
        viewModel.toggleSelection("a1", 100L, "+8610001")

        assertEquals("+8610001", viewModel.selectedDestination("a1"))
    }

    @Test
    fun blockSelected_delegatesSingleDestination_andClearsSelection() = runTest {
        // S10/T10.5:单选拉黑走 setDestinationBlocked(S12 起仓库直写;原 :app LegacyConversationOperations
        // 委托面),携带会话 id 作锚;消费后清空选中。
        viewModel.toggleSelection("a1", 100L, "+8610001")
        viewModel.blockSelected()
        testScheduler.advanceUntilIdle()
        assertEquals(
            listOf(Triple("+8610001", true, "a1")),
            repository.blockedCalls,
        )
        assertTrue(viewModel.selectedIds.value.isEmpty())
    }

    @Test
    fun swipeArchive_undoSwipeArchive_delegateToRepository() = runTest {
        // S10/T10.6:单行滑动归档 + undo(撤销走 unarchive 同一委托面)。
        viewModel.archiveSwiped("a1")
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("a1"), repository.archived)
        viewModel.undoArchiveSwiped("a1")
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("a1"), repository.unarchived)
    }

    @Test
    fun swipeUnarchive_undoSwipeUnarchive_delegateToRepository() = runTest {
        // 归档页滑动 = 取消归档(旧 SwipeHelper 在归档桶里即 unarchive),undo 反向
        // 回归档桶。方向随 archiveMode 翻转由 Entries 接线,VM 只按委托面裁判。
        viewModel.unarchiveSwiped("a1")
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("a1"), repository.unarchived)
        viewModel.undoUnarchiveSwiped("a1")
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("a1"), repository.archived)
    }

    @Test
    fun swipeDelete_usesRowTimestampAsCutoff() = runTest {
        // 滑动删除 cutoff = 行 timestamp(同多选删除口径,零漂移锚点)。
        viewModel.deleteSwiped("a2", 200L)
        testScheduler.advanceUntilIdle()
        assertEquals(
            listOf(dev.bipinnatus.messaging.core.domain.ConversationDeletion("a2", 200L)),
            repository.deleted,
        )
    }

    @Test
    fun swipeArchive_marksRowRemoved_andUndoRestores() = runTest {
        // 乐观移除集:滑动归档立即把行 ID 注入 uiState.removedIds(Screen 据此立即过滤),
        // 不等异步写 + 分页失效;undo 从集合移除(行回归)。
        viewModel.archiveSwiped("a1")
        testScheduler.advanceUntilIdle()
        assertEquals(setOf("a1"), viewModel.uiState.value.removedIds)

        viewModel.undoArchiveSwiped("a1")
        testScheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.removedIds.isEmpty())
    }

    @Test
    fun swipeUnarchive_marksRowRemoved() = runTest {
        viewModel.unarchiveSwiped("a2")
        testScheduler.advanceUntilIdle()
        assertEquals(setOf("a2"), viewModel.uiState.value.removedIds)

        viewModel.undoUnarchiveSwiped("a2")
        testScheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.removedIds.isEmpty())
    }

    @Test
    fun swipeDelete_marksRowRemoved() = runTest {
        viewModel.deleteSwiped("a2", 200L)
        testScheduler.advanceUntilIdle()
        assertEquals(setOf("a2"), viewModel.uiState.value.removedIds)
    }

    @Test
    fun archiveSelected_marksRowsRemoved() = runTest {
        viewModel.toggleSelection("a1", 100L, null)
        viewModel.toggleSelection("a2", 200L, null)

        viewModel.archiveSelected(isToArchive = true)

        testScheduler.advanceUntilIdle()
        assertEquals(setOf("a1", "a2"), viewModel.uiState.value.removedIds)
    }

    @Test
    fun deleteSelected_marksRowsRemoved() = runTest {
        viewModel.toggleSelection("a1", 100L, null)

        viewModel.deleteSelected()

        testScheduler.advanceUntilIdle()
        assertEquals(setOf("a1"), viewModel.uiState.value.removedIds)
    }

    @Test
    fun bind_clearsOptimisticRemovals() = runTest {
        // 重入目的地清空乐观移除集,避免跨目的地的陈旧隐藏(如归档页取消归档后回主列表)。
        viewModel.archiveSwiped("a1")
        testScheduler.advanceUntilIdle()
        assertEquals(setOf("a1"), viewModel.uiState.value.removedIds)

        viewModel.bind(ArchiveMode.ACTIVE)
        testScheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.removedIds.isEmpty())
    }

    @Test
    fun swipeToDeleteFollowsSettingsFlow() = runTest {
        viewModel.swipeToDelete.test {
            assertEquals(false, awaitItem())
            settingsRepository.swipeFlow.value = true
            assertEquals(true, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun blockSelected_ignoredForMultiSelection() = runTest {
        // 多选(选中数 ≠ 1)静默忽略:单选门在 VM 与顶栏(enabled)两侧一致。
        viewModel.toggleSelection("a1", 100L, null)
        viewModel.toggleSelection("a2", 200L, null)
        viewModel.blockSelected()
        testScheduler.advanceUntilIdle()
        assertTrue(repository.blockedCalls.isEmpty())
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

/** fake 仓库:ACTIVE/ARCHIVED 两桶固定数据(分页形态),写操作记录不落库。 */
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

    override fun observeConversationListItemsPaged(
        archiveMode: ArchiveMode,
    ): Flow<PagingData<ConversationListItem>> = staticPagedFlow(rowsFor(archiveMode))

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

    // S13② 接口新成员(本 fake 不触达)。
    override suspend fun markAllMessagesSeen() = Unit
    override suspend fun markConversationMessagesSeen(conversationId: String) = Unit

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
