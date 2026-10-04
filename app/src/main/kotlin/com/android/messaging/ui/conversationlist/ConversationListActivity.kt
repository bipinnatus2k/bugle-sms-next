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

import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import androidx.appcompat.app.ActionBar
import androidx.compose.ui.platform.ComposeView
import com.android.messaging.R
import com.android.messaging.ui.BugleActionBarActivity
import com.android.messaging.ui.UIIntents
import com.android.messaging.ui.bindAppNavHost
import com.android.messaging.ui.openArchivedDestination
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
        setTheme(R.style.BugleTheme_ConversationListActivity)
        super.onCreate(savedInstanceState)
        // U1 flip (phase-5, exemption filed in ticket U1): the legacy fragment load below is
        // replaced by a ComposeView hosting the Nav3 scaffold (AppNavHost, in
        // app/src/main/kotlin).
        val composeView = ComposeView(this)
        composeView.bindAppNavHost(this)
        setContentView(composeView)
        Trace.endSection()
        invalidateActionBar()
    }

    override fun updateActionBar(actionBar: ActionBar?) {
        actionBar!!.setTitle(getString(R.string.app_name))
        actionBar.setDisplayShowTitleEnabled(true)
        actionBar.setDisplayHomeAsUpEnabled(false)
        actionBar.setNavigationMode(ActionBar.NAVIGATION_MODE_STANDARD)
        actionBar.setBackgroundDrawable(
            ColorDrawable(resources.getColor(R.color.action_bar_background_color))
        )
        actionBar.show()
        super.updateActionBar(actionBar)
    }

    override fun onResume() {
        super.onResume()
        // Invalidate the menu as items that are based on settings may have changed
        // while not in the app (e.g. Talkback enabled/disable affects new conversation
        // button)
        supportInvalidateOptionsMenu()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (super.onCreateOptionsMenu(menu)) {
            return true
        }
        menuInflater.inflate(R.menu.conversation_list_fragment_menu, menu)
        return true
    }

    override fun onOptionsItemSelected(menuItem: MenuItem): Boolean {
        val itemId = menuItem.itemId
        when {
            itemId == R.id.action_start_new_conversation -> {
                onActionBarStartNewConversation()
                return true
            }
            itemId == R.id.action_settings -> {
                onActionBarSettings()
                return true
            }
            itemId == R.id.action_show_archived -> {
                onActionBarArchived()
                return true
            }
            itemId == R.id.action_show_blocked_contacts -> {
                onActionBarBlockedParticipants()
                return true
            }
        }
        return super.onOptionsItemSelected(menuItem)
    }

    fun onActionBarStartNewConversation() {
        UIIntents.get().launchCreateNewConversationActivity(this, null)
    }

    fun onActionBarSettings() {
        UIIntents.get().launchSettingsActivity(this)
    }

    fun onActionBarBlockedParticipants() {
        UIIntents.get().launchBlockedParticipantsActivity(this)
    }

    fun onActionBarArchived() {
        // S7a P2: archived entry becomes a Nav3 push inside this activity's AppNavHost
        // (old ArchivedConversationListActivity deleted; UIIntents.launchArchivedConversationsActivity
        // removed). The Java->Compose bridge pops the typed NavKey onto the back stack.
        openArchivedDestination()
    }
}
