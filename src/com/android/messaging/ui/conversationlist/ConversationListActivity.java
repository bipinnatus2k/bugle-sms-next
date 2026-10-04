/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024-2025 The LineageOS Project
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

package com.android.messaging.ui.conversationlist;

import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;

import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBar;

import com.android.messaging.R;
import com.android.messaging.ui.BugleActionBarActivity;
import dagger.hilt.android.AndroidEntryPoint;
import com.android.messaging.ui.UIIntents;
import com.android.messaging.util.Trace;

/**
 * S7b L1: 休眠面删除后的翻转宿主壳。AbstractConversationListActivity(整类只为休眠的
 * ConversationListFragment 多选 ActionMode 服务)与 ConversationListFragment 族已删,
 * 本壳直连 BugleActionBarActivity;列表面 = ComposeView 内的 AppNavHost。
 */
@AndroidEntryPoint
public class ConversationListActivity extends BugleActionBarActivity {

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        Trace.beginSection("ConversationListActivity.onCreate");
        setTheme(R.style.BugleTheme_ConversationListActivity);
        super.onCreate(savedInstanceState);
        // U1 flip (phase-5, exemption filed in ticket U1): the legacy fragment load below is
        // replaced by a ComposeView hosting the Nav3 scaffold (AppNavHost, in
        // app/src/main/kotlin).
        //
        // final ConversationListFragment fragment =
        //         ConversationListFragment.createConversationListFragment(null);
        // getSupportFragmentManager()
        //         .beginTransaction()
        //         .add(android.R.id.content, fragment)
        //         .commit();
        final androidx.compose.ui.platform.ComposeView composeView =
                new androidx.compose.ui.platform.ComposeView(this);
        // Kotlin extension functions are static from Java: AppNavHostKt.bindAppNavHost.
        com.android.messaging.ui.AppNavHostKt.bindAppNavHost(composeView, this);
        setContentView(composeView);
        Trace.endSection();
        invalidateActionBar();
    }

    @Override
    protected void updateActionBar(final ActionBar actionBar) {
        actionBar.setTitle(getString(R.string.app_name));
        actionBar.setDisplayShowTitleEnabled(true);
        actionBar.setDisplayHomeAsUpEnabled(false);
        actionBar.setNavigationMode(ActionBar.NAVIGATION_MODE_STANDARD);
        actionBar.setBackgroundDrawable(new ColorDrawable(
                getResources().getColor(R.color.action_bar_background_color)));
        actionBar.show();
        super.updateActionBar(actionBar);
    }

    @Override
    public void onResume() {
        super.onResume();
        // Invalidate the menu as items that are based on settings may have changed
        // while not in the app (e.g. Talkback enabled/disable affects new conversation
        // button)
        supportInvalidateOptionsMenu();
    }

    @Override
    public boolean onCreateOptionsMenu(final Menu menu) {
        if (super.onCreateOptionsMenu(menu)) {
            return true;
        }
        getMenuInflater().inflate(R.menu.conversation_list_fragment_menu, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull final MenuItem menuItem) {
        int itemId = menuItem.getItemId();
        if (itemId == R.id.action_start_new_conversation) {
            onActionBarStartNewConversation();
            return true;
        } else if (itemId == R.id.action_settings) {
            onActionBarSettings();
            return true;
        } else if (itemId == R.id.action_show_archived) {
            onActionBarArchived();
            return true;
        } else if (itemId == R.id.action_show_blocked_contacts) {
            onActionBarBlockedParticipants();
            return true;
        }
        return super.onOptionsItemSelected(menuItem);
    }

    public void onActionBarStartNewConversation() {
        UIIntents.get().launchCreateNewConversationActivity(this, null);
    }

    public void onActionBarSettings() {
        UIIntents.get().launchSettingsActivity(this);
    }

    public void onActionBarBlockedParticipants() {
        UIIntents.get().launchBlockedParticipantsActivity(this);
    }

    public void onActionBarArchived() {
        // S7a P2: archived entry becomes a Nav3 push inside this activity's AppNavHost
        // (old ArchivedConversationListActivity deleted; UIIntents.launchArchivedConversationsActivity
        // removed). The Java->Compose bridge pops the typed NavKey onto the back stack.
        com.android.messaging.ui.AppNavHostKt.openArchivedDestination();
    }
}
