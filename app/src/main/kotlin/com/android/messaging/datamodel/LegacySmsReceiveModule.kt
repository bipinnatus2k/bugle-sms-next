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
import dev.bipinnatus.messaging.core.data.di.ConversationFocusWrites
import dev.bipinnatus.messaging.core.data.di.ConversationSelfIdNotifierAccess
import dev.bipinnatus.messaging.core.data.di.ConversationUiReadAccess
import dev.bipinnatus.messaging.core.data.di.DestinationBlockedToasts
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
        // 旧 ReceiveSmsMessageAction.java:174-178 的通知腿;provider 播发腿(:176-177)随
        // S7b L2.2 删除——现代读者走 Room 失效桥。
        // Show a notification to let the user know a new message has arrived
        BugleNotifications.update(false /*silent*/, conversationId, BugleNotifications.UPDATE_ALL)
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
 * 接收链/会话仓库四条 UI 缝的 :app 委托实现(S6/C4 静态缝 + S12 会话仓库写腿;
 * S14/T14.5 自 ConversationUiAccess.UiReads 按职能拆缝,本类一并为四缝供同一 legacy
 * 委托面):焦点/可观察读点原样保留在 legacy DataModel(DataModel.java:125-129/
 * :144-147),self id 广播原样经 UIIntents(UIIntentsImpl.java:321-327),聚焦写入同
 * DataModel(:56-58),拉黑 toast 走主线程 post(BugleActionToasts 同文案)。
 */
@Singleton
class LegacyConversationUiBridgeImpl @Inject constructor() :
    ConversationUiReadAccess.ConversationUiReads,
    ConversationSelfIdNotifierAccess.ConversationSelfIdNotifier,
    ConversationFocusWrites,
    DestinationBlockedToasts {

    override fun isFocusedConversation(conversationId: String): Boolean =
        DataModel.get().isFocusedConversation(conversationId)

    override fun isNewMessageObservable(conversationId: String): Boolean =
        DataModel.get().isNewMessageObservable(conversationId)

    override fun broadcastConversationSelfIdChange(conversationId: String, selfId: String?) {
        Factory.get().getUIIntents().broadcastConversationSelfIdChange(
            Factory.get().applicationContext, conversationId, selfId,
        )
    }

    override fun setFocusedConversation(conversationId: String?) {
        // 旧 ConversationFragment → DataModel.setFocusedConversation(DataModel.java:56-58):
        // 内存抑制态,原样委托。
        DataModel.get().setFocusedConversation(conversationId)
    }

    override fun showDestinationBlockedToast(blocked: Boolean) {
        // 旧 UpdateDestinationBlockedAction 尾腿的主线程 post toast(BugleActionToasts
        // .updateDestinationBlocked 同文案);应用上下文等价(单例图内,同
        // LegacyConversationOperationsImpl 的 Context 取法)。
        ThreadUtil.getMainThreadHandler().post {
            Toast.makeText(
                Factory.get().applicationContext,
                if (blocked) {
                    R.string.update_destination_blocked
                } else {
                    R.string.update_destination_unblocked
                },
                Toast.LENGTH_LONG,
            ).show()
        }
    }
}

/**
 * Hilt 绑定:把 :app 的 legacy 残余面装进单例图(`:core:data` 的 DataModule.receiveSmsUseCase
 * 与 conversationRepository 经此取得实现;UI 四缝同理)。模块仅这几个绑定——旧栈的
 * 其余部分不经 Hilt。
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
        impl: LegacyConversationUiBridgeImpl,
    ): ConversationUiReadAccess.ConversationUiReads

    @Binds
    @Singleton
    abstract fun bindConversationSelfIdNotifier(
        impl: LegacyConversationUiBridgeImpl,
    ): ConversationSelfIdNotifierAccess.ConversationSelfIdNotifier

    @Binds
    @Singleton
    abstract fun bindConversationFocusWrites(
        impl: LegacyConversationUiBridgeImpl,
    ): ConversationFocusWrites

    @Binds
    @Singleton
    abstract fun bindDestinationBlockedToasts(
        impl: LegacyConversationUiBridgeImpl,
    ): DestinationBlockedToasts
}
