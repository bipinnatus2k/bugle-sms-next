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
package com.android.messaging.ui.conversationsettings

import android.os.Bundle
import androidx.compose.ui.platform.ComposeView
import com.android.messaging.R
import com.android.messaging.ui.BugleActionBarActivity
import com.android.messaging.ui.UIIntents
import com.android.messaging.ui.bindPeopleAndOptionsScreen
import com.android.messaging.util.Assert

/**
 * Shows a list of participants in a conversation.
 */
class PeopleAndOptionsActivity : BugleActionBarActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // S7a P4 flip (S1 exemption pattern): the legacy fragment host is replaced by a
        // ComposeView bound to PeopleAndOptionsScreen (feature/conversation); the add-participants
        // flow swaps the ComposeView content in place (see PeopleAndOptionsAccess). The manifest
        // entry (incl. parentActivityName=ConversationActivity) is untouched.
        if (supportActionBar != null) {
            supportActionBar!!.hide()
        }
        val conversationId = intent.getStringExtra(UIIntents.UI_INTENT_EXTRA_CONVERSATION_ID)
        Assert.notNull(conversationId)
        val composeView = ComposeView(this)
        setContentView(composeView)
        composeView.bindPeopleAndOptionsScreen(this, conversationId!!)
    }

    // S7a P4 flip: home-as-back handling removed with the ActionBar (Compose TopAppBar's
    // back arrow calls activity.finish(); the old comment's task-stack concern is moot for
    // this shell since nothing rebinds its intent).
}
