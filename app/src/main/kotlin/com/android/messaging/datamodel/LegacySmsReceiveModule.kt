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

import android.widget.Toast
import com.android.messaging.Factory
import com.android.messaging.util.AccessibilityUtil
import com.android.messaging.util.ThreadUtil
import com.android.messaging.R
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.data.di.ConversationUiAccess
import dev.bipinnatus.messaging.core.data.receive.LegacySmsReceiveOperations
import dev.bipinnatus.messaging.core.data.receive.ReceiveSmsUseCase
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [LegacySmsReceiveOperations] 实现侧(S6/C4 收窄后的残余面)。C4 起接收落库事务已由
 * `:core:data` 的 [ReceiveSmsUseCase] 经 SyncConversationOrchestrator + Room 自持,本类
 * 只剩两件无法迁出 :app 的 UI/通知面(方法体 = 旧 ReceiveSmsMessageAction 通知段与
 * BugleActionToasts 的原样搬移,行号逐条标注;通知状态机按票面"刻意不做"归 legacy)。
 */
@Singleton
class LegacySmsReceiveOperationsImpl @Inject constructor() : LegacySmsReceiveOperations {

    override fun notifyReceiveHandled(conversationId: String) {
        // 旧 ReceiveSmsMessageAction.java:174-178(先通知后 provider 播发,顺序照旧)。
        // Show a notification to let the user know a new message has arrived
        BugleNotifications.update(false /*silent*/, conversationId, BugleNotifications.UPDATE_ALL)
        MessagingContentProvider.notifyMessagesChanged(conversationId)
        MessagingContentProvider.notifyPartsChanged()
    }

    override fun toastMessageReceived(
        conversationId: String,
        senderDisplayName: String?,
        messageText: String,
    ) {
        // 旧 BugleActionToasts.onMessageReceived(BugleActionToasts.java:84-100):仅无障碍
        // 触摸探索开启且会话正被聚焦时,以 incoming_message_announcement 文案出 toast。
        // (发送方显示名/正文由 :core:data 按刷新后参与者行与消息正文给出——等价旧
        // ParticipantData.getDisplayName(false) + MessageData.getMessageText 读点。)
        val context = Factory.get().applicationContext
        if (AccessibilityUtil.isTouchExplorationEnabled(context)) {
            if (DataModel.get().isFocusedConversation(conversationId)) {
                val res = context.resources
                val announcement = res.getString(
                    R.string.incoming_message_announcement,
                    senderDisplayName ?: res.getString(R.string.unknown_sender),
                    messageText,
                )
                showToast(announcement)
            }
        }
    }

    /** 旧 BugleActionToasts.showToast(String)(BugleActionToasts.java:103-107)的原样搬移。 */
    private fun showToast(announcement: String) {
        ThreadUtil.getMainThreadHandler().post {
            val context = Factory.get().applicationContext
            Toast.makeText(context, announcement, Toast.LENGTH_LONG).show()
        }
    }
}

/**
 * [ConversationUiAccess.UiReads] 实现侧(S6/C4 静态缝的 :app 委托):接收链的焦点/可观察
 * 读点原样保留在 legacy DataModel(DataModel.java:125-129/:144-147),self id 广播原样经
 * UIIntents(UIIntentsImpl.java:321-327)。
 */
@Singleton
class LegacyConversationUiReadsImpl @Inject constructor() : ConversationUiAccess.UiReads {
    override fun isFocusedConversation(conversationId: String): Boolean =
        DataModel.get().isFocusedConversation(conversationId)

    override fun isNewMessageObservable(conversationId: String): Boolean =
        DataModel.get().isNewMessageObservable(conversationId)

    override fun broadcastConversationSelfIdChange(conversationId: String, selfId: String?) {
        Factory.get().uiIntents.broadcastConversationSelfIdChange(
            Factory.get().applicationContext, conversationId, selfId,
        )
    }
}

/**
 * Hilt 绑定:把 :app 的 legacy 残余面装进单例图(`:core:data` 的 DataModule.receiveSmsUseCase
 * 经此取得实现;UI 读点缝同理)。模块仅这两个绑定——旧栈的其余部分不经 Hilt。
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class LegacySmsReceiveModule {
    @Binds
    @Singleton
    abstract fun bindLegacySmsReceiveOperations(
        impl: LegacySmsReceiveOperationsImpl,
    ): LegacySmsReceiveOperations

    @Binds
    @Singleton
    abstract fun bindConversationUiReads(
        impl: LegacyConversationUiReadsImpl,
    ): ConversationUiAccess.UiReads
}
