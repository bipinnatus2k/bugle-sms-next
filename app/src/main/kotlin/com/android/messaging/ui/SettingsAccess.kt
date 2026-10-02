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
package com.android.messaging.ui

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.android.messaging.util.ChangeDefaultSmsAppHelper
import dagger.hilt.EntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.domain.SettingsRepository
import dev.bipinnatus.messaging.feature.settings.GeneralSettingsScreen
import dev.bipinnatus.messaging.feature.settings.GeneralSettingsViewModel
import dev.bipinnatus.messaging.feature.settings.PerSubscriptionSettingsScreen
import dev.bipinnatus.messaging.feature.settings.PerSubscriptionSettingsViewModel
import dev.bipinnatus.messaging.feature.settings.SettingsHubScreen
import dev.bipinnatus.messaging.feature.settings.SettingsHubViewModel

/**
 * S1/U5 设置三屏翻转桥(ConversationAccess 同款接缝纪律):legacy 设置 Activity 通过
 * EntryPoint 取 [SettingsRepository],组装 VM,把 Compose 屏装进 ComposeView。
 * VM 在组合外构造一次(K2 IR 嵌套 lambda 限制,见 ConversationAccess KDoc)。
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface SettingsAccessEntryPoint {
    fun settingsRepository(): SettingsRepository
}

private fun ComposeView.prepareBridge(activity: ComponentActivity) {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
}

private fun settingsRepository(activity: ComponentActivity): SettingsRepository =
    EntryPointAccessors.fromApplication(
        activity.applicationContext, SettingsAccessEntryPoint::class.java,
    ).settingsRepository()

private fun hideSupportActionBar(activity: ComponentActivity) {
    (activity as? androidx.appcompat.app.AppCompatActivity)?.supportActionBar?.hide()
}

/** 设置 hub(多卡;SettingsActivity 承载)。 */
fun ComposeView.bindSettingsHubScreen(activity: ComponentActivity) {
    val viewModel = SettingsHubViewModel.factory(settingsRepository(activity))
        .create(SettingsHubViewModel::class.java)
    prepareBridge(activity)
    hideSupportActionBar(activity)
    setContent {
        BugleTheme {
            SettingsHubScreen(
                viewModel = viewModel,
                onGeneralClick = {
                    UIIntents.get().launchApplicationSettingsActivity(activity, false)
                },
                onSubscriptionClick = { subId, title ->
                    UIIntents.get().launchPerSubscriptionSettingsActivity(activity, subId, title)
                },
                onBack = { activity.finish() },
            )
        }
    }
}

/**
 * 通用设置(ApplicationSettingsActivity 承载;亦为单卡直入的 topLevel)。
 * 默认短信应用切换沿用旧两步流(ChangeDefaultSmsAppHelper + ActivityResult)。
 */
fun ComposeView.bindGeneralSettingsScreen(activity: ComponentActivity, topLevel: Boolean) {
    val viewModel = GeneralSettingsViewModel.factory(settingsRepository(activity))
        .create(GeneralSettingsViewModel::class.java)
    prepareBridge(activity)
    hideSupportActionBar(activity)
    val launcher = activity.registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        // 旧 ApplicationSettingsFragment 的 launcher 回调:结果原样交旧助手。
        ChangeDefaultSmsAppHelper().handleChangeDefaultSmsResult(
            ChangeDefaultSmsAppHelper.REQUEST_SET_DEFAULT_SMS_APP,
            result.resultCode, null,
        )
    }
    setContent {
        BugleTheme {
            GeneralSettingsScreen(
                viewModel = viewModel,
                // 旧 ApplicationSettingsActivity:topLevel 标题 = "设置",否则 = "常规设置"。
                title = if (topLevel) {
                    activity.getString(com.android.messaging.R.string.settings_activity_title)
                } else {
                    activity.getString(
                        com.android.messaging.R.string.general_settings_activity_title)
                },
                showAdvanced = topLevel,
                onMakeDefaultSmsApp = {
                    launcher.launch(UIIntents.get().getChangeDefaultSmsAppIntent(activity))
                },
                onOpenSystemNotifications = {
                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
                    activity.startActivity(intent)
                },
                onOpenAdvanced = {
                    UIIntents.get().launchPerSubscriptionSettingsActivity(
                        activity, -1 /* 默认订阅 */, null /* 标题回退 "高级设置" */)
                },
                onOpenLicense = {
                    activity.startActivity(Intent(activity, LicenseActivity::class.java))
                },
                showDebugTools = com.android.messaging.BuildConfig.DEBUG,
                onOpenDebugTools = {
                    activity.startActivity(
                        com.android.messaging.debug.DebugActivity.intent(activity),
                    )
                },
                onBack = { activity.finish() },
            )
        }
    }
}

/** 每卡设置(PerSubscriptionSettingsActivity 承载;subId/标题来自旧 intent extra)。 */
fun ComposeView.bindPerSubscriptionSettingsScreen(
    activity: ComponentActivity,
    subId: Int,
    title: String?,
) {
    val viewModel = PerSubscriptionSettingsViewModel.factory(settingsRepository(activity), subId)
        .create(PerSubscriptionSettingsViewModel::class.java)
    prepareBridge(activity)
    hideSupportActionBar(activity)
    setContent {
        BugleTheme {
            PerSubscriptionSettingsScreen(
                viewModel = viewModel,
                title = title ?: activity.getString(
                    com.android.messaging.R.string.advanced_settings_activity_title),
                onBack = { activity.finish() },
            )
        }
    }
}
