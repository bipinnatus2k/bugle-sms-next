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

package com.android.messaging.ui;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;

import androidx.annotation.NonNull;
import androidx.compose.runtime.MutableState;

import com.android.messaging.Factory;
import com.android.messaging.R;
import com.android.messaging.util.OsUtil;
import com.android.messaging.util.UiUtils;

/**
 * Activity to check if the user has required permissions. If not, it will try to prompt the user
 * to grant permissions. However, the OS may not actually prompt the user if the user had
 * previously checked the "Never ask again" checkbox while denying the required permissions.
 */
public class PermissionCheckActivity extends androidx.activity.ComponentActivity {
    private static final int REQUIRED_PERMISSIONS_REQUEST_CODE = 1;
    private static final long AUTOMATED_RESULT_THRESHOLD_MILLLIS = 250;
    private static final String PACKAGE_URI_PREFIX = "package:";
    private long mRequestTimeMillis;

    // S7a P1 flip: the "system auto-denied" UI state (drives hide "next" / show "settings" +
    // procedure text) lives in a Compose state created by the bridge; the guard logic below is
    // untouched. Plain Activity -> ComponentActivity for the view-tree lifecycle ComposeView
    // needs (same rewrite reason as ClassZeroActivity, ticket s3b).
    private MutableState<Boolean> mAutoDenied;

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (redirectIfNeeded()) {
            return;
        }

        mAutoDenied = PermissionCheckAccessKt.newAutoDeniedState();
        UiUtils.setStatusBarColor(this, getColor(R.color.permission_check_activity_background));
        final androidx.compose.ui.platform.ComposeView composeView =
                new androidx.compose.ui.platform.ComposeView(this);
        setContentView(composeView);
        PermissionCheckAccessKt.bindPermissionCheckScreen(composeView, this, mAutoDenied);

        // S7a P1 flip: legacy layout wiring below is replaced by PermissionCheckScreen
        // (res/layout/permission_check_activity stays on disk until :legacy deletion).
        // findViewById(R.id.exit).setOnClickListener(view -> finish());
        // mNextView = findViewById(R.id.next);
        // mNextView.setOnClickListener(view -> tryRequestPermission());
        // mSettingsView = findViewById(R.id.settings);
        // mSettingsView.setOnClickListener(view -> {
        //     final Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        //             Uri.parse(PACKAGE_URI_PREFIX + getPackageName()));
        //     startActivity(intent);
        // });
    }

    @Override
    public void onResume() {
        super.onResume();

        if (redirectIfNeeded()) {
            return;
        }
    }

    /** S7a P1 flip: made public for the Compose bridge's "next" callback (was private). */
    public void tryRequestPermission() {
        final String[] missingPermissions = OsUtil.getMissingRequiredPermissions();
        if (missingPermissions.length == 0) {
            redirect();
            return;
        }

        mRequestTimeMillis = SystemClock.elapsedRealtime();
        requestPermissions(missingPermissions, REQUIRED_PERMISSIONS_REQUEST_CODE);
    }

    @Override
    public void onRequestPermissionsResult(final int requestCode,
                                           @NonNull final String[] permissions,
                                           @NonNull final int[] grantResults) {
        if (requestCode == REQUIRED_PERMISSIONS_REQUEST_CODE) {
            // We do not use grantResults as some of the granted permissions might have been
            // revoked while the permissions dialog box was being shown for the missing permissions.
            if (!redirectIfNeeded()) {
                final long currentTimeMillis = SystemClock.elapsedRealtime();
                // If the permission request completes very quickly, it must be because the system
                // automatically denied. This can happen if the user had previously denied it
                // and checked the "Never ask again" check box.
                if ((currentTimeMillis - mRequestTimeMillis) < AUTOMATED_RESULT_THRESHOLD_MILLLIS) {
                    // Legacy view-visibility swap (mNextView GONE / mSettingsView +
                    // procedure text VISIBLE) is now a Compose state flip.
                    mAutoDenied.setValue(true);
                }
            }
        }
    }

    /** Returns true if the redirecting was performed */
    private boolean redirectIfNeeded() {
        if (!OsUtil.hasRequiredPermissions()) {
            return false;
        }

        Factory.get().onRequiredPermissionsAcquired();
        redirect();
        return true;
    }

    private void redirect() {
        UIIntents.get().launchConversationListActivity(this);
        finish();
    }
}
