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

package com.android.messaging.ui.conversation;

import android.content.Intent;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.support.v7.mms.pdu.ContentType;
import android.text.TextUtils;
import android.view.MenuItem;

import androidx.annotation.NonNull;

import com.android.messaging.R;
import com.android.messaging.datamodel.MessagingContentProvider;
import com.android.messaging.ui.BugleActionBarActivity;
import com.android.messaging.ui.UIIntents;
import com.android.messaging.ui.conversationlist.ConversationListActivity;
import com.android.messaging.util.UiUtils;

/**
 * S7b L1: 休眠面删除后的翻转宿主壳。旧 ConversationFragment / ContactPickerFragment /
 * ConversationActivityUiState 状态机整族已删——本壳只保留两条 Compose 装载路径
 * (既有会话 / 新建会话)+ widget 的"更多会话"跳转与附件直显分支。原 Fragment 宿主
 * 回调(ConversationFragmentHost / ContactPickerFragmentHost)与 updateUiState 状态机
 * 仅被被删 Fragment 驱动,一并删除(删除性修剪,无行为新增)。
 */
public class ConversationActivity extends BugleActionBarActivity {
    public static final int FINISH_RESULT_CODE = 1;

    private String mConversationId;

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.conversation_activity);

        final Intent intent = getIntent();

        // Widget "more conversations" fill-in intent only lands on a fresh (non-recreated)
        // activity; redirect straight to the conversation list.
        if (savedInstanceState == null &&
                intent.getBooleanExtra(
                        UIIntents.UI_INTENT_EXTRA_GOTO_CONVERSATION_LIST, false)) {
            // See the comment in BugleWidgetService.getViewMoreConversationsView() why this
            // is unfortunately necessary. The Bugle desktop widget can display a list of
            // conversations. When there are more conversations that can be displayed in
            // the widget, the last item is a "More conversations" item. The way widgets
            // are built, the list items can only go to a single fill-in intent which points
            // to this ConversationActivity. When the user taps on "More conversations", we
            // really want to go to the ConversationList. This code makes that possible.
            finish();
            final Intent convListIntent = new Intent(this, ConversationListActivity.class);
            convListIntent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(convListIntent);
            return;
        }

        mConversationId = intent.getStringExtra(UIIntents.UI_INTENT_EXTRA_CONVERSATION_ID);

        // See if we're getting called from a widget to directly display an image or video
        final String extraToDisplay =
                intent.getStringExtra(UIIntents.UI_INTENT_EXTRA_ATTACHMENT_URI);
        if (!TextUtils.isEmpty(extraToDisplay)) {
            final String contentType =
                    intent.getStringExtra(UIIntents.UI_INTENT_EXTRA_ATTACHMENT_TYPE);
            final Rect bounds = UiUtils.getMeasuredBoundsOnScreen(
                    findViewById(R.id.conversation_and_compose_container));
            if (ContentType.isImageType(contentType)) {
                final Uri imagesUri = MessagingContentProvider.buildConversationImagesUri(
                        mConversationId);
                UIIntents.get().launchFullScreenPhotoViewer(
                        this, Uri.parse(extraToDisplay), bounds, imagesUri);
            } else if (ContentType.isVideoType(contentType)) {
                UIIntents.get().launchFullScreenVideoViewer(this, Uri.parse(extraToDisplay));
            }
        }

        // U2 (phase-5) strangler flip: existing-conversation mode renders the Compose
        // screen (feature/conversation; sending goes through the phase-3 queue engine via
        // the delegate seam). S2 (U3) flip: new-conversation mode (empty conversation id)
        // now renders the Compose contact picker (feature/contactpicker); on conversation
        // creation the bridge swaps the ComposeView content to the conversation screen
        // in place (same document task).
        if (!TextUtils.isEmpty(mConversationId)) {
            final androidx.compose.ui.platform.ComposeView composeView =
                    new androidx.compose.ui.platform.ComposeView(this);
            ((android.view.ViewGroup) findViewById(
                    R.id.conversation_fragment_container)).addView(
                    composeView,
                    new android.view.ViewGroup.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT));
            com.android.messaging.ui.ConversationAccessKt.bindConversationScreen(
                    composeView, this, mConversationId);
            return;
        }

        final androidx.compose.ui.platform.ComposeView pickerView =
                new androidx.compose.ui.platform.ComposeView(this);
        ((android.view.ViewGroup) findViewById(
                R.id.conversation_fragment_container)).addView(
                pickerView,
                new android.view.ViewGroup.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        com.android.messaging.ui.ConversationAccessKt.bindNewConversationScreen(pickerView, this);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull final MenuItem menuItem) {
        if (super.onOptionsItemSelected(menuItem)) {
            return true;
        }
        if (menuItem.getItemId() == android.R.id.home) {
            onNavigationUpPressed();
            return true;
        }
        return false;
    }

    public void onNavigationUpPressed() {
        onFinishCurrentConversation();
    }

    public void onFinishCurrentConversation() {
        // Simply finish the current activity. The current design is to leave any empty
        // conversations as is.
        finishAfterTransition();
    }
}
