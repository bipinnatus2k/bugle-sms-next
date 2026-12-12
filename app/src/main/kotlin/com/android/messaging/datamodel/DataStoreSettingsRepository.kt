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
package com.android.messaging.datamodel

import android.content.Context
import com.android.messaging.R
import com.android.messaging.sms.MmsConfig
import com.android.messaging.util.BuglePrefs
import com.android.messaging.util.PhoneUtils
import dagger.Module
import dagger.Binds
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import dev.bipinnatus.messaging.core.data.datastore.SubscriptionDataStore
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * S7a/P6 设置域真相源迁移后的绑定:存储 = [MessagingDataStore]/[SubscriptionDataStore]
 * (经 [PrefsMigrator] 一次性迁入);实现仍在 :app —— 键名以 :app 资源为单一来源
 * (R.string.*_pref_key/constants.xml),且**写路径镜像回 legacy SharedPreferences**:
 * MmsUtils.groupMmsEnabled / allowMmsAutoRetrieve / isDeliveryReportRequired(sms/MmsUtils.java
 * :617-631/:1077-1090/:2110-2121)与 EnterSelfPhoneNumberDialog 等在岗 legacy 读点在 S7b
 * 删除前必须读到正确值(S1 的零漂移纪律反向保留:DataStore 为真相,legacy 为镜像)。
 *
 * 通知铃声维持渠道制(S1 既定差异,不恢复 per-pref 铃声键)。
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class DataStoreSettingsModule {

    @Binds
    @Singleton
    abstract fun settingsRepository(impl: DataStoreSettingsRepositoryImpl): SettingsRepository
}

class DataStoreSettingsRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    /** S12:self 行查询改走 Room(X1 库;原 rawQuery 直读退役)。 */
    private val conversationDao: dev.bipinnatus.messaging.core.data.dao.ConversationDao,
) : SettingsRepository {

    override fun observeSwipeToDelete(): Flow<Boolean> =
        MessagingDataStore.create(context).observeSwipeToDelete()

    // 方向 B 搜索设置:本机偏好新键,无 legacy 镜像义务(同 u9 垃圾开关口径)。
    override fun observeSearchSettings(): Flow<dev.bipinnatus.messaging.core.domain.SearchSettings> =
        MessagingDataStore.create(context).searchSettings
            .map { payload ->
                dev.bipinnatus.messaging.core.domain.SearchSettings(
                    saveRecentSearches = payload.saveRecentSearches,
                    defaultSortDesc = payload.defaultSortDesc,
                    recentSearches = payload.recentSearches,
                )
            }

    override suspend fun setSaveRecentSearches(enabled: Boolean) {
        MessagingDataStore.create(context).setSaveRecentSearches(enabled)
    }

    override suspend fun setSearchDefaultSortDesc(descending: Boolean) {
        MessagingDataStore.create(context).setSearchDefaultSortDesc(descending)
    }

    override suspend fun recordRecentSearch(keyword: String) {
        MessagingDataStore.create(context).recordRecentSearch(keyword)
    }

    override suspend fun removeRecentSearch(keyword: String) {
        MessagingDataStore.create(context).removeRecentSearch(keyword)
    }

    override suspend fun clearRecentSearches() {
        MessagingDataStore.create(context).clearRecentSearches()
    }

    override suspend fun getGeneralSettings(): GeneralSettings = withContext(Dispatchers.IO) {
        val store = MessagingDataStore.create(context)
        val res = context.resources
        val isDefault = PhoneUtils.getDefault().isDefaultSmsApp()
        // 旧 updateSmsEnabledPreferences:摘要 = "当前默认应用名";空则回退本应用名。
        val label = PhoneUtils.getDefault().getDefaultSmsAppLabel()
            .ifEmpty { context.getString(R.string.app_name) }
        GeneralSettings(
            isDefaultSmsApp = isDefault,
            defaultSmsAppLabel = label,
            sendSound = store.getSendSound(
                res.getBoolean(R.bool.send_sound_pref_default),
            ),
            swipeToDelete = store.getSwipeToDelete(false /* 旧 XML defaultValue=false */),
        )
    }

    override suspend fun setSendSound(enabled: Boolean) {
        MessagingDataStore.create(context).setSendSound(enabled)
        mirrorAppPrefs(context.getString(R.string.send_sound_pref_key), enabled)
    }

    override suspend fun setSwipeToDelete(enabled: Boolean) {
        MessagingDataStore.create(context).setSwipeToDelete(enabled)
        mirrorAppPrefs(context.getString(R.string.swipe_right_deletes_conversation_key), enabled)
    }

    /** legacy 应用级镜像(S7a/P6;S7b 删最后一个 legacy 读点时随删)。 */
    private suspend fun mirrorAppPrefs(key: String, value: Boolean) = withContext(Dispatchers.IO) {
        BuglePrefs.getApplicationPrefs().putBoolean(key, value)
    }

    /**
     * hub 行(旧 SettingsData.getSettingsItems,SettingsData.java:197-225;照 S1 零漂移
     * 实现原样保留——participants 查询 + 系统活动订阅判定,非偏好存储)。
     */
    override fun observeSelfRows(): Flow<List<SettingsSelfRow>> = flow {
        emit(withContext(Dispatchers.IO) { querySelfRows() })
    }.flowOn(Dispatchers.IO)

    private suspend fun querySelfRows(): List<SettingsSelfRow> {
        // 旧 SettingsData loader:participants WHERE sub_id <> -2(SettingsData.java:141-146);
        // S12 起同一投影走 ConversationDao.settingsSelfRows(Room 直读)。
        val selfs = conversationDao
            .settingsSelfRows(otherThanSelfSubId = PhoneUtils.OTHER_THAN_SELF_SUB_ID)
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
                        R.string.sim_specific_settings, self.subscriptionName.orEmpty()),
                    detail = self.displayDestination?.takeIf { it.isNotEmpty() } ?: unknownNumber,
                )
            }

            activeNonDefault.size == 1 -> listOf(
                SettingsSelfRow(
                    subId = activeNonDefault.single().subId,
                    title = context.getString(R.string.advanced_settings_activity_title),
                    detail = activeNonDefault.single().displayDestination
                        ?.takeIf { it.isNotEmpty() } ?: unknownNumber,
                ),
            )

            else -> listOf(
                SettingsSelfRow(
                    subId = PhoneUtils.DEFAULT_SELF_SUB_ID,
                    title = context.getString(R.string.advanced_settings_activity_title),
                    detail = "",
                ),
            )
        }
    }

    override suspend fun getSubscriptionSettings(subId: Int): SubscriptionSettings =
        withContext(Dispatchers.IO) {
            val subStore = SubscriptionDataStore.create(context, subId)
            val res = context.resources
            val phoneUtils = PhoneUtils.get(subId)
            // 号码展示(旧 PhoneNumberPreference.getSummary):偏好值优先,canonical 兜底,格式化。
            val stored = subStore.getPhoneNumber().orEmpty()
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
                groupMmsEnabled = subStore.getGroupMms(
                    res.getBoolean(R.bool.group_mms_pref_default),
                ),
                displayPhoneNumber = display,
                autoRetrieveMms = subStore.getAutoRetrieveMms(
                    res.getBoolean(R.bool.auto_retrieve_mms_pref_default),
                ),
                autoRetrieveMmsWhenRoaming = subStore.getAutoRetrieveMmsWhenRoaming(
                    res.getBoolean(R.bool.auto_retrieve_mms_when_roaming_pref_default),
                ),
                deliveryReports = subStore.getDeliveryReports(
                    res.getBoolean(R.bool.delivery_reports_pref_default),
                ),
                // u9:垃圾拦截开关(新键,无 legacy 镜像;默认 true = 票面 §7 裁定 5)。
                spamFilterEnabled = subStore.getSpamFilter(true),
                editable = PhoneUtils.getDefault().isDefaultSmsApp(),
            )
        }

    override suspend fun setGroupMms(subId: Int, enabled: Boolean) {
        // 旧 GroupMmsSettingDialog.changeGroupMmsSettings 的落点,同一偏好同一键。
        SubscriptionDataStore.create(context, subId).setGroupMms(enabled)
        mirrorSubPrefs(subId, context.getString(R.string.group_mms_pref_key), enabled)
    }

    override suspend fun setPhoneNumber(subId: Int, rawInput: String) = withContext(Dispatchers.IO) {
        val subStore = SubscriptionDataStore.create(context, subId)
        val key = context.getString(R.string.mms_phone_number_pref_key)
        val phoneUtils = PhoneUtils.get(subId)
        val canonicalDefault = phoneUtils.getCanonicalBySystemLocale(
            phoneUtils.getCanonicalForSelf(false /* allowOverride */))
        val canonicalInput = phoneUtils.getCanonicalBySystemLocale(rawInput)
        // 旧 PhoneNumberPreference.setText:与默认号码 canonical 等值 → 清除偏好;
        // 否则落值(PerSubscriptionSettingsFragment.onSharedPreferenceChanged 的空值分支)。
        val cleared = rawInput.isEmpty() || canonicalInput == canonicalDefault
        subStore.setPhoneNumber(if (cleared) null else rawInput)
        // legacy 镜像(EnterSelfPhoneNumberDialog 等在岗读点)。
        val legacyPrefs = BuglePrefs.getSubscriptionPrefs(subId)
        if (cleared) legacyPrefs.remove(key) else legacyPrefs.putString(key, rawInput)
        // 旧 onSharedPreferenceChanged:号码变化后刷新 self 参与者(UI 各处同步);
        // S12 起走现代栈入口(ParticipantRefreshAccess → ParticipantRefreshService)。
        dev.bipinnatus.messaging.core.data.di.ParticipantRefreshAccess
            .refreshSelfParticipants(context)
    }

    override suspend fun setAutoRetrieveMms(subId: Int, enabled: Boolean) {
        SubscriptionDataStore.create(context, subId).setAutoRetrieveMms(enabled)
        mirrorSubPrefs(subId, context.getString(R.string.auto_retrieve_mms_pref_key), enabled)
    }

    override suspend fun setAutoRetrieveMmsWhenRoaming(subId: Int, enabled: Boolean) {
        SubscriptionDataStore.create(context, subId).setAutoRetrieveMmsWhenRoaming(enabled)
        mirrorSubPrefs(
            subId, context.getString(R.string.auto_retrieve_mms_when_roaming_pref_key), enabled)
    }

    override suspend fun setDeliveryReports(subId: Int, enabled: Boolean) {
        SubscriptionDataStore.create(context, subId).setDeliveryReports(enabled)
        mirrorSubPrefs(subId, context.getString(R.string.delivery_reports_pref_key), enabled)
    }

    /**
     * u9:垃圾拦截开关(新键 buglesub_spam_filter)。**无 legacy 镜像**——垃圾过滤
     * 是新能力,无在岗 legacy 读点(同族其余键的镜像义务不适用)。
     */
    override suspend fun setSpamFilter(subId: Int, enabled: Boolean) {
        SubscriptionDataStore.create(context, subId).setSpamFilter(enabled)
    }

    /** legacy 每卡镜像(S7a/P6;MmsUtils 三个在岗读点,见类 KDoc)。 */
    private suspend fun mirrorSubPrefs(subId: Int, key: String, value: Boolean) =
        withContext(Dispatchers.IO) {
            BuglePrefs.getSubscriptionPrefs(subId).putBoolean(key, value)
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
