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

package com.android.messaging.ui.conversationsettings;

import android.os.Bundle;

import androidx.annotation.NonNull;

import com.android.messaging.R;
import com.android.messaging.ui.BugleActionBarActivity;
import com.android.messaging.ui.UIIntents;
import com.android.messaging.util.Assert;

/**
 * Shows a list of participants in a conversation.
 */
public class PeopleAndOptionsActivity extends BugleActionBarActivity {

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // S7a P4 flip (S1 exemption pattern): the legacy fragment host is replaced by a
        // ComposeView bound to PeopleAndOptionsScreen (feature/conversation); the add-participants
        // flow swaps the ComposeView content in place (see PeopleAndOptionsAccess). The manifest
        // entry (incl. parentActivityName=ConversationActivity) is untouched.
        //
        // setContentView(R.layout.people_and_options_activity);
        // getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        if (getSupportActionBar() != null) {
            getSupportActionBar().hide();
        }
        final String conversationId =
                getIntent().getStringExtra(UIIntents.UI_INTENT_EXTRA_CONVERSATION_ID);
        Assert.notNull(conversationId);
        final androidx.compose.ui.platform.ComposeView composeView =
                new androidx.compose.ui.platform.ComposeView(this);
        setContentView(composeView);
        com.android.messaging.ui.PeopleAndOptionsAccessKt.bindPeopleAndOptionsScreen(
                composeView, this, conversationId);
    }

    @Override
    public void onAttachFragment(@NonNull final androidx.fragment.app.Fragment fragment) {
        // S7a P4 flip: fragment binding dormant until :legacy deletion (old fragment no longer
        // attached; conversation id now read in onCreate and passed to the Compose bridge).
        // if (fragment instanceof PeopleAndOptionsFragment) {
        //     final String conversationId =
        //             getIntent().getStringExtra(UIIntents.UI_INTENT_EXTRA_CONVERSATION_ID);
        //     Assert.notNull(conversationId);
        //     final PeopleAndOptionsFragment peopleAndOptionsFragment =
        //             (PeopleAndOptionsFragment) fragment;
        //     peopleAndOptionsFragment.setConversationId(conversationId);
        // }
    }

    // S7a P4 flip: home-as-back handling removed with the ActionBar (Compose TopAppBar's
    // back arrow calls activity.finish(); the old comment's task-stack concern is moot for
    // this shell since nothing rebinds its intent).
    //
    // @Override
    // public boolean onOptionsItemSelected(@NonNull final MenuItem item) {
    //     if (item.getItemId() == android.R.id.home) {
    //         // Treat the home press as back press so that when we go back to
    //         // ConversationActivity, it doesn't lose its original intent (conversation id etc.)
    //         onBackPressed();
    //         return true;
    //     }
    //     return super.onOptionsItemSelected(item);
    // }
}
