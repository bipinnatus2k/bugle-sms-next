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

import com.android.messaging.CharacterizationTestRule
import com.android.messaging.R
import com.android.messaging.util.BuglePrefs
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
 * S1/U5 零漂移守卫:设置写入必须落在**旧偏好存储**(发送/下载链路读的就是它们)。
 * 只测不依赖 PhoneUtils/MmsConfig 的纯偏好路径;键名断言锚定旧 res 字符串键。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = com.android.messaging.CharacterizationTestApplication::class)
class LegacySettingsRepositoryPrefsTest {

    @get:Rule
    public val rule = CharacterizationTestRule()

    private fun repo() = LegacySettingsRepositoryImpl(RuntimeEnvironment.getApplication())

    private fun appPrefs() = BuglePrefs.getApplicationPrefs()

    @Test
    fun setSendSound_writesLegacyAppPrefsKey() = runTest {
        val key = RuntimeEnvironment.getApplication()
            .getString(R.string.send_sound_pref_key)
        repo().setSendSound(false)
        assertEquals(false, appPrefs().getBoolean(key, true))
        repo().setSendSound(true)
        assertEquals(true, appPrefs().getBoolean(key, true))
    }

    @Test
    fun setSwipeToDelete_writesLegacyAppPrefsKey() = runTest {
        val key = RuntimeEnvironment.getApplication()
            .getString(R.string.swipe_right_deletes_conversation_key)
        repo().setSwipeToDelete(true)
        assertEquals(true, appPrefs().getBoolean(key, false))
    }

    @Test
    fun setGroupMms_writesLegacySubscriptionPrefsKey() = runTest {
        val key = RuntimeEnvironment.getApplication()
            .getString(R.string.group_mms_pref_key)
        repo().setGroupMms(0, false)
        assertEquals(false, BuglePrefs.getSubscriptionPrefs(0).getBoolean(key, true))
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
