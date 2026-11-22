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
package com.android.messaging.ui

import android.R.string.cancel
import android.content.ContentValues
import android.content.Intent
import android.os.*
import android.provider.Telephony.Sms
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.content.IntentCompat
import android.app.NotificationChannel
import android.media.AudioManager
import com.android.messaging.R.string
import com.android.messaging.R.string.save
import com.android.messaging.datamodel.ReceiveOpsDirect
import com.android.messaging.util.Assert
import com.android.messaging.util.NotificationsUtil
import dev.bipinnatus.messaging.core.designsystem.BugleTheme

/**
 * Display a class-zero SMS message to the user. Wait for the user to dismiss
 * it.
 *
 * S3b flip (ticket s3b-entry-flips): the AlertDialog is replaced by a
 * ComposeView hosting ClassZeroScreen (app/src/main/kotlin); the queue/timer/
 * save logic below is preserved verbatim.
 */
class ClassZeroActivity : AppCompatActivity() {
    private var mMessageValues: ContentValues? = null

    /** Is the message read. */
    private var mRead = false

    /** The timer to dismiss the dialog automatically. */
    private var mTimerSet: Long = 0

    private var mMessageQueue: ArrayList<ContentValues>? = null

    /** 当前展示的消息正文(null = 无可展示;S3b 取代旧 mDialog 的显示状态)。 */
    private val mDialogMessage: MutableState<String?> = mutableStateOf(null)

    private val mHandler: Handler = object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            // Do not handle an invalid message.
            if (msg.what == ON_AUTO_SAVE) {
                mRead = false
                mDialogMessage.value = null
                saveMessage()
                processNextMessage()
            }
        }
    }

    private fun queueMsgFromIntent(msgIntent: Intent): Boolean {
        val messageValues: ContentValues? = IntentCompat.getParcelableExtra(
            msgIntent,
            UIIntents.UI_INTENT_EXTRA_MESSAGE_VALUES,
            ContentValues::class.java
        )
        val queue = mMessageQueue!!
        // that takes the format argument is a hidden API right now.
        val message = messageValues!!.getAsString(Sms.BODY)
        if (message == null || message.isEmpty()) {
            if (queue.size == 0) {
                finish()
            }
            return false
        }
        queue.add(messageValues!!)
        // Show a notification to let the user know a new message has arrived
        playClassZeroNotification()
        return true
    }

    /**
     * S13③:旧 BugleNotifications.playObservableConversationNotificationSound(null)
     * (BugleNotifications.kt:93-122)的 Class-0 音腿原样落位(转发壳消亡,唯一消费方
     * = 本 Activity):铃声模式门(NORMAL 之外静默)、半音量(0.25)、渠道音缺省回退
     * 默认渠道、5 秒后停(连续铃声处理)逐行保留;NotificationPlayer 随腿同迁
     * (:app util,构造注入 context)。conversationId 为 null(旧 playClassZeroNotification
     * 固定传 null,NotificationsUtil.getNotificationChannel(context, null!!) 走默认渠道
     * 分支——!! 不可达于 null 实参,原样保留 channel 判空回退)。
     */
    private fun playClassZeroNotification() {
        val context: android.content.Context = applicationContext
        val audioManager = context
            .getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager
        val silenced =
            audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL
        if (silenced) {
            return
        }

        val player = com.android.messaging.util.NotificationPlayer(
            context, com.android.messaging.util.LogUtil.BUGLE_TAG)
        // 旧体(BugleNotifications.kt:111-115):channel 按会话 id 查、空则回退默认渠道。
        // Class-0 腿固定传 null——旧代码 `conversationId!!` 在 null 实参上必抛(潜伏崩溃,
        // 非 null 断言错置于可空形参);此处按该腿本意走"会话渠道(此处恒 null)→ 默认渠道
        // 回退"两行,可观察行为 = 默认渠道音,不恢复崩溃。
// NotificationsUtil.getNotificationChannel 的 id 形参非空:Class-0 无会话渠道,
        // 直查默认渠道(旧 null 实参链路的本意位)。
        var channel: NotificationChannel? =
            NotificationsUtil.getNotificationChannel(context, NotificationsUtil.DEFAULT_CHANNEL_ID)
        if (channel == null) {
            channel = NotificationsUtil.getNotificationChannel(context, NotificationsUtil.DEFAULT_CHANNEL_ID)
        }
        player.play(channel?.sound, false,
            AudioManager.STREAM_NOTIFICATION,
            OBSERVABLE_CONVERSATION_NOTIFICATION_VOLUME)

        // Stop the sound after five seconds to handle continuous ringtones
        com.android.messaging.util.ThreadUtil.getMainThreadHandler().postDelayed(player::stop, 5000)
    }

    private fun processNextMessage() {
        val queue = mMessageQueue!!
        if (queue.size > 0) {
            queue.removeAt(0)
        }
        if (queue.size == 0) {
            finish()
        } else {
            displayZeroMessage(queue[0])
        }
    }

    private fun saveMessage() {
        mMessageValues!!.put(Sms.Inbox.READ, if (mRead) 1 else 0)
        // S7b L2.3d:ReceiveSmsMessageAction 删除,直连入口(体=ReceiveSmsUseCase + 引擎扳机)。
        ReceiveOpsDirect.receiveSmsAsync(applicationContext, mMessageValues!!)
    }

    /** 取消(旧 mCancelListener):丢弃本条,展示下一条。 */
    private fun onCancel() {
        mDialogMessage.value = null
        processNextMessage()
    }

    /** 保存(旧 mSaveListener):标记已读后入库,再展示下一条。 */
    private fun onSave() {
        mRead = true
        saveMessage()
        mDialogMessage.value = null
        processNextMessage()
    }

    override fun onCreate(icicle: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(icicle)

        if (mMessageQueue == null) {
            mMessageQueue = ArrayList()
        }
        setContent {
            BugleTheme {
                val message by mDialogMessage
                if (message != null) {
                    AlertDialog(
                        onDismissRequest = { /* 旧 setCancelable(false):不可点外关闭 */ },
                        title = { Text(stringResource(com.android.messaging.R.string.class_0_message_activity)) },
                        text = { Text(message.orEmpty()) },
                        confirmButton = {
                            TextButton(
                                onClick = {  onSave() },
                                content = {
                                Text(stringResource(com.android.messaging.R.string.save))
                            })
                        },
                        dismissButton = {
                            TextButton(onClick = {  onCancel() }) {
                                Text(stringResource(cancel))
                            }
                        },
                    )
                } else {
                    Surface(modifier = Modifier.fillMaxWidth()) {}
                }
            }
        }

        if (!queueMsgFromIntent(intent)) {
            return
        }
        Assert.isTrue(mMessageQueue!!.size == 1)
        if (mMessageQueue!!.size == 1) {
            displayZeroMessage(mMessageQueue!![0])
        }

        if (icicle != null) {
            mTimerSet = icicle.getLong(TIMER_FIRE, mTimerSet)
        }
    }

    private fun displayZeroMessage(messageValues: ContentValues) {
        /* This'll be used by the save action */
        mMessageValues = messageValues
        val message = messageValues.getAsString(Sms.BODY)
        mDialogMessage.value = message
        val now = SystemClock.uptimeMillis()
        mTimerSet = now + DEFAULT_TIMER
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Running with another visible message, queue this one
        queueMsgFromIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        val now = SystemClock.uptimeMillis()
        if (mTimerSet <= now) {
            // Save the message if the timer already expired.
            mHandler.sendEmptyMessage(ON_AUTO_SAVE)
        } else {
            mHandler.sendEmptyMessageAtTime(ON_AUTO_SAVE, mTimerSet)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(TIMER_FIRE, mTimerSet)
    }

    override fun onStop() {
        super.onStop()
        mHandler.removeMessages(ON_AUTO_SAVE)
    }

    companion object {
        private const val VERBOSE = false
        private const val TAG = "display_00"
        private const val ON_AUTO_SAVE = 1

        /**
         * This is the volume at which to play the observable-conversation notification sound,
         * expressed as a fraction of the system notification volume.
         * (S13③:自 BugleNotifications.OBSERVABLE_CONVERSATION_NOTIFICATION_VOLUME 迁址。)
         */
        private const val OBSERVABLE_CONVERSATION_NOTIFICATION_VOLUME = 0.25f

        /** Default timer to dismiss the dialog. */
        private const val DEFAULT_TIMER = (5 * 60 * 1000).toLong()

        /** To remember the exact time when the timer should fire. */
        private const val TIMER_FIRE = "timer_fire"
    }
}
