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
package com.android.messaging.receiver

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.provider.Telephony
import android.provider.Telephony.Sms
import android.telephony.SmsMessage
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.android.messaging.R
import com.android.messaging.datamodel.NoConfirmationSmsSendService
import com.android.messaging.datamodel.ReceiveOpsDirect
import com.android.messaging.sms.MmsUtils
import com.android.messaging.ui.UIIntents
import com.android.messaging.util.LogUtil
import com.android.messaging.util.NotificationsUtil
import com.android.messaging.util.OsUtil
import com.android.messaging.util.PendingIntentConstants
import com.android.messaging.util.PhoneUtils

/**
 * Class that receives incoming SMS messages through android.provider.Telephony.SMS_RECEIVED
 *
 * This class serves two purposes:
 * - Process phone verification SMS messages
 * - Handle SMS messages when the user has enabled us to be the default SMS app (Pre-KLP)
 *
 * S7b L3a:Java -> Kotlin 逐行搬移(pre-KLP 分支/enabled 开关语义保留)。孤儿静态方法
 * shouldIgnoreMessage/cancelSecondaryUserNotification(全仓零调用方)随迁移删除;
 * getMessagesFromIntent 收拢为私有(唯一调用方 deliverSmsIntent)。
 */
final class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        LogUtil.v(TAG, "SmsReceiver.onReceive $intent")
        // On KLP+ we only take delivery of SMS messages in SmsDeliverReceiver.
        if (PhoneUtils.getDefault().isSmsEnabled()) {
            val action = intent.action
            if (OsUtil.isSecondaryUser() &&
                (Telephony.Sms.Intents.SMS_RECEIVED_ACTION == action ||
                    // TODO: update this with the actual constant from Telephony
                    "android.provider.Telephony.MMS_DOWNLOADED" == action)
            ) {
                postNewMessageSecondaryUserNotification(context)
            }
        }
    }

    companion object {
        private const val TAG = LogUtil.BUGLE_TAG

        private const val EXTRA_ERROR_CODE = "errorCode"
        private const val EXTRA_SUB_ID = "subscription"

        /**
         * Enable or disable the SmsReceiver as appropriate. Pre-KLP we use this receiver for
         * receiving incoming SMS messages. For KLP+ this receiver is not used when running as the
         * primary user and the SmsDeliverReceiver is used for receiving incoming SMS messages.
         * When running as a secondary user, this receiver is still used to trigger the incoming
         * notification.
         */
        @JvmStatic
        fun updateSmsReceiveHandler(context: Context) {
            // When we're running as the secondary user, we don't get the new SMS_DELIVER intent,
            // only the primary user receives that. As secondary, we need to go old-school and
            // listen for the SMS_RECEIVED intent. For the secondary user, use this SmsReceiver
            // for both sms and mms notification. For the primary user on KLP (and above), we don't
            // use the SmsReceiver.
            val smsReceiverEnabled = OsUtil.isSecondaryUser()

            val packageManager = context.packageManager
            if (smsReceiverEnabled) {
                LogUtil.v(TAG, "Enabling SMS message receiving")
                packageManager.setComponentEnabledSetting(
                    ComponentName(context, SmsReceiver::class.java),
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
            } else {
                LogUtil.v(TAG, "Disabling SMS message receiving")
                packageManager.setComponentEnabledSetting(
                    ComponentName(context, SmsReceiver::class.java),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
            LogUtil.v(TAG, "Enabling respond via message intent")
            packageManager.setComponentEnabledSetting(
                ComponentName(context, NoConfirmationSmsSendService::class.java),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
        }

        @JvmStatic
        fun deliverSmsIntent(context: Context, intent: Intent) {
            val messages = getMessagesFromIntent(intent)

            // Check messages for validity
            if (messages == null || messages.isEmpty()) {
                LogUtil.e(TAG, "processReceivedSms: null or zero or ignored message")
                return
            }

            // (S7b L2.3a: SendStatusReceiver 删除——此处只需一个"无错误码"哨兵值,内联同值常量。
            val errorCode = intent.getIntExtra(EXTRA_ERROR_CODE, -1 /* NO_ERROR_CODE */)
            // Always convert negative subIds into -1
            val subId = PhoneUtils.getDefault().getEffectiveIncomingSubIdFromSystem(
                intent, EXTRA_SUB_ID
            )
            deliverSmsMessages(context, subId, errorCode, messages)
        }

        @JvmStatic
        fun deliverSmsMessages(
            context: Context,
            subId: Int,
            errorCode: Int,
            messages: Array<SmsMessage?>,
        ) {
            val messageValues = MmsUtils.parseReceivedSmsMessage(context, messages, errorCode)

            LogUtil.v(TAG, "SmsReceiver.deliverSmsMessages")

            val nowInMillis = System.currentTimeMillis()
            val receivedTimestampMs = MmsUtils.getMessageDate(messages[0], nowInMillis)

            messageValues.put(Sms.Inbox.DATE, receivedTimestampMs)
            // Default to unread and unseen for us but ReceiveSmsMessageAction will override
            // seen for the telephony db.
            messageValues.put(Sms.Inbox.READ, 0)
            messageValues.put(Sms.Inbox.SEEN, 0)
            messageValues.put(Sms.SUBSCRIPTION_ID, subId)

            if (messages[0]?.messageClass == SmsMessage.MessageClass.CLASS_0) {
                // S13③:Factory 的 UIIntents 取例 → UIIntents.get()(EntryPoint 缝,
                // Class-0 分支零改)。
                UIIntents.get().launchClassZeroActivity(context, messageValues)
            } else {
                // S7b L2.3d:ReceiveSmsMessageAction 删除,直连入口(体=ReceiveSmsUseCase + 引擎扳机)。
                ReceiveOpsDirect.receiveSmsAsync(context, messageValues)
            }
        }

        @JvmStatic
        fun postNewMessageSecondaryUserNotification(context: Context) {
            // S13③:Factory 上下文 → onReceive 的 context 直传;通知 tag
            // (applicationContext.packageName)随 context 形参同址。
            val resources = context.resources
            val pendingIntent = UIIntents.get()
                .getPendingIntentForSecondaryUserNewMessageNotification(context)

            val builder = NotificationCompat.Builder(context, NotificationsUtil.DEFAULT_CHANNEL_ID)
            builder.setContentTitle(resources.getString(R.string.secondary_user_new_message_title))
                .setTicker(resources.getString(R.string.secondary_user_new_message_ticker))
                .setSmallIcon(R.drawable.ic_sms_light)
                // Returning PRIORITY_HIGH causes L to put up a HUD notification. Without it, the
                // ticker isn't displayed.
                .setPriority(Notification.PRIORITY_HIGH)
                .setContentIntent(pendingIntent)

            val bigTextStyle = NotificationCompat.BigTextStyle(builder)
            bigTextStyle.bigText(resources.getString(R.string.secondary_user_new_message_title))
            val notification = bigTextStyle.build()!!

            val notificationManager = NotificationManagerCompat.from(context)

            val defaults = Notification.DEFAULT_LIGHTS or Notification.DEFAULT_VIBRATE
            notification.defaults = defaults

            notificationManager.notify(
                notificationTag(context),
                PendingIntentConstants.SMS_SECONDARY_USER_NOTIFICATION_ID,
                notification
            )
        }

        private fun notificationTag(context: Context): String =
            context.packageName + ":secondaryuser"

        /**
         * Get the SMS messages from the specified SMS intent.
         * @return the messages. If there is an error or the message should be ignored, return null.
         */
        private fun getMessagesFromIntent(intent: Intent): Array<SmsMessage?>? {
            val messages = Sms.Intents.getMessagesFromIntent(intent)

            // Check messages for validity
            if (messages == null || messages.isEmpty()) {
                return null
            }
            return messages
        }
    }
}
