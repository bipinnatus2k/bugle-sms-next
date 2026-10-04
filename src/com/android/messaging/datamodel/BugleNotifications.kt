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

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.NameNotFoundException
import android.graphics.Bitmap
import android.graphics.Typeface
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.ContactsContract
import android.provider.ContactsContract.Contacts
import android.support.v7.mms.pdu.ContentType
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.style.StyleSpan
import android.text.style.TextAppearanceSpan

import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationCompat.WearableExtender
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput

import com.android.messaging.Factory
import com.android.messaging.R
import com.android.messaging.datamodel.DatabaseHelper.MessageColumns
import com.android.messaging.datamodel.MessageNotificationState.BundledMessageNotificationState
import com.android.messaging.datamodel.MessageNotificationState.ConversationLineInfo
import com.android.messaging.datamodel.MessageNotificationState.MultiConversationNotificationState
import com.android.messaging.datamodel.MessageNotificationState.MultiMessageNotificationState
import com.android.messaging.datamodel.media.AvatarRequestDescriptor
import com.android.messaging.datamodel.media.ImageResource
import com.android.messaging.datamodel.media.MediaRequest
import com.android.messaging.datamodel.media.MessagePartVideoThumbnailRequestDescriptor
import com.android.messaging.datamodel.media.UriImageRequestDescriptor
import com.android.messaging.sms.MmsSmsUtils
import com.android.messaging.sms.MmsUtils
import com.android.messaging.ui.UIIntents
import com.android.messaging.util.Assert
import com.android.messaging.util.AvatarUriUtil
import com.android.messaging.util.BugleGservicesKeys
import com.android.messaging.util.BuglePrefs
import com.android.messaging.util.BuglePrefsKeys
import com.android.messaging.util.ConversationIdSet
import com.android.messaging.util.ImageUtils
import com.android.messaging.util.LogUtil
import com.android.messaging.util.NotificationPlayer
import com.android.messaging.util.NotificationsUtil
import com.android.messaging.util.PendingIntentConstants
import com.android.messaging.util.ThreadUtil
import com.android.messaging.util.UriUtil

import java.util.HashSet
import java.util.concurrent.Executors
import java.util.Locale

/**
 * Handle posting, updating and removing all conversation notifications.
 *
 * There is currently one main class of notification and rules: <p>
 * 1) Messages - [MessageNotificationState]. Only one message notification.
 * Unread messages across senders and conversations are coalesced.<p>
 *
 * To add a new class of notifications, subclass the NotificationState and add commands which
 * create one and pass into general creation function.
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移(静态钩子方向保持:NotifierAccess 注入 sModernNotifier,
 * update 覆盖面 1:1 转发 LegacyNotifierBridge;legacy build/post 内部体原样保留)。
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
        checkInitialized()
        // S4 choke point (ticket s4-notifications): the notification surface is owned by the
        // modern MessagingNotifier (:app Kotlin); legacy build/post internals below stay
        // dormant until :legacy deletion. Coverage maps 1:1.
        if (sModernNotifier != null) {
            if ((coverage and UPDATE_MESSAGES) != 0) {
                LegacyNotifierBridge.updateMessages(sModernNotifier!!, silent, conversationId)
            }
            if ((coverage and UPDATE_ERRORS) != 0) {
                LegacyNotifierBridge.updateErrors(sModernNotifier!!, silent)
            }
            return
        }
        if ((coverage and UPDATE_MESSAGES) != 0) {
            createMessageNotification(silent, conversationId)
        }

        if ((coverage and UPDATE_ERRORS) != 0) {
            MessageNotificationState.checkFailedMessages()
        }
    }

    /** S4:现代通知实现注入点(:app bootstrap 注册;测试/未注入时走 legacy 路径)。 */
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
     * Cancel all notifications of a certain type.
     *
     * @param type Message or error notifications from Constants.
     */
    @Synchronized
    private fun cancel(type: Int) {
        cancel(type, null, false)
    }

    /**
     * Cancel all notifications of a certain type.
     *
     * @param type Message or error notifications from Constants.
     * @param conversationId If set, cancel the notification for this
     *            conversation only. For message notifications, this only works
     *            if the notifications are bundled (group children).
     * @param isBundledNotification True if this notification is part of a
     *            notification bundle. This only applies to message notifications,
     *            which are bundled together with other message notifications.
     */
    @Synchronized
    private fun cancel(type: Int, conversationId: String?,
        isBundledNotification: Boolean) {
        val notificationTag = buildNotificationTag(type, conversationId,
            isBundledNotification)
        val notificationManager =
            NotificationManagerCompat.from(Factory.get().applicationContext)

        // Find all pending notifications and cancel them.
        synchronized(sPendingNotifications) {
            val iter = sPendingNotifications.iterator()
            while (iter.hasNext()) {
                val notifState = iter.next()
                if (notifState.mType == type) {
                    notifState.mCanceled = true
                    LogUtil.v(TAG, "Canceling pending notification")
                    iter.remove()
                }
            }
        }
        notificationManager.cancel(notificationTag, type)
        if (LogUtil.isLoggable(TAG, LogUtil.DEBUG)) {
            LogUtil.d(TAG, "Canceled notifications of type " + type)
        }

        // Message notifications for multiple conversations can be grouped together (see comment in
        // createMessageNotification). We need to do bookkeeping to track the current set of
        // notification group children, including removing them when we cancel notifications).
        if (type == PendingIntentConstants.SMS_NOTIFICATION_ID) {
            val context: Context = Factory.get().applicationContext
            val groupChildIds = getGroupChildIds(context)

            if (groupChildIds != null && groupChildIds.size > 0) {
                // If a conversation is specified, remove just that notification. Otherwise,
                // we're removing the group summary so clear all children.
                if (conversationId != null) {
                    groupChildIds.remove(conversationId)
                    writeGroupChildIds(context, groupChildIds)
                } else {
                    cancelStaleGroupChildren(groupChildIds, null)
                    // We'll update the group children preference as we cancel each child,
                    // so we don't need to do it here.
                }
            }
        }
    }

    /**
     * Cancels stale notifications from the currently active group of
     * notifications. If the `state` parameter is an instance of
     * [MultiConversationNotificationState] it represents a new
     * notification group. This method will cancel any notifications that were
     * in the old group, but not the new one. If the new notification is not a
     * group, then all existing grouped notifications are cancelled.
     *
     * @param previousGroupChildren Conversation ids for the active notification
     *            group
     * @param state New notification state
     */
    private fun cancelStaleGroupChildren(previousGroupChildren: ConversationIdSet,
        state: NotificationState?) {
        val newChildren = ConversationIdSet()
        if (state is MultiConversationNotificationState) {
            for (child in state.mChildren) {
                if (child.mConversationIds != null) {
                    // 空集时 Java 期 first()==null 静默入 set(实际不可达:子通知行必含 >=1 会话);
                    // !! 为类型系统显式化,登记于票据。
                    newChildren.add(child.mConversationIds!!.first()!!)
                }
            }
        }
        for (childConversationId in previousGroupChildren) {
            if (!newChildren.contains(childConversationId)) {
                cancel(PendingIntentConstants.SMS_NOTIFICATION_ID, childConversationId, true)
            }
        }
    }

    /**
     * Returns a unique tag to identify a notification.
     *
     * @param name The tag name (in practice, the type)
     * @param conversationId The conversation id (optional)
     */
    private fun buildNotificationTag(name: String,
        conversationId: String?): String {
        val context: Context = Factory.get().applicationContext
        return if (conversationId != null) {
            context.packageName + name + ":" + conversationId
        } else {
            context.packageName + name
        }
    }

    /**
     * Returns a unique tag to identify a notification.
     * <p>
     * This delegates to
     * [buildNotificationTag] and can be
     * used when the notification is never bundled (e.g. error notifications).
     */
    @JvmStatic
    internal fun buildNotificationTag(type: Int, conversationId: String?): String {
        return buildNotificationTag(type, conversationId, false /* bundledNotification */)
    }

    /**
     * Returns a unique tag to identify a notification.
     *
     * @param type One of the constants in [PendingIntentConstants]
     * @param conversationId The conversation id (where applicable)
     * @param bundledNotification Set to true if this notification will be
     *            bundled together with other notifications (e.g. on a wearable
     *            device).
     */
    internal fun buildNotificationTag(type: Int, conversationId: String?,
        bundledNotification: Boolean): String {
        var tag: String? = null
        when (type) {
            PendingIntentConstants.SMS_NOTIFICATION_ID ->
                if (bundledNotification) {
                    tag = buildNotificationTag(SMS_NOTIFICATION_TAG, conversationId)
                } else {
                    tag = buildNotificationTag(SMS_NOTIFICATION_TAG, null)
                }
            PendingIntentConstants.MSG_SEND_ERROR ->
                tag = buildNotificationTag(SMS_ERROR_NOTIFICATION_TAG, null)
        }
        return tag!!
    }

    private fun checkInitialized() {
        if (!sInitialized) {
            val resources = Factory.get().applicationContext.resources
            sWearableImageWidth = resources.getDimensionPixelSize(
                R.dimen.notification_wearable_image_width)
            sWearableImageHeight = resources.getDimensionPixelSize(
                R.dimen.notification_wearable_image_height)
            sIconHeight = resources.getDimension(
                android.R.dimen.notification_large_icon_height).toInt()
            sIconWidth = resources.getDimension(
                android.R.dimen.notification_large_icon_width).toInt()

            sInitialized = true
        }
    }

    private fun processAndSend(state: NotificationState, silent: Boolean,
        softSound: Boolean) {
        val context: Context = Factory.get().applicationContext
        // TODO: Need to fix this for multi conversation notifications to rate limit dings.
        val conversationId = state.mConversationIds!!.first()!!
        var id = NotificationsUtil.DEFAULT_CHANNEL_ID
        if (NotificationsUtil.getNotificationChannel(context, conversationId) != null) {
            id = conversationId
        }
        val notifBuilder = NotificationCompat.Builder(context, id)
        notifBuilder.setCategory(Notification.CATEGORY_MESSAGE)

        // If the notification's conversation is currently observable (focused or in the
        // conversation list),  then play a notification beep at a low volume and don't display an
        // actual notification.
        if (softSound) {
            LogUtil.v(TAG, "processAndSend: fromConversationId == " +
                    "sCurrentlyDisplayedConversationId so NOT showing notification," +
                    " but playing soft sound. conversationId: " + conversationId)
            playObservableConversationNotificationSound(conversationId)
            return
        }
        state.mBaseRequestCode = state.mType

        // Set the delete intent (except for bundled wearable notifications, which are dismissed
        // as a group, either from the wearable or when the summary notification is dismissed from
        // the host device).
        if (state !is BundledMessageNotificationState) {
            val clearIntent = state.getClearIntent()
            notifBuilder.setDeleteIntent(clearIntent)
        }

        updateBuilderAudioVibrate(state, notifBuilder, silent, conversationId)

        // Set the content intent
        val destinationIntent: PendingIntent
        if (state.mConversationIds!!.size > 1) {
            // We have notifications for multiple conversation, go to the conversation list.
            destinationIntent = UIIntents.get()
                .getPendingIntentForConversationListActivity(context)
        } else {
            // We have a single conversation, go directly to that conversation.
            destinationIntent = UIIntents.get()
                .getPendingIntentForConversationActivity(context,
                    state.mConversationIds.first(),
                    null /*draft*/)
        }
        notifBuilder.setContentIntent(destinationIntent)

        // TODO: set based on contact coming from a favorite.
        notifBuilder.setPriority(state.getPriority())

        // Save the state of the notification in-progress so when the avatar is loaded,
        // we can continue building the notification.
        val notifStyle = state.build(notifBuilder)
        state.mNotificationBuilder = notifBuilder
        state.mNotificationStyle = notifStyle
        if (!state.mPeople.isEmpty()) {
            val people = Bundle()
            people.putStringArray(NotificationCompat.EXTRA_PEOPLE,
                state.mPeople.toTypedArray())
            notifBuilder.addExtras(people)
        }

        if (state.mParticipantAvatarsUris != null) {
            val avatarUri = state.mParticipantAvatarsUris!![0]
            val descriptor = AvatarRequestDescriptor(avatarUri,
                sIconWidth, sIconHeight, true)
            val imageRequest: MediaRequest<ImageResource> = descriptor.buildSyncMediaRequest(
                context)

            synchronized(sPendingNotifications) {
                sPendingNotifications.add(state)
            }

            // Synchronously load the avatar.
            val avatarImage: ImageResource? =
                com.android.messaging.datamodel.media.MediaResourceManager.get().requestMediaResourceSync(imageRequest)
            if (avatarImage != null) {
                var avatarHiRes: ImageResource? = null
                try {
                    if (isWearCompanionAppInstalled()) {
                        // For Wear users, we need to request a high-res avatar image to use as the
                        // notification card background. If the sender has a contact photo, we'll
                        // request the display photo from the Contacts provider. Otherwise, we ask
                        // the local content provider for a hi-res version of the generic avatar
                        // (e.g. letter with colored background).
                        avatarHiRes = requestContactDisplayPhoto(context,
                            getDisplayPhotoUri(avatarUri))
                        if (avatarHiRes == null) {
                            val hiResDesc = AvatarRequestDescriptor(avatarUri,
                                sWearableImageWidth,
                                sWearableImageHeight,
                                false /* cropToCircle */,
                                true /* isWearBackground */)
                            avatarHiRes = com.android.messaging.datamodel.media.MediaResourceManager.get().requestMediaResourceSync(
                                hiResDesc.buildSyncMediaRequest(context))
                        }
                    }

                    // We have to make copies of the bitmaps to hand to the NotificationManager
                    // because the bitmap in the ImageResource is managed and will automatically
                    // get released.
                    val avatarBitmap = Bitmap.createBitmap(avatarImage.getBitmap())
                    val avatarHiResBitmap: Bitmap? = if (avatarHiRes != null) {
                        Bitmap.createBitmap(avatarHiRes.getBitmap())
                    } else {
                        null
                    }
                    sendNotification(state, avatarBitmap, avatarHiResBitmap)
                    return
                } finally {
                    avatarImage.release()
                    if (avatarHiRes != null) {
                        avatarHiRes.release()
                    }
                }
            }
        }
        // We have no avatar. Post the notification anyway.
        sendNotification(state, null, null)
    }

    /**
     * Returns the thumbnailUri from the avatar URI, or null if avatar URI does not have thumbnail.
     */
    private fun getThumbnailUri(avatarUri: Uri): Uri? {
        var localUri: Uri? = null
        val avatarType = AvatarUriUtil.getAvatarType(avatarUri)
        if (TextUtils.equals(avatarType, AvatarUriUtil.TYPE_LOCAL_RESOURCE_URI)) {
            localUri = AvatarUriUtil.getPrimaryUri(avatarUri)
        } else if (UriUtil.isLocalResourceUri(avatarUri)) {
            localUri = avatarUri
        }
        if (localUri != null && localUri.authority == ContactsContract.AUTHORITY) {
            // Contact photos are of the form: content://com.android.contacts/contacts/123/photo
            val pathParts = localUri.pathSegments
            if (pathParts.size == 3 &&
                pathParts[2] == Contacts.Photo.CONTENT_DIRECTORY
            ) {
                return localUri
            }
        }
        return null
    }

    /**
     * Returns the displayPhotoUri from the avatar URI, or null if avatar URI
     * does not have a displayPhotoUri.
     */
    private fun getDisplayPhotoUri(avatarUri: Uri): Uri? {
        val thumbnailUri = getThumbnailUri(avatarUri) ?: return null
        val originalPaths = thumbnailUri.pathSegments
        val originalPathsSize = originalPaths.size
        val newPathBuilder = StringBuilder()
        // Change content://com.android.contacts/contacts("_corp")/123/photo to
        // content://com.android.contacts/contacts("_corp")/123/display_photo
        for (i in 0 until originalPathsSize) {
            newPathBuilder.append('/')
            if (i == 2) {
                newPathBuilder.append(ContactsContract.Contacts.Photo.DISPLAY_PHOTO)
            } else {
                newPathBuilder.append(originalPaths[i])
            }
        }
        return thumbnailUri.buildUpon().path(newPathBuilder.toString()).build()
    }

    private fun requestContactDisplayPhoto(context: Context,
        displayPhotoUri: Uri?): ImageResource? {
        val bgDescriptor = UriImageRequestDescriptor(displayPhotoUri,
            sWearableImageWidth,
            sWearableImageHeight,
            false, /* allowCompression */
            true, /* isStatic */
            false /* cropToCircle */,
            ImageUtils.DEFAULT_CIRCLE_BACKGROUND_COLOR /* circleBackgroundColor */,
            ImageUtils.DEFAULT_CIRCLE_STROKE_COLOR /* circleStrokeColor */)
        return com.android.messaging.datamodel.media.MediaResourceManager.get().requestMediaResourceSync(
            bgDescriptor.buildSyncMediaRequest(context))
    }

    private fun createMessageNotification(silent: Boolean,
        conversationId: String?) {
        val state = MessageNotificationState.getNotificationState()
        val softSound = DataModel.get().isNewMessageObservable(conversationId)
        if (state == null) {
            cancel(PendingIntentConstants.SMS_NOTIFICATION_ID)
            if (softSound && !TextUtils.isEmpty(conversationId)) {
                playObservableConversationNotificationSound(conversationId)
            }
            return
        }
        processAndSend(state, silent, softSound)

        // The rest of the logic here is for supporting Android Wear devices, specifically for when
        // we are notifying about multiple conversations. In that case, the Inbox-style summary
        // notification (which we already processed above) appears on the phone (as it always has),
        // but wearables show per-conversation notifications, bundled together in a group.

        // It is valid to replace a notification group with another group with fewer conversations,
        // or even with one notification for a single conversation. In either case, we need to
        // explicitly cancel any children from the old group which are not being notified about now.
        val context: Context = Factory.get().applicationContext
        val oldGroupChildIds = getGroupChildIds(context)
        if (oldGroupChildIds != null && oldGroupChildIds.size > 0) {
            cancelStaleGroupChildren(oldGroupChildIds, state)
        }

        // Send per-conversation notifications (if there are multiple conversations).
        val groupChildIds = ConversationIdSet()
        if (state is MultiConversationNotificationState) {
            for (child in state.mChildren) {
                processAndSend(child, true /* silent */, softSound)
                if (child.mConversationIds != null) {
                    groupChildIds.add(child.mConversationIds!!.first()!!)
                }
            }
        }

        // Record the new set of group children.
        writeGroupChildIds(context, groupChildIds)
    }

    private fun updateBuilderAudioVibrate(state: NotificationState,
        notifBuilder: NotificationCompat.Builder, silent: Boolean,
        conversationId: String?) {
        val defaults = Notification.DEFAULT_LIGHTS or Notification.DEFAULT_VIBRATE
        if (!silent) {
            val prefs: com.android.messaging.util.BuglePrefs = Factory.get().applicationPrefs
            val latestNotificationTimestamp = prefs.getLong(
                BuglePrefsKeys.LATEST_NOTIFICATION_MESSAGE_TIMESTAMP, java.lang.Long.MIN_VALUE)
            val latestReceivedTimestamp = state.getLatestReceivedTimestamp()
            prefs.putLong(
                BuglePrefsKeys.LATEST_NOTIFICATION_MESSAGE_TIMESTAMP,
                Math.max(latestNotificationTimestamp, latestReceivedTimestamp))
            if (latestReceivedTimestamp > latestNotificationTimestamp) {
                synchronized(mLock) {
                    // Find out the last time we dinged for this conversation
                    val lastTime = sLastMessageDingTime[conversationId!!]
                    if (sTimeBetweenDingsMs == 0) {
                        sTimeBetweenDingsMs =
                            BugleGservicesKeys.NOTIFICATION_TIME_BETWEEN_RINGS_SECONDS_DEFAULT *
                                1000
                    }
                    if (lastTime == null ||
                        SystemClock.elapsedRealtime() - lastTime > sTimeBetweenDingsMs
                    ) {
                        sLastMessageDingTime.put(conversationId, SystemClock.elapsedRealtime())
                    }
                }
            }
        }
        notifBuilder.setDefaults(defaults)
    }

    private fun sendNotification(notificationState: NotificationState,
        avatarIcon: Bitmap?, avatarHiRes: Bitmap?) {
        val context: Context = Factory.get().applicationContext
        if (notificationState.mCanceled) {
            if (LogUtil.isLoggable(TAG, LogUtil.DEBUG)) {
                LogUtil.d(TAG, "sendNotification: Notification already cancelled; dropping it")
            }
            return
        }

        synchronized(sPendingNotifications) {
            sPendingNotifications.remove(notificationState)
        }

        notificationState.mNotificationBuilder!!
            .setSmallIcon(notificationState.getIcon())
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setColor(context.resources.getColor(R.color.notification_accent_color,
                context.theme))
            //            .setPublicVersion(null)    // TODO: when/if we ever support different
            //                                         text on the lockscreen, instead of "contents hidden"
            .setCategory(CATEGORY_MESSAGE)

        if (avatarIcon != null) {
            notificationState.mNotificationBuilder!!.setLargeIcon(avatarIcon)
        }

        if (notificationState.mParticipantContactUris != null &&
            notificationState.mParticipantContactUris!!.size > 0
        ) {
            for (contactUri in notificationState.mParticipantContactUris!!) {
                val p = Person.Builder().setUri(contactUri.toString()).build()
                notificationState.mNotificationBuilder!!.addPerson(p)
            }
        }

        val attachmentUri = notificationState.getAttachmentUri()
        val attachmentType = notificationState.getAttachmentType()
        var attachmentBitmap: Bitmap? = null

        // For messages with photo/video attachment, request an image to show in the notification.
        if (attachmentUri != null && (notificationState.mNotificationStyle is
                NotificationCompat.BigPictureStyle) &&
            (ContentType.isImageType(attachmentType) ||
                ContentType.isVideoType(attachmentType))
        ) {
            val isVideo = ContentType.isVideoType(attachmentType)

            val imageRequest: MediaRequest<ImageResource>
            if (isVideo) {
                val videoDescriptor = MessagePartVideoThumbnailRequestDescriptor(attachmentUri)
                imageRequest = videoDescriptor.buildSyncMediaRequest(context)
            } else {
                val imageDescriptor = UriImageRequestDescriptor(attachmentUri,
                    sWearableImageWidth,
                    sWearableImageHeight,
                    false /* allowCompression */,
                    true /* isStatic */,
                    false /* cropToCircle */,
                    ImageUtils.DEFAULT_CIRCLE_BACKGROUND_COLOR /* circleBackgroundColor */,
                    ImageUtils.DEFAULT_CIRCLE_STROKE_COLOR /* circleStrokeColor */)
                imageRequest = imageDescriptor.buildSyncMediaRequest(context)
            }
            val imageResource: ImageResource? =
                com.android.messaging.datamodel.media.MediaResourceManager.get().requestMediaResourceSync(imageRequest)
            if (imageResource != null) {
                try {
                    // Copy the bitmap, because the one in the ImageResource is managed by
                    // MediaResourceManager.
                    val imageResourceBitmap = imageResource.getBitmap()
                    var config = imageResourceBitmap.getConfig()

                    // Make sure our bitmap has a valid format.
                    if (config == null) {
                        config = Bitmap.Config.ARGB_8888
                    }
                    attachmentBitmap = imageResourceBitmap.copy(config, true)
                } finally {
                    imageResource.release()
                }
            }
        }

        fireOffNotification(notificationState, attachmentBitmap, avatarIcon, avatarHiRes)
    }

    private fun fireOffNotification(notificationState: NotificationState,
        attachmentBitmap: Bitmap?, avatarBitmap: Bitmap?, avatarHiResBitmap: Bitmap?) {
        if (notificationState.mCanceled) {
            LogUtil.v(TAG, "Firing off notification, but notification already canceled")
            return
        }

        val context: Context = Factory.get().applicationContext
        LogUtil.v(TAG, "MMS picture loaded, bitmap: " + attachmentBitmap)

        val notifBuilder = notificationState.mNotificationBuilder!!
        notifBuilder.setStyle(notificationState.mNotificationStyle)
        notifBuilder.setColor(context.resources.getColor(R.color.notification_accent_color,
            context.theme))

        val wearableExtender = WearableExtender()
        setWearableGroupOptions(notifBuilder, notificationState)

        if (notificationState is MultiMessageNotificationState) {
            if (attachmentBitmap != null) {
                // When we've got a picture attachment, we do some switcheroo trickery. When
                // the notification is expanded, we show the picture as a bigPicture. The small
                // icon shows the sender's avatar. When that same notification is collapsed, the
                // picture is shown in the location where the avatar is normally shown. The lines
                // below make all that happen.

                // Here we're taking the picture attachment and making a small, scaled, center
                // cropped version of the picture we can stuff into the place where the avatar
                // goes when the notification is collapsed.
                val smallBitmap = ImageUtils.scaleCenterCrop(attachmentBitmap, sIconWidth,
                    sIconHeight)
                (notificationState.mNotificationStyle as NotificationCompat.BigPictureStyle)
                    .bigPicture(attachmentBitmap)
                    .bigLargeIcon(avatarBitmap)
                notificationState.mNotificationBuilder!!.setLargeIcon(smallBitmap)
            }

            addDownloadMmsAction(notifBuilder, wearableExtender, notificationState)
            addWearableVoiceReplyAction(notifBuilder, wearableExtender, notificationState)
        }

        // Apply the wearable options and build & post the notification
        notifBuilder.extend(wearableExtender)
        doNotify(notifBuilder.build(), notificationState)
    }

    private fun setWearableGroupOptions(notifBuilder: NotificationCompat.Builder,
        notificationState: NotificationState) {
        val groupKey = "groupkey"
        LogUtil.v(TAG, "Group key (for wearables)=" + groupKey)
        if (notificationState is MultiConversationNotificationState) {
            notifBuilder.setGroup(groupKey).setGroupSummary(true)
        } else if (notificationState is BundledMessageNotificationState) {
            val order = notificationState.mGroupOrder
            // Convert the order to a zero-padded string ("00", "01", "02", etc).
            // The Wear library orders notifications within a bundle lexicographically
            // by the sort key, hence the need for zeroes to preserve the ordering.
            val sortKey = String.format(Locale.US, "%02d", order)
            notifBuilder.setGroup(groupKey).setSortKey(sortKey)
        }
    }

    private fun addWearableVoiceReplyAction(notifBuilder: NotificationCompat.Builder,
        wearableExtender: WearableExtender, notificationState: NotificationState) {
        if (notificationState !is MultiMessageNotificationState) {
            return
        }
        val multiMessageNotificationState = notificationState
        val context: Context = Factory.get().applicationContext

        val conversationId = notificationState.mConversationIds!!.first()
        val convInfo = multiMessageNotificationState.mConvList!!.mConvInfos[0]
        val selfId = convInfo.mSelfParticipantId

        val requiresMms =
            MmsSmsUtils.getRequireMmsForEmailAddress(
                convInfo.mIncludeEmailAddress, convInfo.mSubId) ||
            (convInfo.mIsGroup && MmsUtils.groupMmsEnabled(convInfo.mSubId))

        val requestCode = multiMessageNotificationState.getReplyIntentRequestCode()
        val replyPendingIntent = UIIntents.get()
            .getPendingIntentForSendingMessageToConversation(context,
                conversationId!!, selfId, requiresMms, requestCode)

        val replyLabelRes = if (requiresMms) R.string.notification_reply_via_mms
            else R.string.notification_reply_via_sms

        val actionBuilder = NotificationCompat.Action.Builder(R.drawable.ic_wear_reply,
            context.getString(replyLabelRes), replyPendingIntent)
        val remoteInputBuilder = RemoteInput.Builder(Intent.EXTRA_TEXT)
        remoteInputBuilder.setLabel(context.getString(R.string.notification_reply_prompt))
        actionBuilder.addRemoteInput(remoteInputBuilder.build())
        notifBuilder.addAction(actionBuilder.build())

        // Support the action on a wearable device
        val wearActionBuilder = NotificationCompat.Action.Builder(R.drawable.ic_wear_reply,
            context.getString(replyLabelRes), replyPendingIntent)
        val choices = context.resources.getStringArray(
            R.array.notification_reply_choices)
        remoteInputBuilder.setChoices(choices)
        wearActionBuilder.addRemoteInput(remoteInputBuilder.build())
        wearableExtender.addAction(wearActionBuilder.build())
    }

    private fun addDownloadMmsAction(notifBuilder: NotificationCompat.Builder,
        wearableExtender: WearableExtender, notificationState: NotificationState) {
        if (notificationState !is MultiMessageNotificationState) {
            return
        }
        val multiMessageNotificationState = notificationState
        val convInfo = multiMessageNotificationState.mConvList!!.mConvInfos[0]
        if (!convInfo.getDoesLatestMessageNeedDownload()) {
            return
        }
        val messageId = convInfo.getLatestMessageId() ?: return
        val context: Context = Factory.get().applicationContext
        // S7b L2.3c:RedownloadMmsAction.getPendingIntentForRedownloadMms 删除(旧载体=
        // ActionService PendingIntent);等价载体 = NotificationReceiver 的重下载分支
        // (直连体经 MessagingOpsDirect.redownloadMessageAsync,体 1:1)。data uri 保证
        // 跨消息的 PendingIntent 唯一性(旧 actionKey 同职责)。
        val redownloadIntent =
            Intent(context, com.android.messaging.receiver.NotificationReceiver::class.java)
                .setAction(ACTION_MANUAL_REDOWNLOAD_MMS)
                .setData(Uri.parse("bugle-message://" + messageId))
                .putExtra(EXTRA_REDOWNLOAD_MESSAGE_ID, messageId)
        val downloadPendingIntent = PendingIntent.getBroadcast(
            context,
            0 /* request code, data uri 已保证唯一 */,
            redownloadIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        val actionBuilder = NotificationCompat.Action.Builder(R.drawable.ic_file_download_light,
            context.getString(R.string.notification_download_mms),
            downloadPendingIntent)
        val downloadAction = actionBuilder.build()
        notifBuilder.addAction(downloadAction)

        // Support the action on a wearable device as well
        wearableExtender.addAction(downloadAction)
    }

    @Synchronized
    private fun doNotify(notification: Notification?,
        notificationState: NotificationState) {
        if (notification == null) {
            return
        }
        val type = notificationState.mType
        val conversationIds = notificationState.mConversationIds
        val isBundledNotification =
            notificationState is BundledMessageNotificationState

        // Mark the notification as finished
        notificationState.mCanceled = true

        val notificationManager =
            NotificationManagerCompat.from(Factory.get().applicationContext)
        // Only need conversationId for tags with a single conversation.
        var conversationId: String? = null
        if (conversationIds != null && conversationIds.size == 1) {
            conversationId = conversationIds.first()
        }
        val notificationTag = buildNotificationTag(type,
            conversationId, isBundledNotification)

        notification.flags = notification.flags or Notification.FLAG_AUTO_CANCEL
        notification.defaults = notification.defaults or Notification.DEFAULT_LIGHTS

        val context: Context = Factory.get().applicationContext

        NotificationsUtil.createNotificationChannelGroup(context,
            NotificationsUtil.CONVERSATION_GROUP_NAME,
            R.string.notification_channel_messages_title)
        NotificationsUtil.createNotificationChannel(context,
            NotificationsUtil.DEFAULT_CHANNEL_ID,
            R.string.notification_channel_messages_title,
            NotificationManager.IMPORTANCE_HIGH,
            NotificationsUtil.CONVERSATION_GROUP_NAME)
        notificationManager.notify(notificationTag, type, notification)

        LogUtil.i(TAG, "Notifying for conversation " + conversationId + "; " +
                "tag = " + notificationTag + ", type = " + type)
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

    /**
     * When we go to the conversation list, call this to mark all messages as seen. That means
     * we won't show a notification again for the same message.
     */
    @JvmStatic
    fun markAllMessagesAsSeen() {
        markMessagesSeenInDatabase(null)
        resetLastMessageDing(null) // reset the ding timeout for all conversations
    }

    /**
     * Mark all messages in one conversation as seen (notification swipe-dismiss path;
     * NotificationReceiver). S7b L2.3b: 原经 MarkAsSeenAction.markAsSeen,action 删除后
     * 直连体收拢于本类;ding 重置与旧 receiver 调用序列一致。
     */
    @JvmStatic
    fun markMessagesAsSeen(conversationId: String?) {
        markMessagesSeenInDatabase(conversationId)
        resetLastMessageDing(conversationId)
    }

    /**
     * S7b L2.3b 直连体(旧 MarkAsSeenAction.executeAction :60-98):SEEN 置 1 的本地 UPDATE
     * + 通知刷新;provider 播发腿已随 L2.2 删除(读者走 Room 失效桥)。后台单发执行器承载
     * (旧 action 体本运行于 ActionService 工作线程;BugleNotifications.update 亦断言非主线程)。
     */
    private fun markMessagesSeenInDatabase(conversationId: String?) {
        val hasSpecificConversation = !TextUtils.isEmpty(conversationId)
        Executors.newSingleThreadExecutor().execute {
            val db = DataModel.get().getDatabase()
            db.beginTransaction()
            try {
                val values = android.content.ContentValues()
                values.put(MessageColumns.SEEN, 1)
                if (hasSpecificConversation) {
                    db.update(DatabaseHelper.MESSAGES_TABLE, values,
                        MessageColumns.SEEN + " != 1 AND " +
                            MessageColumns.CONVERSATION_ID + "=?",
                        arrayOf(conversationId!!))
                } else {
                    db.update(DatabaseHelper.MESSAGES_TABLE, values,
                        MessageColumns.SEEN + " != 1", null /*selectionArgs*/)
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            // After marking messages as seen, update the notifications. This will
            // clear the now stale notifications.
            BugleNotifications.update(false /*silent*/, BugleNotifications.UPDATE_ALL)
        }
    }

    /**
     * Returns the conversation ids of all active, grouped notifications, or
     * {code null} if no notifications are currently active and grouped.
     */
    private fun getGroupChildIds(context: Context): ConversationIdSet? {
        val prefKey = context.getString(R.string.notifications_group_children_key)
        val groupChildIdsText = BuglePrefs.getApplicationPrefs().getString(prefKey, "")
        return if (!TextUtils.isEmpty(groupChildIdsText)) {
            ConversationIdSet.createSet(groupChildIdsText)
        } else {
            null
        }
    }

    /**
     * Records the conversation ids of the currently active grouped notifications.
     */
    private fun writeGroupChildIds(context: Context,
        childIds: ConversationIdSet) {
        val oldChildIds = getGroupChildIds(context)
        if (childIds == oldChildIds) {
            return
        }
        val prefKey = context.getString(R.string.notifications_group_children_key)
        BuglePrefs.getApplicationPrefs().putString(prefKey, childIds.getDelimitedString())
    }

    /**
     * Reset the timer for a notification ding on a particular conversation or all conversations.
     */
    @JvmStatic
    fun resetLastMessageDing(conversationId: String?) {
        synchronized(mLock) {
            if (TextUtils.isEmpty(conversationId)) {
                // reset all conversation dings
                sLastMessageDingTime.clear()
            } else {
                sLastMessageDingTime.remove(conversationId!!)
            }
        }
    }

    @JvmStatic
    fun notifyEmergencySmsFailed(emergencyNumber: String?,
        conversationId: String?) {
        val context: Context = Factory.get().applicationContext

        val line1 = MessageNotificationState.applyWarningTextColor(context,
            context.getString(R.string.notification_emergency_send_failure_line1,
                emergencyNumber))
        val line2 = context.getString(R.string.notification_emergency_send_failure_line2,
            emergencyNumber)
        val destinationIntent = UIIntents.get()
            .getPendingIntentForConversationActivity(context, conversationId, null /* draft */)

        val builder = NotificationCompat.Builder(context, NotificationsUtil.DEFAULT_CHANNEL_ID)
        builder.setTicker(line1)
            .setContentTitle(line1)
            .setContentText(line2)
            .setStyle(NotificationCompat.BigTextStyle(builder).bigText(line2))
            .setSmallIcon(R.drawable.ic_failed_light)
            .setContentIntent(destinationIntent)
            .setSound(UriUtil.getUriForResourceId(context, R.raw.message_failure))

        val tag = context.packageName + ":emergency_sms_error"

        NotificationsUtil.createNotificationChannelGroup(context,
            NotificationsUtil.CONVERSATION_GROUP_NAME,
            R.string.notification_channel_messages_title)
        NotificationsUtil.createNotificationChannel(context,
            NotificationsUtil.DEFAULT_CHANNEL_ID,
            R.string.notification_channel_messages_title,
            NotificationManager.IMPORTANCE_HIGH,
            null)
        NotificationManagerCompat.from(context).notify(
            tag,
            PendingIntentConstants.MSG_SEND_ERROR,
            builder.build())
    }

    @JvmStatic
    fun isWearCompanionAppInstalled(): Boolean {
        var found = false
        try {
            Factory.get().applicationContext.packageManager
                .getPackageInfo(WEARABLE_COMPANION_APP_PACKAGE, 0)
            found = true
        } catch (e: NameNotFoundException) {
            // Ignore; found is already false
        }
        return found
    }

    // This is the message string used in each line of an inboxStyle notification.
    // TODO: add attachment type
    internal fun formatInboxMessage(sender: String?,
        message: CharSequence?, attachmentUri: Uri?, attachmentType: String?): CharSequence {
        val context: Context = Factory.get().applicationContext
        val notificationSenderSpan = TextAppearanceSpan(
            context, R.style.NotificationSenderText)

        val notificationTertiaryText = TextAppearanceSpan(
            context, R.style.NotificationTertiaryText)

        val spannableStringBuilder = SpannableStringBuilder()
        if (!TextUtils.isEmpty(sender)) {
            spannableStringBuilder.append(sender)
            spannableStringBuilder.setSpan(notificationSenderSpan, 0, sender!!.length, 0)
        }
        val separator = context.getString(R.string.notification_separator)

        if (!TextUtils.isEmpty(message)) {
            if (spannableStringBuilder.length > 0) {
                spannableStringBuilder.append(separator)
            }
            val start = spannableStringBuilder.length
            spannableStringBuilder.append(message)
            spannableStringBuilder.setSpan(notificationTertiaryText, start,
                start + message!!.length, 0)
        }
        if (attachmentUri != null) {
            if (spannableStringBuilder.length > 0) {
                spannableStringBuilder.append(separator)
            }
            spannableStringBuilder.append(formatAttachmentTag(null, attachmentType))
        }
        return spannableStringBuilder
    }

    internal fun buildColonSeparatedMessage(
        title: String?, content: CharSequence?, attachmentUri: Uri?,
        attachmentType: String?): CharSequence {
        return buildBoldedMessage(title, content, attachmentUri, attachmentType,
            R.string.notification_ticker_separator)
    }

    internal fun buildSpaceSeparatedMessage(
        title: String?, content: CharSequence?, attachmentUri: Uri?,
        attachmentType: String?): CharSequence {
        return buildBoldedMessage(title, content, attachmentUri, attachmentType,
            R.string.notification_space_separator)
    }

    /**
     * buildBoldedMessage - build a formatted message where the title is bold, there's a
     * separator, then the message.
     */
    private fun buildBoldedMessage(
        title: String?, message: CharSequence?, attachmentUri: Uri?,
        attachmentType: String?,
        separatorId: Int): CharSequence {
        val context: Context = Factory.get().applicationContext
        val spanBuilder = SpannableStringBuilder()

        // Boldify the title (which is the sender's name)
        if (!TextUtils.isEmpty(title)) {
            spanBuilder.append(title)
            spanBuilder.setSpan(StyleSpan(Typeface.BOLD), 0, title!!.length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (!TextUtils.isEmpty(message)) {
            if (spanBuilder.length > 0) {
                spanBuilder.append(context.getString(separatorId))
            }
            spanBuilder.append(message)
        }
        if (attachmentUri != null) {
            if (spanBuilder.length > 0) {
                val separator = context.getString(R.string.notification_separator)
                spanBuilder.append(separator)
            }
            spanBuilder.append(formatAttachmentTag(null, attachmentType))
        }
        return spanBuilder
    }

    internal fun formatAttachmentTag(author: String?, attachmentType: String?): CharSequence {
        val context: Context = Factory.get().applicationContext
        val notificationSecondaryText = TextAppearanceSpan(
            context, R.style.NotificationSecondaryText)
        val spannableStringBuilder = SpannableStringBuilder()
        if (!TextUtils.isEmpty(author)) {
            val notificationSenderSpan = TextAppearanceSpan(
                context, R.style.NotificationSenderText)
            spannableStringBuilder.append(author)
            spannableStringBuilder.setSpan(notificationSenderSpan, 0, author!!.length, 0)
            val separator = context.getString(R.string.notification_separator)
            spannableStringBuilder.append(separator)
        }
        val start = spannableStringBuilder.length
        // The default attachment type is an image, since that's what was originally
        // supported. When there's no content type, assume it's an image.
        var message = R.string.notification_picture
        if (ContentType.isAudioType(attachmentType)) {
            message = R.string.notification_audio
        } else if (ContentType.isVideoType(attachmentType)) {
            message = R.string.notification_video
        } else if (ContentType.isVCardType(attachmentType)) {
            message = R.string.notification_vcard
        }
        spannableStringBuilder.append(context.getText(message))
        spannableStringBuilder.setSpan(notificationSecondaryText, start,
            spannableStringBuilder.length, 0)
        return spannableStringBuilder
    }

    // Logging
    const val TAG: String = LogUtil.BUGLE_NOTIFICATIONS_TAG

    // Constants to use for update.
    const val UPDATE_NONE = 0
    const val UPDATE_MESSAGES = 1
    const val UPDATE_ERRORS = 2
    const val UPDATE_ALL = UPDATE_MESSAGES + UPDATE_ERRORS

    // Constants for notification type used for audio and vibration settings.
    const val LOCAL_SMS_NOTIFICATION = 0

    // S7b L2.3c:手动重下载 MMS 通知按钮的 intent 契约(旧 RedownloadMmsAction 载体的等价物)。
    const val ACTION_MANUAL_REDOWNLOAD_MMS =
        "com.android.messaging.BugleNotifications.ACTION_MANUAL_REDOWNLOAD_MMS"
    const val EXTRA_REDOWNLOAD_MESSAGE_ID = "message_id"

    private val sPendingNotifications = HashSet<NotificationState>()

    private var sWearableImageWidth = 0
    private var sWearableImageHeight = 0
    private var sIconWidth = 0
    private var sIconHeight = 0

    private var sInitialized = false

    private val mLock = Any()

    // sLastMessageDingTime is a map between a conversation id and a time. It's used to keep track
    // of the time we last dinged a message for this conversation. When messages are coming in
    // at flurry, we don't want to over-ding the user.
    private val sLastMessageDingTime = androidx.collection.SimpleArrayMap<String, Long>()
    private var sTimeBetweenDingsMs = 0

    /**
     * This is the volume at which to play the observable-conversation notification sound,
     * expressed as a fraction of the system notification volume.
     */
    private const val OBSERVABLE_CONVERSATION_NOTIFICATION_VOLUME = 0.25f

    private const val SMS_NOTIFICATION_TAG = ":sms:"
    private const val SMS_ERROR_NOTIFICATION_TAG = ":error:"

    private const val WEARABLE_COMPANION_APP_PACKAGE = "com.google.android.wearable.app"

    @Volatile
    private var sModernNotifier: dev.bipinnatus.messaging.core.domain.MessagingNotifier? = null

    // TODO: this doesn't seem to be defined in NotificationCompat yet. Temporarily
    // define it here until it makes its way from Notification -> NotificationCompat.
    /**
     * Notification category: incoming direct message (SMS, instant message, etc.).
     */
    private const val CATEGORY_MESSAGE = "msg"
}
