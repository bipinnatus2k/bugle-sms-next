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

import android.content.Intent
import android.os.Bundle
import android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
import android.provider.Settings.EXTRA_APP_PACKAGE
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.android.messaging.BuildConfig.DEBUG
import com.android.messaging.R.string.general_settings_activity_title
import com.android.messaging.R.string.settings_activity_title
import com.android.messaging.debug.DebugActivity
import com.android.messaging.ui.BugleActionBarActivity
import com.android.messaging.ui.LicenseActivity
import com.android.messaging.ui.UIIntents
import com.android.messaging.util.ChangeDefaultSmsAppHelper
import dagger.hilt.android.AndroidEntryPoint
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.feature.settings.GeneralSettingsScreen
import dev.bipinnatus.messaging.feature.settings.GeneralSettingsViewModel

/**
 * S7b L3a:Java -> Kotlin。死面删除:内部类 ApplicationSettingsFragment(PreferenceFragmentCompat,
 * preferences_application.xml 装载 + 默认短信应用 launcher)随 U5/S1 翻转死亡——全仓引用扫描
 * 仅剩本文件注释块;其行为由 feature/settings GeneralSettingsScreen + SettingsRepository 承载,
 * 改变默认短信应用的 ActivityResult 回调面由本 Activity 的 launcher 直连
 * handleChangeDefaultSmsResult(同一 ChangeDefaultSmsAppHelper 助手)。
 * res/xml/preferences_application.xml 同批删除。
 * 保留:topLevel extra 语义、菜单装载(settings_menu:许可证入口)、home 上导航。
 */
@AndroidEntryPoint
class ApplicationSettingsActivity : BugleActionBarActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val topLevel = intent.getBooleanExtra(
            UIIntents.UI_INTENT_EXTRA_TOP_LEVEL_SETTINGS, false
        )

        // U5 flip (S1, exemption filed in ticket S1): the legacy preference fragment below is
        // replaced by a ComposeView (feature/settings GeneralSettingsScreen; prefs via
        // SettingsRepository, same BuglePrefs keys -> zero drift with send/download paths).
        val launcher = registerForActivityResult(
            StartActivityForResult(),
        ) { result ->
            // 旧 ApplicationSettingsFragment 的 launcher 回调:结果原样交旧助手。
            ChangeDefaultSmsAppHelper().handleChangeDefaultSmsResult(
                ChangeDefaultSmsAppHelper.REQUEST_SET_DEFAULT_SMS_APP,
                result.resultCode, null,
            )
        }
        setContent {
            BugleTheme {
                val viewModel = hiltViewModel<GeneralSettingsViewModel>()
                GeneralSettingsScreen(
                    viewModel = viewModel,
                    // 旧 ApplicationSettingsActivity:topLevel 标题 = "设置",否则 = "常规设置"。
                    title = if (topLevel) {
                        this.getString(settings_activity_title)
                    } else {
                        this.getString(
                            general_settings_activity_title
                        )
                    },
                    showAdvanced = topLevel,
                    onMakeDefaultSmsApp = {
                        launcher.launch(UIIntents.get().getChangeDefaultSmsAppIntent(this))
                    },
                    onOpenSystemNotifications = {
                        val intent = Intent(ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(EXTRA_APP_PACKAGE, this.packageName)
                        startActivity(intent)
                    },
                    onOpenAdvanced = {
                        UIIntents.get().launchPerSubscriptionSettingsActivity(
                            this, -1 /* 默认订阅 */, null /* 标题回退 "高级设置" */
                        )
                    },
                    onOpenLicense = {
                        startActivity(Intent(this, LicenseActivity::class.java))
                    },
                    onOpenInterceptRules = {
                        UIIntents.get().launchInterceptRulesActivity(this)
                    },
                    showDebugTools = DEBUG,
                    onOpenDebugTools = {
                        startActivity(
                            DebugActivity.intent(this),
                        )
                    },
                    onBack = { finish() },
                )
            }
        }
    }
}
