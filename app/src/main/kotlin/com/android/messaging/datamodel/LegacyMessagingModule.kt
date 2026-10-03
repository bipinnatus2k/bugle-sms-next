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
package com.android.messaging.datamodel

import com.android.messaging.datamodel.action.InsertNewMessageAction
import com.android.messaging.datamodel.action.WriteDraftMessageAction
import com.android.messaging.datamodel.data.MessageData
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.domain.LegacyMessagingOperations
import dev.bipinnatus.messaging.core.domain.OutgoingAttachment
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import com.android.messaging.datamodel.data.MessagePartData
import javax.inject.Inject
import javax.inject.Singleton

/**
 * U2(phase-5 会话页翻转)的 [LegacyMessagingOperations] 实现侧:发送与草稿写操作
 * **原样委托回旧栈**——每个方法体都是旧 UI 当年的同一调用点(公开静态入口),不含任何
 * 新逻辑。
 *
 * **过渡态**:交接缝(ReceiveSmsUseCase/LegacyConversationModule 同款纪律),Phase 7 DB
 * 写路径统一后撤除。文件在 `app/src/main/kotlin`(新翻转面,非被绞杀的 src/ 旧码)。
 */
@Singleton
class LegacyMessagingOperationsImpl @Inject constructor() : LegacyMessagingOperations {

    override fun sendMessage(message: OutgoingMessage, recipientsJoined: String) {
        val subId = message.subId
        val recipientsJoined = recipientsJoined
        val text = message.body
        val subject = message.subject
        val conversationId = message.conversationId
        val attachments = message.attachments
        // 旧 UI 调用点:ConversationData.sendMessage(ConversationData.java:568-576)。
        // Action 体 = SMS/MMS 分流 + 双库事务 + 引擎队列扳机(W1b §6.1 锁定;
        // Phase 3 起队列为 SendQueueEngine)。
        if (attachments.isEmpty()) {
            InsertNewMessageAction.insertNewMessage(subId, recipientsJoined, text, subject)
            return
        }
        // MMS(带附件):createDraftMmsMessage + 逐部件 createMediaMessagePart,零漂移
        // 组装(工厂锚定 MessageData.java:259-272 / MessagePartData.java:181-183;
        // 宽高 0 = 未知,发送管线按需解析)。默认订阅走单参入口,指定订阅走双参。
        val message = MessageData.createDraftMmsMessage(conversationId, null, text, subject)
        for (attachment in attachments) {
            message.addPart(
                MessagePartData.createMediaMessagePart(
                    attachment.contentType,
                    android.net.Uri.parse(attachment.uri),
                    0, 0,
                ),
            )
        }
        if (subId == -1) {
            InsertNewMessageAction.insertNewMessage(message)
        } else {
            InsertNewMessageAction.insertNewMessage(message, subId)
        }
    }

    override fun saveDraft(conversationId: String, text: String) {
        // 旧 UI 调用点:ConversationFragment.onExit → WriteDraftMessageAction
        // (WriteDraftMessageAction.java:39-52)。空文本组装空 MessageData,落库侧按旧
        // CLEAR 语义(updateDraftMessageData 对 isEmpty 消息清草稿行)清除。
        // selfId = null:草稿在 SIM 未定时写入是旧形态(DraftMessageData selfId 可空,
        // 发送时才绑定),保持零漂移。
        val message = MessageData.createDraftSmsMessage(conversationId, null, text)
        WriteDraftMessageAction.writeDraftMessage(conversationId, message)
    }

    override fun deleteMessage(messageId: String) {
        // 旧 UI 调用点:ConversationFragment.deleteMessage(确认框后,
        // ConversationFragment.java:1112-1128)→ DeleteMessageAction.deleteMessage
        // (DeleteMessageAction.java:42-45)。action 体 = 本地删行 + 通知 +
        // telephony 删行(DeleteMessageAction.java:62-106),零漂移。
        com.android.messaging.datamodel.action.DeleteMessageAction.deleteMessage(messageId)
    }

    override fun resendMessage(messageId: String) {
        // 旧 UI 调用点:ConversationFragment.retrySend(:1102-1110)→
        // ResendMessageAction.resendMessage(ResendMessageAction.java:45-48)。
        // 仅 OUTGOING_FAILED 态生效,状态门槛在 action 体(:72)零漂移保留。
        com.android.messaging.datamodel.action.ResendMessageAction.resendMessage(messageId)
    }

    override fun redownloadMms(messageId: String) {
        // 旧 UI 调用点:ConversationFragment.retryDownload(:1093-1100)→
        // RedownloadMmsAction.redownloadMessage(RedownloadMmsAction.java:49-52)。
        // 仅手动下载/下载失败两态生效,门槛在 action 体(:86)零漂移保留。
        com.android.messaging.datamodel.action.RedownloadMmsAction.redownloadMessage(messageId)
    }
}

/**
 * Hilt 绑定:把 :app 的 legacy 适配器装进单例图(LegacyConversationModule 同款;
 * DataModule.messageRepository 经此取得实现)。
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class LegacyMessagingModule {
    @Binds
    @Singleton
    abstract fun bindLegacyMessagingOperations(
        impl: LegacyMessagingOperationsImpl,
    ): LegacyMessagingOperations
}
