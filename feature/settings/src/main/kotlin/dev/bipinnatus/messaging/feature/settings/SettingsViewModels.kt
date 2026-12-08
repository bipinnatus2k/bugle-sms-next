package dev.bipinnatus.messaging.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.bipinnatus.messaging.core.domain.MmsTransportPreference
import dev.bipinnatus.messaging.core.domain.RcsAvailability
import dev.bipinnatus.messaging.core.domain.RcsClient
import dev.bipinnatus.messaging.core.domain.RcsControl
import dev.bipinnatus.messaging.core.domain.RcsControlResult
import dev.bipinnatus.messaging.core.domain.RcsEvent
import dev.bipinnatus.messaging.core.domain.RcsSubscriptionSwitchStore
import dev.bipinnatus.messaging.core.domain.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 设置三屏的 VM(S1/U5)。全部拉取式 + 乐观更新(开关本地即翻,落库异步;与旧
 * PreferenceFragmentCompat 的即时 SharedPreferences 行为对齐),宿主 onResume 调
 * [refreshXxx] 重取(默认短信应用状态等运行时值会变)。
 */
@HiltViewModel
class SettingsHubViewModel @Inject constructor(
    settingsRepository: SettingsRepository,
    rcsClient: RcsClient,
) : ViewModel() {

    /** 常规行 + (Provider 可用/降级时的)RCS 状态行 + 订阅行(u12/02)。 */
    val rows: StateFlow<List<SettingsHubRow>> =
        combine(
            settingsRepository.observeSelfRows(),
            rcsClient.observeState(RCS_PROVIDER_SUB_ID),
        ) { selfs, rcs ->
            buildList<SettingsHubRow> {
                add(SettingsHubRow.General)
                if (rcs.availability != RcsAvailability.UNAVAILABLE) {
                    add(
                        SettingsHubRow.Rcs(
                            title = rcs.providerLabel,
                            degraded = rcs.availability == RcsAvailability.DEGRADED,
                            contractVersion = rcs.contractVersion,
                            detail = rcs.detail,
                        ),
                    )
                }
                selfs.forEach { add(SettingsHubRow.Subscription(it.subId, it.title, it.detail)) }
            }
        }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private companion object {
        /** 机器级 RCS 状态(可用性是 Provider 全局的;-1 = 不属于任何订阅)。 */
        const val RCS_PROVIDER_SUB_ID = -1
    }
}

@HiltViewModel
class GeneralSettingsViewModel @Inject constructor(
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

}

@HiltViewModel(assistedFactory = PerSubscriptionSettingsViewModel.Factory::class)
class PerSubscriptionSettingsViewModel @AssistedInject constructor(
    private val settingsRepository: SettingsRepository,
    private val rcsClient: RcsClient,
    private val rcsSwitchStore: RcsSubscriptionSwitchStore,
    @Assisted val subId: Int,
) : ViewModel() {

    private val _state = MutableStateFlow(SubscriptionSettingsUiState())
    val state: StateFlow<SubscriptionSettingsUiState> = _state.asStateFlow()

    init {
        // u12/06: availability/registration/provisioning for this subscription.
        viewModelScope.launch {
            rcsClient.observeState(subId).collect { rcs ->
                _state.update {
                    it.copy(
                        rcsAvailable = rcs.availability != RcsAvailability.UNAVAILABLE,
                        rcsProvisioningSupported = rcs.provisioningSupported,
                        rcsRegistration = rcs.registration,
                        rcsProvisioning = rcs.provisioning,
                    )
                }
            }
        }
        viewModelScope.launch {
            rcsSwitchStore.observeEnabled(subId).collect { enabled ->
                _state.update { it.copy(rcsEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            rcsClient.events.collect { event ->
                when (event) {
                    is RcsEvent.OtpRequired ->
                        if (event.subId == subId) {
                            _state.update { it.copy(rcsOtpRequired = true) }
                        }

                    is RcsEvent.TosRequired ->
                        if (event.subId == subId) {
                            _state.update { it.copy(rcsTosId = event.tosId) }
                        }

                    else -> Unit
                }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val s = settingsRepository.getSubscriptionSettings(subId)
            _state.update {
                it.copy(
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
    }

    // ---- u12/06:RCS 每订阅开关 + provisioning ----

    fun setRcsEnabled(enabled: Boolean) {
        _state.update { it.copy(rcsEnabled = enabled) }
        viewModelScope.launch {
            rcsSwitchStore.setEnabled(subId, enabled)
            val command = if (enabled) {
                RcsControl.StartSubscription(subId)
            } else {
                RcsControl.StopSubscription(subId)
            }
            rcsClient.control(command)
        }
    }

    /** OTP 只经本入口送 Provider;不写 Room、不进日志。 */
    fun submitRcsOtp(otp: String) {
        viewModelScope.launch {
            when (val result = rcsClient.control(RcsControl.SubmitOtp(subId, otp))) {
                is RcsControlResult.Rejected ->
                    _state.update { it.copy(rcsOtpError = result.detail) }

                RcsControlResult.Success ->
                    _state.update { it.copy(rcsOtpRequired = false, rcsOtpError = null) }

                RcsControlResult.Unsupported ->
                    _state.update {
                        it.copy(
                            rcsOtpRequired = false,
                            rcsOtpError = null,
                            rcsProvisioningSupported = false,
                        )
                    }
            }
        }
    }

    fun dismissRcsOtp() {
        _state.update { it.copy(rcsOtpRequired = false, rcsOtpError = null) }
    }

    fun submitRcsTos(accepted: Boolean) {
        val tosId = _state.value.rcsTosId ?: return
        _state.update { it.copy(rcsTosId = null) }
        viewModelScope.launch {
            rcsClient.control(RcsControl.SubmitTosConsent(subId, tosId, accepted))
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
