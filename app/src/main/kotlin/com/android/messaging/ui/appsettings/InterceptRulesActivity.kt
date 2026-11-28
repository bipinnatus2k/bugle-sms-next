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
package com.android.messaging.ui.appsettings

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.android.messaging.R
import com.android.messaging.ui.BugleActionBarActivity
import dagger.hilt.android.AndroidEntryPoint
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.feature.settings.InterceptRulesScreen
import dev.bipinnatus.messaging.feature.settings.InterceptRulesViewModel

/**
 * u10:拦截规则 Activity 壳(PerSubscriptionSettingsActivity 同款直挂形态——
 * @AndroidEntryPoint + ComposeView 承载 feature/settings 的 InterceptRulesScreen;
 * 全局屏,无 extra)。
 */
@AndroidEntryPoint
class InterceptRulesActivity : BugleActionBarActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            BugleTheme {
                val viewModel = hiltViewModel<InterceptRulesViewModel>()
                InterceptRulesScreen(
                    viewModel = viewModel,
                    title = this.getString(R.string.intercept_rules_activity_title),
                    onBack = { finish() },
                )
            }
        }
    }
}
