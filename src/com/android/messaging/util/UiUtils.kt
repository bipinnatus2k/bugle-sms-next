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

package com.android.messaging.util

import android.app.Activity
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.animation.Animation
import android.view.animation.ScaleAnimation
import android.widget.Toast
import com.android.messaging.Factory
import com.android.messaging.R
import com.android.messaging.ui.UIIntents

/**
 * S7b L3.4: Java -> Kotlin 忠实搬移(reveal/hide 缩放动画的 onFinish 延后 post 语义、
 * 立即提交 visibility 的注释行为、权限检查重定向流逐行保留)。
 */
object UiUtils {

    /** Show a simple toast at the bottom */
    @JvmStatic
    fun showToastAtBottom(messageId: Int) {
        showToastAtBottom(getApplicationContext().getString(messageId))
    }

    /** Show a simple toast at the bottom */
    @JvmStatic
    fun showToastAtBottom(message: String) {
        val toast = Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG)
        toast.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, 0)
        toast.show()
    }

    /** Show a simple toast at the default position */
    @JvmStatic
    fun showToast(messageId: Int) {
        val toast = Toast.makeText(
            getApplicationContext(),
            getApplicationContext().getString(messageId), Toast.LENGTH_LONG
        )
        toast.setGravity(Gravity.CENTER_HORIZONTAL, 0, 0)
        toast.show()
    }

    private fun getApplicationContext(): Context {
        return Factory.get().applicationContext
    }


    /**
     * Check if the activity needs to be redirected to permission check
     * @return true if [Activity.finish] was called because redirection was performed
     */
    @JvmStatic
    fun redirectToPermissionCheckIfNeeded(activity: Activity): Boolean {
        if (!OsUtil.hasRequiredPermissions()) {
            UIIntents.get().launchPermissionCheckActivity(activity)
        } else {
            // No redirect performed
            return false
        }

        // Redirect performed
        activity.finish()
        return true
    }
}
