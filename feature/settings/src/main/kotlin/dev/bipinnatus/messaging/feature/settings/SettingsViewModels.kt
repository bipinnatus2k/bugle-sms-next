package dev.bipinnatus.messaging.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bipinnatus.messaging.core.domain.MmsTransportPreference
import dev.bipinnatus.messaging.core.domain.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * 设置三屏的 VM(S1/U5)。全部拉取式 + 乐观更新(开关本地即翻,落库异步;与旧
 * PreferenceFragmentCompat 的即时 SharedPreferences 行为对齐),宿主 onResume 调
 * [refreshXxx] 重取(默认短信应用状态等运行时值会变)。
 */
class SettingsHubViewModel(settingsRepository: SettingsRepository) : ViewModel() {

    /** 常规行 + 订阅行(排布语义在仓库层,旧 SettingsData.getSettingsItems)。 */
    val rows: StateFlow<List<SettingsHubRow>> =
        settingsRepository.observeSelfRows()
            .map { selfs ->
                listOf(SettingsHubRow.General) +
                    selfs.map { SettingsHubRow.Subscription(it.subId, it.title, it.detail) }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    companion object {
        fun factory(settingsRepository: SettingsRepository) = ViewModelFactory(settingsRepository)
    }

    class ViewModelFactory(
        private val settingsRepository: SettingsRepository,
    ) : androidx.lifecycle.ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            SettingsHubViewModel(settingsRepository) as T
    }
}

class GeneralSettingsViewModel(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(GeneralSettingsUiState())
    val state: StateFlow<GeneralSettingsUiState> = _state.asStateFlow()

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

    companion object {
        fun factory(settingsRepository: SettingsRepository) =
            ViewModelFactory(settingsRepository)
    }

    class ViewModelFactory(
        private val settingsRepository: SettingsRepository,
    ) : androidx.lifecycle.ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            GeneralSettingsViewModel(settingsRepository) as T
    }
}

class PerSubscriptionSettingsViewModel(
    private val settingsRepository: SettingsRepository,
    val subId: Int,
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

    companion object {
        fun factory(settingsRepository: SettingsRepository, subId: Int) =
            ViewModelFactory(settingsRepository, subId)
    }

    class ViewModelFactory(
        private val settingsRepository: SettingsRepository,
        private val subId: Int,
    ) : androidx.lifecycle.ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            PerSubscriptionSettingsViewModel(settingsRepository, subId) as T
    }
}
