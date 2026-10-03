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
package dev.bipinnatus.messaging.feature.conversation

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.MessageAttachment
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.Participant
import dev.bipinnatus.messaging.core.domain.Protocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 消息级可见性判定(S7a.5 P-B;全部锚定旧 ConversationFragment.java:278-290 的
 * select-menu prepare 与 ConversationMessageData 的判定属性):
 *
 *  - 分享/转发(旧 share_message_menu/forward_message_menu setVisible =
 *    getCanForwardMessage,ConversationMessageData.java:566-572):出向已发出两态或
 *    入向完成态——"发完才可转发,媒体常出问题"的旧注释语义原样;
 *  - 复制(旧 copy_text setVisible = getCanCopyMessageToClipboard,:574-577):
 *    有文本且(出向或入向完成);
 *  - 重发(旧 action_send setVisible = getShowResendMessage,MessageData.java:611-614):
 *    仅 OUTGOING_FAILED;
 *  - 手动下载(旧 action_download setVisible = getShowDownloadMessage,
 *    MessageData.java:576-586):仅 INCOMING_YET_TO_MANUAL_DOWNLOAD /
 *    INCOMING_DOWNLOAD_FAILED 两态;
 *  - 保存附件(旧 save_attachment setVisible = 长按命中的部件非空,:284):消息级
 *    长按无部件粒度,按票面"有附件时显示"放宽为消息含任一附件;
 *  - 查看详情/删除消息(旧 details_menu/action_delete_message)常驻。
 */
internal val Message.canForwardMessage: Boolean
    get() = state == MessageState.OUTGOING_COMPLETE ||
        state == MessageState.OUTGOING_DELIVERED ||
        state == MessageState.INCOMING_COMPLETE

internal fun Message.canCopyToClipboard(): Boolean =
    !text.isNullOrEmpty() && (!state.isIncoming || state == MessageState.INCOMING_COMPLETE)

internal val Message.showResend: Boolean
    get() = state == MessageState.OUTGOING_FAILED

internal val Message.showDownload: Boolean
    get() = state == MessageState.INCOMING_YET_TO_MANUAL_DOWNLOAD ||
        state == MessageState.INCOMING_DOWNLOAD_FAILED

/**
 * 消息长按动作条(S7a.5 P-B;M3 无旧 ActionMode 等价物,按票据裁决取
 * ModalBottomSheet 承载 res/menu/conversation_fragment_select_menu.xml 的八项,
 * 排列顺序与旧菜单 XML 一致:分享/转发/保存/复制/详情/重发/下载/删除)。
 * 可见性判定见各 [Message] 扩展(KDoc)。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MessageActionsSheet(
    message: Message,
    onDismiss: () -> Unit,
    onShare: (Message) -> Unit,
    onForward: (Message) -> Unit,
    onSaveAttachments: (Message) -> Unit,
    onCopyText: (Message) -> Unit,
    onViewDetails: (Message) -> Unit,
    onResend: (Message) -> Unit,
    onDownload: (Message) -> Unit,
    onDelete: (Message) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        SheetRow(
            title = stringResource(R.string.message_action_share),
            visible = message.canForwardMessage,
            onClick = { onDismiss(); onShare(message) },
        )
        SheetRow(
            title = stringResource(R.string.message_action_forward),
            visible = message.canForwardMessage,
            onClick = { onDismiss(); onForward(message) },
        )
        SheetRow(
            title = stringResource(R.string.message_action_save_attachment),
            visible = message.attachments.isNotEmpty(),
            onClick = { onDismiss(); onSaveAttachments(message) },
        )
        SheetRow(
            title = stringResource(R.string.message_action_copy_text),
            visible = message.canCopyToClipboard(),
            onClick = { onDismiss(); onCopyText(message) },
        )
        SheetRow(
            title = stringResource(R.string.message_action_view_details),
            visible = true,
            onClick = { onDismiss(); onViewDetails(message) },
        )
        SheetRow(
            title = stringResource(R.string.message_action_resend),
            visible = message.showResend,
            onClick = { onDismiss(); onResend(message) },
        )
        SheetRow(
            title = stringResource(R.string.message_action_download),
            visible = message.showDownload,
            onClick = { onDismiss(); onDownload(message) },
        )
        SheetRow(
            title = stringResource(R.string.message_action_delete_message),
            visible = true,
            onClick = { onDismiss(); onDelete(message) },
        )
    }
}

@Composable
private fun SheetRow(title: String, visible: Boolean, onClick: () -> Unit) {
    if (!visible) return
    Text(
        text = title,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
    )
}

/**
 * 消息详情对话框(S7a.5 P-B/P-C;Compose 重做旧 MessageDetailsDialog,内容 1:1 对照
 * MessageDetailsDialog.java:86-190 的行集):类型 / 来自(缺失时 MMS 显示"隐藏的
 * 发件人地址",SMS 省行)/ 收件人(排除发件方;入向含消息所用 self——旧
 * getRecipientParticipantString 的 addSelf 语义 :287-313)/ 入向原始发送时刻 /
 * 发送-接收行 / SIM 行(多卡,取消息所用 self 的订阅名 :332-353)。旧对话框的彩信
 * 主题/优先级/大小三行依赖 messages 表的 mms 专有列与部件尺寸——本侧数据面未建,
 * 暂缺(票据偏差申报);SIM 名缺失时省行(旧码按槽位号兜底,本侧无槽位列)。
 *
 * 时间格式走 [messageDetailsTimeString](旧 getMessageDetailsTimeString,
 * Dates.java:103-114)。
 */
@Composable
internal fun MessageDetailsDialog(
    message: Message,
    participants: List<Participant>,
    selfParticipants: List<Participant>,
    activeSubCount: Int,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    // 发件方解析(旧 getSenderNormalizedDestination 的现代等价):发件人不在非自身
    // 参与者列 = 出向(self 发送)或未解析,按方向取行(见 KDoc)。
    val sender = participants.firstOrNull { it.id == message.senderParticipantId }
    val incoming = message.state.isIncoming
    val details = buildList {
        add(
            stringResource(R.string.message_details_type_label) to stringResource(
                if (message.protocol == Protocol.SMS) {
                    R.string.message_details_text_message
                } else {
                    R.string.message_details_multimedia_message
                },
            ),
        )
        // 来自(旧 :97-102 SMS 有值才显示;:149-153 MMS 缺失显示隐藏发件人)。
        if (message.protocol == Protocol.SMS) {
            sender?.normalizedDestination?.takeIf { it.isNotEmpty() }?.let {
                add(stringResource(R.string.message_details_from_label) to it)
            }
        } else {
            add(
                stringResource(R.string.message_details_from_label) to (
                    sender?.normalizedDestination?.takeIf { it.isNotEmpty() }
                        ?: stringResource(R.string.message_details_hidden_sender)
                    ),
            )
        }
        // 收件人(旧 getRecipientParticipantString :287-313:排除发件方;self 行仅在
        // 入向且为消息所用订阅时保留(addSelf 语义);空值不显示行)。
        val selfById = selfParticipants.associateBy { it.id }
        val recipients = (participants + selfParticipants)
            .filter { it.id != message.senderParticipantId }
            .filterNot { it.id in selfById && !(incoming && it.id == message.selfId) }
            .mapNotNull { it.normalizedDestination.takeIf { dest -> dest.isNotEmpty() } }
        if (recipients.isNotEmpty()) {
            add(
                stringResource(R.string.message_details_to_label) to recipients.joinToString(", "),
            )
        }
        // 入向的原始发送时刻(旧 :112-119,时间戳无效时省行;现代 0 = 旧 INVALID_TIMESTAMP)。
        if (incoming && message.sentTimestamp > 0) {
            add(
                stringResource(R.string.message_details_sent_label) to
                    messageDetailsTimeString(context, message.sentTimestamp),
            )
        }
        // 发送/接收行(旧 appendSentOrReceivedTimestamp :192-206:入向 = 接收;
        // 出向仅发完才显示,两侧都取 received_timestamp——与旧同源)。
        if (incoming) {
            add(
                stringResource(R.string.message_details_received_label) to
                    messageDetailsTimeString(context, message.receivedTimestamp),
            )
        } else if (message.state.isSent) {
            add(
                stringResource(R.string.message_details_sent_label) to
                    messageDetailsTimeString(context, message.receivedTimestamp),
            )
        }
        // SIM 行(旧 appendSimInfo :332-352):全局活动订阅 ≥ 2 才显示;取消息所用
        // self 的订阅名,名缺失省行(旧码按槽位号兜底,本侧无槽位列)。
        val simName = selfParticipants
            .firstOrNull { it.id == message.selfId }
            ?.subscriptionName
            ?.takeUnless { it.isEmpty() }
        if (activeSubCount >= 2 && simName != null) {
            add(stringResource(R.string.message_details_sim_label) to simName)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.message_details_title)) },
        text = {
            Column {
                // 行 = 标签+值单 Text 拼接(旧对话框就是换行拼接的整串,MessageDetailsDialog
                // .java:88-127;拼接也保证测试可按整行匹配)。
                details.forEach { (label, value) ->
                    Text(
                        text = label + value,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) }
        },
    )
}

// --------------------------------------------------------------------------
// 剪贴板 / 分享 / 保存附件(平台粘合, ConversationFragment 同职责分层)
// --------------------------------------------------------------------------

/** 复制文本到剪贴板(旧 copy_text 分支,ConversationFragment.java:334-341)。 */
internal fun copyMessageText(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(null, text))
}

/** 分享(旧 shareMessage :364-395):文本走 ACTION_SEND text/plain;纯附件消息
 *  (文本空白)按旧语义回落分享第一个附件。 */
internal fun shareMessage(context: Context, message: Message) {
    val text = message.text?.takeUnless { it.isBlank() }
    val send = Intent(Intent.ACTION_SEND)
    if (text != null) {
        send.type = "text/plain"
        send.putExtra(Intent.EXTRA_TEXT, text)
    } else {
        val attachment = message.attachments.firstOrNull() ?: return
        send.type = attachment.contentType
        send.putExtra(Intent.EXTRA_STREAM, android.net.Uri.parse(attachment.uri))
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, null))
}

/** 保存结果(屏侧 Toast 取词用;计数语义对照旧 SaveAttachmentTask 的 onPostExecute)。 */
internal data class AttachmentSaveResult(
    val photosSaved: Int = 0,
    val videosSaved: Int = 0,
    val otherSaved: Int = 0,
    val failed: Int = 0,
) {
    val totalSaved: Int get() = photosSaved + videosSaved + otherSaved
}

/**
 * 把消息附件保存到公共媒体库(S7a.5 P-B;旧 SaveAttachmentTask,ConversationFragment
 * .java:1259-1356 的等价实现):图片/视频 → Pictures/<应用名>(Images/Video 集合),
 * 其余 → Downloads;文件名交给 MediaStore 生成(旧码不设 DISPLAY_NAME,同)。流拷贝
 * 等价旧 UriUtil.persistContent(:264-289)。IO 调度;无网络拉取分支(旧
 * getInputStreamFromRemoteUri 只服务未落地的彩信部件,消息级长按时部件均已落地)。
 *
 * 票据偏差:pre-Q(minSdk 26-28)无 RELATIVE_PATH 且本应用未再申请
 * WRITE_EXTERNAL_STORAGE,直接计失败(旧 pre-Q 分支不迁移)。
 */
internal suspend fun saveAttachmentsToStorage(
    context: Context,
    attachments: List<MessageAttachment>,
): AttachmentSaveResult = withContext(Dispatchers.IO) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        return@withContext AttachmentSaveResult(failed = attachments.size)
    }
    val appName = context.applicationInfo.loadLabel(context.packageManager).toString()
    var result = AttachmentSaveResult()
    for (attachment in attachments) {
        try {
            val isImage = attachment.contentType.startsWith("image/")
            val isVideo = attachment.contentType.startsWith("video/")
            val collection = when {
                isImage -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                isVideo -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
            }
            val values = android.content.ContentValues().apply {
                put(MediaStore.MediaColumns.MIME_TYPE, attachment.contentType)
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    if (isImage || isVideo) {
                        Environment.DIRECTORY_PICTURES + "/" + appName
                    } else {
                        Environment.DIRECTORY_DOWNLOADS
                    },
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val target = context.contentResolver.insert(collection, values)
                ?: throw IllegalStateException("MediaStore insert rejected ${attachment.uri}")
            context.contentResolver.openInputStream(android.net.Uri.parse(attachment.uri))
                ?.use { input ->
                    context.contentResolver.openOutputStream(target)?.use { output ->
                        input.copyTo(output)
                    } ?: throw IllegalStateException("no output stream")
                } ?: throw IllegalStateException("no input stream ${attachment.uri}")
            val done = android.content.ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            context.contentResolver.update(target, done, null, null)
            result = when {
                isImage -> result.copy(photosSaved = result.photosSaved + 1)
                isVideo -> result.copy(videosSaved = result.videosSaved + 1)
                else -> result.copy(otherSaved = result.otherSaved + 1)
            }
        } catch (error: Exception) {
            android.util.Log.w("MessageActions", "attachment save failed", error)
            result = result.copy(failed = result.failed + 1)
        }
    }
    result
}

/** 保存结果 Toast(旧 onPostExecute :1310-1355 的取词分支:错误优先;媒体报相册
 *  名,其余报 Downloads)。 */
internal fun showAttachmentSaveToast(context: Context, result: AttachmentSaveResult) {
    val res = context.resources
    val message = when {
        result.failed > 0 -> res.getQuantityString(
            R.plurals.attachment_save_error, result.failed, result.failed,
        )
        result.photosSaved > 0 -> res.getQuantityString(
            R.plurals.attachment_saved_to_album, result.photosSaved, result.photosSaved,
            context.applicationInfo.loadLabel(context.packageManager).toString(),
        )
        result.videosSaved > 0 -> res.getQuantityString(
            R.plurals.attachment_saved_to_album, result.videosSaved, result.videosSaved,
            context.applicationInfo.loadLabel(context.packageManager).toString(),
        )
        result.otherSaved > 0 -> res.getQuantityString(
            R.plurals.attachment_saved_to_downloads, result.otherSaved, result.otherSaved,
        )
        else -> return
    }
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
