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

import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.viewmodel.compose.viewModel
import com.android.messaging.ui.conversation.ConversationActivity
import dagger.hilt.EntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.MessageRepository
import dev.bipinnatus.messaging.feature.conversation.ConversationScreen
import dev.bipinnatus.messaging.feature.contactpicker.ContactPickerScreen
import dev.bipinnatus.messaging.feature.contactpicker.ContactPickerViewModel
import dev.bipinnatus.messaging.feature.conversation.ConversationViewModel

/**
 * U2(phase-5)会话页翻转桥:legacy [ConversationActivity](无 @AndroidEntryPoint)通过
 * EntryPoint 取仓库,组装 [ConversationViewModel],把 [ConversationScreen] 装进
 * ComposeView。QueueEngineAccess 同款接缝纪律(testOverride 不需要——会话页测试走
 * feature 模块的直接构造)。
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface ConversationAccessEntryPoint {
    fun conversationRepository(): ConversationRepository
    fun messageRepository(): MessageRepository
    fun contactRepository(): dev.bipinnatus.messaging.core.domain.ContactRepository
}

/** Java 侧翻转桥(仅 [ConversationActivity] 的 onCreate 一处调用,src/ 豁免申报)。 */
fun ComposeView.bindConversationScreen(activity: ComponentActivity, conversationId: String) {
    val entryPoint = EntryPointAccessors.fromApplication(
        activity.applicationContext, ConversationAccessEntryPoint::class.java)
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    // VM 在组合外构造一次:Kotlin 2.1.21 的 K2 IR 在"嵌套 composable lambda 内
    // viewModel(factory=...)"上会触发生成器内部错误(实测);配置变更重建 VM 可接受
    // ——草稿由屏幕的 ON_PAUSE 持久化兜底,重进自动加载。
    val factory = ConversationViewModel.factory(
        entryPoint.conversationRepository(),
        entryPoint.messageRepository(),
        conversationId,
    )
    val viewModel = factory.create(ConversationViewModel::class.java)
    setContent {
        BugleTheme {
            ConversationScreen(
                viewModel = viewModel,
                onBack = { activity.finish() },
                onOpenAttachment = { uri, contentType ->
                    openAttachment(activity, uri, contentType)
                },
                // S7a P4:People & options 入口(旧 ConversationFragment.java:766-769 的
                // action_people_and_options → launchPeopleAndOptionsActivity 原样)。
                onOpenPeopleAndOptions = {
                    UIIntents.get().launchPeopleAndOptionsActivity(activity, conversationId)
                },
                // S7a.5 P-A:打电话/添加联系人(旧 ConversationFragment.java:770-794/804-810
                // 的意图分支)。打电话用 ACTION_DIAL(票据裁决;不直接呼出故无紧急号拦截),
                // 加联系人 = ACTION_INSERT_OR_EDIT + Insert.PHONE/EMAIL(号码 =
                // sendDestination,归一化目的地按邮件判定选键,UIIntentsImpl.java:189-196 同形)。
                onDial = { destination ->
                    activity.startActivity(
                        android.content.Intent(
                            android.content.Intent.ACTION_DIAL,
                            android.net.Uri.parse("tel:" + destination),
                        ),
                    )
                },
                onAddContact = { destination ->
                    val insertIntent = android.content.Intent(
                        android.content.Intent.ACTION_INSERT_OR_EDIT,
                    ).apply {
                        type = android.provider.ContactsContract.Contacts.CONTENT_ITEM_TYPE
                        putExtra(
                            if (destination.contains('@')) {
                                android.provider.ContactsContract.Intents.Insert.EMAIL
                            } else {
                                android.provider.ContactsContract.Intents.Insert.PHONE
                            },
                            destination,
                        )
                    }
                    activity.startActivity(insertIntent)
                },
                // S7a.5 P-B:转发(旧 forward_message_menu 分支,ConversationFragment
                // .java:352-359):屏幕回调带现代 Message,桥内按旧
                // createForwardedMessage(ConversationData.java:668-695)组装草稿形态的
                // MessageData(文本部件 + 附件转 PendingAttachmentData,取目标会话时
                // 落 scratch;主题列本侧未建,"Fwd:" 前缀暂缺——票据偏差),再走
                // launchForwardMessageActivity(ForwardMessageActivity 承载转发选人屏)。
                onForwardMessage = { message ->
                    val draft = com.android.messaging.datamodel.data.MessageData()
                    message.text?.takeIf { it.isNotEmpty() }?.let { text ->
                        draft.addPart(
                            com.android.messaging.datamodel.data.MessagePartData
                                .createTextMessagePart(text),
                        )
                    }
                    message.attachments.forEach { attachment ->
                        draft.addPart(
                            com.android.messaging.datamodel.data.PendingAttachmentData
                                .createPendingAttachmentData(
                                    attachment.contentType,
                                    android.net.Uri.parse(attachment.uri),
                                ),
                        )
                    }
                    UIIntents.get().launchForwardMessageActivity(activity, draft)
                },
            )
        }
    }
}

/**
 * S2/U3 新建会话选人屏翻转桥:legacy [ConversationActivity] 空会话分支(新会话)经此
 * 装载 [ContactPickerScreen]。会话建好后**就地重设内容**为 [ConversationScreen](同一
 * ComposeView,保持 document-task 语义,不新开 task);会话 VM 在回调(非组合)中构造,
 * 避开 K2 嵌套 lambda 限制(同 bindConversationScreen)。
 */
fun ComposeView.bindNewConversationScreen(activity: ComponentActivity) {
    val entryPoint = EntryPointAccessors.fromApplication(
        activity.applicationContext, ConversationAccessEntryPoint::class.java)
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    val contactRepository = entryPoint.contactRepository()
    val conversationRepository = entryPoint.conversationRepository()
    val messageRepository = entryPoint.messageRepository()
    val pickerViewModel = ContactPickerViewModel.factory(contactRepository, conversationRepository)
        .create(ContactPickerViewModel::class.java)
    setContent {
        BugleTheme {
            ContactPickerScreen(
                viewModel = pickerViewModel,
                onConversationCreated = { conversationId ->
                    val conversationViewModel = ConversationViewModel.factory(
                        conversationRepository, messageRepository, conversationId,
                    ).create(ConversationViewModel::class.java)
                    setContent {
                        BugleTheme {
                            ConversationScreen(
                                viewModel = conversationViewModel,
                                onBack = { activity.finish() },
                                onOpenAttachment = { uri, contentType ->
                                    openAttachment(activity, uri, contentType)
                                },
                                // S7a P4:同 bindConversationScreen(就地重设后入口不丢)。
                                onOpenPeopleAndOptions = {
                                    UIIntents.get().launchPeopleAndOptionsActivity(
                                        activity, conversationId)
                                },
                                // S7a.5 P-A:同 bindConversationScreen 的意图桥。
                                onDial = { destination ->
                                    activity.startActivity(
                                        android.content.Intent(
                                            android.content.Intent.ACTION_DIAL,
                                            android.net.Uri.parse("tel:" + destination),
                                        ),
                                    )
                                },
                                onAddContact = { destination ->
                                    val insertIntent = android.content.Intent(
                                        android.content.Intent.ACTION_INSERT_OR_EDIT,
                                    ).apply {
                                        type = android.provider.ContactsContract.Contacts
                                            .CONTENT_ITEM_TYPE
                                        putExtra(
                                            if (destination.contains('@')) {
                                                android.provider.ContactsContract.Intents
                                                    .Insert.EMAIL
                                            } else {
                                                android.provider.ContactsContract.Intents
                                                    .Insert.PHONE
                                            },
                                            destination,
                                        )
                                    }
                                    activity.startActivity(insertIntent)
                                },
                                // S7a.5 P-B:转发,同 bindConversationScreen 的桥。
                                onForwardMessage = { message ->
                                    val draft = com.android.messaging.datamodel.data.MessageData()
                                    message.text?.takeIf { it.isNotEmpty() }?.let { text ->
                                        draft.addPart(
                                            com.android.messaging.datamodel.data.MessagePartData
                                                .createTextMessagePart(text),
                                        )
                                    }
                                    message.attachments.forEach { attachment ->
                                        draft.addPart(
                                            com.android.messaging.datamodel.data
                                                .PendingAttachmentData
                                                .createPendingAttachmentData(
                                                    attachment.contentType,
                                                    android.net.Uri.parse(attachment.uri),
                                                ),
                                        )
                                    }
                                    UIIntents.get().launchForwardMessageActivity(activity, draft)
                                },
                            )
                        }
                    }
                },
                onBack = { activity.finish() },
            )
        }
    }
}
