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

import com.android.messaging.datamodel.DataModel
import com.android.messaging.datamodel.action.DeleteConversationAction
import com.android.messaging.datamodel.action.MarkAsReadAction
import com.android.messaging.datamodel.action.GetOrCreateConversationAction
import com.android.messaging.datamodel.action.UpdateConversationArchiveStatusAction
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.domain.LegacyConversationOperations
import javax.inject.Inject
import javax.inject.Singleton

/**
 * U1(phase-5 列表翻转)的 [LegacyConversationOperations] 实现侧:会话列表写操作
 * (`:core:domain` ConversationRepository)把事务/telephony 副作用/通知**原样委托回旧栈**
 * ——本类就是那个"逐行"的发生地,每个方法体都是旧 UI 当年的同一调用点(公开静态入口),
 * 不含任何新逻辑。
 *
 * **过渡态**:本接口/实现是"仓库持编排权、legacy 持事务语义"的交接缝,Phase 7 DB 写路径
 * 统一后随仓库的等价实现一起撤除。文件放在 `app/src/main/kotlin`(非 AOSP 的 `src/` 树):
 * 它是新翻转面的一部分,不是被绞杀的旧代码(与 LegacySmsReceiveModule 同款纪律)。
 */
@Singleton
class LegacyConversationOperationsImpl @Inject constructor(
    // S7a P3/P4:setDestinationBlocked 的 toast 反馈监听器要 Context(旧 UI 直接传
    // Activity;委托缝在单例图内,统一用 applicationContext——Toast 用应用上下文等价)。
    @dagger.hilt.android.qualifiers.ApplicationContext
    private val appContext: android.content.Context,
) : LegacyConversationOperations {

    override fun archiveConversation(conversationId: String) {
        // 旧 UI 调用点:AbstractConversationListActivity.onActionBarArchive
        // (AbstractConversationListActivity.java:153)。Action 体 = 开事务 +
        // BugleDatabaseOperations.updateConversationArchiveStatusInTransaction
        // (UpdateConversationArchiveStatusAction.java:60-68)+ 列表/元数据双通知(:70-71)。
        UpdateConversationArchiveStatusAction.archiveConversation(conversationId)
    }

    override fun unarchiveConversation(conversationId: String) {
        // 旧 UI 调用点:AbstractConversationListActivity.onActionBarArchive
        // (AbstractConversationListActivity.java:155);同一 action 的 isArchive=false 分支。
        UpdateConversationArchiveStatusAction.unarchiveConversation(conversationId)
    }

    override fun deleteConversation(conversationId: String, cutoffTimestampMillis: Long) {
        // 旧 UI 调用点:AbstractConversationListActivity.onActionBarDelete
        // (AbstractConversationListActivity.java:135-137,逐会话传 conversation.timestamp
        // 作 cutoff)。Action 体 = 查 thread id(BugleDatabaseOperations.getThreadId:277)
        // + 本地删(BugleDatabaseOperations.deleteConversation:431-492)+ 静默通知/列表
        // 通知/小部件播发(DeleteConversationAction.java:88-97)+ telephony 删线程
        // (:107-121)+ 删通知渠道(:124-125)——副作用全在 legacy,零漂移。
        DeleteConversationAction.deleteConversation(conversationId, cutoffTimestampMillis)
    }

    override fun setConversationFocus(conversationId: String) {
        DataModel.get().setFocusedConversation(conversationId)
    }

    override suspend fun getOrCreateConversation(recipients: List<String>): String =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            // 参与者组装照旧静态重载(GetOrCreateConversationAction.java:71-79):
            // trim + 空值跳过 + getFromRawPhoneBySystemLocale。
            val participants = ArrayList<com.android.messaging.datamodel.data.ParticipantData>()
            for (recipient in recipients) {
                val trimmed = recipient.trim()
                if (trimmed.isNotEmpty()) {
                    participants.add(
                        com.android.messaging.datamodel.data.ParticipantData
                            .getFromRawPhoneBySystemLocale(trimmed),
                    )
                }
            }
            val listener = object : GetOrCreateConversationAction
                .GetOrCreateConversationActionListener {
                override fun onGetOrCreateConversationSucceeded(
                    monitor: com.android.messaging.datamodel.action.ActionMonitor,
                    data: Any?,
                    conversationId: String?,
                ) {
                    if (!conversationId.isNullOrEmpty()) {
                        cont.resumeWith(Result.success(conversationId))
                    } else {
                        // 旧 threadId<0 失败分支返回 null → 统一失败。
                        cont.resumeWith(
                            Result.failure(IllegalStateException("thread creation failed")),
                        )
                    }
                }

                override fun onGetOrCreateConversationFailed(
                    monitor: com.android.messaging.datamodel.action.ActionMonitor,
                    data: Any?,
                ) {
                    cont.resumeWith(
                        Result.failure(IllegalStateException("getOrCreateConversation failed")),
                    )
                }
            }
            GetOrCreateConversationAction.getOrCreateConversation(participants, null, listener)
        }

    override fun unsetConversationFocus() {
        DataModel.get().setFocusedConversation(null)
    }

    override fun markConversationRead(conversationId: String) {
        // 旧调用点:MarkAsReadAction.markAsRead(MarkAsReadAction.java:47-50;U1 仓库仅供给
        // 能力,消费在 U2 的"进入会话自动已读")。Action 体 = telephony 已读回写
        // (MmsUtils.updateSmsReadStatus,MarkAsReadAction.java:64-67)+ 本地 READ/SEEN
        // 置 1 的 UPDATE(:70-88)+ BugleNotifications.update 刷通知(:89-91)。
        MarkAsReadAction.markAsRead(conversationId)
    }

    override fun setDestinationBlocked(
        destination: String,
        blocked: Boolean,
        conversationId: String?,
    ) {
        // 旧调用点(People & Options 拉黑):PeopleAndOptionsData.setDestinationBlocked
        // (PeopleAndOptionsData.java:175-185,传会话 id + BugleActionToasts 监听器);
        // (拉黑列表解拉黑):ParticipantListItemData.unblock(ParticipantListItemData
        // .java:90-94,会话 id 传 null)。Action 体 = updateDestination 全行置位 +
        // 会话联动归档/取消归档 + participants 通知(UpdateDestinationBlockedAction
        // .java:112-124);toast 反馈 = 旧 BugleActionToasts 监听器(零漂移)。
        com.android.messaging.datamodel.action.UpdateDestinationBlockedAction
            .updateDestinationBlocked(
                destination,
                blocked,
                conversationId,
                com.android.messaging.datamodel.action.BugleActionToasts
                    .makeUpdateDestinationBlockedActionListener(appContext),
            )
    }
}

/**
 * Hilt 绑定:把 :app 的 legacy 适配器装进单例图(`:core:data` DataModule.conversationRepository
 * 经此取得实现)。模块仅此一个绑定——旧栈的其余部分不经 Hilt(LegacySmsReceiveModule 同款)。
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class LegacyConversationModule {
    @Binds
    @Singleton
    abstract fun bindLegacyConversationOperations(
        impl: LegacyConversationOperationsImpl,
    ): LegacyConversationOperations
}
