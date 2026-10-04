/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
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

package com.android.messaging.ui.appsettings;

import android.os.Bundle;
import android.view.MenuItem;

import androidx.annotation.NonNull;
import androidx.core.app.NavUtils;

import com.android.messaging.ui.BugleActionBarActivity;
import com.android.messaging.ui.UIIntents;
import com.android.messaging.util.PhoneUtils;

/**
 * Shows the "primary" settings activity that contains two parts, one for application-wide settings
 * (dubbed "General settings"), and one or more for per-subscription settings (dubbed "Messaging
 * settings" for single-SIM, and the actual SIM name for multi-SIM). Clicking on either item
 * (e.g. "General settings") will open the detail settings activity (ApplicationSettingsActivity
 * in this case).
 *
 * S7b L1: 休眠的 SettingsFragment 内部类(旧 SettingsData 绑定 + ListView hub)随其唯一
 * 装载点(U5/S1 翻转时的注释块)一起删除;hub 面 = ComposeView 内的 SettingsHubScreen。
 */
public class SettingsActivity extends BugleActionBarActivity {
    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Directly open the detailed settings page as the top-level settings activity if this is
        // not a multi-SIM device.
        if (PhoneUtils.getDefault().getActiveSubscriptionCount() <= 1) {
            UIIntents.get().launchApplicationSettingsActivity(this, true /* topLevel */);
            finish();
        } else {
            // U5 flip (S1, exemption filed in ticket S1): the legacy hub fragment below is
            // replaced by a ComposeView (feature/settings SettingsHubScreen; rows via
            // SettingsRepository.observeSelfRows).
            //
            // final SettingsFragment fragment = new SettingsFragment();
            // getSupportFragmentManager().beginTransaction()
            //         .replace(android.R.id.content, fragment)
            //         .commit();
            final androidx.compose.ui.platform.ComposeView composeView =
                    new androidx.compose.ui.platform.ComposeView(this);
            com.android.messaging.ui.SettingsAccessKt.bindSettingsHubScreen(composeView, this);
            setContentView(composeView);
        }
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull final MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            NavUtils.navigateUpFromSameTask(this);
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
