package dev.bipinnatus.messaging.feature.search

import androidx.paging.PagingData
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.MessageContentKind
import dev.bipinnatus.messaging.core.domain.MessageReadState
import dev.bipinnatus.messaging.core.domain.MessageSearchDirection
import dev.bipinnatus.messaging.core.domain.MessageSearchQuery
import dev.bipinnatus.messaging.core.domain.MessageSearchResult
import dev.bipinnatus.messaging.core.domain.MessageSearchSort
import dev.bipinnatus.messaging.core.domain.MessageSearchTimeRange
import dev.bipinnatus.messaging.core.domain.MessageSenderKind
import dev.bipinnatus.messaging.core.domain.SearchRepository
import dev.bipinnatus.messaging.core.domain.SearchSettings
import dev.bipinnatus.messaging.core.domain.SettingsRepository
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * MessageSearchViewModel 单元测试(方向 B 重设计票):
 * 六维过滤状态回写、查询合成去重、历史词条落点(保存开关门禁)、
 * 默认排序投影、空维快速路。用录制型 SearchRepository 替身观测合成查询,
 * 不触 Room(数据层语义在 RoomSearchRepositoryTest 锁定)。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageSearchViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var searchRepo: RecordingSearchRepository
    private lateinit var settingsRepo: FakeSettingsRepository
    private lateinit var viewModel: MessageSearchViewModel

    /** 搜索仓库录制替身:记录每次合成查询并返回空分页流。 */
    private class RecordingSearchRepository : SearchRepository {
        val queries = mutableListOf<MessageSearchQuery>()

        override fun searchMessagesPaged(
            query: MessageSearchQuery,
        ): Flow<PagingData<MessageSearchResult>> {
            queries += query
            return flowOf(PagingData.empty())
        }
    }

    /** 设置仓库替身:可控搜索设置流 + 词条调用录制(其余方法空转)。 */
    private class FakeSettingsRepository(
        initial: SearchSettings = SearchSettings(),
    ) : SettingsRepository {
        val settings = MutableStateFlow(initial)
        val recorded = mutableListOf<String>()
        val removed = mutableListOf<String>()
        var cleared = 0
        var saveEnabled: Boolean? = null
        var defaultSortDesc: Boolean? = null

        override fun observeSearchSettings(): Flow<SearchSettings> = settings

        override suspend fun setSaveRecentSearches(enabled: Boolean) {
            saveEnabled = enabled
            settings.value = settings.value.copy(
                saveRecentSearches = enabled,
                recentSearches = if (enabled) settings.value.recentSearches else emptyList(),
            )
        }

        override suspend fun setSearchDefaultSortDesc(descending: Boolean) {
            defaultSortDesc = descending
            settings.value = settings.value.copy(defaultSortDesc = descending)
        }

        override suspend fun recordRecentSearch(keyword: String) {
            recorded += keyword
        }

        override suspend fun removeRecentSearch(keyword: String) {
            removed += keyword
            settings.value = settings.value.copy(
                recentSearches = settings.value.recentSearches - keyword,
            )
        }

        override suspend fun clearRecentSearches() {
            cleared++
            settings.value = settings.value.copy(recentSearches = emptyList())
        }

        // 以下方法在本测试不参与(空转保证接口完整)。
        override suspend fun getGeneralSettings() =
            dev.bipinnatus.messaging.core.domain.GeneralSettings(
                isDefaultSmsApp = true,
                defaultSmsAppLabel = "",
                sendSound = true,
                swipeToDelete = false,
            )

        override fun observeSwipeToDelete(): Flow<Boolean> = flowOf(false)

        override suspend fun setSendSound(enabled: Boolean) = Unit

        override suspend fun setSwipeToDelete(enabled: Boolean) = Unit

        override fun observeSelfRows() =
            flowOf(emptyList<dev.bipinnatus.messaging.core.domain.SettingsSelfRow>())

        override suspend fun getSubscriptionSettings(subId: Int) =
            dev.bipinnatus.messaging.core.domain.SubscriptionSettings(
                subId = subId,
                groupMmsAllowed = true,
                deliveryReportsAllowed = true,
                groupMmsEnabled = true,
                displayPhoneNumber = "",
                autoRetrieveMms = true,
                autoRetrieveMmsWhenRoaming = false,
                deliveryReports = false,
                editable = true,
            )

        override suspend fun setGroupMms(subId: Int, enabled: Boolean) = Unit

        override suspend fun setPhoneNumber(subId: Int, rawInput: String) = Unit

        override suspend fun setAutoRetrieveMms(subId: Int, enabled: Boolean) = Unit

        override suspend fun setAutoRetrieveMmsWhenRoaming(subId: Int, enabled: Boolean) = Unit

        override suspend fun setDeliveryReports(subId: Int, enabled: Boolean) = Unit

        override suspend fun setSpamFilter(subId: Int, enabled: Boolean) = Unit

        override suspend fun getMmsTransportMode() =
            dev.bipinnatus.messaging.core.domain.MmsTransportPreference.AUTO

        override suspend fun setMmsTransportMode(mode: dev.bipinnatus.messaging.core.domain.MmsTransportPreference) = Unit
    }

    /** 会话仓库替身:仅订阅流被 VM 消费(恒空),其余方法按真实契约空转。 */
    private class FakeConversationRepository : ConversationRepository {
        override fun observeActiveSelfSubscriptions(): Flow<List<SelfSubscription>> =
            MutableStateFlow(emptyList())

        override fun observeConversations(
            archiveMode: dev.bipinnatus.messaging.core.domain.ArchiveMode,
        ): Flow<List<dev.bipinnatus.messaging.core.domain.Conversation>> =
            throw NotImplementedError()

        override fun observeMessages(conversationId: String) =
            throw NotImplementedError()

        override fun observeMessagesPaged(conversationId: String) =
            throw NotImplementedError()

        override suspend fun readMessageStreamOrder(conversationId: String) =
            throw NotImplementedError()

        override fun observeDraft(conversationId: String) = flowOf(null)

        override fun observeConversationListItems(
            archiveMode: dev.bipinnatus.messaging.core.domain.ArchiveMode,
        ) = throw NotImplementedError()

        override fun observeConversationListItemsPaged(
            archiveMode: dev.bipinnatus.messaging.core.domain.ArchiveMode,
        ) = throw NotImplementedError()

        override suspend fun archiveConversation(conversationId: String) = Unit

        override suspend fun unarchiveConversation(conversationId: String) = Unit

        override suspend fun deleteConversations(
            conversations: List<dev.bipinnatus.messaging.core.domain.ConversationDeletion>,
        ) = Unit

        override suspend fun markConversationRead(conversationId: String) = Unit

        override suspend fun markAllMessagesSeen() = Unit

        override suspend fun markConversationMessagesSeen(conversationId: String) = Unit

        override suspend fun setConversationFocus(conversationId: String) = Unit

        override suspend fun unsetConversationFocus() = Unit

        override fun observeConversationTitle(conversationId: String): Flow<String?> =
            flowOf(null)

        override suspend fun getOrCreateConversation(recipients: List<String>): String =
            throw NotImplementedError()

        override fun observeConversationParticipants(conversationId: String) =
            throw NotImplementedError()

        override fun observeConversationSelfParticipants(conversationId: String) =
            throw NotImplementedError()

        override fun observeBlockedParticipants() = flowOf(emptyList<dev.bipinnatus.messaging.core.domain.Participant>())

        override fun observeConversationOptions(conversationId: String) = flowOf(null)

        override suspend fun setDestinationBlocked(
            destination: String,
            blocked: Boolean,
            conversationId: String?,
        ) = Unit
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        searchRepo = RecordingSearchRepository()
        settingsRepo = FakeSettingsRepository()
        viewModel = MessageSearchViewModel(
            searchRepository = searchRepo,
            conversationRepository = FakeConversationRepository(),
            settingsRepository = settingsRepo,
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.pump() {
        runCurrent()
        advanceTimeBy(400)
        runCurrent()
    }

    /** 只推进到防抖窗口(300ms)之内:中间态不应落盘,断言「不记」用。 */
    private fun TestScope.pumpWithinDebounce() {
        runCurrent()
        advanceTimeBy(200)
        runCurrent()
    }

    @Test
    fun queryChange_propagatesToUiStateImmediately() = runTest(testDispatcher) {
        viewModel.onQueryChange("验证码")
        pump()

        assertEquals("验证码", viewModel.uiState.value.query)
        assertTrue(viewModel.uiState.value.facetActive)
    }

    @Test
    fun facetToggles_composeIntoRecordedQuery() = runTest(testDispatcher) {
        // 结果流为 cachedIn 冷流:不收集永不启动,须先在测试作用域挂上收集。
        backgroundScope.launch { viewModel.results.collect {} }

        viewModel.toggleSubscription(1)
        viewModel.setDirection(MessageSearchDirection.INCOMING)
        viewModel.toggleType(MessageContentKind.HAS_ATTACHMENT)
        viewModel.toggleReadState(MessageReadState.UNREAD)
        viewModel.toggleSenderKind(MessageSenderKind.SERVICE)
        viewModel.setTimeRange(MessageSearchTimeRange.Last7Days)
        viewModel.setSort(MessageSearchSort.OLDEST_FIRST)
        pump()

        val last = searchRepo.queries.last()
        assertEquals(setOf(1), last.subIds)
        assertEquals(MessageSearchDirection.INCOMING, last.direction)
        assertEquals(setOf(MessageContentKind.HAS_ATTACHMENT), last.types)
        assertEquals(setOf(MessageReadState.UNREAD), last.readStates)
        assertEquals(setOf(MessageSenderKind.SERVICE), last.senderKinds)
        assertEquals(MessageSearchTimeRange.Last7Days, last.timeRange)
        assertEquals(MessageSearchSort.OLDEST_FIRST, last.sort)

        val state = viewModel.uiState.value
        assertEquals(MessageSearchDirection.INCOMING, state.direction)
        assertEquals(setOf(MessageContentKind.HAS_ATTACHMENT), state.types)
        assertEquals(7, state.activeFilterCount)
    }

    @Test
    fun facetToggleTwice_clearsDimension() = runTest(testDispatcher) {
        viewModel.toggleType(MessageContentKind.TEXT)
        viewModel.toggleType(MessageContentKind.TEXT)
        pump()

        assertTrue(viewModel.uiState.value.types.isEmpty())
        assertEquals(0, viewModel.uiState.value.activeFilterCount)
    }

    @Test
    fun stableQuery_recordsRecentSearchOnceAfterDebounce() = runTest(testDispatcher) {
        viewModel.onQueryChange("验")
        pumpWithinDebounce()
        assertTrue(settingsRepo.recorded.isEmpty())

        viewModel.onQueryChange("验证码")
        pump()

        // 防抖落定后恰记一次(逐键中间态不落盘)。
        assertEquals(listOf("验证码"), settingsRepo.recorded)
    }

    @Test
    fun saveDisabled_skipsRecording() = runTest(testDispatcher) {
        settingsRepo.settings.value = SearchSettings(saveRecentSearches = false)
        pump()

        viewModel.onQueryChange("验证码")
        pump()

        assertTrue(settingsRepo.recorded.isEmpty())
        assertFalse(viewModel.uiState.value.recentSearchesEnabled)
        assertTrue(viewModel.uiState.value.recentSearches.isEmpty())
    }

    @Test
    fun blankQuery_recordsNothingAndClearsFacet() = runTest(testDispatcher) {
        viewModel.onQueryChange("验证码")
        pump()
        viewModel.onQueryChange("")
        pump()

        assertEquals(listOf("验证码"), settingsRepo.recorded)
        assertFalse(viewModel.uiState.value.facetActive)
    }

    @Test
    fun defaultSortDesc_settingSeedsSort() = runTest(testDispatcher) {
        settingsRepo.settings.value = SearchSettings(defaultSortDesc = false)
        pump()

        assertEquals(MessageSearchSort.OLDEST_FIRST, viewModel.uiState.value.sort)
    }

    @Test
    fun removeAndClearRecent_delegateToSettings() = runTest(testDispatcher) {
        settingsRepo.settings.value = SearchSettings(
            recentSearches = listOf("验证码", "会议"),
        )
        pump()

        viewModel.removeRecentSearch("验证码")
        pump()
        assertEquals(listOf("验证码"), settingsRepo.removed)

        viewModel.clearRecentSearches()
        pump()
        assertEquals(1, settingsRepo.cleared)
    }

    @Test
    fun setSaveRecentSearches_delegatesToSettings() = runTest(testDispatcher) {
        viewModel.setSaveRecentSearches(false)
        pump()

        assertEquals(false, settingsRepo.saveEnabled)
        assertFalse(viewModel.uiState.value.recentSearchesEnabled)
    }
}
