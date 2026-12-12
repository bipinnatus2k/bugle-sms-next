package dev.bipinnatus.messaging.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.bipinnatus.messaging.core.domain.MmsTransportPreference
import dev.bipinnatus.messaging.core.domain.SearchSettings
import dev.bipinnatus.messaging.core.domain.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 设置三屏的 VM(S1/U5)。全部拉取式 + 乐观更新(开关本地即翻,落库异步;与旧
 * PreferenceFragmentCompat 的即时 SharedPreferences 行为对齐),宿主 onResume 调
 * [refreshXxx] 重取(默认短信应用状态等运行时值会变)。
 */
@HiltViewModel
class SettingsHubViewModel @Inject constructor(settingsRepository: SettingsRepository) : ViewModel() {

    /** 常规行 + 订阅行(排布语义在仓库层,旧 SettingsData.getSettingsItems)。 */
    val rows: StateFlow<List<SettingsHubRow>> =
        settingsRepository.observeSelfRows()
            .map { selfs ->
                listOf(SettingsHubRow.General) +
                    selfs.map { SettingsHubRow.Subscription(it.subId, it.title, it.detail) }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())



}

@HiltViewModel
class GeneralSettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(GeneralSettingsUiState())

    /**
     * 搜索设置子状态(方向 B):保存开关与默认排序同经 [SettingsRepository] 活流;
     * 本状态只投影这两个布尔,词条本身不进设置页(设置页不展示历史内容)。
     */
    private val searchSettings: StateFlow<SearchSettings> =
        settingsRepository.observeSearchSettings()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.Eagerly,
                initialValue = SearchSettings(),
            )

    val state: StateFlow<GeneralSettingsUiState> = combine(
        _state.asStateFlow(),
        searchSettings,
    ) { general, search ->
        general.copy(
            saveRecentSearches = search.saveRecentSearches,
            searchDefaultSortDesc = search.defaultSortDesc,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = GeneralSettingsUiState(),
    )

    /** onResume 重取(旧 updateSmsEnabledPreferences 的运行时刷新语义)。 */
    fun refresh() {
        viewModelScope.launch {
            val s = settingsRepository.getGeneralSettings()
            _state.value = GeneralSettingsUiState(
                isDefaultSmsApp = s.isDefaultSmsApp,
                defaultSmsAppLabel = s.defaultSmsAppLabel,
                sendSound = s.sendSound,
                swipeToDelete = s.swipeToDelete,
                transportMode = settingsRepository.getMmsTransportMode(),
            )
        }
    }

    fun setSendSound(enabled: Boolean) {
        _state.value = _state.value.copy(sendSound = enabled)
        viewModelScope.launch { settingsRepository.setSendSound(enabled) }
    }

    fun setSwipeToDelete(enabled: Boolean) {
        _state.value = _state.value.copy(swipeToDelete = enabled)
        viewModelScope.launch { settingsRepository.setSwipeToDelete(enabled) }
    }

    fun setTransportMode(mode: MmsTransportPreference) {
        _state.value = _state.value.copy(transportMode = mode)
        viewModelScope.launch { settingsRepository.setMmsTransportMode(mode) }
    }

    /** 方向 B:保存最近搜索开关(关闭时仓库同步清历史,见 SettingsRepository 契约)。 */
    fun setSaveRecentSearches(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setSaveRecentSearches(enabled) }
    }

    /** 方向 B:搜索结果默认排序(true = 时间倒序最新在前)。 */
    fun setSearchDefaultSortDesc(descending: Boolean) {
        viewModelScope.launch { settingsRepository.setSearchDefaultSortDesc(descending) }
    }

}

@HiltViewModel(assistedFactory = PerSubscriptionSettingsViewModel.Factory::class)
class PerSubscriptionSettingsViewModel @AssistedInject constructor(
    private val settingsRepository: SettingsRepository,
    @Assisted val subId: Int,
) : ViewModel() {

    private val _state = MutableStateFlow(SubscriptionSettingsUiState())
    val state: StateFlow<SubscriptionSettingsUiState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            val s = settingsRepository.getSubscriptionSettings(subId)
            _state.value = SubscriptionSettingsUiState(
                loaded = true,
                groupMmsAllowed = s.groupMmsAllowed,
                deliveryReportsAllowed = s.deliveryReportsAllowed,
                groupMmsEnabled = s.groupMmsEnabled,
                displayPhoneNumber = s.displayPhoneNumber,
                autoRetrieveMms = s.autoRetrieveMms,
                autoRetrieveMmsWhenRoaming = s.autoRetrieveMmsWhenRoaming,
                deliveryReports = s.deliveryReports,
                spamFilterEnabled = s.spamFilterEnabled,
                editable = s.editable,
            )
        }
    }

    fun setGroupMms(enabled: Boolean) {
        _state.value = _state.value.copy(groupMmsEnabled = enabled)
        viewModelScope.launch { settingsRepository.setGroupMms(subId, enabled) }
    }

    /** 号码对话框确认(空输入=清除为默认;canonical/刷新逻辑在仓库,旧 setText+监听器)。 */
    fun setPhoneNumber(rawInput: String) {
        viewModelScope.launch {
            settingsRepository.setPhoneNumber(subId, rawInput)
            refresh()
        }
    }

    fun setAutoRetrieveMms(enabled: Boolean) {
        _state.value = _state.value.copy(autoRetrieveMms = enabled)
        viewModelScope.launch { settingsRepository.setAutoRetrieveMms(subId, enabled) }
    }

    fun setAutoRetrieveMmsWhenRoaming(enabled: Boolean) {
        _state.value = _state.value.copy(autoRetrieveMmsWhenRoaming = enabled)
        viewModelScope.launch { settingsRepository.setAutoRetrieveMmsWhenRoaming(subId, enabled) }
    }

    fun setDeliveryReports(enabled: Boolean) {
        _state.value = _state.value.copy(deliveryReports = enabled)
        viewModelScope.launch { settingsRepository.setDeliveryReports(subId, enabled) }
    }

    /** u9:垃圾拦截开关(只门禁拦截;验证码提取随分析照跑,不受此门)。 */
    fun setSpamFilter(enabled: Boolean) {
        _state.value = _state.value.copy(spamFilterEnabled = enabled)
        viewModelScope.launch { settingsRepository.setSpamFilter(subId, enabled) }
    }

    @AssistedFactory
    interface Factory {
        fun create(subId: Int): PerSubscriptionSettingsViewModel
    }
}
