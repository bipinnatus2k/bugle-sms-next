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
package com.android.messaging.ui.conversation

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.support.v7.mms.pdu.ContentType
import android.text.TextUtils
import android.util.Log
import android.view.MenuItem
import android.view.ViewGroup
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import com.android.messaging.R
import com.android.messaging.ui.BugleActionBarActivity
import com.android.messaging.ui.DraftMessage
import com.android.messaging.ui.UIIntents
import com.android.messaging.ui.bindConversationScreen
import com.android.messaging.ui.bindNewConversationScreen
import com.android.messaging.ui.conversationlist.ConversationListActivity
import dagger.hilt.android.AndroidEntryPoint

/**
 * S7b L1: 休眠面删除后的翻转宿主壳。旧 ConversationFragment / ContactPickerFragment /
 * ConversationActivityUiState 状态机整族已删——本壳只保留两条 Compose 装载路径
 * (既有会话 / 新建会话)+ widget 的"更多会话"跳转与附件直显分支。原 Fragment 宿主
 * 回调(ConversationFragmentHost / ContactPickerFragmentHost)与 updateUiState 状态机
 * 仅被被删 Fragment 驱动,一并删除(删除性修剪,无行为新增)。
 *
 * S14/T14.2:@AndroidEntryPoint(壳,manifest 不动)——Compose 绑定内的 hiltViewModel
 * 由此取得图的 ViewModelProvider(ConversationAccess 同文件 KDoc)。
 */
@AndroidEntryPoint
class ConversationActivity : BugleActionBarActivity() {
    private var mConversationId: String? = null

    /** U7-b(搜索跳转锚):null = 普通打开(无锚);非空 = 会话页进场定位该消息。 */
    private var mFocusMessageId: String? = null

    /**
     * u8:转发/分享链的草稿载体(draft_data extra;UIIntentsImpl.getConversationActivityIntent
     * 组装、ForwardMessageActivity 选人屏中转)。此前本壳从不消费该 extra,转发选完目标
     * 会话 composer 恒空白——现两个装载分支都下传,经绑定层 seed 进会话 VM。
     */
    private var mInitialDraft: DraftMessage? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i("ConvEntryPerf", "activity.onCreate.begin") // 真机测量桩(临时,量完移除)

        // Widget "more conversations" fill-in intent only lands on a fresh (non-recreated)
        // activity; redirect straight to the conversation list.
        if (savedInstanceState == null &&
            intent.getBooleanExtra(
                UIIntents.UI_INTENT_EXTRA_GOTO_CONVERSATION_LIST, false
            )
        ) {
            // See the comment in BugleWidgetService.getViewMoreConversationsView() why this
            // is unfortunately necessary. The Bugle desktop widget can display a list of
            // conversations. When there are more conversations that can be displayed in
            // the widget, the last item is a "More conversations" item. The way widgets
            // are built, the list items can only go to a single fill-in intent which points
            // to this ConversationActivity. When the user taps on "More conversations", we
            // really want to go to the ConversationList. This code makes that possible.
            finish()
            val convListIntent = Intent(this, ConversationListActivity::class.java)
            convListIntent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP
            startActivity(convListIntent)
            return
        }

        mConversationId = intent.getStringExtra(UIIntents.UI_INTENT_EXTRA_CONVERSATION_ID)
        mFocusMessageId = intent.getStringExtra(UIIntents.UI_INTENT_EXTRA_FOCUS_MESSAGE_ID)
        // u8:转发/分享草稿(读取习惯照 ForwardMessageActivity 的 IntentCompat 形)。
        mInitialDraft = IntentCompat.getParcelableExtra(
            intent,
            UIIntents.UI_INTENT_EXTRA_DRAFT_DATA,
            DraftMessage::class.java,
        )

        // See if we're getting called from a widget to directly display an image or video
        val extraToDisplay =
            intent.getStringExtra(UIIntents.UI_INTENT_EXTRA_ATTACHMENT_URI)
        if (!TextUtils.isEmpty(extraToDisplay)) {
            val contentType =
                intent.getStringExtra(UIIntents.UI_INTENT_EXTRA_ATTACHMENT_TYPE)
            if (ContentType.isImageType(contentType)) {
                // S7b L2.2:photosUri(provider images uri)与动画 bounds 参数随
                // MessagingContentProvider 删除(翻转宿主本无消费者)。
                UIIntents.get().launchFullScreenPhotoViewer(this, Uri.parse(extraToDisplay))
            } else if (ContentType.isVideoType(contentType)) {
                UIIntents.get().launchFullScreenVideoViewer(this, Uri.parse(extraToDisplay))
            }
        }

        // U2 (phase-5) strangler flip: existing-conversation mode renders the Compose
        // screen (feature/conversation; sending goes through the phase-3 queue engine via
        // the delegate seam). S2 (U3) flip: new-conversation mode (empty conversation id)
        // now renders the Compose contact picker (feature/contactpicker); on conversation
        // creation the bridge swaps the ComposeView content to the conversation screen
        // in place (same document task).
        if (!TextUtils.isEmpty(mConversationId)) {
            val composeView = ComposeView(this)
            setContentView(composeView)
            composeView.bindConversationScreen(this, mConversationId!!, mFocusMessageId, mInitialDraft)
            Log.i("ConvEntryPerf", "activity.onCreate.end") // 真机测量桩(临时,量完移除)
            return
        }

        val pickerView = ComposeView(this)
        setContentView(pickerView)
        pickerView.bindNewConversationScreen(this, mInitialDraft)
    }

    override fun onNavigateUp(): Boolean {
        onNavigationUpPressed()
        return super.onNavigateUp()
    }

    private fun onNavigationUpPressed() {
        onFinishCurrentConversation()
    }

    private fun onFinishCurrentConversation() {
        // Simply finish the current activity. The current design is to leave any empty
        // conversations as is.
        finishAfterTransition()
    }

    companion object {
        const val FINISH_RESULT_CODE = 1
    }
}
