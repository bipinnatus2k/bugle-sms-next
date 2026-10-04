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

import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import com.android.messaging.util.BugleActivityUtil
import com.android.messaging.util.LogUtil
import com.android.messaging.util.UiUtils

/**
 * Base class for app activities that would normally derive from Activity. Responsible for
 * ensuring app requirements are met during onResume()
 */
open class BaseBugleActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (UiUtils.redirectToPermissionCheckIfNeeded(this)) {
            return
        }
    }

    public override fun onResume() {
        super.onResume()
        LogUtil.v(LogUtil.BUGLE_TAG, "$localClassName.onResume")
        BugleActivityUtil.onActivityResume(this, this)
    }

    public override fun onPause() {
        super.onPause()
        LogUtil.v(LogUtil.BUGLE_TAG, "$localClassName.onPause")
    }
}
