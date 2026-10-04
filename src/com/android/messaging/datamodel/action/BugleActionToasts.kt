/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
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
package com.android.messaging.datamodel.action

import android.content.Context
import android.content.res.Resources
import android.widget.Toast

import com.android.messaging.Factory
import com.android.messaging.R
import com.android.messaging.datamodel.DataModel
import com.android.messaging.datamodel.data.MessageData
import com.android.messaging.datamodel.data.ParticipantData
import com.android.messaging.sms.MmsUtils
import com.android.messaging.util.AccessibilityUtil
import com.android.messaging.util.PhoneUtils
import com.android.messaging.util.ThreadUtil

/**
 * Shows one-time, transient notifications in response to action failures (i.e. permanent failures
 * when sending a message) by showing toasts.
 *
 * <p>S7b L2.3a/L2.3b: the Action framework consumers are gone. The send/download failure toast
 * leg ([onSendMessageOrManualDownloadActionCompleted]) and the received-message
 * accessibility announcement ([onMessageReceived]) are called solely from
 * LegacyMmsOperationsImpl (the queue engine's MMS lanes). The destination block/unblock toast
 * listener factory was removed with UpdateDestinationBlockedAction (the seam's direct
 * implementation posts the toast inline).
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移。
 */
object BugleActionToasts {
    /**
     * Called when SendMessageAction or DownloadMmsAction finishes
     * @param conversationId the conversation of the sent or downloaded message
     * @param success did the action succeed
     * @param status the message sending status
     * @param isSms whether the message is sent using SMS
     * @param subId the subId of the SIM related to this send
     * @param isSend whether it is a send (false for download)
     */
    @JvmStatic
    internal fun onSendMessageOrManualDownloadActionCompleted(
        conversationId: String?,
        success: Boolean,
        status: Int,
        isSms: Boolean,
        subId: Int,
        isSend: Boolean,
    ) {
        // We only show notifications for two cases, i.e. when mobile data is off or when we are
        // in airplane mode, both of which fail fast with permanent failures.
        if (!success && status == MmsUtils.MMS_REQUEST_MANUAL_RETRY) {
            val phoneUtils = PhoneUtils.get(subId)
            if (phoneUtils.isAirplaneModeOn()) {
                if (isSend) {
                    showToast(R.string.send_message_failure_airplane_mode)
                } else {
                    showToast(R.string.download_message_failure_airplane_mode)
                }
                return
            } else if (!isSms && !phoneUtils.isMobileDataEnabled()) {
                if (isSend) {
                    showToast(R.string.send_message_failure_no_data)
                } else {
                    showToast(R.string.download_message_failure_no_data)
                }
                return
            }
        }

        if (AccessibilityUtil.isTouchExplorationEnabled(Factory.get().applicationContext)) {
            val isFocusedConversation = DataModel.get().isFocusedConversation(conversationId)
            if (isFocusedConversation && success) {
                // Using View.announceForAccessibility may be preferable, but we do not have a
                // View, and so we use a toast instead.
                showToast(if (isSend) R.string.send_message_success
                    else R.string.download_message_success)
                return
            }

            // {@link MessageNotificationState#checkFailedMessages} does not post a notification for
            // failures in observable conversations. For accessibility, we provide an indication
            // here.
            val isObservableConversation = DataModel.get().isNewMessageObservable(
                conversationId)
            if (isObservableConversation && !success) {
                showToast(if (isSend) R.string.send_message_failure
                    else R.string.download_message_failure)
            }
        }
    }

    @JvmStatic
    fun onMessageReceived(conversationId: String?,
        sender: ParticipantData?, message: MessageData?) {
        val context: Context = Factory.get().applicationContext
        if (AccessibilityUtil.isTouchExplorationEnabled(context)) {
            val isFocusedConversation = DataModel.get().isFocusedConversation(
                conversationId)
            if (isFocusedConversation) {
                val res: Resources = context.resources
                val senderDisplayName = if (sender == null) res.getString(R.string.unknown_sender) else sender.getDisplayName(false)
                val announcement = res.getString(
                    R.string.incoming_message_announcement, senderDisplayName,
                    message?.getMessageText() ?: "")
                showToast(announcement)
            }
        }
    }

    private fun showToast(messageResId: Int) {
        ThreadUtil.getMainThreadHandler().post {
            Toast.makeText(applicationContext,
                applicationContext.getString(messageResId), Toast.LENGTH_LONG).show()
        }
    }

    private fun showToast(message: String) {
        ThreadUtil.getMainThreadHandler().post {
            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
        }
    }

    private val applicationContext: Context
        get() = Factory.get().applicationContext
}
