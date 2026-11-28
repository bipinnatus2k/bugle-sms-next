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
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Point
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Intents
import android.provider.MediaStore
import android.support.v7.mms.pdu.ContentType
import android.text.TextUtils
import androidx.core.app.TaskStackBuilder
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.android.messaging.R
import com.android.messaging.datamodel.MediaScratchFileProvider
import com.android.messaging.receiver.NotificationReceiver
import com.android.messaging.sms.MmsSmsUtils
import com.android.messaging.ui.appsettings.ApplicationSettingsActivity
import com.android.messaging.ui.appsettings.InterceptRulesActivity
import com.android.messaging.ui.appsettings.PerSubscriptionSettingsActivity
import com.android.messaging.ui.appsettings.SettingsActivity
import com.android.messaging.ui.conversation.ConversationActivity
import com.android.messaging.ui.conversation.LaunchConversationActivity
import com.android.messaging.ui.conversationlist.ConversationListActivity
import com.android.messaging.ui.conversationlist.ForwardMessageActivity
import com.android.messaging.ui.conversationsettings.PeopleAndOptionsActivity
import com.android.messaging.ui.photoviewer.BuglePhotoViewActivity
import com.android.messaging.util.Assert
import com.android.messaging.util.BugleStaticContext
import com.android.messaging.util.ConversationIdSet
import com.android.messaging.util.LogUtil
import com.android.messaging.util.PhoneUtils
import com.android.messaging.util.UiUtils
import com.android.messaging.util.UriUtil

/**
 * A central repository of Intents used to start activities.
 *
 * S7b L3a:Java -> Kotlin 逐行搬移(方法面 = L2 修剪后现剩全部 launch/pendingIntent/get* 方法;
 * 行为零漂移,含 L2.2 的两处合成 uri "bugle-conversation://" 与直连 photo viewer 改写)。
 *
 * S13③:UIIntentsImpl 唯一实现改 @Singleton @Inject(现构造零依赖),绑定见下方
 * UIIntentsModule(LegacySmsReceiveModule 同型);FactoryImpl.register 的构造位随
 * Factory 四件消亡,UIIntents.get() 经 EntryPoint 取本单例。
 */
@javax.inject.Singleton
class UIIntentsImpl @javax.inject.Inject constructor() : UIIntents() {
    /**
     * Get an intent which takes you to a conversation
     */
    private fun getConversationActivityIntent(
        context: Context,
        conversationId: String?,
        draft: DraftMessage?,
        withCustomTransition: Boolean,
    ): Intent {
        val intent = Intent(context, ConversationActivity::class.java)

        // Always try to reuse the same ConversationActivity in the current task so that we don't
        // have two conversation activities in the back stack.
        intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP

        // Otherwise we're starting a new conversation
        if (conversationId != null) {
            intent.putExtra(UI_INTENT_EXTRA_CONVERSATION_ID, conversationId)
        }
        if (draft != null) {
            intent.putExtra(UI_INTENT_EXTRA_DRAFT_DATA, draft)

            // If draft attachments came from an external content provider via a share intent, we
            // need to propagate the URI permissions through to ConversationActivity. This requires
            // putting the URIs into the ClipData (setData also works, but accepts only one URI).
            // S13③:附件部件面 = DraftMessage.attachments(旧 MessagePartData.isAttachment()
            // 部件的 (contentType, uri) 对)。
            var clipData: ClipData? = null
            for (attachment in draft.attachments) {
                val uri = attachment.uri
                if (clipData == null) {
                    clipData = ClipData.newRawUri("Attachments", uri)
                } else {
                    clipData.addItem(ClipData.Item(uri))
                }
            }
            if (clipData != null) {
                intent.clipData = clipData
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        if (withCustomTransition) {
            intent.putExtra(UI_INTENT_EXTRA_WITH_CUSTOM_TRANSITION, true)
        }

        if (context !is Activity) {
            // If the caller supplies an application context, and not an activity context, we must
            // include this flag
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return intent
    }

    override fun launchPermissionCheckActivity(context: Context) {
        val intent = Intent(context, PermissionCheckActivity::class.java)
        context.startActivity(intent)
    }

    /**
     * Get an intent which takes you to the conversation list
     */
    private fun getConversationListActivityIntent(context: Context): Intent {
        return Intent(context, ConversationListActivity::class.java)
    }

    override fun launchConversationListActivity(context: Context) {
        val intent = getConversationListActivityIntent(context)
        context.startActivity(intent)
    }

    override fun launchConversationActivity(
        context: Context,
        conversationId: String?,
        draft: DraftMessage?,
        activityOptions: Bundle?,
        withCustomTransition: Boolean,
    ) {
        Assert.isTrue(!withCustomTransition || activityOptions != null)
        val intent = getConversationActivityIntent(context, conversationId, draft,
            withCustomTransition)
        context.startActivity(intent, activityOptions)
    }

    override fun launchConversationActivityFocusMessage(
        context: Context,
        conversationId: String,
        focusMessageId: String,
    ) {
        // U7-b:锚 extra 专线(无草稿、无过渡参数;extra 消费点 = ConversationActivity
        // onCreate → bindConversationScreen → ConversationViewModel.Factory)。
        val intent = getConversationActivityIntent(
            context, conversationId, null /* draft */, false /* withCustomTransition */,
        )
        intent.putExtra(UI_INTENT_EXTRA_FOCUS_MESSAGE_ID, focusMessageId)
        context.startActivity(intent, null)
    }

    override fun launchConversationActivityNewTask(
        context: Context,
        conversationId: String,
    ) {
        val intent = getConversationActivityIntent(context, conversationId, null,
            false /* withCustomTransition */)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
        context.startActivity(intent)
    }

    override fun launchConversationActivityWithParentStack(
        context: Context,
        conversationId: String?,
        smsBody: String?,
    ) {
        // S13③:旧 createDraftSmsMessage(conversationId, null, smsBody) 的载体投影——
        // 该链只携文本部件(主题空、无附件),空 body 同旧 = 无草稿 extra。
        val messageData = if (TextUtils.isEmpty(smsBody)) null
        else DraftMessage(text = smsBody)
        TaskStackBuilder.create(context)
            .addNextIntentWithParentStack(
                getConversationActivityIntent(context, conversationId, messageData,
                    false /* withCustomTransition */)
            )
            .startActivities()
    }

    override fun launchCreateNewConversationActivity(context: Context, draft: DraftMessage?) {
        val intent = getConversationActivityIntent(context, null, draft,
            false /* withCustomTransition */)
        context.startActivity(intent)
    }

    override fun launchAddContactActivity(context: Context, destination: String) {
        val intent = Intent(Intent.ACTION_INSERT_OR_EDIT)
        val destinationType = if (MmsSmsUtils.isEmailAddress(destination)) Intents.Insert.EMAIL
        else Intents.Insert.PHONE
        intent.type = Contacts.CONTENT_ITEM_TYPE
        intent.putExtra(destinationType, destination)
        startExternalActivity(context, intent)
    }

    override fun launchSettingsActivity(context: Context) {
        val intent = Intent(context, SettingsActivity::class.java)
        context.startActivity(intent)
    }

    // S7a P2: launchArchivedConversationsActivity removed (archived list = Nav3 push; see
    // AppNavHost / AppNavHostKt.openArchivedDestination for the entry bridge).

    override fun launchBlockedParticipantsActivity(context: Context) {
        val intent = Intent(context, BlockedParticipantsActivity::class.java)
        context.startActivity(intent)
    }

    override fun launchPeopleAndOptionsActivity(activity: Activity, conversationId: String) {
        val intent = Intent(activity, PeopleAndOptionsActivity::class.java)
        intent.putExtra(UI_INTENT_EXTRA_CONVERSATION_ID, conversationId)
        activity.startActivityForResult(intent, 0)
    }

    override fun launchPhoneCallActivity(context: Context, phoneNumber: String,
                                         clickPosition: Point?) {
        val intent = Intent(Intent.ACTION_CALL,
            Uri.parse(UriUtil.SCHEME_TEL + phoneNumber))
        val extras = Bundle()
        extras.putParcelable(CALL_TARGET_CLICK_KEY, clickPosition)
        intent.putExtra(CALL_TARGET_CLICK_EXTRA_KEY, extras)
        startExternalActivity(context, intent)
    }

    override fun launchClassZeroActivity(context: Context, messageValues: ContentValues) {
        val classZeroIntent = Intent(context, ClassZeroActivity::class.java)
            .putExtra(UI_INTENT_EXTRA_MESSAGE_VALUES, messageValues)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        context.startActivity(classZeroIntent)
    }

    override fun launchForwardMessageActivity(context: Context, message: DraftMessage) {
        val forwardMessageIntent = Intent(context, ForwardMessageActivity::class.java)
            .putExtra(UI_INTENT_EXTRA_DRAFT_DATA, message)
        context.startActivity(forwardMessageIntent)
    }

    override fun launchVCardDetailActivity(context: Context, vcardUri: Uri) {
        val vcardDetailIntent = Intent(context, VCardDetailActivity::class.java)
            .putExtra(UI_INTENT_EXTRA_VCARD_URI, vcardUri)
        context.startActivity(vcardDetailIntent)
    }

    override fun launchSaveVCardToContactsActivity(context: Context, vcardUri: Uri) {
        Assert.isTrue(MediaScratchFileProvider.isMediaScratchSpaceUri(vcardUri))
        val intent = Intent()
        intent.action = Intent.ACTION_VIEW
        intent.setDataAndType(vcardUri, ContentType.TEXT_X_VCARD.lowercase())
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startExternalActivity(context, intent)
    }

    override fun launchFullScreenVideoViewer(context: Context, videoUri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW)
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

        // So we don't see "surrounding" images in Gallery
        intent.putExtra("SingleItemOnly", true)
        intent.setDataAndType(videoUri, ContentType.VIDEO_UNSPECIFIED)
        startExternalActivity(context, intent)
    }

    override fun launchFullScreenPhotoViewer(activity: Activity, initialPhoto: Uri) {
        // S7b L2.2:vendor PhotoViewIntentBuilder 直连改写——新栈宿主(S3a Compose 面)只读
        // UI_INTENT_EXTRA_ATTACHMENT_URI(单张展示);photosUri/projection/缩放动画参数
        // 在翻转宿主中本已无消费者,随 provider 删除一并收掉。
        val intent = Intent(activity, BuglePhotoViewActivity::class.java)
        intent.putExtra(UI_INTENT_EXTRA_ATTACHMENT_URI, initialPhoto.toString())
        activity.startActivity(intent)
        activity.overridePendingTransition(0, 0)
    }

    override fun launchApplicationSettingsActivity(context: Context, topLevel: Boolean) {
        val intent = Intent(context, ApplicationSettingsActivity::class.java)
        intent.putExtra(UI_INTENT_EXTRA_TOP_LEVEL_SETTINGS, topLevel)
        context.startActivity(intent)
    }

    override fun launchInterceptRulesActivity(context: Context) {
        context.startActivity(Intent(context, InterceptRulesActivity::class.java))
    }

    override fun launchPerSubscriptionSettingsActivity(context: Context, subId: Int,
                                                       settingTitle: String?) {
        val intent = getPerSubscriptionSettingsIntent(context, subId, settingTitle)
        context.startActivity(intent)
    }

    override fun getViewUrlIntent(url: String): Intent {
        val uri = Uri.parse(url)
        return Intent(Intent.ACTION_VIEW, uri)
    }

    override fun broadcastConversationSelfIdChange(context: Context,
                                                   conversationId: String?,
                                                   conversationSelfId: String?) {
        val intent = Intent(CONVERSATION_SELF_ID_CHANGE_BROADCAST_ACTION)
        intent.putExtra(UI_INTENT_EXTRA_CONVERSATION_ID, conversationId)
        intent.putExtra(UI_INTENT_EXTRA_CONVERSATION_SELF_ID, conversationSelfId)
        LocalBroadcastManager.getInstance(context).sendBroadcast(intent)
    }

    override fun getPendingIntentForConversationListActivity(context: Context): PendingIntent {
        val intent = getConversationListActivityIntent(context)
        return getPendingIntentWithParentStack(context, intent, 0)
    }

    override fun getPendingIntentForConversationActivity(context: Context,
                                                         conversationId: String?,
                                                         draft: DraftMessage?): PendingIntent {
        val intent = getConversationActivityIntent(context, conversationId, draft,
            false /* withCustomTransition */)
        // Ensure that the platform doesn't reuse PendingIntents across conversations
        // (S7b L2.2: provider URI 换合成 URI——仅作 PendingIntent 唯一性标识,无人解析 data)
        intent.data = Uri.parse("bugle-conversation://$conversationId")
        return getPendingIntentWithParentStack(context, intent, 0)
    }

    override fun getPendingIntentForSendingMessageToConversation(context: Context,
                                                                 conversationId: String,
                                                                 selfId: String?,
                                                                 requiresMms: Boolean,
                                                                 requestCode: Int): PendingIntent {
        val intent = Intent(context, RemoteInputEntrypointActivity::class.java)
        intent.action = Intent.ACTION_SENDTO
        // Ensure that the platform doesn't reuse PendingIntents across conversations
        // (S7b L2.2: provider URI 换合成 URI——仅作 PendingIntent 唯一性标识,无人解析 data)
        intent.data = Uri.parse("bugle-conversation://$conversationId")
        intent.putExtra(UI_INTENT_EXTRA_CONVERSATION_ID, conversationId)
        intent.putExtra(UI_INTENT_EXTRA_SELF_ID, selfId)
        intent.putExtra(UI_INTENT_EXTRA_REQUIRES_MMS, requiresMms)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        return getPendingIntentWithParentStack(context, intent, requestCode)
    }

    override fun getPendingIntentForClearingNotifications(context: Context,
                                                          updateTargets: Int,
                                                          conversationIdSet: ConversationIdSet?,
                                                          requestCode: Int): PendingIntent {
        val intent = Intent(context, NotificationReceiver::class.java)
        intent.action = ACTION_RESET_NOTIFICATIONS
        intent.putExtra(UI_INTENT_EXTRA_NOTIFICATIONS_UPDATE, updateTargets)
        if (conversationIdSet != null) {
            intent.putExtra(UI_INTENT_EXTRA_CONVERSATION_ID_SET,
                conversationIdSet.getDelimitedString())
        }
        return PendingIntent.getBroadcast(context,
            requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
    }

    /**
     * Gets a PendingIntent associated with an Intent to start an Activity. All notifications
     * that starts an Activity must use this method to get a PendingIntent, which achieves two
     * goals:
     * 1. The target activities will be created, with any existing ones destroyed. This ensures
     *    we don't end up with multiple instances of ConversationListActivity, for example.
     * 2. The target activity, when launched, will have its backstack correctly constructed so
     *    back navigation will work correctly.
     */
    private fun getPendingIntentWithParentStack(context: Context,
                                                intent: Intent,
                                                requestCode: Int): PendingIntent {
        val stackBuilder = TaskStackBuilder.create(context)
        // Adds the back stack for the Intent (plus the Intent itself)
        stackBuilder.addNextIntentWithParentStack(intent)
        return stackBuilder.getPendingIntent(requestCode,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)!!
    }

    override fun getPendingIntentForSecondaryUserNewMessageNotification(
        context: Context,
    ): PendingIntent {
        return getPendingIntentForConversationListActivity(context)
    }

    override fun getAdvancedSettingsIntent(context: Context): Intent {
        return getPerSubscriptionSettingsIntent(context, PhoneUtils.DEFAULT_SELF_SUB_ID, null)
    }

    override fun getChangeDefaultSmsAppIntent(activity: Activity): Intent {
        val roleManager = activity.getSystemService(RoleManager::class.java)
        return roleManager.createRequestRoleIntent(RoleManager.ROLE_SMS)
    }

    override fun launchBrowserForUrl(context: Context, url: String) {
        val intent = getViewUrlIntent(url)
        startExternalActivity(context, intent)
    }

    /**
     * Provides a safe way to handle external activities which may not exist.
     */
    private fun startExternalActivity(context: Context, intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (ex: ActivityNotFoundException) {
            LogUtil.w(LogUtil.BUGLE_TAG, "Couldn't find activity:", ex)
            UiUtils.showToastAtBottom(R.string.activity_not_found_message)
        }
    }

    private fun getPerSubscriptionSettingsIntent(context: Context, subId: Int,
                                                 settingTitle: String?): Intent {
        return Intent(context, PerSubscriptionSettingsActivity::class.java)
            .putExtra(UI_INTENT_EXTRA_SUB_ID, subId)
            .putExtra(UI_INTENT_EXTRA_PER_SUBSCRIPTION_SETTING_TITLE, settingTitle)
    }

    override fun getLaunchConversationActivityIntent(context: Context): Intent {
        val intent = Intent(context, LaunchConversationActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_HISTORY
        return intent
    }

    override fun kickMediaScanner(context: Context, volume: String) {
        val intent = Intent(MEDIA_SCANNER_SCAN_ACTION)
            .putExtra(MediaStore.MEDIA_SCANNER_VOLUME, volume)
            .setClassName(MEDIA_SCANNER_PACKAGE, MEDIA_SCANNER_CLASS)
        context.startService(intent)
    }

    companion object {
        private const val CALL_TARGET_CLICK_KEY = "touchPoint"
        private const val CALL_TARGET_CLICK_EXTRA_KEY =
            "android.telecom.extra.OUTGOING_CALL_EXTRAS"
        private const val MEDIA_SCANNER_CLASS =
            "com.android.providers.media.MediaScannerService"
        private const val MEDIA_SCANNER_PACKAGE = "com.android.providers.media"
        private const val MEDIA_SCANNER_SCAN_ACTION = "android.media.IMediaScannerService"
    }
}

/** S13③:UIIntents → UIIntentsImpl 的单例绑定(LegacySmsReceiveModule 同型)。 */
@dagger.Module
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
abstract class UIIntentsModule {
    @dagger.Binds
    @javax.inject.Singleton
    abstract fun bindUIIntents(impl: UIIntentsImpl): UIIntents
}
