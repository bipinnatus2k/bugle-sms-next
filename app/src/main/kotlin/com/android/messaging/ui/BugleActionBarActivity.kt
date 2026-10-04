/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024-2025 The LineageOS Project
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

import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.appcompat.app.ActionBar
import androidx.appcompat.app.AppCompatActivity
import com.android.messaging.R
import com.android.messaging.util.BugleActivityUtil
import com.android.messaging.util.LogUtil
import com.android.messaging.util.UiUtils

/**
 * Base class for app activities that use an action bar. Responsible for permission redirect,
 * lifecycle logging and the action bar invalidation seam for subcomponents.
 *
 * S7b L3a:Java -> Kotlin 逐行搬移 + 死面删除:
 * - ImeUtil.ImeStateHost 实现(mImeStateObservers/mImeOpen/onDisplayHeightChanged/
 *   register/unregister/isImeOpen)整体删除——观察者集合全仓零注册方(isImeOpen 亦零调用方),
 *   旧路径本就只对空集合迭代,无可观察行为;ImeDetectFrameLayout(唯一外部触发方,
 *   instanceof 守卫)与 ImeUtil 的 Host/Observer 接口随本批一并清算。
 * - CustomActionMode 内部类与 startActionMode/dismissActionMode/getActionMode/
 *   getActionModeCallback 删除——全仓零调用方(多选 ActionMode 面随 L1 休眠 UI 死亡);
 *   onCreateOptionsMenu/onPrepareOptionsMenu/onOptionsItemSelected 的 ActionMode
 *   委托分支随删(无 ActionMode 时基类三方法本就回落 super,语义不变)。
 * - getIsDestroyed/mDestroyed 删除(零调用方)。
 * 保留:权限重定向/onCreate 状态栏着色/生命周期日志/invalidateActionBar→updateActionBar
 * (ConversationListActivity 覆写 updateActionBar 并在 onCreate 末尾调用 invalidateActionBar,
 * 装载时序原样)。
 */
open class BugleActionBarActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (UiUtils.redirectToPermissionCheckIfNeeded(this)) {
            return
        }

        LogUtil.v(LogUtil.BUGLE_TAG, "$localClassName.onCreate")

        window.statusBarColor = resources.getColor(R.color.action_bar_background_color, theme)
    }

    override fun onStart() {
        super.onStart()
        LogUtil.v(LogUtil.BUGLE_TAG, "$localClassName.onStart")
    }

    override fun onRestart() {
        super.onRestart()
        LogUtil.v(LogUtil.BUGLE_TAG, "$localClassName.onRestart")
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

    override fun onStop() {
        super.onStop()
        LogUtil.v(LogUtil.BUGLE_TAG, "$localClassName.onStop")
    }

    /**
     * Receives and handles action bar invalidation request from sub-components of this activity.
     *
     * (S7b L3a:原 ActionMode 分支随 CustomActionMode 删除;保留方法本身——子组件经它触发
     * action bar 状态刷新,ConversationListActivity.onCreate 末尾调用。)
     */
    fun invalidateActionBar() {
        updateActionBar(supportActionBar)
    }

    protected open fun updateActionBar(actionBar: ActionBar?) {
        actionBar!!.setHomeAsUpIndicator(null)
    }
}
