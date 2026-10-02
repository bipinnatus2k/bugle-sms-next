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

import android.appwidget.AppWidgetManager;
import android.content.Intent;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentOnAttachListener;

import com.android.messaging.Factory;
import com.android.messaging.datamodel.data.ConversationListItemData;
import com.android.messaging.ui.conversationlist.ShareIntentFragment;
import com.android.messaging.util.Assert;
import com.android.messaging.util.BuglePrefs;
import com.android.messaging.widget.WidgetConversationProvider;

public class WidgetPickConversationActivity extends BaseBugleActivity {

    private int mAppWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID;

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Set the result to CANCELED.  This will cause the widget host to cancel
        // out of the widget placement if they press the back button.
        setResult(RESULT_CANCELED);

        // Find the widget id from the intent.
        final Intent intent = getIntent();
        final Bundle extras = intent.getExtras();
        if (extras != null) {
            mAppWidgetId = extras.getInt(
                    AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID);
        }

        // If they gave us an intent without the widget id, just bail.
        if (mAppWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish();
        }

        // S3b flip (ticket s3b-entry-flips): the ShareIntentFragment picker below is replaced
        // by a ComposeView picker (pick handling + widget pref/rebuild/result live in the
        // Kotlin bridge ConversationPickerAccess.bindWidgetPickPicker).
        final androidx.compose.ui.platform.ComposeView composeView =
                new androidx.compose.ui.platform.ComposeView(this);
        com.android.messaging.ui.ConversationPickerAccessKt.bindWidgetPickPicker(
                composeView, this, mAppWidgetId);
        setContentView(composeView);
    }

    // Write the ConversationId to the SharedPreferences object for this widget
    static void saveConversationidPref(int appWidgetId, String conversationId) {
        final BuglePrefs prefs = Factory.get().getWidgetPrefs();
        prefs.putString(UIIntents.UI_INTENT_EXTRA_CONVERSATION_ID + appWidgetId, conversationId);
    }

    // Read the ConversationId from the SharedPreferences object for this widget.
    public static String getConversationIdPref(int appWidgetId) {
        final BuglePrefs prefs = Factory.get().getWidgetPrefs();
        return prefs.getString(UIIntents.UI_INTENT_EXTRA_CONVERSATION_ID + appWidgetId, null);
    }

    // Delete the ConversationId preference from the SharedPreferences object for this widget.
    public static void deleteConversationIdPref(int appWidgetId) {
        final BuglePrefs prefs = Factory.get().getWidgetPrefs();
        prefs.remove(UIIntents.UI_INTENT_EXTRA_CONVERSATION_ID + appWidgetId);
    }
}
