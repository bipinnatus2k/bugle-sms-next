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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import dev.bipinnatus.messaging.core.data.di.SyncAccess
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.feature.conversation.ComposerPanelExpansion
import dev.bipinnatus.messaging.feature.conversation.ConversationScreen
import dev.bipinnatus.messaging.feature.conversation.ConversationViewModel
import dev.bipinnatus.messaging.feature.conversation.MediaPick
import dev.bipinnatus.messaging.feature.conversation.MediaPickerPanelSlot
import dev.bipinnatus.messaging.feature.contactpicker.ContactPickerScreen
import dev.bipinnatus.messaging.feature.contactpicker.ContactPickerViewModel
import dev.bipinnatus.messaging.feature.mediapicker.MediaPickerExpansion
import dev.bipinnatus.messaging.feature.mediapicker.MediaPickerItem
import dev.bipinnatus.messaging.feature.mediapicker.MediaPickerPanel

/**
 * 会话页/选人屏的翻转桥装配面(S14/T14.3 拆散,原 ConversationAccess.kt 按 Q9 裁定
 * 按职能拆分删除——本文件承接"绑定装配 + slot 实现 + 三态映射"职能;意图桥见
 * [ConversationIntents.kt])。
 *
 * U2(phase-5)会话页翻转桥:legacy [ConversationActivity](@AndroidEntryPoint 壳,manifest
 * 不动)把 [ConversationScreen] 装进 ComposeView;VM 由组合内 hiltViewModel 从 Hilt 图解析
 * (S14/T14.2,settings 三屏 c0d8bfb2 同款——EntryPoint 手搓仓库/factory 构造随下线,
 * 旧"K2 IR 嵌套 lambda 限制"绕道一并撤除)。
 */

/** 会话页三态 → 面板三态(下行;COLLAPSED 时页面根本不调到面板,留这条只为穷尽)。 */
internal fun ComposerPanelExpansion.toMediaPickerExpansion(): MediaPickerExpansion = when (this) {
    ComposerPanelExpansion.COLLAPSED -> MediaPickerExpansion.CLOSED
    ComposerPanelExpansion.HALF -> MediaPickerExpansion.HALF
    ComposerPanelExpansion.FULL -> MediaPickerExpansion.FULL
}

/** 面板三态 → 会话页三态(上行;把手/惯性手势的收档经此回到页面状态)。 */
internal fun MediaPickerExpansion.toComposerPanelExpansion(): ComposerPanelExpansion = when (this) {
    MediaPickerExpansion.CLOSED -> ComposerPanelExpansion.COLLAPSED
    MediaPickerExpansion.HALF -> ComposerPanelExpansion.HALF
    MediaPickerExpansion.FULL -> ComposerPanelExpansion.FULL
}

/**
 * MediaPickerPanelSlot 的 :app 实现(T14.3 去重:两个绑定点的就地切换共用同一份——
 * MediaPick ↔ MediaPickerItem 映射 + expansion 双向映射;其余回调纯转发)。
 */
private val mediaPickerPanelSlot: MediaPickerPanelSlot =
    { selected, onSelect, onUnselect, onDismiss, expansion, onExpansionChange ->
        MediaPickerPanel(
            selected = selected.map { MediaPickerItem(it.uri, it.contentType) },
            onSelect = { onSelect(MediaPick(it.uri, it.contentType)) },
            onUnselect = onUnselect,
            onDismiss = onDismiss,
            expansion = expansion.toMediaPickerExpansion(),
            onExpansionChange = { reported -> onExpansionChange(reported.toComposerPanelExpansion()) },
            modifier = Modifier.fillMaxWidth(),
        )
    }

/**
 * 会话屏装配体(T14.3 拆散:两个绑定点原先各装配一遍的七件套回调收归一份;
 * VM 由组合内 hiltViewModel 携 conversationId 从图解析)。
 *
 * [focusMessageId] = U7-b(2026-11-09)搜索跳转锚:null = 普通打开;非空经
 * assisted factory 注入 VM(进场一次性换算成反向列表行位,Screen 消费)。
 * 新建会话语权(空的 save-part)落点切换携带 null(建好即到最新,无锚)。
 */
@Composable
private fun ConversationContent(activity: ComponentActivity, conversationId: String, focusMessageId: String?) {
    // 真机反馈缓解桩:进场先挡住进场同步(Room 单连接串行化——首载窗口里任何同步都
    // 拉长"加载中"),首载完成回调放行;量完连桩移除。
    SyncAccess.conversationFirstLoadPresented = false
    ConversationScreen(
        viewModel = hiltViewModel<ConversationViewModel, ConversationViewModel.Factory>(
            creationCallback = { factory -> factory.create(conversationId, focusMessageId) },
        ),
        onBack = { activity.finish() },
        onOpenAttachment = { uri, contentType ->
            openAttachment(activity, uri, contentType)
        },
        // S7a P4:People & options 入口(旧 ConversationFragment.java:766-769 的
        // action_people_and_options → launchPeopleAndOptionsActivity 原样)。
        onOpenPeopleAndOptions = {
            UIIntents.get().launchPeopleAndOptionsActivity(activity, conversationId)
        },
        // S7a.5 P-A/P-B:打电话/添加联系人/转发的意图桥(实现在 ConversationIntents.kt,
        // 两个绑定点共用)。
        onDial = { destination -> startDial(activity, destination) },
        onAddContact = { destination -> startAddContact(activity, destination) },
        onForwardMessage = { message -> startForward(activity, message) },
        mediaPickerPanel = mediaPickerPanelSlot,
        onFirstPagePresented = { SyncAccess.conversationFirstLoadPresented = true },
    )
}

/** 既有会话分支(Java 侧翻转桥,仅 [ConversationActivity] 的 onCreate 一处调用)。 */
fun ComposeView.bindConversationScreen(
    activity: ComponentActivity,
    conversationId: String,
    focusMessageId: String? = null,
) {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    setContent {
        BugleTheme {
            ConversationContent(activity, conversationId, focusMessageId)
        }
    }
}

/**
 * S2/U3 新建会话选人屏翻转桥:legacy [ConversationActivity] 空会话分支(新会话)经此
 * 装载 [ContactPickerScreen]。会话建好后**就地切换**为 [ConversationScreen](同一
 * ComposeView,保持 document-task 语义,不新开 task):建的 conversationId 落组合状态,
 * 分支重组时经 [ConversationContent] 以 assisted factory 携新 id 从图解析会话 VM。
 */
fun ComposeView.bindNewConversationScreen(activity: ComponentActivity) {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    var createdConversationId by mutableStateOf<String?>(null)
    setContent {
        BugleTheme {
            val conversationId = createdConversationId
            if (conversationId == null) {
                ContactPickerScreen(
                    viewModel = hiltViewModel<ContactPickerViewModel, ContactPickerViewModel.Factory>(
                        creationCallback = { factory -> factory.create(emptyList()) },
                    ),
                    onConversationCreated = { createdConversationId = it },
                    onBack = { activity.finish() },
                )
            } else {
                // 就地切换落点(建好即到最新):无锚(focusMessageId null)。
                ConversationContent(activity, conversationId, null)
            }
        }
    }
}
