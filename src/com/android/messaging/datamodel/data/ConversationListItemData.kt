/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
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

package com.android.messaging.datamodel.data

import android.database.Cursor
import android.net.Uri
import android.provider.BaseColumns
import android.provider.ContactsContract
import android.text.TextUtils

import com.android.messaging.datamodel.DatabaseHelper
import com.android.messaging.datamodel.DatabaseHelper.ConversationColumns
import com.android.messaging.datamodel.DatabaseHelper.MessageColumns
import com.android.messaging.datamodel.DatabaseHelper.ParticipantColumns
import com.android.messaging.datamodel.DatabaseWrapper
import com.android.messaging.util.Assert
import com.android.messaging.util.Dates
import com.google.common.base.Joiner

import java.util.ArrayList
import java.util.List

/**
 * Class wrapping the conversation list view used to display each item in conversation list
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移。CONVERSATION_LIST_VIEW_SQL(主列表视图,DatabaseHelper
 * 建视图列表引用)与 PROJECTION 逐字节保留(SchemaParityTest 裁判)。
 */
class ConversationListItemData {
    private var mConversationId: String? = null
    private var mName: String? = null
    private var mIcon: String? = null
    private var mIsRead = false
    private var mTimestamp: Long = 0
    private var mSnippetText: String? = null
    private var mPreviewUri: Uri? = null
    private var mPreviewContentType: String? = null
    private var mParticipantContactId: Long = 0
    private var mParticipantLookupKey: String? = null
    private var mOtherParticipantNormalizedDestination: String? = null
    private var mSelfId: String? = null
    private var mParticipantCount = 0
    private var mIncludeEmailAddress = false
    private var mMessageStatus = 0
    private var mMessageRawTelephonyStatus = 0
    private var mShowDraft = false
    private var mDraftPreviewUri: Uri? = null
    private var mDraftPreviewContentType: String? = null
    private var mDraftSnippetText: String? = null
    private var mIsArchived = false
    private var mSubject: String? = null
    private var mDraftSubject: String? = null
    private var mSnippetSenderFirstName: String? = null
    private var mSnippetSenderDisplayDestination: String? = null
    private var mIsEnterprise = false

    fun bind(cursor: Cursor) {
        bind(cursor, false)
    }

    fun bind(cursor: Cursor, ignoreDraft: Boolean) {
        mConversationId = cursor.getString(INDEX_ID)
        mName = cursor.getString(INDEX_CONVERSATION_NAME)
        mIcon = cursor.getString(INDEX_CONVERSATION_ICON)
        mSnippetText = cursor.getString(INDEX_SNIPPET_TEXT)
        mTimestamp = cursor.getLong(INDEX_SORT_TIMESTAMP)
        mIsRead = cursor.getInt(INDEX_READ) == 1
        val previewUriString = cursor.getString(INDEX_PREVIEW_URI)
        mPreviewUri = if (TextUtils.isEmpty(previewUriString)) null else Uri.parse(previewUriString)
        mPreviewContentType = cursor.getString(INDEX_PREVIEW_CONTENT_TYPE)
        mParticipantContactId = cursor.getLong(INDEX_PARTICIPANT_CONTACT_ID)
        mParticipantLookupKey = cursor.getString(INDEX_PARTICIPANT_LOOKUP_KEY)
        mOtherParticipantNormalizedDestination = cursor.getString(
            INDEX_OTHER_PARTICIPANT_NORMALIZED_DESTINATION)
        mSelfId = cursor.getString(INDEX_SELF_ID)
        mParticipantCount = cursor.getInt(INDEX_PARTICIPANT_COUNT)
        mIncludeEmailAddress = cursor.getInt(INDEX_INCLUDE_EMAIL_ADDRESS) == 1
        mMessageStatus = cursor.getInt(INDEX_MESSAGE_STATUS)
        mMessageRawTelephonyStatus = cursor.getInt(INDEX_MESSAGE_RAW_TELEPHONY_STATUS)
        if (!ignoreDraft) {
            mShowDraft = cursor.getInt(INDEX_SHOW_DRAFT) == 1
            val draftPreviewUriString = cursor.getString(INDEX_DRAFT_PREVIEW_URI)
            mDraftPreviewUri = if (TextUtils.isEmpty(draftPreviewUriString)) {
                null
            } else {
                Uri.parse(draftPreviewUriString)
            }
            mDraftPreviewContentType = cursor.getString(INDEX_DRAFT_PREVIEW_CONTENT_TYPE)
            mDraftSnippetText = cursor.getString(INDEX_DRAFT_SNIPPET_TEXT)
            mDraftSubject = cursor.getString(INDEX_DRAFT_SUBJECT_TEXT)
        } else {
            mShowDraft = false
            mDraftPreviewUri = null
            mDraftPreviewContentType = null
            mDraftSnippetText = null
            mDraftSubject = null
        }

        mIsArchived = cursor.getInt(INDEX_ARCHIVE_STATUS) == 1
        mSubject = cursor.getString(INDEX_SUBJECT_TEXT)
        mSnippetSenderFirstName = cursor.getString(INDEX_SNIPPET_SENDER_FIRST_NAME)
        mSnippetSenderDisplayDestination =
            cursor.getString(INDEX_SNIPPET_SENDER_DISPLAY_DESTINATION)
        mIsEnterprise = cursor.getInt(INDEX_IS_ENTERPRISE) == 1
    }

    fun getConversationId(): String? {
        return mConversationId
    }

    fun getName(): String? {
        return mName
    }

    fun getIcon(): String? {
        return mIcon
    }

    fun getIsRead(): Boolean {
        return mIsRead
    }

    fun getFormattedTimestamp(): String {
        return Dates.getConversationTimeString(mTimestamp).toString()
    }

    fun getTimestamp(): Long {
        return mTimestamp
    }

    fun getSnippetText(): String? {
        return mSnippetText
    }

    fun getPreviewUri(): Uri? {
        return mPreviewUri
    }

    fun getPreviewContentType(): String? {
        return mPreviewContentType
    }

    /**
      * @see ConversationColumns.PARTICIPANT_CONTACT_ID
      * @return the contact id of the participant if it is a 1:1 conversation, -1 for group.
      */
    fun getParticipantContactId(): Long {
        return mParticipantContactId
    }

    /**
     * @see ConversationColumns.IS_ENTERPRISE
     * @return whether the conversation is enterprise.
     */
    fun isEnterprise(): Boolean {
        return mIsEnterprise
    }

    fun getParticipantLookupKey(): String? {
        return mParticipantLookupKey
    }

    fun getOtherParticipantNormalizedDestination(): String? {
        return mOtherParticipantNormalizedDestination
    }

    fun getSelfId(): String? {
        return mSelfId
    }

    fun getParticipantCount(): Int {
        return mParticipantCount
    }

    fun getIsGroup(): Boolean {
        // Participant count excludes self
        return mParticipantCount > 1
    }

    fun getIncludeEmailAddress(): Boolean {
        return mIncludeEmailAddress
    }

    fun getIsFailedStatus(): Boolean {
        return (mMessageStatus == MessageData.BUGLE_STATUS_OUTGOING_FAILED ||
                mMessageStatus == MessageData.BUGLE_STATUS_OUTGOING_FAILED_EMERGENCY_NUMBER ||
                mMessageStatus == MessageData.BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED ||
                mMessageStatus == MessageData.BUGLE_STATUS_INCOMING_EXPIRED_OR_NOT_AVAILABLE)
    }

    fun getIsSendRequested(): Boolean {
        return (mMessageStatus == MessageData.BUGLE_STATUS_OUTGOING_YET_TO_SEND ||
                mMessageStatus == MessageData.BUGLE_STATUS_OUTGOING_AWAITING_RETRY ||
                mMessageStatus == MessageData.BUGLE_STATUS_OUTGOING_SENDING ||
                mMessageStatus == MessageData.BUGLE_STATUS_OUTGOING_RESENDING)
    }

    fun getIsMessageTypeOutgoing(): Boolean {
        return !MessageData.getIsIncoming(mMessageStatus)
    }

    fun getMessageRawTelephonyStatus(): Int {
        return mMessageRawTelephonyStatus
    }

    fun getMessageStatus(): Int {
        return mMessageStatus
    }

    fun getShowDraft(): Boolean {
        return mShowDraft
    }

    fun getDraftSnippetText(): String? {
        return mDraftSnippetText
    }

    fun getDraftPreviewUri(): Uri? {
        return mDraftPreviewUri
    }

    fun getDraftPreviewContentType(): String? {
        return mDraftPreviewContentType
    }

    fun getIsArchived(): Boolean {
        return mIsArchived
    }

    fun getSubject(): String? {
        return mSubject
    }

    fun getDraftSubject(): String? {
        return mDraftSubject
    }

    fun getSnippetSenderName(): String? {
        if (!TextUtils.isEmpty(mSnippetSenderFirstName)) {
            return mSnippetSenderFirstName
        }
        return mSnippetSenderDisplayDestination
    }

    class ConversationListViewColumns : BaseColumns {
        companion object {
            const val _ID = ConversationColumns._ID
            internal const val NAME = ConversationColumns.NAME
            internal const val ARCHIVE_STATUS = ConversationColumns.ARCHIVE_STATUS
            internal const val READ = MessageColumns.READ
            internal const val SORT_TIMESTAMP = ConversationColumns.SORT_TIMESTAMP
            internal const val PREVIEW_URI = ConversationColumns.PREVIEW_URI
            internal const val PREVIEW_CONTENT_TYPE = ConversationColumns.PREVIEW_CONTENT_TYPE
            internal const val SNIPPET_TEXT = ConversationColumns.SNIPPET_TEXT
            internal const val SUBJECT_TEXT = ConversationColumns.SUBJECT_TEXT
            internal const val ICON = ConversationColumns.ICON
            internal const val SHOW_DRAFT = ConversationColumns.SHOW_DRAFT
            internal const val DRAFT_SUBJECT_TEXT = ConversationColumns.DRAFT_SUBJECT_TEXT
            internal const val DRAFT_PREVIEW_URI = ConversationColumns.DRAFT_PREVIEW_URI
            internal const val DRAFT_PREVIEW_CONTENT_TYPE =
                ConversationColumns.DRAFT_PREVIEW_CONTENT_TYPE
            internal const val DRAFT_SNIPPET_TEXT = ConversationColumns.DRAFT_SNIPPET_TEXT
            internal const val PARTICIPANT_CONTACT_ID = ConversationColumns.PARTICIPANT_CONTACT_ID
            internal const val PARTICIPANT_LOOKUP_KEY = ConversationColumns.PARTICIPANT_LOOKUP_KEY
            internal const val OTHER_PARTICIPANT_NORMALIZED_DESTINATION =
                ConversationColumns.OTHER_PARTICIPANT_NORMALIZED_DESTINATION
            internal const val CURRENT_SELF_ID = ConversationColumns.CURRENT_SELF_ID
            internal const val PARTICIPANT_COUNT = ConversationColumns.PARTICIPANT_COUNT
            internal const val INCLUDE_EMAIL_ADDRESS =
                ConversationColumns.INCLUDE_EMAIL_ADDRESS
            internal const val MESSAGE_STATUS = MessageColumns.STATUS
            internal const val MESSAGE_RAW_TELEPHONY_STATUS = MessageColumns.RAW_TELEPHONY_STATUS
            internal const val MESSAGE_ID = "message_id"
            internal const val SNIPPET_SENDER_FIRST_NAME = "snippet_sender_first_name"
            internal const val SNIPPET_SENDER_DISPLAY_DESTINATION =
                "snippet_sender_display_destination"
            internal const val IS_ENTERPRISE = ConversationColumns.IS_ENTERPRISE
        }
    }

    companion object {
        /**
         * Get the name of the view for this data item
         */
        @JvmStatic
        fun getConversationListView(): String {
            return CONVERSATION_LIST_VIEW
        }

        @JvmStatic
        fun getConversationListViewSql(): String {
            return CONVERSATION_LIST_VIEW_SQL
        }

        private const val CONVERSATION_LIST_VIEW = "conversation_list_view"

        private val CONVERSATION_LIST_VIEW_PROJECTION =
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns._ID +
            " as " + ConversationListViewColumns._ID + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.NAME +
            " as " + ConversationListViewColumns.NAME + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.CURRENT_SELF_ID +
            " as " + ConversationListViewColumns.CURRENT_SELF_ID + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.ARCHIVE_STATUS +
            " as " + ConversationListViewColumns.ARCHIVE_STATUS + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.READ +
            " as " + ConversationListViewColumns.READ + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.ICON +
            " as " + ConversationListViewColumns.ICON + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.PARTICIPANT_CONTACT_ID +
            " as " + ConversationListViewColumns.PARTICIPANT_CONTACT_ID + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.PARTICIPANT_LOOKUP_KEY +
            " as " + ConversationListViewColumns.PARTICIPANT_LOOKUP_KEY + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' +
                    ConversationColumns.OTHER_PARTICIPANT_NORMALIZED_DESTINATION +
            " as " + ConversationListViewColumns.OTHER_PARTICIPANT_NORMALIZED_DESTINATION + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.SORT_TIMESTAMP +
            " as " + ConversationListViewColumns.SORT_TIMESTAMP + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.SHOW_DRAFT +
            " as " + ConversationListViewColumns.SHOW_DRAFT + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.DRAFT_SNIPPET_TEXT +
            " as " + ConversationListViewColumns.DRAFT_SNIPPET_TEXT + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.DRAFT_PREVIEW_URI +
            " as " + ConversationListViewColumns.DRAFT_PREVIEW_URI + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.DRAFT_SUBJECT_TEXT +
            " as " + ConversationListViewColumns.DRAFT_SUBJECT_TEXT + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' +
                    ConversationColumns.DRAFT_PREVIEW_CONTENT_TYPE +
            " as " + ConversationListViewColumns.DRAFT_PREVIEW_CONTENT_TYPE + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.PREVIEW_URI +
            " as " + ConversationListViewColumns.PREVIEW_URI + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.PREVIEW_CONTENT_TYPE +
            " as " + ConversationListViewColumns.PREVIEW_CONTENT_TYPE + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.PARTICIPANT_COUNT +
            " as " + ConversationListViewColumns.PARTICIPANT_COUNT + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' +
                    ConversationColumns.INCLUDE_EMAIL_ADDRESS +
            " as " + ConversationListViewColumns.INCLUDE_EMAIL_ADDRESS + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.STATUS +
            " as " + ConversationListViewColumns.MESSAGE_STATUS + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.RAW_TELEPHONY_STATUS +
            " as " + ConversationListViewColumns.MESSAGE_RAW_TELEPHONY_STATUS + ", " +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns._ID +
            " as " + ConversationListViewColumns.MESSAGE_ID + ", " +
            DatabaseHelper.PARTICIPANTS_TABLE + '.' + ParticipantColumns.FIRST_NAME +
            " as " + ConversationListViewColumns.SNIPPET_SENDER_FIRST_NAME + ", " +
            DatabaseHelper.PARTICIPANTS_TABLE + '.' + ParticipantColumns.DISPLAY_DESTINATION +
            " as " + ConversationListViewColumns.SNIPPET_SENDER_DISPLAY_DESTINATION + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.IS_ENTERPRISE +
            " as " + ConversationListViewColumns.IS_ENTERPRISE

        private val JOIN_PARTICIPANTS =
            " LEFT JOIN " + DatabaseHelper.PARTICIPANTS_TABLE + " ON (" +
            DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns.SENDER_PARTICIPANT_ID +
            '=' + DatabaseHelper.PARTICIPANTS_TABLE + '.' +
            DatabaseHelper.ParticipantColumns._ID +
            ") "

        // View that makes latest message read flag available with rest of conversation data.
        private val CONVERSATION_LIST_VIEW_SQL = "CREATE VIEW " +
            CONVERSATION_LIST_VIEW + " AS SELECT " +
            CONVERSATION_LIST_VIEW_PROJECTION + ", " +
            // Snippet not part of the base projection shared with search view
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.SNIPPET_TEXT +
            " as " + ConversationListViewColumns.SNIPPET_TEXT + ", " +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.SUBJECT_TEXT +
            " as " + ConversationListViewColumns.SUBJECT_TEXT + " " +
            " FROM " + DatabaseHelper.CONVERSATIONS_TABLE +
            " LEFT JOIN " + DatabaseHelper.MESSAGES_TABLE + " ON (" +
            DatabaseHelper.CONVERSATIONS_TABLE + '.' + ConversationColumns.LATEST_MESSAGE_ID +
            '=' + DatabaseHelper.MESSAGES_TABLE + '.' + MessageColumns._ID + ") " +
            JOIN_PARTICIPANTS +
            "ORDER BY " + DatabaseHelper.CONVERSATIONS_TABLE + '.' +
            ConversationColumns.SORT_TIMESTAMP + " DESC"

        @JvmField
        val PROJECTION = arrayOf(
            ConversationListViewColumns._ID,
            ConversationListViewColumns.NAME,
            ConversationListViewColumns.ICON,
            ConversationListViewColumns.SNIPPET_TEXT,
            ConversationListViewColumns.SORT_TIMESTAMP,
            ConversationListViewColumns.READ,
            ConversationListViewColumns.PREVIEW_URI,
            ConversationListViewColumns.PREVIEW_CONTENT_TYPE,
            ConversationListViewColumns.PARTICIPANT_CONTACT_ID,
            ConversationListViewColumns.PARTICIPANT_LOOKUP_KEY,
            ConversationListViewColumns.OTHER_PARTICIPANT_NORMALIZED_DESTINATION,
            ConversationListViewColumns.PARTICIPANT_COUNT,
            ConversationListViewColumns.CURRENT_SELF_ID,
            ConversationListViewColumns.INCLUDE_EMAIL_ADDRESS,
            ConversationListViewColumns.MESSAGE_STATUS,
            ConversationListViewColumns.SHOW_DRAFT,
            ConversationListViewColumns.DRAFT_PREVIEW_URI,
            ConversationListViewColumns.DRAFT_PREVIEW_CONTENT_TYPE,
            ConversationListViewColumns.DRAFT_SNIPPET_TEXT,
            ConversationListViewColumns.ARCHIVE_STATUS,
            ConversationListViewColumns.MESSAGE_ID,
            ConversationListViewColumns.SUBJECT_TEXT,
            ConversationListViewColumns.DRAFT_SUBJECT_TEXT,
            ConversationListViewColumns.MESSAGE_RAW_TELEPHONY_STATUS,
            ConversationListViewColumns.SNIPPET_SENDER_FIRST_NAME,
            ConversationListViewColumns.SNIPPET_SENDER_DISPLAY_DESTINATION,
            ConversationListViewColumns.IS_ENTERPRISE,
        )

        private const val INDEX_ID = 0
        private const val INDEX_CONVERSATION_NAME = 1
        private const val INDEX_CONVERSATION_ICON = 2
        private const val INDEX_SNIPPET_TEXT = 3
        private const val INDEX_SORT_TIMESTAMP = 4
        private const val INDEX_READ = 5
        private const val INDEX_PREVIEW_URI = 6
        private const val INDEX_PREVIEW_CONTENT_TYPE = 7
        private const val INDEX_PARTICIPANT_CONTACT_ID = 8
        private const val INDEX_PARTICIPANT_LOOKUP_KEY = 9
        private const val INDEX_OTHER_PARTICIPANT_NORMALIZED_DESTINATION = 10
        private const val INDEX_PARTICIPANT_COUNT = 11
        private const val INDEX_SELF_ID = 12
        private const val INDEX_INCLUDE_EMAIL_ADDRESS = 13
        private const val INDEX_MESSAGE_STATUS = 14
        private const val INDEX_SHOW_DRAFT = 15
        private const val INDEX_DRAFT_PREVIEW_URI = 16
        private const val INDEX_DRAFT_PREVIEW_CONTENT_TYPE = 17
        private const val INDEX_DRAFT_SNIPPET_TEXT = 18
        private const val INDEX_ARCHIVE_STATUS = 19
        private const val INDEX_MESSAGE_ID = 20
        private const val INDEX_SUBJECT_TEXT = 21
        private const val INDEX_DRAFT_SUBJECT_TEXT = 22
        private const val INDEX_MESSAGE_RAW_TELEPHONY_STATUS = 23
        private const val INDEX_SNIPPET_SENDER_FIRST_NAME = 24
        private const val INDEX_SNIPPET_SENDER_DISPLAY_DESTINATION = 25
        private const val INDEX_IS_ENTERPRISE = 26

        private const val DIVIDER_TEXT = ", "

        @JvmStatic
        fun hasAnyEnterpriseContact(
            participants: kotlin.collections.List<ParticipantData>,
        ): Boolean {
            for (participant in participants) {
                if (ContactsContract.Contacts.isEnterpriseContactId(participant.getContactId())) {
                    return true
                }
            }
            return false
        }

        /**
         * Get a conversation from the local DB based on the conversation id.
         *
         * @param dbWrapper       The database
         * @param conversationId  The conversation Id to read
         * @return The existing conversation or null
         */
        @JvmStatic
        fun getExistingConversation(dbWrapper: DatabaseWrapper,
            conversationId: String?): ConversationListItemData? {
            var conversation: ConversationListItemData? = null

            // Look for an existing conversation in the db with this conversation id
            dbWrapper.query(getConversationListView(),
                PROJECTION,
                ConversationColumns._ID + "=?",
                // conversationId 可为 null(原 Java 平台类型直传);null 绑定 SQL NULL,
                // 匹配零行 —— 旧语义原样。
                @Suppress("UNCHECKED_CAST")
                arrayOf(conversationId) as Array<String>,
                null, null, null).use { cursor ->
                // TODO: Should we be able to read a row from just the conversation table?
                Assert.inRange(cursor.count, 0, 1)
                if (cursor.moveToFirst()) {
                    conversation = ConversationListItemData()
                    conversation!!.bind(cursor)
                }
            }

            return conversation
        }

        @JvmStatic
        fun generateConversationName(participants: kotlin.collections.List<ParticipantData>): String {
            if (participants.size == 1) {
                // Prefer full name over first name for 1:1 conversation
                return participants[0].getDisplayName(true)
            }

            val participantNames = ArrayList<String>()
            for (participant in participants) {
                // Prefer first name over full name for group conversation
                participantNames.add(participant.getDisplayName(false))
            }

            val joiner = Joiner.on(DIVIDER_TEXT).skipNulls()
            return joiner.join(participantNames)
        }
    }
}
