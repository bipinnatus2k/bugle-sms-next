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

import com.android.messaging.CharacterizationTestApplication
import com.android.messaging.CharacterizationTestRule
import com.android.messaging.R
import com.android.messaging.util.BuglePrefs
import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import dev.bipinnatus.messaging.core.data.datastore.SubscriptionDataStore
import dev.bipinnatus.messaging.core.domain.MmsTransportPreference
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * S7a/P6 设置真相源守卫(接替 LegacySettingsRepositoryPrefsTest,语义 1:1 反转):
 * 设置写入必须落在 **DataStore 真相源**,且**镜像回 legacy 偏好**(在岗 legacy 读点
 * MmsUtils.groupMmsEnabled/allowMmsAutoRetrieve/isDeliveryReportRequired 的保活镜像)。
 * 每条断言 = 旧测试同语义的双侧版本;键名锚定旧 res 字符串键。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = CharacterizationTestApplication::class)
class DataStoreSettingsRepositoryPrefsTest {

    @get:Rule
    public val rule = CharacterizationTestRule()

    private fun repo() = DataStoreSettingsRepositoryImpl(
        RuntimeEnvironment.getApplication(),
        // S12:self 行查询的 DAO 入参(本套不触该路径;刷新腿经 ParticipantRefreshAccess
        // 的 runCatching 兜底,无 Hilt 图环境安全)。
        rule.getRoomDatabase().conversationDao(),
    )

    private fun context() = RuntimeEnvironment.getApplication()

    private fun appStore() = MessagingDataStore.create(context())

    private fun appPrefs() = BuglePrefs.getApplicationPrefs()

    @Test
    fun setSendSound_writesDataStoreTruthAndLegacyMirror() = runTest {
        val key = context().getString(R.string.send_sound_pref_key)
        repo().setSendSound(false)
        assertEquals(false, appStore().getSendSound(true))
        assertEquals("legacy mirror kept for live legacy readers", false, appPrefs().getBoolean(key, true))
        repo().setSendSound(true)
        assertEquals(true, appStore().getSendSound(false))
        assertEquals(true, appPrefs().getBoolean(key, false))
    }

    @Test
    fun setSwipeToDelete_writesDataStoreTruthAndLegacyMirror() = runTest {
        val key = context().getString(R.string.swipe_right_deletes_conversation_key)
        repo().setSwipeToDelete(true)
        assertEquals(true, appStore().getSwipeToDelete(false))
        assertEquals(true, appPrefs().getBoolean(key, false))
    }

    @Test
    fun setGroupMms_writesSubscriptionDataStoreTruthAndLegacyMirror() = runTest {
        val key = context().getString(R.string.group_mms_pref_key)
        repo().setGroupMms(0, false)
        assertEquals(false, SubscriptionDataStore.create(context(), 0).getGroupMms(true))
        assertEquals("legacy mirror kept for MmsUtils.groupMmsEnabled", false,
            BuglePrefs.getSubscriptionPrefs(0).getBoolean(key, true))
    }

    @Test
    fun setDeliveryReports_writesSubscriptionDataStoreTruthAndLegacyMirror() = runTest {
        val key = context().getString(R.string.delivery_reports_pref_key)
        repo().setDeliveryReports(0, true)
        assertEquals(true, SubscriptionDataStore.create(context(), 0).getDeliveryReports(false))
        assertEquals("legacy mirror kept for MmsUtils.isDeliveryReportRequired", true,
            BuglePrefs.getSubscriptionPrefs(0).getBoolean(key, false))
    }

    @Test
    fun setPhoneNumber_clearsWhenEqualToCanonicalDefault() = runTest {
        // 旧 PhoneNumberPreference.setText 清除语义:输入与默认 canonical 等值或空 → 清偏好。
        repo().setPhoneNumber(0, "+15550001111")
        assertEquals("+15550001111", SubscriptionDataStore.create(context(), 0).getPhoneNumber())
        repo().setPhoneNumber(0, "")
        assertEquals("phone pref cleared on empty input", null,
            SubscriptionDataStore.create(context(), 0).getPhoneNumber())
    }

    @Test
    fun transportMode_roundTripsThroughStore() = runTest {
        assertEquals(MmsTransportPreference.AUTO, repo().getMmsTransportMode())
        repo().setMmsTransportMode(MmsTransportPreference.HTTP)
        assertEquals(MmsTransportPreference.HTTP, repo().getMmsTransportMode())
        repo().setMmsTransportMode(MmsTransportPreference.PLATFORM)
        assertEquals(MmsTransportPreference.PLATFORM, repo().getMmsTransportMode())
    }
}
