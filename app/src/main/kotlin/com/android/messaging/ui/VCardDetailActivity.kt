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

import android.net.Uri
import android.os.Bundle
import android.view.MenuItem
import androidx.compose.ui.platform.ComposeView
import com.android.messaging.util.Assert

/**
 * An activity that hosts the VCard detail screen showing the content of a VCard that contains one
 * or more contacts.
 */
class VCardDetailActivity : BugleActionBarActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // S3b flip (ticket s3b-entry-flips): the VCardDetailFragment plumbing is replaced by a
        // ComposeView hosting VCardDetailScreen (ez-vcard parse in app/src/main/kotlin).
        val vCardUri = intent.getParcelableExtra(UIIntents.UI_INTENT_EXTRA_VCARD_URI, Uri::class.java)
        Assert.notNull(vCardUri)
        val composeView = ComposeView(this)
        composeView.bindVCardDetailScreen(this, vCardUri!!)
        setContentView(composeView)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            // Treat the home press as back press so that when we go back to
            // ConversationActivity, it doesn't lose its original intent (conversation id etc.)
            onBackPressed()
            return true
        }
        return super.onOptionsItemSelected(item)
    }
}
