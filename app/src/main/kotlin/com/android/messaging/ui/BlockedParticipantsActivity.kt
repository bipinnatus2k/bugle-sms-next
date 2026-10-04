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
import androidx.compose.ui.platform.ComposeView
import dagger.hilt.android.AndroidEntryPoint

/**
 * Show a list of currently blocked participants.
 */
@AndroidEntryPoint
class BlockedParticipantsActivity : BugleActionBarActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // S7a P1-P5 flip (S7a ticket; exemption filed like S1): the legacy fragment host below is
        // replaced by a ComposeView bound to BlockedParticipantsScreen (feature/conversationlist).
        // Empty-list auto-finish is carried by the bridge's onEmptyList callback (old
        // BlockedParticipantsFragment.onBlockedParticipantsCursorUpdated semantics).
        if (supportActionBar != null) {
            supportActionBar!!.hide()
        }
        val composeView = ComposeView(this)
        setContentView(composeView)
        composeView.bindBlockedParticipantsScreen(this)
    }
}
