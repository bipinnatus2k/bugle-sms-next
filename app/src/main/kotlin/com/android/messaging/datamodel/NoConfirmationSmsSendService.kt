/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024-2025 The LineageOS Project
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

import android.app.IntentService
import android.content.Intent
import android.os.Bundle
import android.telephony.TelephonyManager
import android.text.TextUtils
import androidx.core.app.RemoteInput
import com.android.messaging.util.PhoneUtils
import com.android.messaging.ui.UIIntents
import com.android.messaging.ui.conversationlist.ConversationListActivity
import com.android.messaging.util.LogUtil
import com.android.messaging.util.UriUtil
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.core.domain.OutgoingMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Respond to a special intent and send an SMS message without the user's intervention, unless
 * the intent extra "showUI" is true.
 *
 * S7b L3a:Java -> Kotlin 逐行搬移;S9/T3.4 起发送经 MessageRepository 核心直写
 * (通知仍经 BugleNotifications 直连;IntentService 工作线程 = 旧 ActionService 同纪律)。
 */
class NoConfirmationSmsSendService : IntentService(NoConfirmationSmsSendService::class.java.name) {
    init {
        // Class name will be the thread name.

        // Intent should be redelivered if the process gets killed before completing the job.
        setIntentRedelivery(true)
    }

    override fun onHandleIntent(intent: Intent?) {
        LogUtil.v(TAG, "NoConfirmationSmsSendService onHandleIntent")
        if (intent == null) {
            return
        }

        val action = intent.action
        if (TelephonyManager.ACTION_RESPOND_VIA_MESSAGE != action) {
            LogUtil.v(TAG, "NoConfirmationSmsSendService onHandleIntent wrong action: $action")
            return
        }
        val extras = intent.extras ?: run {
            LogUtil.v(TAG, "Called to send SMS but no extras")
            return
        }

        // Get all possible extras from intent
        val conversationId = intent.getStringExtra(UIIntents.UI_INTENT_EXTRA_CONVERSATION_ID)
        val selfId = intent.getStringExtra(EXTRA_SELF_ID)
        val requiresMms =
            intent.getBooleanExtra(UIIntents.UI_INTENT_EXTRA_REQUIRES_MMS, false)
        val message = getText(intent, Intent.EXTRA_TEXT)
        val subject = getText(intent, Intent.EXTRA_SUBJECT)
        val subId = extras.getInt(EXTRA_SUBSCRIPTION, PhoneUtils.DEFAULT_SELF_SUB_ID)

        // Get a comma-separated list of recipients
        val recipients = UriUtil.parseRecipientsFromSmsMmsUri(intent.data)

        if (TextUtils.isEmpty(recipients) && TextUtils.isEmpty(conversationId)) {
            LogUtil.v(TAG, "Both conversationId and recipient(s) cannot be empty")
            return
        }

        if (extras.getBoolean("showUI", false)) {
            startActivity(Intent(this, ConversationListActivity::class.java))
        } else {
            if (TextUtils.isEmpty(message)) {
                LogUtil.v(TAG, "Message cannot be empty")
                return
            }

            // TODO: it's possible that a long message would require sending it via mms,
            // but we're not testing for that here and we're sending the message as an sms.

            // S9/T3.4:发送链核心直写(EntryPoint 取 MessageRepository;IntentService
            // 工作线程 = 旧 ActionService 线程同纪律,suspend 经 runBlocking 承载)。
            // TextUtils.isEmpty(null)==true,守卫后 message 非空(! 与旧 Java 透传等价)。
            if (TextUtils.isEmpty(conversationId)) {
                // 守卫(两字段全空即早退)保证本分支 recipients 非空,!! 不可达;Java 期
                // null 透传的 NPE 在 sendMessageToRecipients 内部同位。
                runBlocking {
                    messageRepository().sendMessageToRecipients(recipients!!, message!!, subject, subId)
                }
            } else {
                if (requiresMms) {
                    LogUtil.v(TAG, "Auto-sending MMS message in conversation: $conversationId")
                } else {
                    LogUtil.v(TAG, "Auto-sending SMS message in conversation: $conversationId")
                }
                // requiresMms 直传 forceMms(主题可空的 MMS 分流,旧 createDraftMmsMessage
                // 腿);self 绑定走会话 current_self_id(旧 messageData 无 selfId 同形)。
                runBlocking {
                    messageRepository().sendMessage(
                        OutgoingMessage(
                            conversationId = conversationId!!,
                            body = message!!,
                            subject = subject,
                            subId = PhoneUtils.DEFAULT_SELF_SUB_ID,
                            forceMms = requiresMms,
                        ),
                    )
                }
            }
            // S7b L2.3c:UpdateMessageNotificationAction 删除(体=一行通知刷新),直连。
            // S13③:BugleNotifications.update(true, UPDATE_MESSAGES) 转发壳终结 → 单腿
            // 直呼(EntryPoint 保留面取通知器;fire-and-forget 同旧 LegacyNotifierBridge
            // GlobalScope(IO) 形态)。
            GlobalScope.launch(Dispatchers.IO) {
                notifier().updateMessages(silent = true, conversationId = null)
            }
        }
    }

    private fun getText(intent: Intent, textType: String): String? {
        val message = intent.getStringExtra(textType)
        if (message == null) {
            val remoteInput: Bundle? = RemoteInput.getResultsFromIntent(intent)
            if (remoteInput != null) {
                val extra = remoteInput.getCharSequence(textType)
                if (extra != null) {
                    return extra.toString()
                }
            }
        }
        return message
    }

    /** S9/T3.4:domain 仓库缝(LaunchConversationData/:app 各 Access 同款 EntryPoint 纪律)。 */
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface NoConfirmationSendEntryPoint {
        fun messageRepository(): MessageRepository

        /** S13③:通知腿的 EntryPoint 供给(MessagingCoreEntryPoint.messagingNotifier 同一单例)。 */
        fun messagingNotifier(): dev.bipinnatus.messaging.core.domain.MessagingNotifier
    }

    private fun messageRepository(): MessageRepository =
        EntryPointAccessors.fromApplication(
            applicationContext, NoConfirmationSendEntryPoint::class.java,
        ).messageRepository()

    private fun notifier(): dev.bipinnatus.messaging.core.domain.MessagingNotifier =
        EntryPointAccessors.fromApplication(
            applicationContext, NoConfirmationSendEntryPoint::class.java,
        ).messagingNotifier()

    companion object {
        private const val TAG = LogUtil.BUGLE_TAG

        private const val EXTRA_SUBSCRIPTION = "subscription"
        const val EXTRA_SELF_ID = "self_id"
    }
}
