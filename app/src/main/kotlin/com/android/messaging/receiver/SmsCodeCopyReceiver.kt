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
package com.android.messaging.receiver

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.android.messaging.datamodel.MessagingNotifierImpl

/**
 * 通知「复制验证码」动作的载体(u9 T3):PendingIntent broadcast → 剪贴板写码 +
 * 取消发出该动作的通知(码已取,通知使命完成)。
 *
 * 剪贴板边界(Android 10+):后台限制的是**读**(焦点窗校验),**写**不受限——
 * receiver 由用户点击通知动作触发,写路径合法(票面 §3.5)。
 *
 * 非 exported:仅本应用通知动作可达;[IntentCompat 形态]——显式组件 + action 串,
 * extras 携 [EXTRA_CODE]/[EXTRA_CONVERSATION_ID](构造见
 * [MessagingNotifierImpl.postConversationNotification])。
 */
class SmsCodeCopyReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val code = intent.getStringExtra(EXTRA_CODE) ?: return
        val conversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID)
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(LABEL_SMS_CODE, code))
        // 取消本通知(id = 通知面的 convIdFor 同换算;会话 id 非数字时零值哨兵,
        // 取消是尽力而为——码已在剪贴板,取消失败不回滚)。
        NotificationManagerCompat.from(context).cancel(
            MessagingNotifierImpl.MESSAGES_TAG,
            conversationId?.toIntOrNull() ?: 0,
        )
    }

    companion object {
        /** 动作串(包内私有协议;manifest 非 exported,外部不可达)。 */
        const val ACTION_COPY_SMS_CODE = "com.android.messaging.action.COPY_SMS_CODE"

        /** 验证码正文(extra)。 */
        const val EXTRA_CODE = "code"

        /** 会话 id(extra;通知取消定位)。 */
        const val EXTRA_CONVERSATION_ID = "conversation_id"

        /** 剪贴板 ClipData 标签(纯观测面,不承载语义)。 */
        private const val LABEL_SMS_CODE = "sms_code"
    }
}
