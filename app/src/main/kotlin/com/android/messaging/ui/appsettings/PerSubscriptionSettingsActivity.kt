/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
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
package com.android.messaging.ui.appsettings

import android.os.Bundle
import android.view.MenuItem
import androidx.core.app.NavUtils
import com.android.messaging.datamodel.data.ParticipantData
import com.android.messaging.ui.BugleActionBarActivity
import com.android.messaging.ui.UIIntents
import com.android.messaging.ui.bindPerSubscriptionSettingsScreen

/**
 * S7b L3a:Java -> Kotlin。死面删除:内部类 PerSubscriptionSettingsFragment
 * (PreferenceFragmentCompat + OnSharedPreferenceChangeListener,preferences_per_subscription.xml
 * 装载 + PhoneNumberPreference/GroupMmsSettingDialog 消费)随 U5/S1 翻转死亡——全仓引用扫描
 * 仅剩本文件注释块;其行为由 feature/settings PerSubscriptionSettingsScreen +
 * DataStoreSettingsRepository 承载(号码清除语义/群发开关落点见后两者 KDoc)。
 * PhoneNumberPreference、GroupMmsSettingDialog 两类与 preferences_per_subscription.xml、
 * group_mms_setting_dialog.xml 布局失去最后读者,同批删除。
 * 保留:subId/title extra 语义、home 上导航。
 */
class PerSubscriptionSettingsActivity : BugleActionBarActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val title = intent.getStringExtra(
            UIIntents.UI_INTENT_EXTRA_PER_SUBSCRIPTION_SETTING_TITLE
        )
        val subId = intent.getIntExtra(
            UIIntents.UI_INTENT_EXTRA_SUB_ID, ParticipantData.DEFAULT_SELF_SUB_ID
        )

        // U5 flip (S1, exemption filed in ticket S1): the legacy preference fragment below is
        // replaced by a ComposeView (feature/settings PerSubscriptionSettingsScreen; toggles
        // write the same per-subscription BuglePrefs the send path reads).
        val composeView = androidx.compose.ui.platform.ComposeView(this)
        composeView.bindPerSubscriptionSettingsScreen(this, subId, title)
        setContentView(composeView)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            NavUtils.navigateUpFromSameTask(this)
            return true
        }
        return super.onOptionsItemSelected(item)
    }
}
