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

import android.appwidget.AppWidgetManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.android.messaging.Factory
import com.android.messaging.datamodel.data.MessageData
import com.android.messaging.ui.conversationlist.ForwardMessageActivity
import com.android.messaging.ui.conversationlist.ShareIntentActivity
import com.android.messaging.ui.WidgetPickConversationActivity
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.feature.conversationlist.ConversationPickerScreen
import dev.bipinnatus.messaging.feature.conversationlist.ConversationPickerViewModel
import dagger.hilt.EntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * S3b 选会话翻转桥:转发/分享/小部件配置三个 legacy Activity 共用
 * [ConversationPickerScreen](EntryPoint 取仓库;VM 组合外构造,同款接缝纪律)。
 * draft 构建与 widget 落库全部留在 Activity 的 legacy 代码里(零漂移),本桥只管 UI。
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface ConversationPickerAccessEntryPoint {
    fun conversationRepository(): ConversationRepository
}

private fun ComposeView.prepare(activity: ComponentActivity) {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
}

private fun pickerViewModel(activity: ComponentActivity): ConversationPickerViewModel =
    ConversationPickerViewModel.factory(
        EntryPointAccessors.fromApplication(
            activity.applicationContext, ConversationPickerAccessEntryPoint::class.java,
        ).conversationRepository(),
    ).create(ConversationPickerViewModel::class.java)

/** 转发目标选择(旧 ForwardMessageActivity:选中即携 draft 拉起会话页)。 */
fun ComposeView.bindForwardMessagePicker(activity: ComponentActivity, draft: MessageData?) {
    val viewModel = pickerViewModel(activity)
    prepare(activity)
    setContent {
        BugleTheme {
            ConversationPickerScreen(
                viewModel = viewModel,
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
    val viewModel = pickerViewModel(activity)
    prepare(activity)
    setContent {
        BugleTheme {
            ConversationPickerScreen(
                viewModel = viewModel,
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

/** 小部件配置选择(旧 WidgetPickConversationActivity:选中落 widget prefs + 重建 + RESULT_OK)。 */
fun ComposeView.bindWidgetPickPicker(activity: WidgetPickConversationActivity, appWidgetId: Int) {
    val viewModel = pickerViewModel(activity)
    prepare(activity)
    setContent {
        BugleTheme {
            ConversationPickerScreen(
                viewModel = viewModel,
                title = activity.getString(com.android.messaging.R.string.app_name),
                allowNewConversation = false, // 旧 HIDE_NEW_CONVERSATION_BUTTON_KEY
                onPick = { conversationId ->
                    WidgetPickConversationActivity.saveConversationidPref(appWidgetId, conversationId)
                    // S7a/P6: DataStore 真相写入(Glance 读点);先于 rebuildWidget,保证
                    // onUpdate 读到新绑定。runBlocking = 一次性微小写,保序要求明确。
                    kotlinx.coroutines.runBlocking {
                        dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
                            .create(activity).setWidgetConversationId(appWidgetId, conversationId)
                    }
                    com.android.messaging.widget.WidgetConversationProvider.rebuildWidget(
                        activity, appWidgetId)
                    activity.setResult(
                        android.app.Activity.RESULT_OK,
                        android.content.Intent().putExtra(
                            AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId),
                    )
                    activity.finish()
                },
                onBack = { activity.finish() },
            )
        }
    }
}
