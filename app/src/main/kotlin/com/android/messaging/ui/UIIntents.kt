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
package com.android.messaging.ui

import android.app.Activity
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Point
import android.net.Uri
import android.os.Bundle

import com.android.messaging.Factory
import com.android.messaging.datamodel.data.MessageData
import com.android.messaging.util.ConversationIdSet

/**
 * A central repository of Intents used to start activities.
 *
 * S7b L3a:Java -> Kotlin 逐行搬移。保留抽象类形态(Factory/FactoryImpl/TestFactory 的
 * getUIIntents 缝在本批后仍为 Java,且 UIIntentsImpl 是唯一生产实现——非 object):
 * 常量以 companion const val 落位(Java 消费方 UIIntents.UI_INTENT_EXTRA_* / 
 * UIIntents.ACTION_RESET_NOTIFICATIONS 语法不变),get() 以 @JvmStatic 落位。
 */
abstract class UIIntents {
    /**
     * Launch the permission check activity
     */
    abstract fun launchPermissionCheckActivity(context: Context)

    abstract fun launchConversationListActivity(context: Context)

    /**
     * Launch an activity to show a conversation. This method by default provides no additional
     * activity options.
     */
    open fun launchConversationActivity(
        context: Context,
        conversationId: String?,
        draft: MessageData?,
    ) {
        launchConversationActivity(context, conversationId, draft, null,
            false /* withCustomTransition */)
    }

    /**
     * Launch an activity to show a conversation.
     */
    abstract fun launchConversationActivity(
        context: Context,
        conversationId: String?,
        draft: MessageData?,
        activityOptions: Bundle?,
        withCustomTransition: Boolean,
    )

    /**
     * Launch an activity to show a conversation, scrolled to a specific message.
     *
     * U7-b(2026-11-09,搜索跳转锚):独立的重载而非给 5 参签名加可空参——
     * 意图库签名家族不动(全部既有调用点/重写零改),锚面只在搜索落点出现;
     * [focusMessageId] 无法解析时由会话页自行回退(普通打开,无锚)。
     */
    abstract fun launchConversationActivityFocusMessage(
        context: Context,
        conversationId: String,
        focusMessageId: String,
    )

    /**
     * Launch an activity to show conversation with conversation list in back stack.
     *
     * S7b L3a:[conversationId]/[smsBody] 标注为可空——旧 Java 形状本就两者皆可传 null
     * (LaunchConversationActivity:无收件人分支传 null conversationId;sms_body/EXTRA_TEXT
     * 提取链可为 null),Kotlin 实现的非空参数会在边界抛 NPE(实现体下游
     * getConversationActivityIntent 本就接受 null conversationId;null smsBody =
     * 无草稿 extra,与 "" 同分支,零行为差异)。
     */
    abstract fun launchConversationActivityWithParentStack(
        context: Context,
        conversationId: String?,
        smsBody: String?,
    )

    /**
     * Launch an activity to show a conversation as a new task.
     */
    abstract fun launchConversationActivityNewTask(context: Context, conversationId: String)

    /**
     * Launch an activity to start a new conversation
     */
    abstract fun launchCreateNewConversationActivity(context: Context, draft: MessageData?)

    /**
     * Launch an activity to change settings.
     */
    abstract fun launchSettingsActivity(context: Context)

    /**
     * Launch an activity to add a contact with a given destination.
     */
    abstract fun launchAddContactActivity(context: Context, destination: String)

    /**
     * Launch an activity to show people & options for a given conversation.
     */
    abstract fun launchPeopleAndOptionsActivity(context: Activity, conversationId: String)

    /**
     * Launch an external activity to handle a phone call
     * @param phoneNumber the phone number to call
     * @param clickPosition is the location tapped to start this launch for transition use
     */
    abstract fun launchPhoneCallActivity(
        context: Context,
        phoneNumber: String,
        clickPosition: Point?,
    )

    // S7a P2: launchArchivedConversationsActivity removed — the archived list is now a Nav3
    // destination pushed inside ConversationListActivity's AppNavHost (ADR-0004 in-app
    // browsing flows; no external launch need, the old activity had no intent-filter).

    /**
     * Launch an activity to show blocked participants.
     */
    abstract fun launchBlockedParticipantsActivity(context: Context)

    /**
     * Launch an activity to show a class zero message
     */
    abstract fun launchClassZeroActivity(context: Context, messageValues: ContentValues)

    /**
     * Launch an activity to let the user forward a message
     */
    abstract fun launchForwardMessageActivity(context: Context, message: MessageData)

    /**
     * Launch an activity to show details for a VCard
     */
    abstract fun launchVCardDetailActivity(context: Context, vcardUri: Uri)

    /**
     * Launch an external activity that handles the intent to add VCard to contacts
     */
    abstract fun launchSaveVCardToContactsActivity(context: Context, vcardUri: Uri)

    /**
     * Launch full screen video viewer.
     */
    abstract fun launchFullScreenVideoViewer(context: Context, videoUri: Uri)

    /**
     * Launch full screen photo viewer.
     * (S7b L2.2:vendor PhotoViewIntentBuilder/photosUri 面随 MessagingContentProvider 删除;
     * 新栈宿主 BuglePhotoViewActivity 只消费单张 uri extra。)
     */
    abstract fun launchFullScreenPhotoViewer(activity: Activity, initialPhoto: Uri)

    /**
     * Launch an activity to show general app settings
     * @param topLevel indicates whether the app settings is launched as the top-level settings
     *        activity (instead of SettingsActivity which shows a collapsed view of the app
     *        settings + one settings item per subscription). This is true when there's only one
     *        active SIM in the system so we can show this activity directly.
     */
    abstract fun launchApplicationSettingsActivity(context: Context, topLevel: Boolean)

    /**
     * Launch an activity to show per-subscription settings
     */
    abstract fun launchPerSubscriptionSettingsActivity(
        context: Context,
        subId: Int,
        settingTitle: String?,
    )

    /**
     * Get a ACTION_VIEW intent
     * @param url display the data in the url to users
     */
    abstract fun getViewUrlIntent(url: String): Intent

    /**
     * Get an intent to launch the dialog for changing the default SMS App.
     */
    abstract fun getChangeDefaultSmsAppIntent(activity: Activity): Intent

    /**
     * Broadcast conversation self id change so it may be reflected in the message compose UI.
     */
    abstract fun broadcastConversationSelfIdChange(
        context: Context,
        conversationId: String?,
        conversationSelfId: String?,
    )

    /**
     * Get a PendingIntent for starting conversation list from notifications.
     */
    abstract fun getPendingIntentForConversationListActivity(context: Context): PendingIntent

    /**
     * Get a PendingIntent for showing a conversation from notifications.
     */
    abstract fun getPendingIntentForConversationActivity(
        context: Context,
        conversationId: String?,
        draft: MessageData?,
    ): PendingIntent

    /**
     * Get a PendingIntent for sending a message to a conversation, without opening the Bugle UI.
     *
     *
     * This is intended to be used by the Android Wear companion app when sending transcribed
     * voice replies.
     */
    abstract fun getPendingIntentForSendingMessageToConversation(
        context: Context,
        conversationId: String,
        selfId: String?,
        requiresMms: Boolean,
        requestCode: Int,
    ): PendingIntent

    /**
     * Get a PendingIntent for clearing notifications.
     *
     *
     * This is intended to be used by notifications.
     */
    abstract fun getPendingIntentForClearingNotifications(
        context: Context,
        updateTargets: Int,
        conversationIdSet: ConversationIdSet?,
        requestCode: Int,
    ): PendingIntent

    /**
     * Get a PendingIntent for showing a new message to a secondary user.
     */
    abstract fun getPendingIntentForSecondaryUserNewMessageNotification(
        context: Context,
    ): PendingIntent

    /**
     * Get an intent for showing advanced settings.
     */
    abstract fun getAdvancedSettingsIntent(context: Context): Intent

    /**
     * Get an intent for the LaunchConversationActivity.
     */
    abstract fun getLaunchConversationActivityIntent(context: Context): Intent

    /**
     * Tell MediaScanner to re-scan the specified volume.
     */
    abstract fun kickMediaScanner(context: Context, volume: String)

    /**
     * Launch to browser for a url.
     */
    abstract fun launchBrowserForUrl(context: Context, url: String)

    companion object {
        @JvmStatic
        fun get(): UIIntents {
            return Factory.get().getUIIntents()
        }

        // Intent extras
        const val UI_INTENT_EXTRA_CONVERSATION_ID = "conversation_id"

        /** 会话页定位锚消息(搜索结果跳转,U7-b;launchConversationActivityFocusMessage 专用)。 */
        const val UI_INTENT_EXTRA_FOCUS_MESSAGE_ID = "focus_message_id"

        // Sending draft data (from share intent / message forwarding) to the ConversationActivity.
        const val UI_INTENT_EXTRA_DRAFT_DATA = "draft_data"

        // Indicates what type of notification this applies to (See BugleNotifications:
        // UPDATE_NONE, UPDATE_MESSAGES, UPDATE_ERRORS, UPDATE_ALL)
        const val UI_INTENT_EXTRA_NOTIFICATIONS_UPDATE = "notifications_update"

        // Pass a set of conversation id's.
        const val UI_INTENT_EXTRA_CONVERSATION_ID_SET = "conversation_id_set"

        // Sending class zero message to its activity
        const val UI_INTENT_EXTRA_MESSAGE_VALUES = "message_values"

        // For the widget to go to the ConversationList from the Conversation.
        const val UI_INTENT_EXTRA_GOTO_CONVERSATION_LIST = "goto_conv_list"

        // Indicates whether a conversation is launched with custom transition.
        const val UI_INTENT_EXTRA_WITH_CUSTOM_TRANSITION = "with_custom_transition"

        const val ACTION_RESET_NOTIFICATIONS = "com.android.messaging.reset_notifications"

        // Sending VCard uri to VCard detail activity
        const val UI_INTENT_EXTRA_VCARD_URI = "vcard_uri"

        const val CMAS_COMPONENT = "com.android.cellbroadcastreceiver.module"

        // Intent action for local broadcast receiver for conversation self id change.
        const val CONVERSATION_SELF_ID_CHANGE_BROADCAST_ACTION = "conversation_self_id_change"

        // Conversation self id
        const val UI_INTENT_EXTRA_CONVERSATION_SELF_ID = "conversation_self_id"

        // For opening an APN editor on a particular row in the apn database.
        const val UI_INTENT_EXTRA_APN_ROW_ID = "apn_row_id"

        // Subscription id
        const val UI_INTENT_EXTRA_SUB_ID = "sub_id"

        // Per-Subscription setting activity title
        const val UI_INTENT_EXTRA_PER_SUBSCRIPTION_SETTING_TITLE = "per_sub_setting_title"

        // Is application settings launched as the top level settings activity?
        const val UI_INTENT_EXTRA_TOP_LEVEL_SETTINGS = "top_level_settings"

        // Sending attachment uri from widget
        const val UI_INTENT_EXTRA_ATTACHMENT_URI = "attachment_uri"

        // Sending attachment content type from widget
        const val UI_INTENT_EXTRA_ATTACHMENT_TYPE = "attachment_type"

        const val UI_INTENT_EXTRA_REQUIRES_MMS = "requires_mms"

        const val UI_INTENT_EXTRA_SELF_ID = "self_id"

        // Message position to scroll to.
        const val UI_INTENT_EXTRA_MESSAGE_POSITION = "message_position"
    }
}
