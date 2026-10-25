/*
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

import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.android.messaging.datamodel.data.MessageData
import com.android.messaging.ui.conversationlist.ShareIntentActivity
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.feature.conversationlist.ConversationPickerScreen
import dev.bipinnatus.messaging.feature.conversationlist.ConversationPickerViewModel

/**
 * S3b 选会话翻转桥:转发/分享/小部件配置三个 legacy Activity(@AndroidEntryPoint 壳,
 * manifest 不动)共用 [ConversationPickerScreen];VM 由组合内 hiltViewModel 从 Hilt 图
 * 解析(S14/T14.2,EntryPoint 手搓仓库/factory 构造随下线)。draft 构建与 widget 落库
 * 全部留在 Activity 的 legacy 代码里(零漂移),本桥只管 UI 装载与回调路由。
 */

private fun ComposeView.prepare(activity: ComponentActivity) {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
}

/** 转发目标选择(旧 ForwardMessageActivity:选中即携 draft 拉起会话页)。 */
fun ComposeView.bindForwardMessagePicker(activity: ComponentActivity, draft: MessageData?) {
    prepare(activity)
    setContent {
        BugleTheme {
            ConversationPickerScreen(
                viewModel = hiltViewModel<ConversationPickerViewModel>(),
                title = activity.getString(
                    com.android.messaging.R.string.forward_message_activity_title),
                allowNewConversation = true,
                onPick = { conversationId ->
                    UIIntents.get().launchConversationActivity(activity, conversationId, draft)
                    activity.finish()
                },
                onNewConversation = {
                    UIIntents.get().launchCreateNewConversationActivity(activity, draft)
                    activity.finish()
                },
                onBack = { activity.finish() },
            )
        }
    }
}

/** 分享目标选择(旧 ShareIntentFragment 的选择面;draft 由 Activity 侧 legacy 逻辑构建)。 */
fun ComposeView.bindShareIntentPicker(activity: ShareIntentActivity, draft: MessageData?) {
    prepare(activity)
    setContent {
        BugleTheme {
            ConversationPickerScreen(
                viewModel = hiltViewModel<ConversationPickerViewModel>(),
                title = activity.getString(com.android.messaging.R.string.share_intent_label),
                allowNewConversation = true,
                onPick = { conversationId ->
                    UIIntents.get().launchConversationActivity(activity, conversationId, draft)
                    activity.finish()
                },
                onNewConversation = {
                    UIIntents.get().launchCreateNewConversationActivity(activity, draft)
                    activity.finish()
                },
                onBack = { activity.finish() },
            )
        }
    }
}

/**
 * 小部件配置选择(旧 WidgetPickConversationActivity):纯路由——选中回调交宿主
 * (T14.4:DataStore 写 + runBlocking 保序 + RESULT_OK 收尾原样上提出绑定层,归位
 * Activity 的 legacy 代码,同本桥 KDoc 的 S3b 分工承诺)。
 */
fun ComposeView.bindWidgetPickPicker(
    activity: WidgetPickConversationActivity,
    onPick: (String) -> Unit,
) {
    prepare(activity)
    setContent {
        BugleTheme {
            ConversationPickerScreen(
                viewModel = hiltViewModel<ConversationPickerViewModel>(),
                title = activity.getString(com.android.messaging.R.string.app_name),
                allowNewConversation = false, // 旧 HIDE_NEW_CONVERSATION_BUTTON_KEY
                onPick = onPick,
                onBack = { activity.finish() },
            )
        }
    }
}
