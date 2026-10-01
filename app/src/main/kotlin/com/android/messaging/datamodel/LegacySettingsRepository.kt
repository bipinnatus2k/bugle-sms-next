package com.android.messaging.datamodel

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.android.messaging.R
import com.android.messaging.datamodel.data.ParticipantData
import com.android.messaging.sms.MmsConfig
import com.android.messaging.util.BuglePrefs
import com.android.messaging.util.PhoneUtils
import dagger.Module
import dagger.Binds
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.domain.GeneralSettings
import dev.bipinnatus.messaging.core.domain.MmsTransportPreference
import dev.bipinnatus.messaging.core.domain.SettingsRepository
import dev.bipinnatus.messaging.core.domain.SettingsSelfRow
import dev.bipinnatus.messaging.core.domain.SubscriptionSettings
import dev.bipinnatus.messaging.core.mmsprotocol.selector.MmsTransportMode
import dev.bipinnatus.messaging.core.mmsprotocol.selector.TransportModeStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/**
 * S1/U5 设置域的 :app 侧真绑定(委托缝纪律:偏好读写全部落在旧 `BuglePrefs`/旧键,
 * 发送与下载链路读同一份存储 → 零漂移;行号锚点见各方法注释)。
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class LegacySettingsModule {

    @Binds
    @Singleton
    abstract fun settingsRepository(impl: LegacySettingsRepositoryImpl): SettingsRepository
}

class LegacySettingsRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : SettingsRepository {

    override suspend fun getGeneralSettings(): GeneralSettings = withContext(Dispatchers.IO) {
        val prefs = BuglePrefs.getApplicationPrefs()
        val res = context.resources
        val isDefault = PhoneUtils.getDefault().isDefaultSmsApp()
        // 旧 updateSmsEnabledPreferences:摘要 = "当前默认应用名";空则回退本应用名。
        val label = PhoneUtils.getDefault().getDefaultSmsAppLabel()
            .ifEmpty { context.getString(R.string.app_name) }
        GeneralSettings(
            isDefaultSmsApp = isDefault,
            defaultSmsAppLabel = label,
            sendSound = prefs.getBoolean(
                res.getString(R.string.send_sound_pref_key),
                res.getBoolean(R.bool.send_sound_pref_default),
            ),
            swipeToDelete = prefs.getBoolean(
                res.getString(R.string.swipe_right_deletes_conversation_key),
                false, /* 旧 XML defaultValue=false */
            ),
        )
    }

    override suspend fun setSendSound(enabled: Boolean) {
        BuglePrefs.getApplicationPrefs().putBoolean(
            context.getString(R.string.send_sound_pref_key), enabled)
    }

    override suspend fun setSwipeToDelete(enabled: Boolean) {
        BuglePrefs.getApplicationPrefs().putBoolean(
            context.getString(R.string.swipe_right_deletes_conversation_key), enabled)
    }

    /**
     * hub 行(旧 SettingsData.getSettingsItems,SettingsData.java:197-225):
     * 活动非默认卡 >1 → 每卡一行 "SIM 卡 “名”";==1 → 单行"高级设置";无 → subId=-1 的"高级设置"。
     */
    override fun observeSelfRows(): Flow<List<SettingsSelfRow>> = flow {
        emit(withContext(Dispatchers.IO) { querySelfRows() })
    }.flowOn(Dispatchers.IO)

    private fun querySelfRows(): List<SettingsSelfRow> {
        // 旧 SettingsData loader:participants WHERE sub_id <> -2(SettingsData.java:141-146)。
        data class Self(val subId: Int, val name: String?, val display: String?)

        val selfs = mutableListOf<Self>()
        DataModel.get().getDatabase().rawQuery(
            "SELECT sub_id, subscription_name, display_destination FROM participants " +
                "WHERE sub_id <> ?",
            arrayOf(ParticipantData.OTHER_THAN_SELF_SUB_ID.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                val subIdIdx = c.getColumnIndexOrThrow("sub_id")
                selfs += Self(
                    subId = c.getInt(subIdIdx),
                    name = c.getString(c.getColumnIndexOrThrow("subscription_name")),
                    display = c.getString(c.getColumnIndexOrThrow("display_destination")),
                )
            }
        }
        // 活动性以系统订阅列表为准(旧 ParticipantData.isActiveSubscription 的语义等价)。
        val activeSubIds = PhoneUtils.getDefault().getActiveSubscriptionInfoList()
            ?.map { it.subscriptionId }?.toSet() ?: emptySet()
        val activeNonDefault = selfs.filter { it.subId >= 0 && it.subId in activeSubIds }
        val unknownNumber = context.getString(R.string.sim_settings_unknown_number)
        return when {
            activeNonDefault.size > 1 -> activeNonDefault.map { self ->
                SettingsSelfRow(
                    subId = self.subId,
                    title = context.getString(
                        R.string.sim_specific_settings, self.name.orEmpty()),
                    detail = self.display?.takeIf { it.isNotEmpty() } ?: unknownNumber,
                )
            }

            activeNonDefault.size == 1 -> listOf(
                SettingsSelfRow(
                    subId = activeNonDefault.single().subId,
                    title = context.getString(R.string.advanced_settings_activity_title),
                    detail = activeNonDefault.single().display
                        ?.takeIf { it.isNotEmpty() } ?: unknownNumber,
                ),
            )

            else -> listOf(
                SettingsSelfRow(
                    subId = ParticipantData.DEFAULT_SELF_SUB_ID,
                    title = context.getString(R.string.advanced_settings_activity_title),
                    detail = "",
                ),
            )
        }
    }

    override suspend fun getSubscriptionSettings(subId: Int): SubscriptionSettings =
        withContext(Dispatchers.IO) {
            val subPrefs = BuglePrefs.getSubscriptionPrefs(subId)
            val res = context.resources
            val phoneUtils = PhoneUtils.get(subId)
            // 号码展示(旧 PhoneNumberPreference.getSummary):偏好值优先,canonical 兜底,格式化。
            val stored = subPrefs.getString(
                res.getString(R.string.mms_phone_number_pref_key), "").orEmpty()
            val fallback = phoneUtils.getCanonicalForSelf(false /* allowOverride */)
            val display = when {
                stored.isNotEmpty() -> phoneUtils.formatForDisplay(stored)
                fallback.isNotEmpty() -> phoneUtils.formatForDisplay(fallback)
                else -> ""
            }
            SubscriptionSettings(
                subId = subId,
                groupMmsAllowed = MmsConfig.get(subId).getGroupMmsEnabled(),
                deliveryReportsAllowed = MmsConfig.get(subId).getSMSDeliveryReportsEnabled(),
                groupMmsEnabled = subPrefs.getBoolean(
                    res.getString(R.string.group_mms_pref_key),
                    res.getBoolean(R.bool.group_mms_pref_default),
                ),
                displayPhoneNumber = display,
                autoRetrieveMms = subPrefs.getBoolean(
                    res.getString(R.string.auto_retrieve_mms_pref_key),
                    res.getBoolean(R.bool.auto_retrieve_mms_pref_default),
                ),
                autoRetrieveMmsWhenRoaming = subPrefs.getBoolean(
                    res.getString(R.string.auto_retrieve_mms_when_roaming_pref_key),
                    res.getBoolean(R.bool.auto_retrieve_mms_when_roaming_pref_default),
                ),
                deliveryReports = subPrefs.getBoolean(
                    res.getString(R.string.delivery_reports_pref_key),
                    res.getBoolean(R.bool.delivery_reports_pref_default),
                ),
                editable = PhoneUtils.getDefault().isDefaultSmsApp(),
            )
        }

    override suspend fun setGroupMms(subId: Int, enabled: Boolean) {
        // 旧 GroupMmsSettingDialog.changeGroupMmsSettings 的落点,同一偏好同一键。
        BuglePrefs.getSubscriptionPrefs(subId).putBoolean(
            context.getString(R.string.group_mms_pref_key), enabled)
    }

    override suspend fun setPhoneNumber(subId: Int, rawInput: String) {
        withContext(Dispatchers.IO) {
            val subPrefs = BuglePrefs.getSubscriptionPrefs(subId)
            val key = context.getString(R.string.mms_phone_number_pref_key)
            val phoneUtils = PhoneUtils.get(subId)
            val canonicalDefault = phoneUtils.getCanonicalBySystemLocale(
                phoneUtils.getCanonicalForSelf(false /* allowOverride */))
            val canonicalInput = phoneUtils.getCanonicalBySystemLocale(rawInput)
            // 旧 PhoneNumberPreference.setText:与默认号码 canonical 等值 → 清除偏好;
            // 否则落值(PerSubscriptionSettingsFragment.onSharedPreferenceChanged 的空值分支)。
            if (rawInput.isEmpty() || canonicalInput == canonicalDefault) {
                subPrefs.remove(key)
            } else {
                subPrefs.putString(key, rawInput)
            }
            // 旧 onSharedPreferenceChanged:号码变化后刷新 self 参与者(UI 各处同步)。
            ParticipantRefresh.refreshSelfParticipants()
        }
    }

    override suspend fun setAutoRetrieveMms(subId: Int, enabled: Boolean) {
        BuglePrefs.getSubscriptionPrefs(subId).putBoolean(
            context.getString(R.string.auto_retrieve_mms_pref_key), enabled)
    }

    override suspend fun setAutoRetrieveMmsWhenRoaming(subId: Int, enabled: Boolean) {
        BuglePrefs.getSubscriptionPrefs(subId).putBoolean(
            context.getString(R.string.auto_retrieve_mms_when_roaming_pref_key), enabled)
    }

    override suspend fun setDeliveryReports(subId: Int, enabled: Boolean) {
        BuglePrefs.getSubscriptionPrefs(subId).putBoolean(
            context.getString(R.string.delivery_reports_pref_key), enabled)
    }

    override suspend fun getMmsTransportMode(): MmsTransportPreference =
        TransportModeStore.create(context).mode().toDomain()

    override suspend fun setMmsTransportMode(mode: MmsTransportPreference) {
        TransportModeStore.create(context).setMode(mode.toStore())
    }

    private fun MmsTransportMode.toDomain(): MmsTransportPreference = when (this) {
        MmsTransportMode.AUTO -> MmsTransportPreference.AUTO
        MmsTransportMode.PLATFORM -> MmsTransportPreference.PLATFORM
        MmsTransportMode.HTTP -> MmsTransportPreference.HTTP
    }

    private fun MmsTransportPreference.toStore(): MmsTransportMode =
        MmsTransportMode.valueOf(name)
}
