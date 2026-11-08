package dev.bipinnatus.messaging.feature.contactpicker

import androidx.paging.PagingData
import androidx.paging.testing.asSnapshot
import app.cash.turbine.test
import dev.bipinnatus.messaging.core.domain.ContactEntry
import dev.bipinnatus.messaging.core.domain.ContactRepository
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** S2/U3 选人 VM 测试(fake 仓库;建会话事务语义由 :app 桥的 legacy 锚点保证)。 */
@OptIn(ExperimentalCoroutinesApi::class)
class ContactPickerViewModelTest {

    private class FakeContacts : ContactRepository {
        var limit = 20
        val possible = mutableSetOf<String>()

        override suspend fun frequentContacts(): List<ContactEntry> = listOf(
            entry(1, "Alice", "+8610001"),
        )

        // S10/T10.3 补接口新成员(联系人分页读面;fake 全量单页)。
        val allRows = listOf(
            entry(1, "Alice", "+8610001"),
            entry(2, "Bob", "+8610002"),
        )

        override fun allContactsPaged(): kotlinx.coroutines.flow.Flow<PagingData<ContactEntry>> =
            staticPagedFlow(allRows)

        override fun searchContactsPaged(query: String): kotlinx.coroutines.flow.Flow<PagingData<ContactEntry>> =
            staticPagedFlow(
                if (query.isBlank()) {
                    emptyList()
                } else {
                    allRows.filter { it.displayName.contains(query, ignoreCase = true) }
                },
            )

        override fun isPossibleDestination(raw: String): Boolean = raw in possible

        override fun recipientLimit(): Int = limit

        fun entry(id: Long, name: String, dest: String) =
            ContactEntry(id, "lookup-$id", name, dest, null)
    }

    private class FakeConversations : ConversationRepository {
        val created = mutableListOf<List<String>>()
        var failNext = false
        override suspend fun getOrCreateConversation(recipients: List<String>): String {
            if (failNext) throw IllegalStateException("boom")
            created += recipients
            return "conv-9"
        }

        // 其余面不参与本测试。
        override fun observeConversations(archiveMode: dev.bipinnatus.messaging.core.domain.ArchiveMode):
            kotlinx.coroutines.flow.Flow<List<dev.bipinnatus.messaging.core.domain.Conversation>> =
            kotlinx.coroutines.flow.flowOf(emptyList())
        override fun observeConversationListItems(archiveMode: dev.bipinnatus.messaging.core.domain.ArchiveMode):
            kotlinx.coroutines.flow.Flow<List<dev.bipinnatus.messaging.core.domain.ConversationListItem>> =
            kotlinx.coroutines.flow.flowOf(emptyList())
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

    override fun observeMessages(conversationId: String):
            kotlinx.coroutines.flow.Flow<List<dev.bipinnatus.messaging.core.domain.Message>> =
            kotlinx.coroutines.flow.flowOf(emptyList())
        override fun observeDraft(conversationId: String):
            kotlinx.coroutines.flow.Flow<dev.bipinnatus.messaging.core.domain.Draft?> =
            kotlinx.coroutines.flow.flowOf(null)
        override fun observeConversationTitle(conversationId: String):
            kotlinx.coroutines.flow.Flow<String?> = kotlinx.coroutines.flow.flowOf(null)
        override fun observeActiveSelfSubscriptions():
            kotlinx.coroutines.flow.Flow<List<dev.bipinnatus.messaging.core.domain.SelfSubscription>> =
            kotlinx.coroutines.flow.flowOf(emptyList())
        override suspend fun archiveConversation(conversationId: String) = Unit
        override suspend fun unarchiveConversation(conversationId: String) = Unit
        override suspend fun deleteConversations(conversations: List<dev.bipinnatus.messaging.core.domain.ConversationDeletion>) = Unit
        override suspend fun markConversationRead(conversationId: String) = Unit
        // S13② 接口新成员(本 fake 不触达)。
        override suspend fun markAllMessagesSeen() = Unit
        override suspend fun markConversationMessagesSeen(conversationId: String) = Unit
        override suspend fun setConversationFocus(conversationId: String) = Unit
        override suspend fun unsetConversationFocus() = Unit
        // S7a P3/P4 补接口新成员(不参与本测试)。
        override fun observeConversationParticipants(conversationId: String):
            kotlinx.coroutines.flow.Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> =
            kotlinx.coroutines.flow.flowOf(emptyList())
        override fun observeConversationSelfParticipants(conversationId: String):
            kotlinx.coroutines.flow.Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> =
            kotlinx.coroutines.flow.flowOf(emptyList())
        override fun observeBlockedParticipants():
            kotlinx.coroutines.flow.Flow<List<dev.bipinnatus.messaging.core.domain.Participant>> =
            kotlinx.coroutines.flow.flowOf(emptyList())
        override fun observeConversationOptions(conversationId: String):
            kotlinx.coroutines.flow.Flow<dev.bipinnatus.messaging.core.domain.ConversationOptions?> =
            kotlinx.coroutines.flow.flowOf(null)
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
    fun setUp() { Dispatchers.setMain(dispatcher) }

    @After
    fun tearDown() { Dispatchers.resetMain() }

    private fun viewModel() = ContactPickerViewModel(contacts, conversations)

    @Test
    fun init_loadsFrequent_andPagedAllRows() = runTest(dispatcher) {
        val vm = viewModel()
        runCurrent()
        assertEquals(listOf("+8610001"), vm.state.value.frequent.map { it.destination })
        // 全表行走分页读面(S10/T10.3):快照 = 全量行(SORT 序,fake 保序)。
        val snapshot = vm.contactRows.asSnapshot()
        assertEquals(listOf("+8610001", "+8610002"), snapshot.map { it.destination })
    }

    @Test
    fun addContact_dedupesByDestination() = runTest(dispatcher) {
        val vm = viewModel()
        vm.addContact(FakeContacts().entry(1, "Alice", "+8610001"))
        vm.addContact(FakeContacts().entry(1, "Alice", "+8610001"))
        assertEquals(1, vm.state.value.chips.size)
    }

    @Test
    fun addContact_rejectsAtLimit_withTooManyEvent() = runTest(dispatcher) {
        contacts.limit = 1
        val vm = viewModel()
        vm.events.test {
            vm.addContact(FakeContacts().entry(1, "Alice", "+8610001"))
            vm.addContact(FakeContacts().entry(2, "Bob", "+8610002"))
            assertEquals(ContactPickerEvent.TooManyParticipants, awaitItem())
            assertEquals(1, vm.state.value.chips.size)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun queryConfirm_validRaw_addsChipAndClearsQuery() = runTest(dispatcher) {
        contacts.possible += "+8613900001111"
        val vm = viewModel()
        vm.onQueryChange("+8613900001111")
        vm.onQueryConfirm()
        assertEquals(1, vm.state.value.chips.size)
        assertEquals("+8613900001111", vm.state.value.chips.single().destination)
        assertEquals("", vm.state.value.query)
    }

    @Test
    fun queryConfirm_invalid_emitsInvalidEvent() = runTest(dispatcher) {
        val vm = viewModel()
        vm.events.test {
            vm.onQueryChange("not-a-number")
            vm.onQueryConfirm()
            val event = awaitItem()
            assertTrue(event is ContactPickerEvent.InvalidDestination)
            assertEquals(0, vm.state.value.chips.size)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun search_pagedResultsFollowQuery() = runTest(dispatcher) {
        // 搜索走分页读面(S10/T10.3):query 变化 → flatMapLatest 切代,快照只含
        // 当前 query 的结果(旧"结果只对发起 query 生效"语义的分页承载)。
        val vm = viewModel()
        vm.onQueryChange("Al")
        val snapshot = vm.contactRows.asSnapshot()
        assertEquals(listOf("+8610001"), snapshot.map { it.destination })
    }

    @Test
    fun confirmCreate_passesChipDestinations_emitsCreated() = runTest(dispatcher) {
        contacts.possible += "+8613900001111"
        val vm = viewModel()
        vm.addContact(FakeContacts().entry(2, "Bob", "+8610002"))
        vm.onQueryChange("+8613900001111")
        vm.onQueryConfirm()
        vm.events.test {
            vm.confirmCreate()
            runCurrent()
            assertEquals(listOf(listOf("+8610002", "+8613900001111")), conversations.created)
            assertEquals(
                ContactPickerEvent.ConversationCreated("conv-9"),
                awaitItem(),
            )
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun confirmCreate_failure_emitsCreateFailed_andAllowsRetry() = runTest(dispatcher) {
        conversations.failNext = true
        val vm = viewModel()
        vm.addContact(FakeContacts().entry(2, "Bob", "+8610002"))
        vm.events.test {
            vm.confirmCreate()
            runCurrent()
            assertEquals(ContactPickerEvent.CreateFailed, awaitItem())
            assertEquals(false, vm.state.value.creating)
            cancelAndIgnoreRemainingEvents()
        }
        conversations.failNext = false
        vm.confirmCreate()
        runCurrent()
        assertEquals(1, conversations.created.size)
    }

    @Test
    fun removeChip_removesByDestination() = runTest(dispatcher) {
        val vm = viewModel()
        vm.addContact(FakeContacts().entry(2, "Bob", "+8610002"))
        vm.removeChip("+8610002")
        assertEquals(0, vm.state.value.chips.size)
    }
}
