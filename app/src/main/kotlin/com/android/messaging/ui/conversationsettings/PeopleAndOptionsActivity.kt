/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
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
package com.android.messaging.ui.conversationsettings

import android.app.NotificationManager.IMPORTANCE_HIGH
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS
import android.provider.Settings.EXTRA_APP_PACKAGE
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.android.messaging.ui.BugleActionBarActivity
import com.android.messaging.ui.UIIntents
import com.android.messaging.ui.conversation.ConversationActivity
import com.android.messaging.util.Assert
import com.android.messaging.util.NotificationsUtil
import com.android.messaging.util.NotificationsUtil.createNotificationChannelGroup
import dagger.hilt.android.AndroidEntryPoint
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.feature.contactpicker.ContactPickerScreen
import dev.bipinnatus.messaging.feature.contactpicker.ContactPickerViewModel
import dev.bipinnatus.messaging.feature.contactpicker.R
import dev.bipinnatus.messaging.feature.contactpicker.R.string
import dev.bipinnatus.messaging.feature.contactpicker.R.string.add_participants_title
import dev.bipinnatus.messaging.feature.contactpicker.R.string.confirm_participants
import dev.bipinnatus.messaging.feature.contactpicker.RecipientChip
import dev.bipinnatus.messaging.feature.conversation.PeopleAndOptionsScreen
import dev.bipinnatus.messaging.feature.conversation.PeopleAndOptionsViewModel

/**
 * Shows a list of participants in a conversation.
 *
 * **S7a P4 flip + 加参与者流**(原 PeopleAndOptionsAccess KDoc,EntryPoint 随 S14/T14.2
 * 撤除后文档归位本壳):屏数据 = [PeopleAndOptionsScreen](feature/conversation),VM 组合内
 * hiltViewModel(@AndroidEntryPoint 壳,manifest 不动——parentActivityName=
 * ConversationActivity 保留)。"添加更多参与者"行 → **同一 setContent 内就地切换**为加
 * 参与者模式的 [ContactPickerScreen](既有参与者预载 chips,可移除,旧 chips 编辑语义;
 * S2 的 bindNewConversationScreen 同款就地切换先例)→ 确认 = getOrCreateConversation
 * (既有 + 新选,合并集 threadId 不同 → 建新群发会话/幂等返回原 id,
 * GetOrCreateConversationAction.java:95-121)→ 新会话则经 UIIntents 拉起(CLEAR_TOP
 * 重建底层会话页,同 document task),无论新旧关掉本屏。
 *
 * **通知行**:旧 SETTING_NOTIFICATION 分支原样(PeopleAndOptionsFragment.java:126-141)
 * ——建会话通知渠道组/渠道后跳系统应用通知设置;渠道名取参与者显示名(旧
 * getDisplayName(true) 的全名→显示地址回退,firstName 列未入域,以 display 兜底)。
 */
@AndroidEntryPoint
class PeopleAndOptionsActivity : BugleActionBarActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // S7a P4 flip (S1 exemption pattern): the legacy fragment host is replaced by a
        // ComposeView bound to PeopleAndOptionsScreen (feature/conversation); the add-participants
        // flow swaps the ComposeView content in place (see class KDoc). The manifest
        // entry (incl. parentActivityName=ConversationActivity) is untouched.
        val conversationId = intent.getStringExtra(UIIntents.UI_INTENT_EXTRA_CONVERSATION_ID)
        Assert.notNull(conversationId)
        setContent {
            BugleTheme {
                val peopleViewModel =
                    hiltViewModel<PeopleAndOptionsViewModel, PeopleAndOptionsViewModel.Factory>(
                        creationCallback = { factory -> factory.create(conversationId!!) },
                    )
                // 加参与者模式的选人 VM:chips 依赖点按时刻的参与者行状态(回调,非组合期),
                // 且每次点按都要**新**实例(hiltViewModel 同 key 会复用陈旧实例)——以
                // generation 递增的 keyed hiltViewModel 在组合内解析;assisted factory 不可
                // 注入图(Hilt ViewModel 校验禁令),合法形态只有组合内 creator。
                var pickerRequest by remember { mutableStateOf<List<RecipientChip>?>(null) }
                var pickerGeneration by remember { mutableIntStateOf(0) }
                val currentRequest = pickerRequest
                if (currentRequest == null) {
                    PeopleAndOptionsScreen(
                        viewModel = peopleViewModel,
                        onBack = { finish() },
                        onAddParticipants = {
                            if (pickerRequest == null) {
                                // 既有参与者预载 chips(可移除,旧 chips 编辑语义);显示名
                                // 回退链 = 参与者行的同一取数(ParticipantListItemData.java:46-52)。
                                pickerRequest = peopleViewModel.state.value.participants.map { p ->
                                    val name = p.fullName?.takeUnless { it.isEmpty() }
                                        ?: p.displayDestination
                                        ?: p.normalizedDestination
                                    RecipientChip(name, p.normalizedDestination, p.profilePhotoUri)
                                }
                                pickerGeneration++
                            }
                        },
                        onBlockConfirmed = {
                            // 旧 PeopleAndOptionsFragment.java:156-157:block 确认后置结果码
                            // 并关屏(结果码消费面已随旧 UI 休眠,原样保留零漂移)。
                            setResult(ConversationActivity.FINISH_RESULT_CODE)
                            finish()
                        },
                        onOpenNotifications = {
                            val names = peopleViewModel.state.value.participants.map { p ->
                                p.fullName?.takeUnless { it.isEmpty() }
                                    ?: p.displayDestination
                                    ?: p.normalizedDestination
                            }
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                createNotificationChannelGroup(
                                    this,
                                    NotificationsUtil.CONVERSATION_GROUP_NAME,
                                    com.android.messaging.R.string.notification_channel_messages_title,
                                )
                            }
                            NotificationsUtil.createNotificationChannel(
                                this,
                                conversationId!!,
                                names.joinToString(", "),
                                IMPORTANCE_HIGH,
                                NotificationsUtil.CONVERSATION_GROUP_NAME,
                            )
                            startActivity(
                                Intent(ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(EXTRA_APP_PACKAGE, this.packageName),
                            )
                        },
                    )
                } else {
                    val pickerViewModel =
                        hiltViewModel<ContactPickerViewModel, ContactPickerViewModel.Factory>(
                            key = "add-participants-$pickerGeneration",
                            creationCallback = { factory -> factory.create(currentRequest) },
                        )
                    ContactPickerScreen(
                        viewModel = pickerViewModel,
                        onConversationCreated = { newConversationId ->
                            if (newConversationId != conversationId!!) {
                                UIIntents.get().launchConversationActivity(
                                    this, newConversationId, null /* draft */
                                )
                            }
                            finish()
                        },
                        onBack = { pickerRequest = null },
                        title = this.getString(
                            add_participants_title
                        ),
                        confirmText = this.getString(
                            confirm_participants
                        ),
                    )
                }
            }
        }
    }

    // S7a P4 flip: home-as-back handling removed with the ActionBar (Compose TopAppBar's
    // back arrow calls activity.finish(); the old comment's task-stack concern is moot for
    // this shell since nothing rebinds its intent).
}
