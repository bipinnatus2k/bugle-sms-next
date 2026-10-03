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

import android.os.Bundle;

import com.android.messaging.R;

import dagger.hilt.android.AndroidEntryPoint;

/**
 * Show a list of currently blocked participants.
 */
@AndroidEntryPoint
public class BlockedParticipantsActivity extends BugleActionBarActivity {

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // S7a P1-P5 flip (S7a ticket; exemption filed like S1): the legacy fragment host below is
        // replaced by a ComposeView bound to BlockedParticipantsScreen (feature/conversationlist).
        // Empty-list auto-finish is carried by the bridge's onEmptyList callback (old
        // BlockedParticipantsFragment.onBlockedParticipantsCursorUpdated semantics).
        //
        // setContentView(R.layout.blocked_participants_activity);
        // getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        if (getSupportActionBar() != null) {
            getSupportActionBar().hide();
        }
        final androidx.compose.ui.platform.ComposeView composeView =
                new androidx.compose.ui.platform.ComposeView(this);
        setContentView(composeView);
        BlockedParticipantsAccessKt.bindBlockedParticipantsScreen(composeView, this);
    }

    // S7a P3 flip: home-as-back handling removed with the ActionBar (Compose TopAppBar's
    // back arrow calls activity.finish(), same single-activity stack semantics as the old
    // onBackPressed delegation).
    //
    // @Override
    // public boolean onOptionsItemSelected(@NonNull final MenuItem item) {
    //     if (item.getItemId() == android.R.id.home) {// Treat the home press as back press so that when we go back to
    //         // ConversationActivity, it doesn't lose its original intent (conversation id etc.)
    //         onBackPressed();
    //         return true;
    //     }
    //     return super.onOptionsItemSelected(item);
    // }
}
