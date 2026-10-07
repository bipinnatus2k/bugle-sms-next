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
package com.android.messaging.ui.conversationlist

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.android.messaging.ui.AppNavHost
import com.android.messaging.ui.BugleActionBarActivity
import com.android.messaging.util.Trace
import dagger.hilt.android.AndroidEntryPoint

/**
 * S7b L1: 休眠面删除后的翻转宿主壳。AbstractConversationListActivity(整类只为休眠的
 * ConversationListFragment 多选 ActionMode 服务)与 ConversationListFragment 族已删,
 * 本壳直连 BugleActionBarActivity;列表面 = ComposeView 内的 AppNavHost。
 */
@AndroidEntryPoint
class ConversationListActivity : BugleActionBarActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        Trace.beginSection("ConversationListActivity.onCreate")
        super.onCreate(savedInstanceState)
        // U1 flip (phase-5, exemption filed in ticket U1): the legacy fragment load below is
        // replaced by a ComposeView hosting the Nav3 scaffold (AppNavHost, in
        // app/src/main/kotlin).
        setContent { AppNavHost(this) }
        Trace.endSection()
    }

    override fun onResume() {
        super.onResume()
        // Invalidate the menu as items that are based on settings may have changed
        // while not in the app (e.g. Talkback enabled/disable affects new conversation
        // button)
        supportInvalidateOptionsMenu()
    }
}
