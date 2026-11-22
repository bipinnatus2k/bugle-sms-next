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
package com.android.messaging.ui

import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.ComponentActivity
import androidx.core.net.toUri
import dev.bipinnatus.messaging.core.domain.Message

/**
 * 会话屏的意图桥(S14/T14.3 拆散,原 ConversationAccess.kt 尾部的三个私有助手按 Q9
 * 裁定独立成文件;消费方 = ConversationScreenBindings 的两个绑定点)。
 */

/**
 * S7a.5 P-A:打电话意图(旧 ConversationFragment.java:770-794 的意图分支;票据
 * 裁决用 ACTION_DIAL,不直接呼出故无紧急号拦截)。
 */
internal fun startDial(activity: ComponentActivity, destination: String) {
    activity.startActivity(
        Intent(
            Intent.ACTION_DIAL,
            ("tel:$destination").toUri(),
        ),
    )
}

/**
 * S7a.5 P-A:添加联系人意图(旧 action_add_contact :804-810 →
 * UIIntentsImpl.launchAddContactActivity :189-196 同形):ACTION_INSERT_OR_EDIT +
 * Contacts.CONTENT_ITEM_TYPE + Insert.PHONE/EMAIL(按邮件形态选键)。旧加联系人前的
 * AddContactsConfirmationDialog 确认层未迁(票据偏差)。
 */
internal fun startAddContact(activity: ComponentActivity, destination: String) {
    val insertIntent = Intent(
        Intent.ACTION_INSERT_OR_EDIT,
    ).apply {
        type = ContactsContract.Contacts.CONTENT_ITEM_TYPE
        putExtra(
            if (destination.contains('@')) {
                ContactsContract.Intents.Insert.EMAIL
            } else {
                ContactsContract.Intents.Insert.PHONE
            },
            destination,
        )
    }
    activity.startActivity(insertIntent)
}

/**
 * S7a.5 P-B:转发(旧 forward_message_menu 分支,ConversationFragment.java:352-359):
 * 桥内按旧 createForwardedMessage(ConversationData.java:668-695)组装草稿形态的
 * DraftMessage(文本 + 附件对;主题列本侧未建,"Fwd:" 前缀暂缺——票据偏差),再走
 * launchForwardMessageActivity(ForwardMessageActivity 承载转发选人屏)。
 *
 * u8:批量化——接受任意选中集([Message] 列表,调用方按时间正序交入),经
 * [mergedForwardDraft] 合并为**一份**转发草稿(浮层单条转发 = 单元素列表,同一入口)。
 */
internal fun startForward(activity: ComponentActivity, messages: List<Message>) {
    UIIntents.get().launchForwardMessageActivity(activity, mergedForwardDraft(messages))
}

/**
 * u8:转发草稿合并(旧 createForwardedMessage 的现代等价,单条/批量共用):文本 =
 * 各条非空文本按传入序换行拼接(空集归一 null,同 createSharedMessage 的
 * !TextUtils.isEmpty 门——单条语义与旧 startForward 逐字节一致);附件 = 各条附件对
 * flatMap(同序)。
 */
internal fun mergedForwardDraft(messages: List<Message>): DraftMessage = DraftMessage(
    text = messages
        .mapNotNull { message -> message.text?.takeIf { it.isNotEmpty() } }
        .joinToString("\n")
        .takeIf { it.isNotEmpty() },
    attachments = messages.flatMap { message ->
        message.attachments.map { attachment ->
            DraftAttachment(
                contentType = attachment.contentType,
                uri = attachment.uri.toUri(),
            )
        }
    },
)
