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

import android.app.NotificationManager
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.android.messaging.R
import com.android.messaging.ui.conversation.ConversationActivity
import com.android.messaging.util.NotificationsUtil
import dagger.hilt.EntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.domain.ContactRepository
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.feature.conversation.PeopleAndOptionsScreen
import dev.bipinnatus.messaging.feature.conversation.PeopleAndOptionsViewModel
import dev.bipinnatus.messaging.feature.contactpicker.ContactPickerScreen
import dev.bipinnatus.messaging.feature.contactpicker.ContactPickerViewModel
import dev.bipinnatus.messaging.feature.contactpicker.RecipientChip

/**
 * S7a P4 People & Options 整屏翻转桥(ConversationAccess 同款接缝纪律):legacy
 * [PeopleAndOptionsActivity](壳,manifest 不动——parentActivityName=
 * ConversationActivity 保留)经 EntryPoint 取仓库,组装 [PeopleAndOptionsViewModel],
 * 把 [PeopleAndOptionsScreen] 装进 ComposeView。
 *
 * **加参与者流**(s2-contactpicker 挂账的 PICK_MORE/MAX 模式补齐):屏内"添加更多
 * 参与者"行 → **同一 ComposeView 就地重设内容**为加参与者模式的 [ContactPickerScreen]
 * (既有参与者预载 chips,S2 的 bindNewConversationScreen 同款就地切换先例;VM 在回调
 * 中构造,避开 K2 嵌套 lambda 限制)→ 确认 = getOrCreateConversation(既有 + 新选,
 * 合并集 threadId 不同 → 建新群发会话/幂等返回原 id,GetOrCreateConversationAction
 * .java:95-121)→ 新会话则经 UIIntents 拉起(CLEAR_TOP 重建底层会话页,同 document
 * task),无论新旧关掉本屏。
 *
 * **通知行**:旧 SETTING_NOTIFICATION 分支原样(PeopleAndOptionsFragment.java:126-141)
 * ——建会话通知渠道组/渠道后跳系统应用通知设置;渠道名取参与者显示名(旧
 * getDisplayName(true) 的全名→显示地址回退,firstName 列未入域,以 display 兜底)。
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface PeopleAndOptionsAccessEntryPoint {
    fun conversationRepository(): ConversationRepository
    fun contactRepository(): ContactRepository
}

/**
 * Java 侧翻转桥(仅 [PeopleAndOptionsActivity].onCreate 一处调用,src/ 豁免申报)。
 * @param conversationId 旧 UI_INTENT_EXTRA_CONVERSATION_ID extra(PeopleAndOptionsActivity
 *                       原样读取后传入)。
 */
fun ComposeView.bindPeopleAndOptionsScreen(activity: ComponentActivity, conversationId: String) {
    val entryPoint = EntryPointAccessors.fromApplication(
        activity.applicationContext, PeopleAndOptionsAccessEntryPoint::class.java,
    )
    val conversationRepository = entryPoint.conversationRepository()
    val contactRepository = entryPoint.contactRepository()
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    // VM 在组合外构造一次(K2 IR 嵌套 lambda 限制,见 ConversationAccess KDoc)。
    val peopleViewModel = PeopleAndOptionsViewModel.factory(conversationRepository, conversationId)
        .create(PeopleAndOptionsViewModel::class.java)
    setContent {
        BugleTheme {
            // 加参与者模式的选人 VM:点"添加更多参与者"时构造(回调中,非组合内)。
            var pickerViewModel by remember { mutableStateOf<ContactPickerViewModel?>(null) }
            val currentPicker = pickerViewModel
            if (currentPicker == null) {
                PeopleAndOptionsScreen(
                    viewModel = peopleViewModel,
                    onBack = { activity.finish() },
                    onAddParticipants = {
                        if (pickerViewModel == null) {
                            // 既有参与者预载 chips(可移除,旧 chips 编辑语义);显示名
                            // 回退链 = 参与者行的同一取数(ParticipantListItemData.java:46-52)。
                            val chips = peopleViewModel.state.value.participants.map { p ->
                                val name = p.fullName?.takeUnless { it.isEmpty() }
                                    ?: p.displayDestination
                                    ?: p.normalizedDestination
                                RecipientChip(name, p.normalizedDestination, p.profilePhotoUri)
                            }
                            pickerViewModel = ContactPickerViewModel.factory(
                                contactRepository, conversationRepository, chips,
                            ).create(ContactPickerViewModel::class.java)
                        }
                    },
                    onBlockConfirmed = {
                        // 旧 PeopleAndOptionsFragment.java:156-157:block 确认后置结果码
                        // 并关屏(结果码消费面已随旧 UI 休眠,原样保留零漂移)。
                        activity.setResult(ConversationActivity.FINISH_RESULT_CODE)
                        activity.finish()
                    },
                    onOpenNotifications = {
                        val names = peopleViewModel.state.value.participants.map { p ->
                            p.fullName?.takeUnless { it.isEmpty() }
                                ?: p.displayDestination
                                ?: p.normalizedDestination
                        }
                        NotificationsUtil.createNotificationChannelGroup(
                            activity,
                            NotificationsUtil.CONVERSATION_GROUP_NAME,
                            R.string.notification_channel_messages_title,
                        )
                        NotificationsUtil.createNotificationChannel(
                            activity,
                            conversationId,
                            names.joinToString(", "),
                            NotificationManager.IMPORTANCE_HIGH,
                            NotificationsUtil.CONVERSATION_GROUP_NAME,
                        )
                        activity.startActivity(
                            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName),
                        )
                    },
                )
            } else {
                ContactPickerScreen(
                    viewModel = currentPicker,
                    onConversationCreated = { newConversationId ->
                        if (newConversationId != conversationId) {
                            UIIntents.get().launchConversationActivity(
                                activity, newConversationId, null /* draft */)
                        }
                        activity.finish()
                    },
                    onBack = { pickerViewModel = null },
                    title = activity.getString(
                        dev.bipinnatus.messaging.feature.contactpicker.R.string
                            .add_participants_title),
                    confirmText = activity.getString(
                        dev.bipinnatus.messaging.feature.contactpicker.R.string
                            .confirm_participants),
                )
            }
        }
    }
}
