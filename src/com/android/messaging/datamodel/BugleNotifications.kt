/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024-2025 The LineageOS Project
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

import android.app.NotificationChannel
import android.content.Context
import android.media.AudioManager
import com.android.messaging.Factory
import com.android.messaging.util.Assert
import com.android.messaging.util.LogUtil
import com.android.messaging.util.NotificationPlayer
import com.android.messaging.util.NotificationsUtil
import com.android.messaging.util.ThreadUtil

/**
 * Handle posting, updating and removing all conversation notifications.
 *
 * S4 choke point(票面 s4-notifications):通知面由现代 MessagingNotifier(:app Kotlin)
 * 持有,[update] 的覆盖面 1:1 转发 LegacyNotifierBridge(消息/失败两腿)。
 *
 * S13②:legacy build/post 内部体(MessageNotificationState 读库构建链、cancel 族、
 * wear 分束、ding 音频腿、SEEN 写)整体删除,`sModernNotifier`
 * (NotifierAccess.wireModernNotifierAtStartup 引导注册)成为唯一通知来源。存留面 =
 * 转发壳 + Class-0 提示音(playClassZeroNotification,消费方 ClassZeroActivity.kt)+
 * 手动重下载 intent 契约常量(NotificationReceiver 消费)。
 */
object BugleNotifications {
    /**
     * Entry point for posting notifications.
     * Don't call this on the UI thread.
     * @param silent If true, no ring will be played. If false, checks global settings before
     * playing a ringtone
     * @param coverage Indicates which notification types should be checked. Valid values are
     * UPDATE_NONE, UPDATE_MESSAGES, UPDATE_ERRORS, or UPDATE_ALL
     */
    @JvmStatic
    fun update(silent: Boolean, coverage: Int) {
        update(silent, null /* conversationId */, coverage)
    }

    /**
     * Entry point for posting notifications.
     * Don't call this on the UI thread.
     * @param silent If true, no ring will be played. If false, checks global settings before
     * playing a ringtone
     * @param conversationId Conversation ID where a new message was received
     * @param coverage Indicates which notification types should be checked. Valid values are
     * UPDATE_NONE, UPDATE_MESSAGES, UPDATE_ERRORS, or UPDATE_ALL
     */
    @JvmStatic
    fun update(silent: Boolean, conversationId: String?, coverage: Int) {
        LogUtil.v(TAG, "Update: silent = " + silent
                + " conversationId = " + conversationId
                + " coverage = " + coverage)
        Assert.isNotMainThread()
        // ②内删后无 legacy 回退:未引导(notifier = null)即无通知——引导由 BugleApplication
        // 经 NotifierAccess 在启动完成,注入成为必经路径(测试面以 setModernNotifier 注入)。
        val notifier = sModernNotifier ?: return
        if ((coverage and UPDATE_MESSAGES) != 0) {
            LegacyNotifierBridge.updateMessages(notifier, silent, conversationId)
        }
        if ((coverage and UPDATE_ERRORS) != 0) {
            LegacyNotifierBridge.updateErrors(notifier, silent)
        }
    }

    /** S4:现代通知实现注入点(:app bootstrap 注册;测试经同款入口注入)。 */
    @JvmStatic
    fun setModernNotifier(notifier: dev.bipinnatus.messaging.core.domain.MessagingNotifier?) {
        sModernNotifier = notifier
    }

    /**
     * Play a sound to notify arrival of a class 0 message
     *
     */
    @JvmStatic
    fun playClassZeroNotification() {
        playObservableConversationNotificationSound(null)
    }

    /**
     * Play the observable conversation notification sound (it's the regular notification sound, but
     * played at half-volume)
     */
    private fun playObservableConversationNotificationSound(conversationId: String?) {
        val context: Context = Factory.get().applicationContext
        val audioManager = context
            .getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val silenced =
            audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL
        if (silenced) {
            return
        }

        val player = NotificationPlayer(LogUtil.BUGLE_TAG)
        var channel: NotificationChannel? = NotificationsUtil.getNotificationChannel(context, conversationId!!)
        if (channel == null) {
            channel = NotificationsUtil.getNotificationChannel(context, NotificationsUtil.DEFAULT_CHANNEL_ID)
        }
        player.play(channel?.sound, false,
            AudioManager.STREAM_NOTIFICATION,
            OBSERVABLE_CONVERSATION_NOTIFICATION_VOLUME)

        // Stop the sound after five seconds to handle continuous ringtones
        ThreadUtil.getMainThreadHandler().postDelayed(player::stop, 5000)
    }

    // Logging
    private const val TAG: String = LogUtil.BUGLE_NOTIFICATIONS_TAG

    // Constants to use for update.
    const val UPDATE_NONE = 0
    const val UPDATE_MESSAGES = 1
    const val UPDATE_ERRORS = 2
    const val UPDATE_ALL = UPDATE_MESSAGES + UPDATE_ERRORS

    // S7b L2.3c:手动重下载 MMS 通知按钮的 intent 契约(旧 RedownloadMmsAction 载体的等价物;
    // 消费方 = NotificationReceiver 的重下载分支)。
    const val ACTION_MANUAL_REDOWNLOAD_MMS =
        "com.android.messaging.BugleNotifications.ACTION_MANUAL_REDOWNLOAD_MMS"
    const val EXTRA_REDOWNLOAD_MESSAGE_ID = "message_id"

    /**
     * This is the volume at which to play the observable-conversation notification sound,
     * expressed as a fraction of the system notification volume.
     */
    private const val OBSERVABLE_CONVERSATION_NOTIFICATION_VOLUME = 0.25f

    @Volatile
    private var sModernNotifier: dev.bipinnatus.messaging.core.domain.MessagingNotifier? = null
}
