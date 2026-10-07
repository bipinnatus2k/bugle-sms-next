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
import android.app.PendingIntent
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteQueryBuilder
import android.graphics.Typeface
import android.net.Uri
import android.support.v7.mms.pdu.ContentType
import android.text.Html
import android.text.Spannable
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TextAppearanceSpan
import android.text.style.URLSpan

import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationCompat.Builder
import androidx.core.app.NotificationCompat.WearableExtender
import androidx.core.app.NotificationManagerCompat

import com.android.messaging.Factory
import com.android.messaging.R
import com.android.messaging.datamodel.DatabaseHelper.ConversationParticipantsColumns
import com.android.messaging.datamodel.DatabaseHelper.ParticipantColumns
import com.android.messaging.datamodel.data.ConversationListItemData
import com.android.messaging.datamodel.data.ConversationMessageData
import com.android.messaging.datamodel.data.ConversationParticipantsData
import com.android.messaging.datamodel.data.MessageData
import com.android.messaging.datamodel.data.MessagePartData
import com.android.messaging.datamodel.data.ParticipantData
import com.android.messaging.sms.MmsUtils
import com.android.messaging.ui.UIIntents
import com.android.messaging.util.Assert
import com.android.messaging.util.AvatarUriUtil
import com.android.messaging.util.BugleGservicesKeys
import com.android.messaging.util.ConversationIdSet
import com.android.messaging.util.LogUtil
import com.android.messaging.util.NotificationsUtil
import com.android.messaging.util.PendingIntentConstants
import com.android.messaging.util.UriUtil
import com.google.common.collect.Lists

import java.util.ArrayList
import java.util.HashMap
import java.util.HashSet
import java.util.LinkedHashMap

/**
 * Notification building class for conversation messages.
 *
 * Message Notifications are built in several stages with several utility classes.
 * 1) Perform a database query and fill a data structure with information on messages and
 *    conversations which need to be notified.
 * 2) Based on the data structure choose an appropriate NotificationState subclass to
 *    represent all the notifications.
 *    -- For one or more messages in one conversation: MultiMessageNotificationState.
 *    -- For multiple messages in multiple conversations: MultiConversationNotificationState
 *
 *  A three level structure is used to coalesce the data from the database. From bottom to top:
 *  1) NotificationLineInfo - A single message that needs to be notified.
 *  2) ConversationLineInfo - A list of NotificationLineInfo in a single conversation.
 *  3) ConversationInfoList - A list of ConversationLineInfo and the total number of messages.
 *
 *  The createConversationInfoList function performs the query and creates the data structure.
 *
 *  S7b L3.3: Java -> Kotlin 忠实搬移(嵌套态四件/查询面/着色与 span 逻辑逐行保留;
 *  scanFirstNames 的同形 SQL 直读保持 L2.2 形态)。
 */
abstract class MessageNotificationState internal constructor(convList: ConversationInfoList?) :
    NotificationState(makeConversationIdSet(convList)) {
    protected var mTickerSender: String? = null
    protected var mTickerText: CharSequence? = null
    protected var mTitle: String? = null
    protected var mContent: CharSequence? = null
    protected var mAttachmentUri: Uri? = null
    protected var mAttachmentType: String? = null

    override fun getAttachmentUri(): Uri? {
        return mAttachmentUri
    }

    override fun getAttachmentType(): String? {
        return mAttachmentType
    }

    override fun getIcon(): Int {
        return R.drawable.ic_sms_light
    }

    override fun getPriority(): Int {
        // Returning PRIORITY_HIGH causes L to put up a HUD notification. Without it, the ticker
        // isn't displayed.
        return Notification.PRIORITY_HIGH
    }

    val mConvList: ConversationInfoList?

    private var mLatestReceivedTimestamp: Long = 0

    init {
        this.mConvList = convList
        mType = PendingIntentConstants.SMS_NOTIFICATION_ID
        mLatestReceivedTimestamp = java.lang.Long.MIN_VALUE
        if (convList != null) {
            for (info in convList.mConvInfos) {
                mLatestReceivedTimestamp = Math.max(mLatestReceivedTimestamp,
                    info.mReceivedTimestamp)
            }
        }
    }

    override fun getLatestReceivedTimestamp(): Long {
        return mLatestReceivedTimestamp
    }

    override fun getNumRequestCodesNeeded(): Int {
        // Get additional request codes for the Reply PendingIntent (wearables only)
        // and the DND PendingIntent.
        return super.getNumRequestCodesNeeded() + NUM_EXTRA_REQUEST_CODES_NEEDED
    }

    private fun getBaseExtraRequestCode(): Int {
        return mBaseRequestCode + super.getNumRequestCodesNeeded()
    }

    fun getReplyIntentRequestCode(): Int {
        return getBaseExtraRequestCode() + REPLY_INTENT_REQUEST_CODE_OFFSET
    }

    override fun getClearIntent(): PendingIntent? {
        return UIIntents.get().getPendingIntentForClearingNotifications(
            Factory.get().applicationContext,
            BugleNotifications.UPDATE_MESSAGES,
            mConversationIds,
            getClearIntentRequestCode())
    }

    protected fun getTitle(): String? {
        return mTitle
    }

    protected fun getTicker(): CharSequence? {
        return BugleNotifications.buildColonSeparatedMessage(
            if (mTickerSender != null) mTickerSender else mTitle,
            if (mTickerText != null) mTickerText else mContent,
            null,
            null)
    }

    /**
     * Base class for single notification events for messages. Multiple of these
     * may be grouped into a single conversation.
     */
    internal open class NotificationLineInfo {
        val mNotificationType: Int

        constructor() {
            mNotificationType = BugleNotifications.LOCAL_SMS_NOTIFICATION
        }

        constructor(notificationType: Int) {
            mNotificationType = notificationType
        }
    }

    /**
     * Information on a single chat message which should be shown in a notification.
     */
    internal class MessageLineInfo : NotificationLineInfo {
        val mText: CharSequence?
        val mAttachmentUri: Uri?
        val mAttachmentType: String?
        val mAuthorFullName: String?
        val mAuthorFirstName: String?
        val mIsManualDownloadNeeded: Boolean
        val mMessageId: String?

        constructor(isGroup: Boolean, authorFullName: String?,
            authorFirstName: String?, text: CharSequence?, attachmentUrl: Uri?,
            attachmentType: String?, isManualDownloadNeeded: Boolean,
            messageId: String?) : super(BugleNotifications.LOCAL_SMS_NOTIFICATION) {
            mAuthorFullName = authorFullName
            mAuthorFirstName = authorFirstName
            mText = text
            mAttachmentUri = attachmentUrl
            mAttachmentType = attachmentType
            mIsManualDownloadNeeded = isManualDownloadNeeded
            mMessageId = messageId
        }
    }

    /**
     * Information on all the notification messages within a single conversation.
     */
    class ConversationLineInfo(
        // Conversation id of the latest message in the notification for this merged conversation.
        val mConversationId: String,

        // True if this represents a group conversation.
        val mIsGroup: Boolean,

        // Name of the group conversation if available.
        val mGroupConversationName: String?,

        // True if this conversation's recipients includes one or more email address(es)
        // (see ConversationColumns.INCLUDE_EMAIL_ADDRESS)
        val mIncludeEmailAddress: Boolean,

        // Timestamp of the latest message
        val mReceivedTimestamp: Long,

        // Self participant id.
        val mSelfParticipantId: String?,

        // Avatar uri of sender
        val mAvatarUri: Uri?,

        // Contact uri of sender
        val mContactUri: Uri?,

        // Subscription id.
        val mSubId: Int,

        // Number of participants
        val mParticipantCount: Int,
    ) {
        // List of individual line notifications to be parsed later.
        internal val mLineInfos: MutableList<NotificationLineInfo> = ArrayList()

        // Total number of messages. Might be different that mLineInfos.size() as the number of
        // line infos is capped.
        var mTotalMessageCount = 0
            internal set

        fun getLatestMessageId(): String? {
            val messageLineInfo = getLatestMessageLineInfo()
            return messageLineInfo?.mMessageId
        }

        fun getDoesLatestMessageNeedDownload(): Boolean {
            val messageLineInfo = getLatestMessageLineInfo()
            return messageLineInfo?.mIsManualDownloadNeeded ?: false
        }

        private fun getLatestMessageLineInfo(): MessageLineInfo? {
            // The latest message is stored at index zero of the message line infos.
            return if (mLineInfos.size > 0 && mLineInfos[0] is MessageLineInfo) {
                mLineInfos[0] as MessageLineInfo
            } else {
                null
            }
        }
    }

    /**
     * Information on all the notification messages across all conversations.
     */
    class ConversationInfoList internal constructor(count: Int, infos: MutableList<ConversationLineInfo>) {
        val mMessageCount: Int = count
        val mConvInfos: MutableList<ConversationLineInfo> = infos
    }

    /**
     * Notification for multiple messages in at least 2 different conversations.
     */
    class MultiConversationNotificationState internal constructor(
        convList: ConversationInfoList, state: MessageNotificationState) : MessageNotificationState(convList) {

        val mChildren: MutableList<MessageNotificationState> = ArrayList()

        init {
            mAttachmentUri = null
            mAttachmentType = null

            // Pull the ticker title/text from the single notification
            mTickerSender = state.getTitle()
            mTitle = Factory.get().applicationContext.resources.getQuantityString(
                R.plurals.notification_new_messages,
                convList.mMessageCount, convList.mMessageCount)
            mTickerText = state.mContent

            // Create child notifications for each conversation,
            // which will be displayed (only) on a wearable device.
            for (i in convList.mConvInfos.indices) {
                val convInfo = convList.mConvInfos[i]
                if (convInfo.mLineInfos[0] !is MessageLineInfo) {
                    continue
                }
                val list = ArrayList<ConversationLineInfo>()
                list.add(convInfo)
                val childList = ConversationInfoList(convInfo.mTotalMessageCount, list)
                mChildren.add(BundledMessageNotificationState(childList, i))
            }
        }

        override fun getIcon(): Int {
            return R.drawable.ic_sms_multi_light
        }

        override fun build(builder: Builder): NotificationCompat.Style {
            builder.setContentTitle(mTitle)
            val inboxStyle: NotificationCompat.InboxStyle
            inboxStyle = NotificationCompat.InboxStyle(builder)

            val context: Context = Factory.get().applicationContext
            // enumeration_comma is defined as ", "
            val separator = context.getString(R.string.enumeration_comma)
            val senders = StringBuilder()
            var whenTs = 0L
            for (i in mConvList!!.mConvInfos.indices) {
                val convInfo = mConvList.mConvInfos[i]
                if (convInfo.mReceivedTimestamp > whenTs) {
                    whenTs = convInfo.mReceivedTimestamp
                }
                val sender: String?
                val text: CharSequence?
                val lineInfo = convInfo.mLineInfos[0]
                val messageLineInfo = lineInfo as MessageLineInfo
                if (convInfo.mIsGroup) {
                    sender = if (convInfo.mGroupConversationName!!.length >
                        MAX_CHARACTERS_IN_GROUP_NAME
                    ) {
                        truncateGroupMessageName(convInfo.mGroupConversationName)
                    } else {
                        convInfo.mGroupConversationName
                    }
                } else {
                    sender = messageLineInfo.mAuthorFullName
                }
                text = messageLineInfo.mText
                mAttachmentUri = messageLineInfo.mAttachmentUri
                mAttachmentType = messageLineInfo.mAttachmentType

                inboxStyle.addLine(BugleNotifications.formatInboxMessage(
                    sender, text, mAttachmentUri, mAttachmentType))
                if (sender != null) {
                    if (senders.length > 0) {
                        senders.append(separator)
                    }
                    senders.append(sender)
                }
            }
            // for collapsed state
            mContent = senders
            builder.setContentText(senders)
                .setTicker(getTicker())
                .setWhen(whenTs)

            return inboxStyle
        }
    }

    /**
     * Notification for multiple messages in a single conversation. Also used if there is a single
     * message in a single conversation.
     */
    open class MultiMessageNotificationState internal constructor(convList: ConversationInfoList) :
        MessageNotificationState(convList) {

        init {
            // This conversation has been accepted.
            val convInfo = convList.mConvInfos[0]

            val context: Context = Factory.get().applicationContext
            var messageInfo = convInfo.mLineInfos[0] as MessageLineInfo
            // attached photo
            mAttachmentUri = messageInfo.mAttachmentUri
            mAttachmentType = messageInfo.mAttachmentType
            mContent = messageInfo.mText

            if (mAttachmentUri != null) {
                // The default attachment type is an image, since that's what was originally
                // supported. When there's no content type, assume it's an image.
                var message = R.string.notification_picture
                if (ContentType.isAudioType(mAttachmentType)) {
                    message = R.string.notification_audio
                } else if (ContentType.isVideoType(mAttachmentType)) {
                    message = R.string.notification_video
                } else if (ContentType.isVCardType(mAttachmentType)) {
                    message = R.string.notification_vcard
                }
                val attachment = context.getString(message)
                val spanBuilder = SpannableStringBuilder()
                if (!TextUtils.isEmpty(mContent)) {
                    spanBuilder.append(mContent).append(System.lineSeparator())
                }
                val start = spanBuilder.length
                spanBuilder.append(attachment)
                spanBuilder.setSpan(StyleSpan(Typeface.ITALIC), start, spanBuilder.length,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                mContent = spanBuilder
            }
            if (convInfo.mIsGroup) {
                // When the message is part of a group, the sender's first name
                // is prepended to the message, but not for the ticker message.
                mTickerText = mContent
                mTickerSender = messageInfo.mAuthorFullName
                // append the bold name to the front of the message
                mContent = BugleNotifications.buildSpaceSeparatedMessage(
                    messageInfo.mAuthorFullName, mContent, mAttachmentUri,
                    mAttachmentType)
                mTitle = convInfo.mGroupConversationName
            } else {
                // No matter how many messages there are, since this is a 1:1, just
                // get the author full name from the first one.
                messageInfo = convInfo.mLineInfos[0] as MessageLineInfo
                mTitle = messageInfo.mAuthorFullName
            }
        }

        override fun build(builder: Builder): NotificationCompat.Style {
            builder.setContentTitle(mTitle)
                .setTicker(getTicker())

            val notifStyle: NotificationCompat.Style
            val convInfo = mConvList!!.mConvInfos[0]
            val lineInfos = convInfo.mLineInfos
            val messageCount = lineInfos.size
            // At this point, all the messages come from the same conversation. We need to load
            // the sender's avatar and then finish building the notification on a callback.

            builder.setContentText(mContent) // for collapsed state

            if (messageCount == 1) {
                val shouldShowImage = ContentType.isImageType(mAttachmentType) ||
                    ContentType.isVideoType(mAttachmentType)
                if (mAttachmentUri != null && shouldShowImage) {
                    // Show "Picture" as the content
                    val messageLineInfo = lineInfos[0] as MessageLineInfo
                    var authorFirstName: String? = messageLineInfo.mAuthorFirstName

                    // For the collapsed state, just show "picture" unless this is a
                    // group conversation. If it's a group, show the sender name and
                    // "picture".
                    val tickerTag = BugleNotifications.formatAttachmentTag(authorFirstName,
                        mAttachmentType)
                    // For 1:1 notifications don't show first name in the notification, but
                    // do show it in the ticker text
                    var pictureTag: CharSequence = tickerTag
                    if (!convInfo.mIsGroup) {
                        authorFirstName = null
                        pictureTag = BugleNotifications.formatAttachmentTag(authorFirstName,
                            mAttachmentType)
                    }
                    builder.setContentText(pictureTag)
                    builder.setTicker(tickerTag)

                    notifStyle = NotificationCompat.BigPictureStyle(builder)
                        .setSummaryText(BugleNotifications.formatInboxMessage(
                            authorFirstName,
                            null, null,
                            null)) // expanded state, just show sender
                } else {
                    notifStyle = NotificationCompat.BigTextStyle(builder)
                        .bigText(mContent)
                }
            } else {
                // We've got multiple messages for the same sender.
                // Starting with the oldest new message, display the full text of each message.
                // Begin a line for each subsequent message.
                val buf = SpannableStringBuilder()

                for (i in lineInfos.indices.reversed()) {
                    val info = lineInfos[i]
                    val messageLineInfo = info as MessageLineInfo
                    mAttachmentUri = messageLineInfo.mAttachmentUri
                    mAttachmentType = messageLineInfo.mAttachmentType
                    var text = messageLineInfo.mText
                    if (!TextUtils.isEmpty(text) || mAttachmentUri != null) {
                        text = if (convInfo.mIsGroup) {
                            // append the bold name to the front of the message
                            BugleNotifications.buildSpaceSeparatedMessage(
                                messageLineInfo.mAuthorFullName, text, mAttachmentUri,
                                mAttachmentType)
                        } else {
                            BugleNotifications.buildSpaceSeparatedMessage(
                                null, text, mAttachmentUri, mAttachmentType)
                        }
                        buf.append(text)
                        if (i > 0) {
                            buf.append('\n')
                        }
                    }
                }

                // Show a single notification -- big style with the text of all the messages
                notifStyle = NotificationCompat.BigTextStyle(builder).bigText(buf)
            }
            builder.setWhen(convInfo.mReceivedTimestamp)
            return notifStyle
        }
    }

    /**
     * Notification for one or more messages in a single conversation, which is bundled together
     * with notifications for other conversations on a wearable device.
     */
    class BundledMessageNotificationState internal constructor(convList: ConversationInfoList,
        val mGroupOrder: Int) : MultiMessageNotificationState(convList)

    companion object {
        // Logging
        internal val TAG = LogUtil.BUGLE_NOTIFICATIONS_TAG

        private const val MAX_MESSAGES_IN_WEARABLE_PAGE = 20

        private const val MAX_CHARACTERS_IN_GROUP_NAME = 30

        private const val REPLY_INTENT_REQUEST_CODE_OFFSET = 0
        private const val NUM_EXTRA_REQUEST_CODES_NEEDED = 1

        private fun makeConversationIdSet(convList: ConversationInfoList?): ConversationIdSet? {
            var set: ConversationIdSet? = null
            if (convList != null && convList.mConvInfos != null && convList.mConvInfos.isNotEmpty()) {
                set = ConversationIdSet()
                for (info in convList.mConvInfos) {
                    set.add(info.mConversationId)
                }
            }
            return set
        }

        /**
         * Truncate group conversation name to be displayed in the notifications. This either truncates
         * the entire group name or finds the last comma in the available length and truncates the name
         * at that point
         */
        private fun truncateGroupMessageName(conversationName: String): String {
            var endIndex = MAX_CHARACTERS_IN_GROUP_NAME
            for (i in MAX_CHARACTERS_IN_GROUP_NAME downTo 0) {
                // The dividing marker should stay consistent with ConversationListItemData.DIVIDER_TEXT
                if (conversationName[i] == ',') {
                    endIndex = i
                    break
                }
            }
            return conversationName.substring(0, endIndex) + '\u2026'
        }

        private fun firstNameUsedMoreThanOnce(
            map: HashMap<String, Int>?, firstName: String?): Boolean {
            if (map == null) {
                return false
            }
            if (firstName == null) {
                return false
            }
            val count: Int? = map[firstName]
            return if (count != null) {
                count > 1
            } else {
                false
            }
        }

        private fun scanFirstNames(conversationId: String?): HashMap<String, Int> {
            // S7b L2.2:MessagingContentProvider 删除——原 participants URI 查询(CONVERSATION_
            // PARTICIPANTS_QUERY_CODE:participants WHERE _id IN(conversations_participants 按
            // conversation_id UNION self participants))改为同形 SQL 直读 legacy 连接
            // (DatabaseWrapper;本类其余读点本就走 db.query 同基座,生产 dormant/测试在岗)。
            val db = DataModel.get().getDatabase()
            val builder = SQLiteQueryBuilder()
            builder.tables = DatabaseHelper.PARTICIPANTS_TABLE
            builder.appendWhere(ParticipantColumns._ID + " IN ( " + "SELECT " +
                ConversationParticipantsColumns.PARTICIPANT_ID + " AS " +
                ParticipantColumns._ID +
                " FROM " + DatabaseHelper.CONVERSATION_PARTICIPANTS_TABLE +
                " WHERE " + ConversationParticipantsColumns.CONVERSATION_ID +
                " =? UNION SELECT " + ParticipantColumns._ID + " FROM " +
                DatabaseHelper.PARTICIPANTS_TABLE + " WHERE " +
                ParticipantColumns.SUB_ID + " != " +
                ParticipantData.OTHER_THAN_SELF_SUB_ID + " )")
            val participantsData = ConversationParticipantsData()

            @Suppress("UNCHECKED_CAST")
            val queryArgs = arrayOf(conversationId) as Array<String>
            db.query(builder,
                ParticipantData.ParticipantsQuery.PROJECTION, null,
                queryArgs, null, null, null, null).use { participantsCursor ->
                participantsData.bind(participantsCursor)
            }

            val iter = participantsData.iterator()

            val firstNames = HashMap<String, Int>()
            var seenSelf = false
            while (iter.hasNext()) {
                val participant = iter.next()
                // Make sure we only add the self participant once
                if (participant.isSelf()) {
                    if (seenSelf) {
                        continue
                    } else {
                        seenSelf = true
                    }
                }

                val firstName = participant.getFirstName() ?: continue

                val currentCount: Int = firstNames.getOrDefault(firstName, 0)
                firstNames[firstName] = currentCount + 1
            }
            return firstNames
        }

        // Essentially, we're building a list of the past 20 messages for this conversation to display
        // on the wearable.
        @JvmStatic
        fun buildConversationPageForWearable(conversationId: String,
            participantCount: Int): Notification? {
            var participantCount = participantCount
            val context: Context = Factory.get().applicationContext

            // Limit the number of messages to show. We just want enough to provide context for the
            // notification. Fetch one more than we need, so we can tell if there are more messages
            // before the one we're showing.
            // TODO: in the query, a multipart message will contain a row for each part.
            // We might need a smarter GROUP_BY. On the other hand, we might want to show each of the
            // parts as separate messages on the wearable.
            val limit = MAX_MESSAGES_IN_WEARABLE_PAGE + 1

            val messages = Lists.newArrayList<CharSequence>()
            var hasSeenMessagesBeforeNotification = false
            var convMessageCursor: Cursor? = null
            try {
                val db = DataModel.get().getDatabase()

                val queryArgs = arrayOf(conversationId)
                val convPageSql = ConversationMessageData.getWearableQuerySql() + " LIMIT " +
                    limit
                convMessageCursor = db.rawQuery(
                    convPageSql,
                    queryArgs)

                if (convMessageCursor == null || !convMessageCursor.moveToFirst()) {
                    return null
                }
                val convMessageData =
                    ConversationMessageData()

                val firstNames = scanFirstNames(conversationId)
                do {
                    convMessageData.bind(convMessageCursor)

                    val authorFullName = convMessageData.getSenderFullName()
                    val authorFirstName = convMessageData.getSenderFirstName()
                    var text = convMessageData.getText()

                    val isSmsPushNotification = convMessageData.getIsMmsNotification()

                    // if auto-download was off to show a message to tap to download the message. We
                    // might need to get that working again.
                    if (isSmsPushNotification && text != null) {
                        text = convertHtmlAndStripUrls(text).toString()
                    }
                    // Skip messages without any content
                    if (TextUtils.isEmpty(text) && !convMessageData.hasAttachments()) {
                        continue
                    }
                    // Track whether there are messages prior to the one(s) shown in the notification.
                    if (convMessageData.getIsSeen()) {
                        hasSeenMessagesBeforeNotification = true
                    }

                    val usedMoreThanOnce = firstNameUsedMoreThanOnce(
                        firstNames, authorFirstName)
                    var displayName = if (usedMoreThanOnce) authorFullName else authorFirstName
                    if (TextUtils.isEmpty(displayName)) {
                        if (convMessageData.getIsIncoming()) {
                            displayName = convMessageData.getSenderDisplayDestination()
                            if (TextUtils.isEmpty(displayName)) {
                                displayName = context.getString(R.string.unknown_sender)
                            }
                        } else {
                            displayName = context.getString(R.string.unknown_self_participant)
                        }
                    }

                    var attachmentUri: Uri? = null
                    var attachmentType: String? = null
                    val attachments = convMessageData.getAttachments()
                    for (messagePartData in attachments) {
                        // Look for the first attachment that's not the text piece.
                        if (!messagePartData.isText()) {
                            attachmentUri = messagePartData.getContentUri()
                            attachmentType = messagePartData.getContentType()
                            break
                        }
                    }

                    val message = BugleNotifications.buildSpaceSeparatedMessage(
                        displayName, text, attachmentUri, attachmentType)
                    messages.add(message)
                } while (convMessageCursor.moveToNext())

                // If there is no conversation history prior to what is already visible in the main
                // notification, there's no need to include the conversation log, too.
                val maxMessagesInNotification = getMaxMessagesInConversationNotification()
                if (!hasSeenMessagesBeforeNotification && messages.size <= maxMessagesInNotification) {
                    return null
                }

                val bigText = SpannableStringBuilder()
                // There is at least 1 message prior to the first one that we're going to show.
                // Indicate this by inserting an ellipsis at the beginning of the conversation log.
                if (convMessageCursor.count == limit) {
                    bigText.append(context.getString(R.string.ellipsis) + "\n\n")
                    if (messages.size > MAX_MESSAGES_IN_WEARABLE_PAGE) {
                        messages.removeAt(messages.size - 1)
                    }
                }
                // Messages are sorted in descending timestamp order, so iterate backwards
                // to get them back in ascending order for display purposes.
                for (i in messages.indices.reversed()) {
                    bigText.append(messages[i])
                    if (i > 0) {
                        bigText.append("\n\n")
                    }
                }
                ++participantCount // Add in myself

                if (participantCount > 2) {
                    val statusText = SpannableString(
                        context.resources.getQuantityString(R.plurals.wearable_participant_count,
                            participantCount, participantCount))
                    statusText.setSpan(ForegroundColorSpan(context.resources.getColor(
                        R.color.wearable_notification_participants_count)), 0, statusText.length,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                    bigText.append("\n\n").append(statusText)
                }

                val notifBuilder = NotificationCompat.Builder(context,
                    NotificationsUtil.DEFAULT_CHANNEL_ID)
                val notifStyle =
                    NotificationCompat.BigTextStyle(notifBuilder).bigText(bigText)
                notifBuilder.setStyle(notifStyle)

                val wearableExtender = WearableExtender()
                wearableExtender.setStartScrollBottom(true)
                notifBuilder.extend(wearableExtender)

                return notifBuilder.build()
            } finally {
                convMessageCursor?.close()
            }
        }

        /**
         * Performs a query on the database.
         */
        private fun createConversationInfoList(): ConversationInfoList? {
            // Map key is conversation id. We use LinkedHashMap to ensure that entries are iterated in
            // the same order they were originally added. We scan unseen messages from newest to oldest,
            // so the corresponding conversations are added in that order, too.
            val convLineInfos = LinkedHashMap<String, ConversationLineInfo>()
            var messageCount = 0

            var convMessageCursor: Cursor? = null
            try {
                val context: Context = Factory.get().applicationContext
                val db = DataModel.get().getDatabase()

                convMessageCursor = db.rawQuery(
                    ConversationMessageData.getNotificationQuerySql(),
                    null)

                if (convMessageCursor != null && convMessageCursor.moveToFirst()) {
                    LogUtil.v(TAG, "MessageNotificationState: Found unseen message notifications.")
                    val convMessageData =
                        ConversationMessageData()

                    var firstNames: HashMap<String, Int>? = null
                    var conversationIdForFirstNames: String? = null
                    var groupConversationName: String? = null
                    val maxMessages = getMaxMessagesInConversationNotification()

                    do {
                        convMessageData.bind(convMessageCursor)

                        // First figure out if this is a valid message.
                        var authorFullName = convMessageData.getSenderFullName()
                        var authorFirstName = convMessageData.getSenderFirstName()
                        val messageText = convMessageData.getText()

                        val convId = convMessageData.getConversationId()
                        val messageId = convMessageData.getMessageId()

                        var text: CharSequence? = messageText
                        val isManualDownloadNeeded = convMessageData.getIsMmsNotification()
                        if (isManualDownloadNeeded) {
                            // Don't try and convert the text from html if it's sms and not a sms push
                            // notification.
                            Assert.equals(MessageData.BUGLE_STATUS_INCOMING_YET_TO_MANUAL_DOWNLOAD,
                                convMessageData.getStatus())
                            text = context.resources.getString(
                                R.string.message_title_manual_download)
                        }
                        var currConvInfo = convLineInfos[convId]
                        if (currConvInfo == null) {
                            val convData =
                                ConversationListItemData.getExistingConversation(db, convId)
                            val subId = BugleDatabaseOperations.getSelfSubscriptionId(db,
                                convData!!.getSelfId())
                            groupConversationName = convData.getName()
                            val avatarUri = AvatarUriUtil.createAvatarUri(
                                convMessageData.getSenderProfilePhotoUri(),
                                convMessageData.getSenderFullName(),
                                convMessageData.getSenderNormalizedDestination(),
                                convMessageData.getSenderContactLookupKey())
                            currConvInfo = ConversationLineInfo(convId!!,
                                convData.getIsGroup(),
                                groupConversationName,
                                convData.getIncludeEmailAddress(),
                                convMessageData.getReceivedTimeStamp(),
                                convData.getSelfId(),
                                avatarUri,
                                convMessageData.getSenderContactLookupUri(),
                                subId,
                                convData.getParticipantCount())
                            convLineInfos[convId] = currConvInfo
                        }
                        // Prepare the message line
                        if (currConvInfo.mTotalMessageCount < maxMessages) {
                            if (currConvInfo.mIsGroup) {
                                if (authorFirstName == null) {
                                    // authorFullName might be null as well. In that case, we won't
                                    // show an author. That is better than showing all the group
                                    // names again on the 2nd line.
                                    authorFirstName = authorFullName
                                }
                            } else {
                                // don't recompute this if we don't need to
                                if (!TextUtils.equals(conversationIdForFirstNames, convId)) {
                                    firstNames = scanFirstNames(convId)
                                    conversationIdForFirstNames = convId
                                }
                                if (firstNames != null) {
                                    val count = firstNames[authorFirstName]
                                    if (count != null && count > 1) {
                                        authorFirstName = authorFullName
                                    }
                                }

                                if (authorFullName == null) {
                                    authorFullName = groupConversationName
                                }
                                if (authorFirstName == null) {
                                    authorFirstName = groupConversationName
                                }
                            }
                            val subjectText = MmsUtils.cleanseMmsSubject(
                                context.resources,
                                convMessageData.getMmsSubject())
                            if (!TextUtils.isEmpty(subjectText)) {
                                val subjectLabel =
                                    context.getString(R.string.subject_label)
                                val spanBuilder =
                                    SpannableStringBuilder()

                                spanBuilder.append(context.getString(R.string.notification_subject,
                                    subjectLabel, subjectText))
                                spanBuilder.setSpan(TextAppearanceSpan(
                                    context, R.style.NotificationSubjectText), 0,
                                    subjectLabel.length,
                                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                                if (!TextUtils.isEmpty(text)) {
                                    // Now add the actual message text below the subject header.
                                    spanBuilder.append(System.lineSeparator().toString() + text)
                                }
                                text = spanBuilder
                            }
                            // If we've got attachments, find the best one. If one of the messages is
                            // a photo, save the url so we'll display a big picture notification.
                            // Otherwise, show the first one we find.
                            var attachmentUri: Uri? = null
                            var attachmentType: String? = null
                            val messagePartData =
                                getMostInterestingAttachment(convMessageData)
                            if (messagePartData != null) {
                                attachmentUri = messagePartData.getContentUri()
                                attachmentType = messagePartData.getContentType()
                            }
                            currConvInfo.mLineInfos.add(MessageLineInfo(currConvInfo.mIsGroup,
                                authorFullName, authorFirstName, text,
                                attachmentUri, attachmentType, isManualDownloadNeeded, messageId))
                        }
                        messageCount++
                        currConvInfo.mTotalMessageCount++
                    } while (convMessageCursor.moveToNext())
                }
            } finally {
                convMessageCursor?.close()
            }
            return if (convLineInfos.isEmpty()) {
                null
            } else {
                ConversationInfoList(messageCount,
                    ArrayList(convLineInfos.values))
            }
        }

        /**
         * Scans all the attachments for a message and returns the most interesting one that we'll
         * show in a notification. By order of importance, in case there are multiple attachments:
         *      1- an image (because we can show the image as a BigPictureNotification)
         *      2- a video (because we can show a video frame as a BigPictureNotification)
         *      3- a vcard
         *      4- an audio attachment
         * @return MessagePartData for the most interesting part. Can be null.
         */
        private fun getMostInterestingAttachment(
            convMessageData: ConversationMessageData): MessagePartData? {
            val attachments = convMessageData.getAttachments()

            var imagePart: MessagePartData? = null
            var audioPart: MessagePartData? = null
            var vcardPart: MessagePartData? = null
            var videoPart: MessagePartData? = null

            // 99.99% of the time there will be 0 or 1 part, since receiving slideshows is so
            // uncommon.

            // Remember the first of each type of part.
            for (messagePartData in attachments) {
                if (messagePartData.isImage() && imagePart == null) {
                    imagePart = messagePartData
                }
                if (messagePartData.isVideo() && videoPart == null) {
                    videoPart = messagePartData
                }
                if (messagePartData.isVCard() && vcardPart == null) {
                    vcardPart = messagePartData
                }
                if (messagePartData.isAudio() && audioPart == null) {
                    audioPart = messagePartData
                }
            }
            if (imagePart != null) {
                return imagePart
            } else if (videoPart != null) {
                return videoPart
            } else if (audioPart != null) {
                return audioPart
            } else if (vcardPart != null) {
                return vcardPart
            }
            return null
        }

        private fun getMaxMessagesInConversationNotification(): Int {
            return if (!BugleNotifications.isWearCompanionAppInstalled()) {
                BugleGservicesKeys.MAX_MESSAGES_IN_CONVERSATION_NOTIFICATION_DEFAULT
            } else {
                BugleGservicesKeys.MAX_MESSAGES_IN_CONVERSATION_NOTIFICATION_WITH_WEARABLE_DEFAULT
            }
        }

        /**
         * Scans the database for messages that need to go into notifications. Creates the appropriate
         * MessageNotificationState depending on if there are multiple senders, or
         * messages from one sender.
         * @return NotificationState for the notification created.
         */
        @JvmStatic
        fun getNotificationState(): NotificationState? {
            var state: MessageNotificationState? = null
            val convList = createConversationInfoList()

            if (convList == null || convList.mConvInfos.size == 0) {
                LogUtil.v(TAG, "MessageNotificationState: No unseen notifications")
            } else {
                val convInfo = convList.mConvInfos[0]
                state = MultiMessageNotificationState(convList)

                if (convList.mConvInfos.size > 1) {
                    // We've got notifications across multiple conversations. Pass in the notification
                    // we just built of the most recent notification so we can use that to show the
                    // user the new message in the ticker.
                    state = MultiConversationNotificationState(convList, state)
                } else {
                    // For now, only show avatars for notifications for a single conversation.
                    if (convInfo.mAvatarUri != null) {
                        if (state!!.mParticipantAvatarsUris == null) {
                            state.mParticipantAvatarsUris = ArrayList(1)
                        }
                        state.mParticipantAvatarsUris!!.add(convInfo.mAvatarUri!!)
                    }
                    if (convInfo.mContactUri != null) {
                        if (state!!.mParticipantContactUris == null) {
                            state.mParticipantContactUris = ArrayList(1)
                        }
                        state.mParticipantContactUris!!.add(convInfo.mContactUri!!)
                    }
                }
            }
            if (state != null) {
                LogUtil.v(TAG, "MessageNotificationState: Notification state created"
                    + ", title = " +
                    (if (state.mTickerSender != null) state.mTickerSender else state.mTitle)
                    + ", content = " +
                    (if (state.mTickerText != null) state.mTickerText else state.mContent))
            }
            return state
        }

        private fun convertHtmlAndStripUrls(s: String): CharSequence {
            val text = Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY)
            if (text is Spannable) {
                stripUrls(text)
            }
            return text
        }

        // Since we don't want to show URLs in notifications, a function
        // to remove them in place.
        private fun stripUrls(text: Spannable) {
            val spans = text.getSpans(0, text.length, URLSpan::class.java)
            for (span in spans) {
                text.removeSpan(span)
            }
        }

        @JvmStatic
        internal fun applyWarningTextColor(context: Context,
            text: CharSequence?): CharSequence? {
            if (text == null) {
                return null
            }
            val spanBuilder = SpannableStringBuilder()
            spanBuilder.append(text)
            spanBuilder.setSpan(ForegroundColorSpan(context.resources.getColor(
                R.color.notification_warning_color, context.theme)), 0, text.length,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            return spanBuilder
        }

        /**
         * Check for failed messages and post notifications as needed.
         * TODO: Rewrite this as a NotificationState.
         */
        @JvmStatic
        fun checkFailedMessages() {
            val db = DataModel.get().getDatabase()

            db.query(DatabaseHelper.MESSAGES_TABLE,
                MessageData.getProjection(),
                NotificationState.FailedMessageQuery.FAILED_MESSAGES_WHERE_CLAUSE,
                null /*selectionArgs*/,
                null /*groupBy*/,
                null /*having*/,
                NotificationState.FailedMessageQuery.FAILED_ORDER_BY).use { messageDataCursor ->
                val context: Context = Factory.get().applicationContext
                val resources = context.resources
                val notificationManager =
                    NotificationManagerCompat.from(context)
                val messageData = MessageData()

                val conversationsWithFailedMessages = HashSet<String>()

                // track row ids in case we want to display something that requires this
                // information
                val failedMessages = ArrayList<Int>()

                var cursorPosition = -1

                messageDataCursor.moveToPosition(-1)
                while (messageDataCursor.moveToNext()) {
                    messageData.bind(messageDataCursor)

                    val conversationId = messageData.getConversationId()
                    if (DataModel.get().isNewMessageObservable(conversationId)) {
                        // Don't post a system notification for an observable conversation
                        // because we already show an angry red annotation in the conversation
                        // itself or in the conversation preview snippet.
                        continue
                    }

                    cursorPosition = messageDataCursor.position
                    failedMessages.add(cursorPosition)
                    conversationsWithFailedMessages.add(conversationId!!)
                }

                if (LogUtil.isLoggable(TAG, LogUtil.DEBUG)) {
                    LogUtil.d(TAG, "Found " + failedMessages.size + " failed messages")
                }
                if (failedMessages.size > 0) {
                    val builder = Builder(context,
                        NotificationsUtil.DEFAULT_CHANNEL_ID)

                    var line1: CharSequence?
                    var line2: CharSequence?
                    var conversationIds: ConversationIdSet? = null
                    val destinationIntent: PendingIntent
                    if (failedMessages.size == 1) {
                        messageDataCursor.moveToPosition(cursorPosition)
                        messageData.bind(messageDataCursor)
                        val conversationId = messageData.getConversationId()

                        // We have a single conversation, go directly to that conversation.
                        destinationIntent = UIIntents.get()
                            .getPendingIntentForConversationActivity(context,
                                conversationId,
                                null /*draft*/)

                        conversationIds = ConversationIdSet.createSet(conversationId)

                        val failedMessgeSnippet = messageData.getMessageText()
                        val failureStringId: Int
                        if (messageData.getStatus() ==
                            MessageData.BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED
                        ) {
                            failureStringId =
                                R.string.notification_download_failures_line1_singular
                        } else {
                            failureStringId = R.string.notification_send_failures_line1_singular
                        }
                        line1 = resources.getString(failureStringId)
                        line2 = failedMessgeSnippet
                    } else {
                        // We have notifications for multiple conversation, go to the conversation
                        // list.
                        destinationIntent = UIIntents.get()
                            .getPendingIntentForConversationListActivity(context)

                        val line1StringId: Int
                        val line2PluralsId: Int
                        if (messageData.getStatus() ==
                            MessageData.BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED
                        ) {
                            line1StringId =
                                R.string.notification_download_failures_line1_plural
                            line2PluralsId = R.plurals.notification_download_failures
                        } else {
                            line1StringId = R.string.notification_send_failures_line1_plural
                            line2PluralsId = R.plurals.notification_send_failures
                        }
                        line1 = resources.getString(line1StringId)
                        line2 = resources.getQuantityString(
                            line2PluralsId,
                            conversationsWithFailedMessages.size,
                            failedMessages.size,
                            conversationsWithFailedMessages.size)
                    }
                    line1 = applyWarningTextColor(context, line1)
                    line2 = applyWarningTextColor(context, line2)

                    val pendingIntentForDelete =
                        UIIntents.get().getPendingIntentForClearingNotifications(
                            context,
                            BugleNotifications.UPDATE_ERRORS,
                            conversationIds,
                            0)

                    builder
                        .setContentTitle(line1)
                        .setTicker(line1)
                        .setWhen(System.currentTimeMillis())
                        .setSmallIcon(R.drawable.ic_failed_light)
                        .setDeleteIntent(pendingIntentForDelete)
                        .setContentIntent(destinationIntent)
                        .setSound(UriUtil.getUriForResourceId(context, R.raw.message_failure))
                    builder.setContentText(line2)

                    notificationManager.notify(
                        BugleNotifications.buildNotificationTag(
                            PendingIntentConstants.MSG_SEND_ERROR, null),
                        PendingIntentConstants.MSG_SEND_ERROR,
                        builder.build())
                } else {
                    notificationManager.cancel(
                        BugleNotifications.buildNotificationTag(
                            PendingIntentConstants.MSG_SEND_ERROR, null),
                        PendingIntentConstants.MSG_SEND_ERROR)
                }
            }
        }
    }
}
