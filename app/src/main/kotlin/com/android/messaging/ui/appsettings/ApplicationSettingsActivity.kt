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
import android.view.Menu
import android.view.MenuItem
import androidx.core.app.NavUtils
import com.android.messaging.R
import com.android.messaging.ui.BugleActionBarActivity
import com.android.messaging.ui.LicenseActivity
import com.android.messaging.ui.UIIntents
import com.android.messaging.ui.bindGeneralSettingsScreen

/**
 * S7b L3a:Java -> Kotlin。死面删除:内部类 ApplicationSettingsFragment(PreferenceFragmentCompat,
 * preferences_application.xml 装载 + 默认短信应用 launcher)随 U5/S1 翻转死亡——全仓引用扫描
 * 仅剩本文件注释块;其行为由 feature/settings GeneralSettingsScreen + SettingsRepository 承载,
 * 改变默认短信应用的 ActivityResult 回调面由 SettingsAccess.handleChangeDefaultSmsResult 直连
 * (同一 ChangeDefaultSmsAppHelper 助手)。res/xml/preferences_application.xml 同批删除。
 * 保留:topLevel extra 语义、菜单装载(settings_menu:许可证入口)、home 上导航。
 */
class ApplicationSettingsActivity : BugleActionBarActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val topLevel = intent.getBooleanExtra(
            UIIntents.UI_INTENT_EXTRA_TOP_LEVEL_SETTINGS, false
        )

        // U5 flip (S1, exemption filed in ticket S1): the legacy preference fragment below is
        // replaced by a ComposeView (feature/settings GeneralSettingsScreen; prefs via
        // SettingsRepository, same BuglePrefs keys -> zero drift with send/download paths).
        val composeView = androidx.compose.ui.platform.ComposeView(this)
        composeView.bindGeneralSettingsScreen(this, topLevel)
        setContentView(composeView)
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (super.onCreateOptionsMenu(menu)) {
            return true
        }
        menuInflater.inflate(R.menu.settings_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        val itemId = item.itemId
        if (itemId == android.R.id.home) {
            NavUtils.navigateUpFromSameTask(this)
            return true
        } else if (itemId == R.id.action_license) {
            val intent = Intent(this, LicenseActivity::class.java)
            startActivity(intent)
            return true
        }
        return super.onOptionsItemSelected(item)
    }
}
