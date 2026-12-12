package dev.bipinnatus.messaging.feature.settings

import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import dev.bipinnatus.messaging.core.domain.GeneralSettings
import dev.bipinnatus.messaging.core.domain.MmsTransportPreference
import dev.bipinnatus.messaging.core.domain.SettingsRepository
import dev.bipinnatus.messaging.core.domain.SettingsSelfRow
import dev.bipinnatus.messaging.core.domain.SubscriptionSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 冒烟:三块设置屏在 Robolectric + Compose 下可渲染、行齐全(S1/U5)。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsScreenSmokeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeRepos : SettingsRepository {
        // S10/T10.6 补接口新成员(滑动偏好活流;本测试不触达)。
        override fun observeSwipeToDelete(): kotlinx.coroutines.flow.Flow<Boolean> =
            kotlinx.coroutines.flow.flowOf(false)

        val selfRows = MutableStateFlow<List<SettingsSelfRow>>(emptyList())
        override fun observeSelfRows(): Flow<List<SettingsSelfRow>> = selfRows
        override suspend fun getGeneralSettings() = GeneralSettings(
            isDefaultSmsApp = false, defaultSmsAppLabel = "Messages",
            sendSound = true, swipeToDelete = false,
        )

        override suspend fun setSendSound(enabled: Boolean) = Unit
        override suspend fun setSwipeToDelete(enabled: Boolean) = Unit
        override suspend fun getSubscriptionSettings(subId: Int) = SubscriptionSettings(
            subId = subId, groupMmsAllowed = true, deliveryReportsAllowed = true,
            groupMmsEnabled = true, displayPhoneNumber = "+8610086",
            autoRetrieveMms = true, autoRetrieveMmsWhenRoaming = false,
            deliveryReports = false, editable = true,
        )

        override suspend fun setGroupMms(subId: Int, enabled: Boolean) = Unit
        override suspend fun setPhoneNumber(subId: Int, rawInput: String) = Unit
        override suspend fun setAutoRetrieveMms(subId: Int, enabled: Boolean) = Unit
        override suspend fun setAutoRetrieveMmsWhenRoaming(subId: Int, enabled: Boolean) = Unit
        override suspend fun setDeliveryReports(subId: Int, enabled: Boolean) = Unit

        // 补接口新成员(u9)。
        override suspend fun setSpamFilter(subId: Int, enabled: Boolean) = Unit
        override suspend fun getMmsTransportMode() = MmsTransportPreference.AUTO
        override suspend fun setMmsTransportMode(mode: MmsTransportPreference) = Unit

        override fun observeSearchSettings() = kotlinx.coroutines.flow.flowOf(
            dev.bipinnatus.messaging.core.domain.SearchSettings(),
        )
        override suspend fun setSaveRecentSearches(enabled: Boolean) = Unit
        override suspend fun setSearchDefaultSortDesc(descending: Boolean) = Unit
        override suspend fun recordRecentSearch(keyword: String) = Unit
        override suspend fun removeRecentSearch(keyword: String) = Unit
        override suspend fun clearRecentSearches() = Unit
    }

    @Test
    fun hubScreen_rendersGeneralRow_andSubscriptionRows() {
        val repos = FakeRepos()
        repos.selfRows.value = listOf(SettingsSelfRow(0, "SIM 卡 “卡一”", "+8610086"))
        composeRule.setContent {
            val vm = SettingsHubViewModel(repos)
            SettingsHubScreen(
                viewModel = vm,
                onGeneralClick = {}, onSubscriptionClick = { _, _ -> }, onBack = {},
            )
        }
        composeRule.onNodeWithText("General").assertExists()
        composeRule.onNodeWithText("SIM 卡 “卡一”").assertExists()
        composeRule.onNodeWithText("+8610086").assertExists()
    }

    @Test
    fun generalScreen_rendersRows_includingTransportRadios() {
        composeRule.setContent {
            val vm = GeneralSettingsViewModel(FakeRepos())
            GeneralSettingsScreen(
                viewModel = vm,
                title = "Settings",
                showAdvanced = true,
                onMakeDefaultSmsApp = {}, onOpenSystemNotifications = {},
                onOpenAdvanced = {}, onOpenLicense = {}, onBack = {},
            )
        }
        composeRule.onNodeWithText("Default SMS app").assertExists()
        composeRule.onNodeWithText("Outgoing message sounds").assertExists()
        composeRule.onNodeWithText("Notifications").assertExists()
        composeRule.onNodeWithText("MMS transport").assertExists()
        // 视口外的行需先滚动到目标节点再断言(LazyColumn 只组合可见项)。
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("In-app HTTP only"))
        composeRule.onNodeWithText("In-app HTTP only").assertExists()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("Advanced settings"))
        composeRule.onNodeWithText("Advanced settings").assertExists()
    }

    @Test
    fun perSubScreen_rendersMmsRows_withCarrierGates() {
        composeRule.setContent {
            val vm = PerSubscriptionSettingsViewModel(FakeRepos(), subId = 0)
            PerSubscriptionSettingsScreen(
                viewModel = vm, title = "SIM 卡 “卡一”", onBack = {},
            )
        }
        composeRule.onNodeWithText("Group messaging").assertExists()
        composeRule.onNodeWithText("Your phone number").assertExists()
        composeRule.onNodeWithText("Auto-retrieve").assertExists()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasText("SMS delivery reports"))
        composeRule.onNodeWithText("SMS delivery reports").assertExists()
    }
}
