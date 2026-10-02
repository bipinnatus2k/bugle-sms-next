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

import android.net.Uri
import com.android.messaging.Factory
import dev.bipinnatus.messaging.core.data.di.SyncAccess
import com.android.messaging.datamodel.action.BugleActionToasts
import com.android.messaging.datamodel.data.MessageData
import com.android.messaging.datamodel.data.ParticipantData
import com.android.messaging.sms.MmsSmsUtils
import com.android.messaging.util.OsUtil
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.data.receive.IncomingSmsBugleWrite
import dev.bipinnatus.messaging.core.data.receive.LegacySenderHandle
import dev.bipinnatus.messaging.core.data.receive.LegacySmsReceiveOperations
import dev.bipinnatus.messaging.core.data.receive.ResolvedIncomingConversation
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Y4(phase-3 接收链翻转)的 [LegacySmsReceiveOperations] 实现侧:SMS 接收用例
 * (`:core:data` ReceiveSmsUseCase)把 bugle 侧语义**逐行委托回旧栈**——本类就是那个
 * "逐行"的发生地,每个方法体都是旧 ReceiveSmsMessageAction 的原样语句搬移(行号逐条
 * 标注),不含任何新逻辑。
 *
 * **过渡态**:本接口/实现是"用例持编排权、legacy 持事务语义"的交接缝,Phase 5 DB 写路径
 * 统一后随用例的等价实现一起撤除。文件放在 `app/src/main/kotlin`(非 AOSP 的 `src/` 树):
 * 它是新翻转面的一部分,不是被绞杀的旧代码。
 */
@Singleton
class LegacySmsReceiveOperationsImpl @Inject constructor() : LegacySmsReceiveOperations {

    override val unknownSenderDestination: String
        get() = ParticipantData.getUnknownSenderDestination()

    override fun isSecondaryUser(): Boolean = OsUtil.isSecondaryUser()

    override fun resolveIncomingConversation(
        address: String,
        subId: Int,
        receivedTimestampMillis: Long,
    ): ResolvedIncomingConversation {
        // 旧 ReceiveSmsMessageAction.java:78-98 的原样顺序(构建发件人 → sync 记时刻 →
        // thread id → blocked 判定 → 会话 upsert → focus/observable 判定)。
        val context = Factory.get().applicationContext
        val rawSender = ParticipantData.getFromRawPhoneBySimLocale(address, subId)
        // Inform sync that message has been added at local received timestamp
        // S6/C3: moved to the Room sync service (was SyncManager).
        SyncAccess.onNewMessageInserted(context, receivedTimestampMillis)
        // Make sure we've got a thread id
        val threadId = MmsSmsUtils.Threads.getOrCreateThreadId(context, address)
        val db = DataModel.get().database
        val blocked = BugleDatabaseOperations.isBlockedDestination(
            db, rawSender.normalizedDestination)
        val conversationId = BugleDatabaseOperations.getOrCreateConversationFromRecipient(
            db, threadId, blocked, rawSender)
        return ResolvedIncomingConversation(
            sender = LegacySenderHandle(rawSender),
            threadId = threadId,
            blocked = blocked,
            conversationId = conversationId,
            inFocusedConversation = DataModel.get().isFocusedConversation(conversationId),
            inObservableConversation = DataModel.get().isNewMessageObservable(conversationId),
        )
    }

    override fun insertIncomingSmsInTransaction(write: IncomingSmsBugleWrite): String? {
        // 旧 ReceiveSmsMessageAction.java:140-161 的原样事务(auto-switch 的 ParticipantRefresh
        // 隐式耦合与无条件广播都在这些 legacy 方法内部,见接口 KDoc 惊讶点 1/2)。
        val db = DataModel.get().database
        val rawSender = write.sender.value as ParticipantData
        val self = ParticipantData.getSelfParticipant(write.selfSubId)
        db.beginTransaction()
        try {
            val participantId =
                BugleDatabaseOperations.getOrCreateParticipantInTransaction(db, rawSender)
            val selfId = BugleDatabaseOperations.getOrCreateParticipantInTransaction(db, self)

            val message = MessageData.createReceivedSmsMessage(
                write.telephonyUri?.let { Uri.parse(it) }, write.conversationId,
                participantId, selfId, write.text, write.subject,
                write.sentTimestampMillis, write.receivedTimestampMillis,
                write.seen, write.read)

            BugleDatabaseOperations.insertNewMessageInTransaction(db, message)

            BugleDatabaseOperations.updateConversationMetadataInTransaction(
                db, write.conversationId, message.messageId, message.receivedTimeStamp,
                write.keepArchived, write.smsServiceCenter, true /* shouldAutoSwitchSelfId */)

            val sender = ParticipantData.getFromId(db, participantId)
            BugleActionToasts.onMessageReceived(write.conversationId, sender, message)
            db.setTransactionSuccessful()
            return message.messageId
        } finally {
            db.endTransaction()
        }
    }

    override fun notifyReceiveHandled(conversationId: String) {
        // 旧 ReceiveSmsMessageAction.java:174-178(先通知后 provider 播发,顺序照旧)。
        // Show a notification to let the user know a new message has arrived
        BugleNotifications.update(false /*silent*/, conversationId, BugleNotifications.UPDATE_ALL)
        MessagingContentProvider.notifyMessagesChanged(conversationId)
        MessagingContentProvider.notifyPartsChanged()
    }
}

/**
 * Hilt 绑定:把 :app 的 legacy 适配器装进单例图(`:core:data` 的 DataModule.receiveSmsUseCase
 * 经此取得实现)。模块仅此一个绑定——旧栈的其余部分不经 Hilt。
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class LegacySmsReceiveModule {
    @Binds
    @Singleton
    abstract fun bindLegacySmsReceiveOperations(
        impl: LegacySmsReceiveOperationsImpl,
    ): LegacySmsReceiveOperations
}
