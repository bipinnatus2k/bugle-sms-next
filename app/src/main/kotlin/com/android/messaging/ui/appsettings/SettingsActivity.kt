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
import androidx.activity.compose.setContent
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.android.messaging.ui.BugleActionBarActivity
import com.android.messaging.ui.UIIntents
import com.android.messaging.util.PhoneUtils
import dagger.hilt.android.AndroidEntryPoint
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.rcs.di.RcsLifecycleAccess
import dev.bipinnatus.messaging.feature.settings.SettingsHubScreen
import dev.bipinnatus.messaging.feature.settings.SettingsHubViewModel

/**
 * Shows the "primary" settings activity that contains two parts, one for application-wide settings
 * (dubbed "General settings"), and one or more for per-subscription settings (dubbed "Messaging
 * settings" for single-SIM, and the actual SIM name for multi-SIM). Clicking on either item
 * (e.g. "General settings") will open the detail settings activity (ApplicationSettingsActivity
 * in this case).
 *
 * S7b L1: 休眠的 SettingsFragment 内部类(旧 SettingsData 绑定 + ListView hub)随其唯一
 * 装载点(U5/S1 翻转时的注释块)一起删除;hub 面 = ComposeView 内的 SettingsHubScreen。
 * S7b L3a:Java -> Kotlin 逐行搬移(manifest 类名 FQN 不变)。
 */
@AndroidEntryPoint
class SettingsActivity : BugleActionBarActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Directly open the detailed settings page as the top-level settings activity if this is
        // not a multi-SIM device.
        if (PhoneUtils.getDefault().getActiveSubscriptionCount() <= 1) {
            UIIntents.get().launchApplicationSettingsActivity(this, true /* topLevel */)
            finish()
        } else {
            // U5 flip (S1, exemption filed in ticket S1): the legacy hub fragment below is
            // replaced by a ComposeView (feature/settings SettingsHubScreen; rows via
            // SettingsRepository.observeSelfRows).

            setContent {
                BugleTheme {
                    val viewModel = hiltViewModel<SettingsHubViewModel>()
                    SettingsHubScreen(
                        viewModel = viewModel,
                        onGeneralClick = {
                            UIIntents.get().launchApplicationSettingsActivity(this, false)
                        },
                        onSubscriptionClick = { subId, title ->
                            UIIntents.get().launchPerSubscriptionSettingsActivity(this, subId, title)
                        },
                        onBack = { finish() },
                        // u12/06: the main app only navigates to the Provider's own screen.
                        onRcsClick = { RcsLifecycleAccess.openProviderSettings(this) },
                    )
                }
            }
        }
    }

}
