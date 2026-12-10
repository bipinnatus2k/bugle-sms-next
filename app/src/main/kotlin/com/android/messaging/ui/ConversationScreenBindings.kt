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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import dev.bipinnatus.messaging.core.chatui.ChatComposerAttachment
import dev.bipinnatus.messaging.core.chatui.ChatComposerBar
import dev.bipinnatus.messaging.core.chatui.ChatComposerSim
import dev.bipinnatus.messaging.core.data.di.SyncAccess
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.feature.contactpicker.ContactPickerScreen
import dev.bipinnatus.messaging.feature.contactpicker.ContactPickerViewModel
import dev.bipinnatus.messaging.feature.conversation.ComposerPanelExpansion
import dev.bipinnatus.messaging.feature.conversation.MediaPick
import dev.bipinnatus.messaging.feature.conversation.MediaPickerPanelSlot
import dev.bipinnatus.messaging.feature.conversation.R as ConversationR
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.PortComposerSlot
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.PortConversationScreenEntry
import dev.bipinnatus.messaging.feature.mediapicker.MediaPickerExpansion
import dev.bipinnatus.messaging.feature.mediapicker.MediaPickerItem
import dev.bipinnatus.messaging.feature.mediapicker.MediaPickerPanel

/**
 * 会话页翻转桥(移植版):`ConversationActivity` 壳不变,内容换成上游会话页移植
 * (`PortConversationScreenEntry`)。
 *
 * 底栏按裁定保留**本仓实现**:`ChatComposerBar` + `MediaPickerPanelSlot` 就地装配为
 * [PortComposerSlot];媒体选择器/相机/SIM 选择器因此完全不进移植包。
 *
 * [initialDraft] 目前只投影文本;附件种子(转发/分享链)待移植 VM 扩 assisted 参数
 * (`initialAttachments`)后接回——旧的 `ConversationDraftSeed.attachments` 路径在
 * 移植页暂缺(u8 转发的文本部分仍工作)。
 */
@Composable
private fun PortConversationContent(
    activity: ComponentActivity,
    conversationId: String,
    focusMessageId: String?,
    initialDraft: DraftMessage?,
) {
    // 真机反馈缓解桩(旧屏同款):进场先挡住进场同步,首窗口到达回调放行。
    SyncAccess.conversationFirstLoadPresented = false

    var expansion by rememberSaveable { mutableStateOf(ComposerPanelExpansion.COLLAPSED) }
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val accountAutoLabel = stringResource(ConversationR.string.conversation_compose_account_auto)

    val composerSlot: PortComposerSlot = { state, actions ->
        val text = state.text
        val attachments = state.attachments
        val sims = state.sims
        val selectedSubId = state.selectedSubId
        val sendAllowed = state.sendAllowed
        val onTextChange = actions.onTextChange
        val onSend = actions.onSend
        val onAttachmentAdded = actions.onAttachmentAdded
        val onRemoveAttachment = actions.onRemoveAttachment
        val onSelectSim = actions.onSelectSim
        val multiSim = sims.size >= 2
        val simOptions = if (multiSim) {
            listOf(ChatComposerSim(id = SIM_OPTION_AUTO, label = accountAutoLabel)) +
                sims.map { (subId, label) -> ChatComposerSim(id = subId.toString(), label = label) }
        } else {
            emptyList()
        }
        val selectedSimLabel = if (multiSim) {
            sims.firstOrNull { (subId, _) -> subId == selectedSubId }?.second ?: accountAutoLabel
        } else {
            null
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding(),
        ) {
            Box {
                ChatComposerBar(
                    text = text,
                    onTextChange = onTextChange,
                    onSend = onSend,
                    onAttach = {
                        expansion = if (expansion == ComposerPanelExpansion.COLLAPSED) {
                            ComposerPanelExpansion.HALF
                        } else {
                            ComposerPanelExpansion.COLLAPSED
                        }
                    },
                    panelExpanded = expansion != ComposerPanelExpansion.COLLAPSED,
                    enabled = sendAllowed,
                    sendEnabled = sendAllowed &&
                        (text.isNotBlank() || attachments.isNotEmpty()),
                    placeholder = if (sendAllowed) {
                        stringResource(ConversationR.string.conversation_compose_placeholder)
                    } else {
                        stringResource(ConversationR.string.conversation_send_disabled_not_default)
                    },
                    attachLabel = stringResource(ConversationR.string.conversation_compose_attach),
                    sendLabel = stringResource(ConversationR.string.conversation_compose_send),
                    attachIcon = Icons.Default.Add,
                    sendIcon = Icons.AutoMirrored.Filled.Send,
                    attachments = attachments.map { (uri, contentType) ->
                        val isImage = contentType.startsWith("image/")
                        ChatComposerAttachment(
                            id = uri,
                            imageUri = uri.takeIf { isImage },
                            label = if (isImage) {
                                context.getString(ConversationR.string.conversation_attachment_image)
                            } else {
                                contentType.substringAfter('/', contentType)
                            },
                        )
                    },
                    onRemoveAttachment = onRemoveAttachment,
                    removeAttachmentLabel = stringResource(
                        ConversationR.string.conversation_compose_remove_attachment,
                    ),
                    attachmentRemoveIcon = Icons.Default.Close,
                    attachmentTypeIcon = Icons.Filled.Description,
                    sims = simOptions,
                    selectedSimLabel = selectedSimLabel,
                    onSimSelect = { sim ->
                        onSelectSim(if (sim.id == SIM_OPTION_AUTO) null else sim.id.toIntOrNull())
                    },
                )
            }

            ClearFocusWhilePanelExpanded(
                expansion = expansion,
                focusManager = focusManager,
            )

            AnimatedVisibility(visible = expansion != ComposerPanelExpansion.COLLAPSED) {
                mediaPickerPanelSlot(
                    attachments.map { (uri, contentType) -> MediaPick(uri, contentType) },
                    { mediaPick -> onAttachmentAdded(mediaPick.uri, mediaPick.contentType) },
                    onRemoveAttachment,
                    { expansion = ComposerPanelExpansion.COLLAPSED },
                    expansion,
                    { reported -> expansion = reported },
                )
            }
        }
    }

    PortConversationScreenEntry(
        conversationId = conversationId,
        focusMessageId = focusMessageId,
        initialText = initialDraft?.text,
        composerSlot = composerSlot,
        onNavigateBack = { activity.finish() },
        onAddPeopleClick = { /* 加人屏未移植:后续票接 UIIntents */ },
        onConversationDetailsClick = {
            UIIntents.get().launchPeopleAndOptionsActivity(activity, conversationId)
        },
        onOpenAttachment = { uri, contentType -> openAttachment(activity, uri, contentType) },
        onFirstContentPresented = { SyncAccess.conversationFirstLoadPresented = true },
    )
}

@Composable
private fun ClearFocusWhilePanelExpanded(
    expansion: ComposerPanelExpansion,
    focusManager: FocusManager,
) {
    LaunchedEffect(expansion) {
        if (expansion != ComposerPanelExpansion.COLLAPSED) {
            focusManager.clearFocus()
        }
    }
}

/**
 * MediaPickerPanelSlot 的 :app 实现(同旧桥:MediaPick ↔ MediaPickerItem 映射 +
 * expansion 双向映射)。
 */
private val mediaPickerPanelSlot: MediaPickerPanelSlot =
    { selected, onSelect, onUnselect, onDismiss, expansion, onExpansionChange ->
        MediaPickerPanel(
            selected = selected.map { MediaPickerItem(it.uri, it.contentType) },
            onSelect = { onSelect(MediaPick(it.uri, it.contentType)) },
            onUnselect = onUnselect,
            onDismiss = onDismiss,
            expansion = when (expansion) {
                ComposerPanelExpansion.COLLAPSED -> MediaPickerExpansion.CLOSED
                ComposerPanelExpansion.HALF -> MediaPickerExpansion.HALF
                ComposerPanelExpansion.FULL -> MediaPickerExpansion.FULL
            },
            onExpansionChange = { reported ->
                onExpansionChange(
                    when (reported) {
                        MediaPickerExpansion.CLOSED -> ComposerPanelExpansion.COLLAPSED
                        MediaPickerExpansion.HALF -> ComposerPanelExpansion.HALF
                        MediaPickerExpansion.FULL -> ComposerPanelExpansion.FULL
                    },
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }

private const val SIM_OPTION_AUTO = "auto"

/** 既有会话分支(Java 侧翻转桥,仅 [ConversationActivity] 的 onCreate 一处调用)。 */
fun ComposeView.bindConversationScreen(
    activity: ComponentActivity,
    conversationId: String,
    focusMessageId: String? = null,
    initialDraft: DraftMessage? = null,
) {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    setContent {
        BugleTheme {
            PortConversationContent(activity, conversationId, focusMessageId, initialDraft)
        }
    }
}

/**
 * 新建会话选人屏翻转桥:空会话分支经此装载 [ContactPickerScreen];建好后**就地切换**为
 * 移植会话页(同一 ComposeView,document-task 语义不变)。
 */
fun ComposeView.bindNewConversationScreen(
    activity: ComponentActivity,
    initialDraft: DraftMessage? = null,
) {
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
                PortConversationContent(activity, conversationId, null, initialDraft)
            }
        }
    }
}
