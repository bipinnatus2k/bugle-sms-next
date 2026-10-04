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

import com.android.messaging.Factory
import com.android.messaging.datamodel.data.ParticipantData
import com.android.messaging.sms.MmsUtils
import com.android.messaging.util.LogUtil
import com.android.messaging.util.ThreadUtil
import java.util.concurrent.Executors
import java.util.function.Consumer

/**
 * S7b L2.3b:`GetOrCreateConversationAction` 直连收编(Action 类已删)。
 *
 * 消费方:
 *  - [LegacyConversationOperationsImpl.getOrCreateConversation](suspend 仓库存根,IO 协程);
 *  - LaunchConversationActivity 的 LaunchConversationData(Java,绑定回调流)——经
 *    [getOrCreateConversationAsync] 的执行器翻转(旧 ActionService 工作线程 hop)+ 主线程
 *    结果 post(旧 ActionMonitor 主线程回调同形)。
 *
 * 方法体 = 旧 `GetOrCreateConversationAction.executeAction`(GetOrCreateConversationAction.java
 * :85-110)与 `String[]` 重载(:66-79)的逐行收编:sanitize → recipients →
 * `MmsUtils.getOrCreateThreadId` → `BugleDatabaseOperations.getOrCreateConversation`(幂等)。
 */
object ConversationOpsDirect {

    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "conversation-ops-direct")
    }

    /**
     * 同步核心:**不得在主线程调用**(legacy 库 `Assert.isNotMainThread()` 纪律)。
     * 返回 null = threadId 创建失败(旧 action 的 null 结果,monitor 失败回调)。
     */
    @JvmStatic
    fun getOrCreateConversationByRecipients(recipients: List<String>): String? {
        // 旧 String[] 重载的参与者组装(:71-78):trim + 空值跳过 + getFromRawPhoneBySystemLocale。
        val participants = ArrayList<ParticipantData>()
        for (recipient in recipients) {
            val trimmed = recipient.trim()
            if (trimmed.isNotEmpty()) {
                participants.add(ParticipantData.getFromRawPhoneBySystemLocale(trimmed))
            } else {
                LogUtil.w(LogUtil.BUGLE_TAG, "getOrCreateConversation hit empty recipient")
            }
        }
        BugleDatabaseOperations.sanitizeConversationParticipants(participants)
        val recipientList =
            BugleDatabaseOperations.getRecipientsFromConversationParticipants(participants)
        val threadId = MmsUtils.getOrCreateThreadId(
            Factory.get().getApplicationContext(), recipientList)
        if (threadId < 0) {
            LogUtil.w(LogUtil.BUGLE_TAG,
                "Couldn't create a threadId in SMS db for numbers : " +
                    LogUtil.sanitizePII(recipientList.toString()))
            return null
        }
        return BugleDatabaseOperations.getOrCreateConversation(
            DataModel.get().getDatabase(), threadId, /* blocked = */ false, participants)
    }

    /**
     * 异步入口(主线程调用):后台执行器跑核心,结果/失败主线程 post。
     * [onSuccess]/[onFailure] 在主线程回调(LaunchConversationData 的监听器契约)。
     */
    @JvmStatic
    fun getOrCreateConversationAsync(
        recipients: Array<String>,
        onSuccess: Consumer<String>,
        onFailure: Runnable,
    ) {
        ioExecutor.execute {
            val conversationId = try {
                getOrCreateConversationByRecipients(recipients.toList())
            } catch (t: Throwable) {
                LogUtil.e(LogUtil.BUGLE_TAG, "getOrCreateConversation failed", t)
                null
            }
            ThreadUtil.getMainThreadHandler().post {
                if (conversationId != null) {
                    onSuccess.accept(conversationId)
                } else {
                    onFailure.run()
                }
            }
        }
    }
}
