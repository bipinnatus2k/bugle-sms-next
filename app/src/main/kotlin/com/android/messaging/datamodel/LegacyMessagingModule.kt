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

import com.android.messaging.datamodel.data.MessageData
import com.android.messaging.datamodel.data.ParticipantData
import com.android.messaging.datamodel.data.MessagePartData
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.domain.LegacyMessagingOperations
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * U2(phase-5 会话页翻转)的 [LegacyMessagingOperations] 实现侧。
 *
 * **S7b L2.3c 直连翻转**:本类最初逐行委托旧 `datamodel/action` 的公开静态入口;旧 Action
 * 类删除后,每个方法体 = [MessagingOpsDirect] 的直连收编(旧 Action 体逐行搬移,零漂移,
 * 裁判 = InsertNewMessageActionCharacterizationTest / SendMessageActionCharacterizationTest)。
 * 线程纪律 = withContext(IO)(旧 Action 体运行于 ActionService 工作线程)。
 */
@Singleton
class LegacyMessagingOperationsImpl @Inject constructor() : LegacyMessagingOperations {

    override suspend fun sendMessage(message: OutgoingMessage, recipientsJoined: String) =
        withContext(Dispatchers.IO) {
            val subId = message.subId
            val text = message.body
            val subject = message.subject
            val conversationId = message.conversationId
            val attachments = message.attachments
            // 旧 UI 调用点:ConversationData.sendMessage(ConversationData.java:568-576)。
            // 直连体 = SMS/MMS 分流 + 双库事务 + 引擎队列扳机(W1b §6.1 锁定;
            // Phase 3 起队列为 SendQueueEngine)。
            if (attachments.isEmpty()) {
                MessagingOpsDirect.insertNewMessage(subId, recipientsJoined, text, subject)
                return@withContext
            }
            // MMS(带附件):createDraftMmsMessage + 逐部件 createMediaMessagePart,零漂移
            // 组装(工厂锚定 MessageData.java:259-272 / MessagePartData.java:181-183;
            // 宽高 0 = 未知,发送管线按需解析)。默认订阅走单参入口,指定订阅走双参。
            val draft = MessageData.createDraftMmsMessage(conversationId, null, text, subject)
            for (attachment in attachments) {
                draft.addPart(
                    MessagePartData.createMediaMessagePart(
                        attachment.contentType,
                        android.net.Uri.parse(attachment.uri),
                        0, 0,
                    ),
                )
            }
            if (subId == -1) {
                MessagingOpsDirect.insertNewMessage(draft, ParticipantData.DEFAULT_SELF_SUB_ID)
            } else {
                MessagingOpsDirect.insertNewMessage(draft, subId)
            }
            Unit
        }

    override suspend fun saveDraft(conversationId: String, text: String) =
        withContext(Dispatchers.IO) {
            // 旧 UI 调用点:ConversationFragment.onExit → WriteDraftMessageAction
            // (WriteDraftMessageAction.java:39-52)。空文本组装空 MessageData,落库侧按旧
            // CLEAR 语义(updateDraftMessageData 对 isEmpty 消息清草稿行)清除。
            // selfId = null:草稿在 SIM 未定时写入是旧形态(DraftMessageData selfId 可空,
            // 发送时才绑定),保持零漂移。
            val message = MessageData.createDraftSmsMessage(conversationId, null, text)
            MessagingOpsDirect.writeDraftMessage(conversationId, message)
            Unit
        }

    override suspend fun deleteMessage(messageId: String) = withContext(Dispatchers.IO) {
        // 旧 UI 调用点:ConversationFragment.deleteMessage(确认框后)→ DeleteMessageAction。
        // 直连体 = 本地删行 + telephony 删行(DeleteMessageAction.java:62-106),零漂移。
        MessagingOpsDirect.deleteMessage(messageId)
    }

    override suspend fun resendMessage(messageId: String) = withContext(Dispatchers.IO) {
        // 旧 UI 调用点:ConversationFragment.retrySend(:1102-1110)→ ResendMessageAction。
        // 仅 OUTGOING_FAILED 态生效,状态门槛在直连体内零漂移保留。
        MessagingOpsDirect.resendMessage(messageId)
        Unit
    }

    override suspend fun redownloadMms(messageId: String) = withContext(Dispatchers.IO) {
        // 旧 UI 调用点:ConversationFragment.retryDownload(:1093-1100)→ RedownloadMmsAction。
        // 仅手动下载/下载失败两态生效,门槛在直连体内零漂移保留。
        MessagingOpsDirect.redownloadMessage(messageId)
        Unit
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
