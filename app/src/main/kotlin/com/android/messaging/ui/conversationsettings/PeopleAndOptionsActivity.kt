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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.android.messaging.ui.BugleActionBarActivity
import com.android.messaging.ui.PeopleAndOptionsAccessEntryPoint
import com.android.messaging.ui.UIIntents
import com.android.messaging.ui.conversation.ConversationActivity
import com.android.messaging.util.Assert
import com.android.messaging.util.NotificationsUtil
import com.android.messaging.util.NotificationsUtil.createNotificationChannelGroup
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.EntryPointAccessors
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
 */
@AndroidEntryPoint
class PeopleAndOptionsActivity : BugleActionBarActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // S7a P4 flip (S1 exemption pattern): the legacy fragment host is replaced by a
        // ComposeView bound to PeopleAndOptionsScreen (feature/conversation); the add-participants
        // flow swaps the ComposeView content in place (see PeopleAndOptionsAccess). The manifest
        // entry (incl. parentActivityName=ConversationActivity) is untouched.
        val conversationId = intent.getStringExtra(UIIntents.UI_INTENT_EXTRA_CONVERSATION_ID)
        Assert.notNull(conversationId)
        val entryPoint = EntryPointAccessors.fromApplication(
            this.applicationContext, PeopleAndOptionsAccessEntryPoint::class.java,
        )
        val conversationRepository = entryPoint.conversationRepository()
        val contactRepository = entryPoint.contactRepository()
        // VM 在组合外构造一次(K2 IR 嵌套 lambda 限制,见 ConversationAccess KDoc)。
        val peopleViewModel = PeopleAndOptionsViewModel.factory(conversationRepository, conversationId!!)
            .create(PeopleAndOptionsViewModel::class.java)
        setContent {
            BugleTheme {
                // 加参与者模式的选人 VM:点"添加更多参与者"时构造(回调中,非组合内)。
                var pickerViewModel by remember<MutableState<ContactPickerViewModel?>> { mutableStateOf(null) }
                val currentPicker = pickerViewModel
                if (currentPicker == null) {
                    PeopleAndOptionsScreen(
                        viewModel = peopleViewModel,
                        onBack = { finish() },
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
                    ContactPickerScreen(
                        viewModel = currentPicker,
                        onConversationCreated = { newConversationId ->
                            if (newConversationId != conversationId!!) {
                                UIIntents.get().launchConversationActivity(
                                    this, newConversationId, null /* draft */
                                )
                            }
                            finish()
                        },
                        onBack = { pickerViewModel = null },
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
