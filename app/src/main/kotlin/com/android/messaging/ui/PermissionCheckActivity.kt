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
package com.android.messaging.ui

import android.app.Application
import android.content.ComponentCallbacks
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import androidx.compose.runtime.MutableState
import androidx.compose.ui.platform.ComposeView
import com.android.messaging.Factory
import com.android.messaging.R
import com.android.messaging.util.OsUtil
import com.android.messaging.util.UiUtils
import androidx.activity.ComponentActivity

/**
 * Activity to check if the user has required permissions. If not, it will try to prompt the user
 * to grant permissions. However, the OS may not actually prompt the user if the user had
 * previously checked the "Never ask again" checkbox while denying the required permissions.
 */
class PermissionCheckActivity : ComponentActivity() {
    private var mRequestTimeMillis: Long = 0

    // S7a P1 flip: the "system auto-denied" UI state (drives hide "next" / show "settings" +
    // procedure text) lives in a Compose state created by the bridge; the guard logic below is
    // untouched. Plain Activity -> ComponentActivity for the view-tree lifecycle ComposeView
    // needs (same rewrite reason as ClassZeroActivity, ticket s3b).
    private var mAutoDenied: MutableState<Boolean>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (redirectIfNeeded()) {
            return
        }

        mAutoDenied = newAutoDeniedState()
        UiUtils.setStatusBarColor(this, getColor(R.color.permission_check_activity_background))
        val composeView = ComposeView(this)
        setContentView(composeView)
        composeView.bindPermissionCheckScreen(this, mAutoDenied!!)
    }

    override fun onResume() {
        super.onResume()

        if (redirectIfNeeded()) {
            return
        }
    }

    /** S7a P1 flip: made public for the Compose bridge's "next" callback (was private). */
    fun tryRequestPermission() {
        val missingPermissions = OsUtil.getMissingRequiredPermissions()
        if (missingPermissions.isEmpty()) {
            redirect()
            return
        }

        mRequestTimeMillis = SystemClock.elapsedRealtime()
        requestPermissions(missingPermissions, REQUIRED_PERMISSIONS_REQUEST_CODE)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUIRED_PERMISSIONS_REQUEST_CODE) {
            // We do not use grantResults as some of the granted permissions might have been
            // revoked while the permissions dialog box was being shown for the missing permissions.
            if (!redirectIfNeeded()) {
                val currentTimeMillis = SystemClock.elapsedRealtime()
                // If the permission request completes very quickly, it must be because the system
                // automatically denied. This can happen if the user had previously denied it
                // and checked the "Never ask again" check box.
                if ((currentTimeMillis - mRequestTimeMillis) < AUTOMATED_RESULT_THRESHOLD_MILLLIS) {
                    // Legacy view-visibility swap (mNextView GONE / mSettingsView +
                    // procedure text VISIBLE) is now a Compose state flip.
                    mAutoDenied!!.value = true
                }
            }
        }
    }

    /** Returns true if the redirecting was performed */
    private fun redirectIfNeeded(): Boolean {
        if (!OsUtil.hasRequiredPermissions()) {
            return false
        }

        Factory.get().onRequiredPermissionsAcquired()
        redirect()
        return true
    }

    private fun redirect() {
        UIIntents.get().launchConversationListActivity(this)
        finish()
    }

    companion object {
        private const val REQUIRED_PERMISSIONS_REQUEST_CODE = 1
        private const val AUTOMATED_RESULT_THRESHOLD_MILLLIS = 250L
        private const val PACKAGE_URI_PREFIX = "package:"
    }
}
