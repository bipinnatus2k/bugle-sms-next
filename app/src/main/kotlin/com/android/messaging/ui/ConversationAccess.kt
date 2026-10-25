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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.android.messaging.ui.conversation.ConversationActivity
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
 * MediaPickerPanelSlot 的 :app 实现(T14.3 去重:bindConversationScreen 与
 * bindNewConversationScreen 的就地切换两处绑定点共用同一份——MediaPick ↔
 * MediaPickerItem 映射 + expansion 双向映射;其余回调纯转发)。
 */
private val mediaPickerPanelSlot: MediaPickerPanelSlot =
    { selected, onSelect, onUnselect, onConfirm, onDismiss, expansion, onExpansionChange ->
        MediaPickerPanel(
            selected = selected.map { MediaPickerItem(it.uri, it.contentType) },
            onSelect = { onSelect(MediaPick(it.uri, it.contentType)) },
            onUnselect = onUnselect,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
            expansion = expansion.toMediaPickerExpansion(),
            onExpansionChange = { reported -> onExpansionChange(reported.toComposerPanelExpansion()) },
            modifier = Modifier.fillMaxWidth(),
        )
    }

/** 既有会话分支(Java 侧翻转桥,仅 [ConversationActivity] 的 onCreate 一处调用)。 */
fun ComposeView.bindConversationScreen(activity: ComponentActivity, conversationId: String) {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    setContent {
        BugleTheme {
            ConversationScreen(
                viewModel = hiltViewModel<ConversationViewModel, ConversationViewModel.Factory>(
                    creationCallback = { factory -> factory.create(conversationId) },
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
                // S7a.5 P-A:打电话/添加联系人(旧 ConversationFragment.java:770-794/804-810
                // 的意图分支)。打电话用 ACTION_DIAL(票据裁决;不直接呼出故无紧急号拦截),
                // 加联系人 = ACTION_INSERT_OR_EDIT + Insert.PHONE/EMAIL(号码 =
                // sendDestination,归一化目的地按邮件判定选键,UIIntentsImpl.java:189-196 同形)。
                // S7a.5 P-A/P-B:打电话/添加联系人/转发的意图桥(实现见文件尾的
                // 三个私有助手,两个绑定点共用)。
                onDial = { destination -> startDial(activity, destination) },
                onAddContact = { destination -> startAddContact(activity, destination) },
                onForwardMessage = { message -> startForward(activity, message) },
                mediaPickerPanel = mediaPickerPanelSlot,
            )
        }
    }
}

/**
 * S2/U3 新建会话选人屏翻转桥:legacy [ConversationActivity] 空会话分支(新会话)经此
 * 装载 [ContactPickerScreen]。会话建好后**就地切换**为 [ConversationScreen](同一
 * ComposeView,保持 document-task 语义,不新开 task):建的 conversationId 落组合状态,
 * 分支重组时 hiltViewModel 以 assisted factory 携新 id 从图解析会话 VM(c0d8bfb2 起组合内
 * hiltViewModel 成立,旧"回调中构造避开 K2 限制"的二次 setContent 绕道撤除)。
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
                ConversationScreen(
                    viewModel = hiltViewModel<ConversationViewModel, ConversationViewModel.Factory>(
                        creationCallback = { factory -> factory.create(conversationId) },
                    ),
                    onBack = { activity.finish() },
                    onOpenAttachment = { uri, contentType ->
                        openAttachment(activity, uri, contentType)
                    },
                    // S7a P4:同 bindConversationScreen(就地切换后入口不丢)。
                    onOpenPeopleAndOptions = {
                        UIIntents.get().launchPeopleAndOptionsActivity(activity, conversationId)
                    },
                    // S7a.5 P-A/P-B:同 bindConversationScreen 的意图桥。
                    onDial = { destination -> startDial(activity, destination) },
                    onAddContact = { destination ->
                        startAddContact(activity, destination)
                    },
                    onForwardMessage = { message ->
                        startForward(activity, message)
                    },
                    mediaPickerPanel = mediaPickerPanelSlot,
                )
            }
        }
    }
}

/**
 * S7a.5 P-A:打电话意图(旧 ConversationFragment.java:770-794 的意图分支;票据
 * 裁决用 ACTION_DIAL,不直接呼出故无紧急号拦截)。
 */
private fun startDial(activity: ComponentActivity, destination: String) {
    activity.startActivity(
        android.content.Intent(
            android.content.Intent.ACTION_DIAL,
            ("tel:$destination").toUri(),
        ),
    )
}

/**
 * S7a.5 P-A:添加联系人意图(旧 action_add_contact :804-810 →
 * UIIntentsImpl.launchAddContactActivity :189-196 同形):ACTION_INSERT_OR_EDIT +
 * Contacts.CONTENT_ITEM_TYPE + Insert.PHONE/EMAIL(按邮件形态选键)。旧加联系人前的
 * AddContactsConfirmationDialog 确认层未迁(票据偏差)。
 */
private fun startAddContact(activity: ComponentActivity, destination: String) {
    val insertIntent = android.content.Intent(
        android.content.Intent.ACTION_INSERT_OR_EDIT,
    ).apply {
        type = android.provider.ContactsContract.Contacts.CONTENT_ITEM_TYPE
        putExtra(
            if (destination.contains('@')) {
                android.provider.ContactsContract.Intents.Insert.EMAIL
            } else {
                android.provider.ContactsContract.Intents.Insert.PHONE
            },
            destination,
        )
    }
    activity.startActivity(insertIntent)
}

/**
 * S7a.5 P-B:转发(旧 forward_message_menu 分支,ConversationFragment.java:352-359):
 * 屏幕回调带现代 Message,桥内按旧 createForwardedMessage(ConversationData.java
 * :668-695)组装草稿形态的 MessageData(文本部件 + 附件转 PendingAttachmentData,
 * 取目标会话时落 scratch;主题列本侧未建,"Fwd:" 前缀暂缺——票据偏差),再走
 * launchForwardMessageActivity(ForwardMessageActivity 承载转发选人屏)。
 */
private fun startForward(activity: ComponentActivity, message: dev.bipinnatus.messaging.core.domain.Message) {
    val draft = com.android.messaging.datamodel.data.MessageData()
    message.text?.takeIf { it.isNotEmpty() }?.let { text ->
        draft.addPart(
            com.android.messaging.datamodel.data.MessagePartData.createTextMessagePart(text),
        )
    }
    message.attachments.forEach { attachment ->
        draft.addPart(
            com.android.messaging.datamodel.data.PendingAttachmentData
                .createPendingAttachmentData(
                    attachment.contentType,
                    attachment.uri.toUri(),
                ),
        )
    }
    UIIntents.get().launchForwardMessageActivity(activity, draft)
}
