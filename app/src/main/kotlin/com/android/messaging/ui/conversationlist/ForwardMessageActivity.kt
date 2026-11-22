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

import android.os.Bundle
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.IntentCompat
import com.android.messaging.ui.BaseBugleActivity
import com.android.messaging.ui.DraftMessage
import com.android.messaging.ui.UIIntents
import com.android.messaging.ui.bindForwardMessagePicker
import dagger.hilt.android.AndroidEntryPoint

/**
 * An activity that lets the user forward a SMS/MMS message by picking from a conversation in the
 * conversation list.
 *
 * S7b L1: 休眠面删除后的翻转宿主壳。旧 ConversationListFragmentHost 实现体(仅被被删
 * ConversationListFragment 回调)一并删除;选择面 = ComposeView 内的
 * ConversationPickerScreen(ConversationPickerAccess.bindForwardMessagePicker)。
 *
 * S14/T14.2:@AndroidEntryPoint 壳(manifest 不动)——Compose 绑定内的 hiltViewModel
 * 由此取得图的 ViewModelProvider。
 */
@AndroidEntryPoint
class ForwardMessageActivity : BaseBugleActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // S3b flip (ticket s3b-entry-flips): the pick-mode list fragment below is replaced
        // by a ComposeView picker (feature/conversationlist ConversationPickerScreen); pick
        // handling (launch conversation with the forwarded draft) lives in the Kotlin bridge.
        // S13③:载体换型 DraftMessage(extra 键名不变)。
        val mDraftMessage: DraftMessage? =
            IntentCompat.getParcelableExtra(intent,UIIntents.UI_INTENT_EXTRA_DRAFT_DATA, DraftMessage::class.java)
        val composeView = ComposeView(this)
        composeView.bindForwardMessagePicker(this, mDraftMessage)
        setContentView(composeView)
    }
}
