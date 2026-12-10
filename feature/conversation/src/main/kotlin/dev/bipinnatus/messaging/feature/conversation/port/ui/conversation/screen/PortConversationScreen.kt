package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuDropdownProvider
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.bipinnatus.messaging.feature.conversation.R
import dev.bipinnatus.messaging.feature.conversation.port.data.conversation.model.ConversationId
import dev.bipinnatus.messaging.feature.conversation.port.ui.common.components.attachment.openAttachmentPreview
import dev.bipinnatus.messaging.feature.conversation.port.ui.common.components.snackbar.MessagingSnackbarHost
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.ui.text.ConversationTextContextMenuHostState
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.ui.text.ConversationTextContextMenuPopup
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.ui.text.ConversationTextContextMenuProvider
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.ui.text.ConversationTextSelectionHost
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.model.message.ConversationMessagesUiState
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.metadata.model.ConversationMetadataUiState
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.metadata.ui.ConversationTopAppBar
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationScreenEffect
import dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.screen.model.ConversationScreenNavEvent

/**
 * 会话页壳(移植 05/06 票的 seam 形态):
 * - `topBar` = 上游顶栏/选择态顶栏(原样);
 * - `content` = 上游 `ConversationScreenContent`(原样);
 * - `bottomBar` = **本仓底栏 slot**([PortComposerSlot]:`ChatComposerBar` +
 *   `MediaPickerPanelSlot`,由 `:app` 注入)——媒体选择器/相机/SIM 选择器不入移植包;
 * - 无 mediapicker overlay、无 SIM sheet、无 read-only notice(本仓底栏自理)。
 *
 * 链接确认(SIM/链接 delegate)与消息详情/转发导航是后续票面;当前对 URL 直接
 * ACTION_VIEW,详情/转发事件落空。
 */
@Composable
internal fun PortConversationScreen(
    screenModel: PortConversationScreenModel,
    composerSlot: PortComposerSlot,
    modifier: Modifier = Modifier,
    conversationId: ConversationId? = null,
    onNavigateBack: () -> Unit,
    onAddPeopleClick: () -> Unit = {},
    onConversationDetailsClick: () -> Unit = {},
    /** 附件点击:为 null 时壳内直接 ACTION_VIEW;`:app` 传 photoviewer 路由。 */
    onOpenAttachment: ((uri: String, contentType: String) -> Unit)? = null,
    /** 首个消息窗口到达(进场同步门放行的时机,旧 `onFirstPagePresented` 同义)。 */
    onFirstContentPresented: () -> Unit = {},
) {
    val context = LocalContext.current
    val scaffoldUiState by screenModel.scaffoldUiState.collectAsStateWithLifecycle()
    val composerState by screenModel.composer.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    BackHandler(enabled = scaffoldUiState.selection.isSelectionMode) {
        screenModel.dismissMessageSelection()
    }

    var hasPresentedContent by remember { mutableStateOf(false) }
    LaunchedEffect(scaffoldUiState.messages) {
        if (!hasPresentedContent && scaffoldUiState.messages is ConversationMessagesUiState.Present) {
            hasPresentedContent = true
            onFirstContentPresented()
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        screenModel.onScreenForegrounded()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        screenModel.onScreenBackgrounded()
    }

    LaunchedEffect(screenModel) {
        screenModel.effects.collect { effect ->
            handleEffect(
                context = context,
                snackbarHostState = snackbarHostState,
                effect = effect,
                onOpenAttachment = onOpenAttachment,
            )
        }
    }

    LaunchedEffect(screenModel, onNavigateBack) {
        screenModel.navigationEvents.collect { event ->
            when (event) {
                ConversationScreenNavEvent.CloseConversation,
                ConversationScreenNavEvent.CloseAfterArchive,
                ConversationScreenNavEvent.CloseAfterUnarchive,
                -> onNavigateBack()

                is ConversationScreenNavEvent.NavigateToMessageDetails,
                is ConversationScreenNavEvent.ForwardMessage,
                -> Unit // 外围屏(消息详情/转发)在后续票面接入本仓实现
            }
        }
    }

    val contextMenuHost = remember { ConversationTextContextMenuHostState() }
    val contextMenuProvider = remember(contextMenuHost) {
        ConversationTextContextMenuProvider(host = contextMenuHost)
    }

    CompositionLocalProvider(
        LocalTextContextMenuToolbarProvider provides contextMenuProvider,
        LocalTextContextMenuDropdownProvider provides contextMenuProvider,
    ) {
        ConversationTextSelectionHost(
            conversationId = conversationId,
            onCopyText = screenModel::onCopyTextClick,
            onPointerDown = { position -> contextMenuHost.anchor = position },
        ) {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            topBar = {
                if (scaffoldUiState.selection.isSelectionMode) {
                    ConversationSelectionTopAppBarHost(screenModel = screenModel)
                } else {
                    ConversationTopAppBar(
                        metadata = scaffoldUiState.metadata,
                        isAddPeopleVisible = scaffoldUiState.canAddPeople,
                        isCallVisible = scaffoldUiState.canCall,
                        isArchiveVisible = scaffoldUiState.canArchive,
                        isUnarchiveVisible = scaffoldUiState.canUnarchive,
                        isAddContactVisible = scaffoldUiState.canAddContact,
                        isDeleteConversationVisible = scaffoldUiState.canDeleteConversation,
                        onAddPeopleClick = onAddPeopleClick,
                        onCallClick = {
                            val number = (scaffoldUiState.metadata as? ConversationMetadataUiState.Present)
                                ?.otherParticipantPhoneNumber
                            if (number != null) {
                                startDial(context = context, phoneNumber = number)
                            }
                        },
                        onArchiveClick = screenModel::onArchiveConversationClick,
                        onUnarchiveClick = screenModel::onUnarchiveConversationClick,
                        onAddContactClick = screenModel::onAddContactClick,
                        onDeleteConversationClick = screenModel::onDeleteConversationClick,
                        onTitleClick = onConversationDetailsClick,
                        onNavigateBack = onNavigateBack,
                    )
                }
            },
            snackbarHost = { MessagingSnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                composerSlot(
                    PortComposerState(
                        text = composerState.text,
                        attachments = composerState.attachments.map { it.uri to it.contentType },
                        sims = composerState.sims.map { it.subId to it.label },
                        selectedSubId = composerState.selectedSubId,
                        sendAllowed = composerState.sendAllowed,
                    ),
                    remember(screenModel) {
                        PortComposerActions(
                            onTextChange = screenModel::onDraftTextChange,
                            onSend = screenModel::onSendClick,
                            onAttachmentAdded = screenModel::onAttachmentAdded,
                            onRemoveAttachment = screenModel::onRemoveAttachment,
                            onSelectSim = screenModel::onSelectSim,
                        )
                    },
                )
            },
        ) { contentPadding ->
            ConversationScreenContent(
                conversationId = conversationId,
                uiState = scaffoldUiState,
                snackbarHostState = snackbarHostState,
                contentPadding = contentPadding,
                pendingScrollMessageId = null,
                onPendingScrollMessageIdConsumed = {},
                onAttachmentClick = { contentType, contentUri, _ ->
                    onOpenAttachment?.invoke(contentUri, contentType) ?: openAttachmentPreview(
                        context = context,
                        contentUri = contentUri,
                        contentType = contentType,
                    )
                },
                onExternalUriClick = { uri -> openUri(context = context, uri = uri) },
                onLoadOlderMessages = screenModel::onLoadOlderMessages,
                onLoadNewerMessages = screenModel::onLoadNewerMessages,
                onLoadNewestMessages = screenModel::onLoadNewestMessages,
                onLoadMessage = screenModel::onLoadMessage,
                onTargetMessageShown = screenModel::onTargetMessageShown,
                onMessageHighlightFinished = screenModel::onMessageHighlightFinished,
                onMessageClick = screenModel::onMessageClick,
                onMessageAvatarClick = { /* 联系人卡浮层:后续票 */ },
                onMessageDownloadClick = screenModel::onMessageDownloadClick,
                onMessageActionClick = screenModel::onMessageActionClick,
                onMessageLongClick = screenModel::onMessageLongClick,
                onMessageResendClick = screenModel::onMessageResendClick,
                onSimSelectorClick = { /* SIM 选择器在底栏(本仓 ChatComposerBar) */ },
                onUnblockClick = screenModel::onUnblockClick,
            )
        }

        ConversationTextContextMenuPopup(host = contextMenuHost)
    }
    }

    if (scaffoldUiState.isDeleteConversationConfirmationVisible) {
        ConfirmDialog(
            text = pluralStringResource(
                R.plurals.port_delete_conversations_confirmation_dialog_title,
                1,
                1,
            ),
            confirmLabel = stringResource(R.string.port_delete_conversation_confirmation_button),
            onConfirm = screenModel::confirmDeleteConversation,
            onDismiss = screenModel::dismissDeleteConversationConfirmation,
        )
    }

    scaffoldUiState.selection.deleteConfirmation?.let {
        ConfirmDialog(
            text = stringResource(R.string.port_delete_message_confirmation_dialog_text),
            confirmLabel = stringResource(R.string.port_delete_message_confirmation_button),
            onConfirm = screenModel::confirmDeleteSelectedMessages,
            onDismiss = screenModel::dismissDeleteMessageConfirmation,
        )
    }
}

@Composable
private fun ConversationSelectionTopAppBarHost(screenModel: PortConversationScreenModel) {
    val scaffoldUiState by screenModel.scaffoldUiState.collectAsStateWithLifecycle()

    ConversationSelectionTopAppBar(
        selection = scaffoldUiState.selection,
        onActionClick = screenModel::onMessageSelectionActionClick,
        onDismissSelection = screenModel::dismissMessageSelection,
    )
}

@Composable
private fun ConfirmDialog(
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(text = text) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(text = confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(id = android.R.string.cancel))
            }
        },
    )
}

private suspend fun handleEffect(
    context: Context,
    snackbarHostState: SnackbarHostState,
    effect: ConversationScreenEffect,
    onOpenAttachment: ((uri: String, contentType: String) -> Unit)?,
) {
    when (effect) {
        is ConversationScreenEffect.OpenExternalUri -> openUri(context = context, uri = effect.uri)

        is ConversationScreenEffect.PlacePhoneCall -> {
            startDial(context = context, phoneNumber = effect.phoneNumber)
        }

        is ConversationScreenEffect.ShareMessage -> shareMessage(context = context, effect = effect)

        is ConversationScreenEffect.OpenAttachmentPreview -> {
            if (onOpenAttachment != null) {
                onOpenAttachment(effect.contentUri, effect.contentType)
            } else {
                openAttachmentPreview(
                    context = context,
                    contentUri = effect.contentUri,
                    contentType = effect.contentType,
                )
            }
        }

        is ConversationScreenEffect.ShowSaveAttachmentsResult -> {
            val message = context.resources.getQuantityString(
                R.plurals.port_attachment_save_error,
                effect.failCount,
                effect.failCount,
            )
            snackbarHostState.showSnackbar(message = message)
        }

        is ConversationScreenEffect.ShowMessage -> {
            Toast.makeText(context, effect.messageResId, Toast.LENGTH_SHORT).show()
        }

        is ConversationScreenEffect.RequestDefaultSmsRole,
        is ConversationScreenEffect.LaunchDefaultSmsRoleRequest,
        is ConversationScreenEffect.LaunchAddContactFlow,
        is ConversationScreenEffect.NotifyDraftSent,
        is ConversationScreenEffect.ShowParticipantContactCard,
        is ConversationScreenEffect.AddParticipantContact,
        is ConversationScreenEffect.NavigateToVCardDetail,
        -> Unit
    }
}

private fun openUri(context: Context, uri: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri.toUri()))
    }
}

private fun startDial(context: Context, phoneNumber: String) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_DIAL, "tel:${Uri.encode(phoneNumber)}".toUri()),
        )
    }
}

private fun shareMessage(context: Context, effect: ConversationScreenEffect.ShareMessage) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = effect.attachmentContentType ?: "text/plain"
        effect.text?.let { putExtra(Intent.EXTRA_TEXT, it) }
        effect.attachmentContentUri?.let { putExtra(Intent.EXTRA_STREAM, it.toUri()) }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, null)) }
}
