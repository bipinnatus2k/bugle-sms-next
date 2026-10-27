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

package com.android.messaging.datamodel

import android.content.Context
import android.database.Cursor
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.provider.BaseColumns

import com.android.messaging.R
import com.android.messaging.datamodel.data.ConversationListItemData
import com.android.messaging.datamodel.data.MessageData
import com.android.messaging.datamodel.data.ParticipantData
import com.android.messaging.util.Assert
import com.android.messaging.util.Assert.DoesNotRunOnMainThread
import com.android.messaging.util.LogUtil

import dev.bipinnatus.messaging.core.data.LegacyDatabaseBridge

/**
 * Allows access to the SQL database.
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移。SchemaParityTest 字节级 parity 是裁判:
 * 全部建表/索引/触发器/视图 SQL(含 [ConversationImagePartsView] 与 DRAFT_PARTS_VIEW)
 * 逐字节保留;`sHelperInstance` 以 @JvmField 暴露同名字段(CharacterizationTestRule
 * 经反射重置单例,DATABASE_NAME 同理);onCreate/onUpgrade 仍为桥接后不可达的契约保留。
 * 列常量类保持 DatabaseHelper.XxxColumns 的 Java 静态嵌套形态;`_ID` 重声明为 "_id"
 * 字面量(与 BaseColumns._ID 同值——Kotlin 不继承接口静态字段,重声明使 Java/Kotlin
 * 双侧调用点零改,SQL 产物逐字节不变)。
 */
class DatabaseHelper private constructor(context: Context) : SQLiteOpenHelper(
    context, DATABASE_NAME, null, getDatabaseVersion(context), null
) {
    private val mApplicationContext: Context = context

    private val mDatabaseWrapperLock = Any()
    private var mDatabaseWrapper: DatabaseWrapper? = null  // Protected by mDatabaseWrapperLock.
    private val mUpgradeHelper = DatabaseUpgradeHelper()

    @DoesNotRunOnMainThread
    fun getDatabase(): DatabaseWrapper {
        // We prevent the main UI thread from accessing the database here since we have to allow
        // public access to this class to enable sub-packages to access data.
        // S13② 收口门:internal → public(原 DataModel.getDatabase/DataModelImpl 覆盖的
        // 纯委托腿退役,本单例 accessor 成为取数唯一通道;Java 测试源集同取此缝)。
        Assert.isNotMainThread()

        synchronized(mDatabaseWrapperLock) {
            if (mDatabaseWrapper == null) {
                // X2/Y1 ownership bridge (ADR-0001): Room (BugleDatabase) is the SOLE opener and
                // creator of bugle_db. This helper only wraps the Room-owned connection handed
                // over through LegacyDatabaseBridge; awaitHandle() blocks here (bounded, with a
                // diagnostic on timeout) until BugleApplication's bootstrap thread - or the
                // CharacterizationTestRule in tests - lands that connection. That wait IS the
                // deterministic startup barrier (phase-2 writeback blocker #2): no legacy SQL can
                // precede Room's open, because every legacy access funnels through this method.
                //
                // The phase-2 transitional fallback (open the file ourselves here when the
                // handle was missing) is GONE as of Y1 (phase-2 writeback blocker #1): it made
                // this helper a second opener of the same file and pinned a legacy connection
                // in the wrapper cache forever.
                mDatabaseWrapper =
                    DatabaseWrapper(mApplicationContext, LegacyDatabaseBridge.awaitHandle())
            }
            return mDatabaseWrapper!!
        }
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        mUpgradeHelper.onDowngrade(db, oldVersion, newVersion)
    }

    override fun onCreate(db: SQLiteDatabase) {
        // X2/Y1: unreachable dead code - Room is the sole creator of bugle_db (BugleDatabase +
        // its Callback build the equivalent tables/indexes/views/triggers/self row), and since Y1
        // removed the no-bridge fallback there is no path left that opens the file through this
        // SQLiteOpenHelper. Kept as required by the SQLiteOpenHelper contract.
        createDatabase(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // X2/Y1: unreachable dead code (see onCreate) - Room owns the schema version
        // (BugleDatabase version = database_version; migrations land with future tickets).
        // DatabaseUpgradeHelper itself is untouched.
        mUpgradeHelper.doOnUpgrade(db, oldVersion, newVersion)
    }

    /** Conversations table schema */
    class ConversationColumns : BaseColumns {
        companion object {
            const val _ID = "_id"

            /* SMS/MMS Thread ID from the system provider */
            const val SMS_THREAD_ID = "sms_thread_id"

            /* Display name for the conversation */
            const val NAME = "name"

            /* Latest Message ID for the read status to display in conversation list */
            const val LATEST_MESSAGE_ID = "latest_message_id"

            /* Latest text snippet for display in conversation list */
            const val SNIPPET_TEXT = "snippet_text"

            /* Latest text subject for display in conversation list, empty string if none exists */
            const val SUBJECT_TEXT = "subject_text"

            /* Preview Uri */
            const val PREVIEW_URI = "preview_uri"

            /* The preview uri's content type */
            const val PREVIEW_CONTENT_TYPE = "preview_content_type"

            /* If we should display the current draft snippet/preview pair or snippet/preview pair */
            const val SHOW_DRAFT = "show_draft"

            /* Latest draft text subject for display in conversation list, empty string if none exists*/
            const val DRAFT_SUBJECT_TEXT = "draft_subject_text"

            /* Latest draft text snippet for display, empty string if none exists */
            const val DRAFT_SNIPPET_TEXT = "draft_snippet_text"

            /* Draft Preview Uri, empty string if none exists */
            const val DRAFT_PREVIEW_URI = "draft_preview_uri"

            /* The preview uri's content type */
            const val DRAFT_PREVIEW_CONTENT_TYPE = "draft_preview_content_type"

            /* If this conversation is archived */
            const val ARCHIVE_STATUS = "archive_status"

            /* Timestamp for sorting purposes */
            const val SORT_TIMESTAMP = "sort_timestamp"

            /* Last read message timestamp */
            const val LAST_READ_TIMESTAMP = "last_read_timestamp"

            /* Avatar for the conversation. Could be for group of individual */
            const val ICON = "icon"

            /* Participant contact ID if this conversation has a single participant. -1 otherwise */
            const val PARTICIPANT_CONTACT_ID = "participant_contact_id"

            /* Participant lookup key if this conversation has a single participant. null otherwise */
            const val PARTICIPANT_LOOKUP_KEY = "participant_lookup_key"

            /*
             * Participant's normalized destination if this conversation has a single participant.
             * null otherwise.
             */
            const val OTHER_PARTICIPANT_NORMALIZED_DESTINATION =
                "participant_normalized_destination"

            /* Default self participant for the conversation */
            const val CURRENT_SELF_ID = "current_self_id"

            /* Participant count not including self (so will be 1 for 1:1 or bigger for group) */
            const val PARTICIPANT_COUNT = "participant_count"

            /* Conversation recipients include email address */
            const val INCLUDE_EMAIL_ADDRESS = "include_email_addr"

            // Record the last received sms's service center info if it indicates that the reply path
            // is present (TP-Reply-Path), so that we could use it for the subsequent message to send.
            // Refer to TS 23.040 D.6 and SmsMessageSender.java in Android Messaging app.
            const val SMS_SERVICE_CENTER = "sms_service_center"

            // A conversation is enterprise if one of the participant is a enterprise contact.
            const val IS_ENTERPRISE = "IS_ENTERPRISE"
        }
    }

    /** Messages table schema */
    class MessageColumns : BaseColumns {
        companion object {
            const val _ID = "_id"

            /* conversation id that this message belongs to */
            const val CONVERSATION_ID = "conversation_id"

            /* participant which send this message */
            const val SENDER_PARTICIPANT_ID = "sender_id"

            /* This is bugle's internal status for the message */
            const val STATUS = "message_status"

            /* Type of message: SMS, MMS or MMS notification */
            const val PROTOCOL = "message_protocol"

            /* This is the time that the sender sent the message */
            const val SENT_TIMESTAMP = "sent_timestamp"

            /* Time that we received the message on this device */
            const val RECEIVED_TIMESTAMP = "received_timestamp"

            /* When the message has been seen by a user in a notification */
            const val SEEN = "seen"

            /* When the message has been read by a user */
            const val READ = "read"

            /* participant representing the sim which processed this message */
            const val SELF_PARTICIPANT_ID = "self_id"

            /*
             * Time when a retry is initiated. This is used to compute the retry window
             * when we retry sending/downloading a message.
             */
            const val RETRY_START_TIMESTAMP = "retry_start_timestamp"

            // Columns which map to the SMS provider

            /* Message ID from the platform provider */
            const val SMS_MESSAGE_URI = "sms_message_uri"

            /* The message priority for MMS message */
            const val SMS_PRIORITY = "sms_priority"

            /* The message size for MMS message */
            const val SMS_MESSAGE_SIZE = "sms_message_size"

            /* The subject for MMS message */
            const val MMS_SUBJECT = "mms_subject"

            /* Transaction id for MMS notificaiton */
            const val MMS_TRANSACTION_ID = "mms_transaction_id"

            /* Content location for MMS notificaiton */
            const val MMS_CONTENT_LOCATION = "mms_content_location"

            /* The expiry time (ms) for MMS message */
            const val MMS_EXPIRY = "mms_expiry"

            /* The detailed status (RESPONSE_STATUS or RETRIEVE_STATUS) for MMS message */
            const val RAW_TELEPHONY_STATUS = "raw_status"
        }
    }

    // Parts table schema
    // A part may contain text or a media url, but not both.
    class PartColumns : BaseColumns {
        companion object {
            const val _ID = "_id"

            /* message id that this part belongs to */
            const val MESSAGE_ID = "message_id"

            /* conversation id that this part belongs to */
            const val CONVERSATION_ID = "conversation_id"

            /* text for this part */
            const val TEXT = "text"

            /* content uri for this part */
            const val CONTENT_URI = "uri"

            /* content type for this part */
            const val CONTENT_TYPE = "content_type"

            /* cached width for this part (for layout while loading) */
            const val WIDTH = "width"

            /* cached height for this part (for layout while loading) */
            const val HEIGHT = "height"

            /* de-normalized copy of timestamp from the messages table.  This is populated
             * via an insert trigger on the parts table.
             */
            const val TIMESTAMP = "timestamp"
        }
    }

    /** Participants table schema */
    class ParticipantColumns : BaseColumns {
        companion object {
            const val _ID = "_id"

            /* The subscription id for the sim associated with this self participant.
             * Introduced in L. For earlier versions will always be default_sub_id (-1).
             * For multi sim devices (or cases where the sim was changed) single device
             * may have several different sub_id values */
            const val SUB_ID = "sub_id"

            /* The slot of the active SIM (inserted in the device) for this self-participant. If the
             * self-participant doesn't correspond to any active SIM, this will be
             * {@link android.telephony.SubscriptionManager#INVALID_SLOT_ID}.
             * The column is ignored for all non-self participants.
             */
            const val SIM_SLOT_ID = "sim_slot_id"

            /* The phone number stored in a standard E164 format if possible.  This is unique for a
             * given participant.  We can't handle multiple participants with the same phone number
             * since we don't know which of them a message comes from. This can also be an email
             * address, in which case this is the same as the displayed address */
            const val NORMALIZED_DESTINATION = "normalized_destination"

            /* The phone number as originally supplied and used for dialing. Not necessarily in E164
             * format or unique */
            const val SEND_DESTINATION = "send_destination"

            /* The user-friendly formatting of the phone number according to the region setting of
             * the device when the row was added. */
            const val DISPLAY_DESTINATION = "display_destination"

            /* A string with this participant's full name or a pretty printed phone number */
            const val FULL_NAME = "full_name"

            /* A string with just this participant's first name */
            const val FIRST_NAME = "first_name"

            /* A local URI to an asset for the icon for this participant */
            const val PROFILE_PHOTO_URI = "profile_photo_uri"

            /* Contact id for matching local contact for this participant */
            const val CONTACT_ID = "contact_id"

            /* String that contains hints on how to find contact information in a contact lookup */
            const val LOOKUP_KEY = "lookup_key"

            /* If this participant is blocked */
            const val BLOCKED = "blocked"

            /* The color of the subscription (FOR SELF PARTICIPANTS ONLY) */
            const val SUBSCRIPTION_COLOR = "subscription_color"

            /* The name of the subscription (FOR SELF PARTICIPANTS ONLY) */
            const val SUBSCRIPTION_NAME = "subscription_name"

            /* The exact destination stored in Contacts for this participant */
            const val CONTACT_DESTINATION = "contact_destination"
        }
    }

    // Conversation Participants table schema - contains a list of participants excluding the user
    // in a given conversation.
    class ConversationParticipantsColumns : BaseColumns {
        companion object {
            const val _ID = "_id"

            /* participant id of someone in this conversation */
            const val PARTICIPANT_ID = "participant_id"

            /* conversation id that this participant belongs to */
            const val CONVERSATION_ID = "conversation_id"
        }
    }

    companion object {
        // S7b L2.2: 旧 MessagingContentProvider.UNSPECIFIED_SIZE(-1)内联(schema 默认值)。
        private const val UNSPECIFIED_SIZE = -1
        const val DATABASE_NAME = "bugle_db"

        private fun getDatabaseVersion(context: Context): Int {
            return Integer.parseInt(context.resources.getString(R.string.database_version))
        }

        /**
         * Table containing names of all other tables and views.
         * TODO(rtenneti): Fix the following special SQLLite table name when SQLLite changes.
         */
        private const val PRIMARY_TABLE = "sqlite_master"

        /** Column containing the name of the tables and views */
        private val PRIMARY_COLUMNS = arrayOf("name")

        // Table names
        const val CONVERSATIONS_TABLE = "conversations"
        const val MESSAGES_TABLE = "messages"
        const val PARTS_TABLE = "parts"
        const val PARTICIPANTS_TABLE = "participants"
        const val CONVERSATION_PARTICIPANTS_TABLE = "conversation_participants"

        // Views
        internal const val DRAFT_PARTS_VIEW = "draft_parts_view"

        // Conversation table SQL
        private val CREATE_CONVERSATIONS_TABLE_SQL =
            "CREATE TABLE " + CONVERSATIONS_TABLE + "(" +
                    ConversationColumns._ID + " INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    // TODO : Int? Required not default?
                    ConversationColumns.SMS_THREAD_ID + " INT DEFAULT(0), " +
                    ConversationColumns.NAME + " TEXT, " +
                    ConversationColumns.LATEST_MESSAGE_ID + " INT, " +
                    ConversationColumns.SNIPPET_TEXT + " TEXT, " +
                    ConversationColumns.SUBJECT_TEXT + " TEXT, " +
                    ConversationColumns.PREVIEW_URI + " TEXT, " +
                    ConversationColumns.PREVIEW_CONTENT_TYPE + " TEXT, " +
                    ConversationColumns.SHOW_DRAFT + " INT DEFAULT(0), " +
                    ConversationColumns.DRAFT_SNIPPET_TEXT + " TEXT, " +
                    ConversationColumns.DRAFT_SUBJECT_TEXT + " TEXT, " +
                    ConversationColumns.DRAFT_PREVIEW_URI + " TEXT, " +
                    ConversationColumns.DRAFT_PREVIEW_CONTENT_TYPE + " TEXT, " +
                    ConversationColumns.ARCHIVE_STATUS + " INT DEFAULT(0), " +
                    ConversationColumns.SORT_TIMESTAMP + " INT DEFAULT(0), " +
                    ConversationColumns.LAST_READ_TIMESTAMP + " INT DEFAULT(0), " +
                    ConversationColumns.ICON + " TEXT, " +
                    ConversationColumns.PARTICIPANT_CONTACT_ID + " INT DEFAULT ( " +
                    ParticipantData.PARTICIPANT_CONTACT_ID_NOT_RESOLVED + "), " +
                    ConversationColumns.PARTICIPANT_LOOKUP_KEY + " TEXT, " +
                    ConversationColumns.OTHER_PARTICIPANT_NORMALIZED_DESTINATION + " TEXT, " +
                    ConversationColumns.CURRENT_SELF_ID + " TEXT, " +
                    ConversationColumns.PARTICIPANT_COUNT + " INT DEFAULT(0), " +
                    ConversationColumns.INCLUDE_EMAIL_ADDRESS + " INT DEFAULT(0), " +
                    ConversationColumns.SMS_SERVICE_CENTER + " TEXT ," +
                    ConversationColumns.IS_ENTERPRISE + " INT DEFAULT(0)" +
                    ");"

        private val CONVERSATIONS_TABLE_SMS_THREAD_ID_INDEX_SQL =
            "CREATE INDEX index_" + CONVERSATIONS_TABLE + "_" + ConversationColumns.SMS_THREAD_ID +
            " ON " + CONVERSATIONS_TABLE +
            "(" + ConversationColumns.SMS_THREAD_ID + ")"

        private val CONVERSATIONS_TABLE_ARCHIVE_STATUS_INDEX_SQL =
            "CREATE INDEX index_" + CONVERSATIONS_TABLE + "_" + ConversationColumns.ARCHIVE_STATUS +
            " ON " + CONVERSATIONS_TABLE +
            "(" + ConversationColumns.ARCHIVE_STATUS + ")"

        private val CONVERSATIONS_TABLE_SORT_TIMESTAMP_INDEX_SQL =
            "CREATE INDEX index_" + CONVERSATIONS_TABLE + "_" + ConversationColumns.SORT_TIMESTAMP +
            " ON " + CONVERSATIONS_TABLE +
            "(" + ConversationColumns.SORT_TIMESTAMP + ")"

        // Messages table SQL
        private val CREATE_MESSAGES_TABLE_SQL =
            "CREATE TABLE " + MESSAGES_TABLE + " (" +
                    MessageColumns._ID + " INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    MessageColumns.CONVERSATION_ID + " INT, " +
                    MessageColumns.SENDER_PARTICIPANT_ID + " INT, " +
                    MessageColumns.SENT_TIMESTAMP + " INT DEFAULT(0), " +
                    MessageColumns.RECEIVED_TIMESTAMP + " INT DEFAULT(0), " +
                    MessageColumns.PROTOCOL + " INT DEFAULT(0), " +
                    MessageColumns.STATUS + " INT DEFAULT(0), " +
                    MessageColumns.SEEN + " INT DEFAULT(0), " +
                    MessageColumns.READ + " INT DEFAULT(0), " +
                    MessageColumns.SMS_MESSAGE_URI + " TEXT, " +
                    MessageColumns.SMS_PRIORITY + " INT DEFAULT(0), " +
                    MessageColumns.SMS_MESSAGE_SIZE + " INT DEFAULT(0), " +
                    MessageColumns.MMS_SUBJECT + " TEXT, " +
                    MessageColumns.MMS_TRANSACTION_ID + " TEXT, " +
                    MessageColumns.MMS_CONTENT_LOCATION + " TEXT, " +
                    MessageColumns.MMS_EXPIRY + " INT DEFAULT(0), " +
                    MessageColumns.RAW_TELEPHONY_STATUS + " INT DEFAULT(0), " +
                    MessageColumns.SELF_PARTICIPANT_ID + " INT, " +
                    MessageColumns.RETRY_START_TIMESTAMP + " INT DEFAULT(0), " +
                    "FOREIGN KEY (" + MessageColumns.CONVERSATION_ID + ") REFERENCES " +
                    CONVERSATIONS_TABLE + "(" + ConversationColumns._ID + ") ON DELETE CASCADE " +
                    "FOREIGN KEY (" + MessageColumns.SENDER_PARTICIPANT_ID + ") REFERENCES " +
                    PARTICIPANTS_TABLE + "(" + ParticipantColumns._ID + ") ON DELETE SET NULL " +
                    "FOREIGN KEY (" + MessageColumns.SELF_PARTICIPANT_ID + ") REFERENCES " +
                    PARTICIPANTS_TABLE + "(" + ParticipantColumns._ID + ") ON DELETE SET NULL " +
                    ");"

        // Primary sort index for messages table : by conversation id, status, received timestamp.
        private val MESSAGES_TABLE_SORT_INDEX_SQL =
            "CREATE INDEX index_" + MESSAGES_TABLE + "_sort ON " + MESSAGES_TABLE + "(" +
                    MessageColumns.CONVERSATION_ID + ", " +
                    MessageColumns.STATUS + ", " +
                    MessageColumns.RECEIVED_TIMESTAMP + ")"

        private val MESSAGES_TABLE_STATUS_SEEN_INDEX_SQL =
            "CREATE INDEX index_" + MESSAGES_TABLE + "_status_seen ON " + MESSAGES_TABLE + "(" +
                    MessageColumns.STATUS + ", " +
                    MessageColumns.SEEN + ")"

        // Message part table SQL
        private val CREATE_PARTS_TABLE_SQL =
            "CREATE TABLE " + PARTS_TABLE + "(" +
                    PartColumns._ID + " INTEGER PRIMARY KEY AUTOINCREMENT," +
                    PartColumns.MESSAGE_ID + " INT," +
                    PartColumns.TEXT + " TEXT," +
                    PartColumns.CONTENT_URI + " TEXT," +
                    PartColumns.CONTENT_TYPE + " TEXT," +
                    PartColumns.WIDTH + " INT DEFAULT(" +
                    UNSPECIFIED_SIZE + ")," +
                    PartColumns.HEIGHT + " INT DEFAULT(" +
                    UNSPECIFIED_SIZE + ")," +
                    PartColumns.TIMESTAMP + " INT, " +
                    PartColumns.CONVERSATION_ID + " INT NOT NULL," +
                    "FOREIGN KEY (" + PartColumns.MESSAGE_ID + ") REFERENCES " +
                    MESSAGES_TABLE + "(" + MessageColumns._ID + ") ON DELETE CASCADE " +
                    "FOREIGN KEY (" + PartColumns.CONVERSATION_ID + ") REFERENCES " +
                    CONVERSATIONS_TABLE + "(" + ConversationColumns._ID + ") ON DELETE CASCADE " +
                    ");"

        const val CREATE_PARTS_TRIGGER_SQL =
            "CREATE TRIGGER " + PARTS_TABLE + "_TRIGGER" + " AFTER INSERT ON " + PARTS_TABLE +
            " FOR EACH ROW " +
            " BEGIN UPDATE " + PARTS_TABLE +
            " SET " + PartColumns.TIMESTAMP + "=" +
            " (SELECT received_timestamp FROM " + MESSAGES_TABLE + " WHERE " + MESSAGES_TABLE +
            "." + MessageColumns._ID + "=" + "NEW." + PartColumns.MESSAGE_ID + ")" +
            " WHERE " + PARTS_TABLE + "." + PartColumns._ID + "=" + "NEW." + PartColumns._ID +
            "; END"

        const val CREATE_MESSAGES_TRIGGER_SQL =
            "CREATE TRIGGER " + MESSAGES_TABLE + "_TRIGGER" + " AFTER UPDATE OF " +
            MessageColumns.RECEIVED_TIMESTAMP + " ON " + MESSAGES_TABLE +
            " FOR EACH ROW BEGIN UPDATE " + PARTS_TABLE + " SET " + PartColumns.TIMESTAMP +
            " = NEW." + MessageColumns.RECEIVED_TIMESTAMP + " WHERE " + PARTS_TABLE + "." +
            PartColumns.MESSAGE_ID + " = NEW." + MessageColumns._ID +
            "; END;"

        // Primary sort index for parts table : by message_id
        private val PARTS_TABLE_MESSAGE_INDEX_SQL =
            "CREATE INDEX index_" + PARTS_TABLE + "_message_id ON " + PARTS_TABLE + "(" +
                    PartColumns.MESSAGE_ID + ")"

        // Participants table SQL
        private val CREATE_PARTICIPANTS_TABLE_SQL =
            "CREATE TABLE " + PARTICIPANTS_TABLE + "(" +
                    ParticipantColumns._ID + " INTEGER PRIMARY KEY AUTOINCREMENT," +
                    ParticipantColumns.SUB_ID + " INT DEFAULT(" +
                    ParticipantData.OTHER_THAN_SELF_SUB_ID + ")," +
                    ParticipantColumns.SIM_SLOT_ID + " INT DEFAULT(" +
                    ParticipantData.INVALID_SLOT_ID + ")," +
                    ParticipantColumns.NORMALIZED_DESTINATION + " TEXT," +
                    ParticipantColumns.SEND_DESTINATION + " TEXT," +
                    ParticipantColumns.DISPLAY_DESTINATION + " TEXT," +
                    ParticipantColumns.FULL_NAME + " TEXT," +
                    ParticipantColumns.FIRST_NAME + " TEXT," +
                    ParticipantColumns.PROFILE_PHOTO_URI + " TEXT, " +
                    ParticipantColumns.CONTACT_ID + " INT DEFAULT( " +
                    ParticipantData.PARTICIPANT_CONTACT_ID_NOT_RESOLVED + "), " +
                    ParticipantColumns.LOOKUP_KEY + " STRING, " +
                    ParticipantColumns.BLOCKED + " INT DEFAULT(0), " +
                    ParticipantColumns.SUBSCRIPTION_NAME + " TEXT, " +
                    ParticipantColumns.SUBSCRIPTION_COLOR + " INT DEFAULT(0), " +
                    ParticipantColumns.CONTACT_DESTINATION + " TEXT, " +
                    "UNIQUE (" + ParticipantColumns.NORMALIZED_DESTINATION + ", " +
                    ParticipantColumns.SUB_ID + ") ON CONFLICT FAIL" + ");"

        private val CREATE_SELF_PARTICIPANT_SQL =
            "INSERT INTO " + PARTICIPANTS_TABLE +
            " ( " + ParticipantColumns.SUB_ID + " ) VALUES ( %s )"

        @JvmStatic
        fun getCreateSelfParticipantSql(subId: Int): String {
            return String.format(CREATE_SELF_PARTICIPANT_SQL, subId)
        }

        // Conversation Participants table SQL
        private val CREATE_CONVERSATION_PARTICIPANTS_TABLE_SQL =
            "CREATE TABLE " + CONVERSATION_PARTICIPANTS_TABLE + "(" +
                    ConversationParticipantsColumns._ID + " INTEGER PRIMARY KEY AUTOINCREMENT," +
                    ConversationParticipantsColumns.CONVERSATION_ID + " INT," +
                    ConversationParticipantsColumns.PARTICIPANT_ID + " INT," +
                    "UNIQUE (" + ConversationParticipantsColumns.CONVERSATION_ID + "," +
                    ConversationParticipantsColumns.PARTICIPANT_ID + ") ON CONFLICT FAIL, " +
                    "FOREIGN KEY (" + ConversationParticipantsColumns.CONVERSATION_ID + ") " +
                    "REFERENCES " + CONVERSATIONS_TABLE + "(" + ConversationColumns._ID + ")" +
                    " ON DELETE CASCADE " +
                    "FOREIGN KEY (" + ConversationParticipantsColumns.PARTICIPANT_ID + ")" +
                    " REFERENCES " + PARTICIPANTS_TABLE + "(" + ParticipantColumns._ID + "));"

        // Primary access pattern for conversation participants is to look them up for a specific
        // conversation.
        private val CONVERSATION_PARTICIPANTS_TABLE_CONVERSATION_ID_INDEX_SQL =
            "CREATE INDEX index_" + CONVERSATION_PARTICIPANTS_TABLE + "_" +
                    ConversationParticipantsColumns.CONVERSATION_ID +
            " ON " + CONVERSATION_PARTICIPANTS_TABLE +
            "(" + ConversationParticipantsColumns.CONVERSATION_ID + ")"

        // View for getting parts which are for draft messages.
        private val DRAFT_PARTS_VIEW_SQL = "CREATE VIEW " +
            DRAFT_PARTS_VIEW + " AS SELECT " +
            PARTS_TABLE + '.' + PartColumns._ID +
            " as " + PartColumns._ID + ", " +
            PARTS_TABLE + '.' + PartColumns.MESSAGE_ID +
            " as " + PartColumns.MESSAGE_ID + ", " +
            PARTS_TABLE + '.' + PartColumns.TEXT +
            " as " + PartColumns.TEXT + ", " +
            PARTS_TABLE + '.' + PartColumns.CONTENT_URI +
            " as " + PartColumns.CONTENT_URI + ", " +
            PARTS_TABLE + '.' + PartColumns.CONTENT_TYPE +
            " as " + PartColumns.CONTENT_TYPE + ", " +
            PARTS_TABLE + '.' + PartColumns.WIDTH +
            " as " + PartColumns.WIDTH + ", " +
            PARTS_TABLE + '.' + PartColumns.HEIGHT +
            " as " + PartColumns.HEIGHT + ", " +
            MESSAGES_TABLE + '.' + MessageColumns.CONVERSATION_ID +
            " as " + MessageColumns.CONVERSATION_ID + " " +
            " FROM " + MESSAGES_TABLE + " LEFT JOIN " + PARTS_TABLE + " ON (" +
            MESSAGES_TABLE + "." + MessageColumns._ID +
            "=" + PARTS_TABLE + "." + PartColumns.MESSAGE_ID + ")" +
            // Exclude draft messages from main view
            " WHERE " + MESSAGES_TABLE + "." + MessageColumns.STATUS +
            " = " + MessageData.BUGLE_STATUS_OUTGOING_DRAFT

        // List of all our SQL tables
        private val CREATE_TABLE_SQLS = arrayOf(
            CREATE_CONVERSATIONS_TABLE_SQL,
            CREATE_MESSAGES_TABLE_SQL,
            CREATE_PARTS_TABLE_SQL,
            CREATE_PARTICIPANTS_TABLE_SQL,
            CREATE_CONVERSATION_PARTICIPANTS_TABLE_SQL,
        )

        // List of all our indices
        private val CREATE_INDEX_SQLS = arrayOf(
            CONVERSATIONS_TABLE_SMS_THREAD_ID_INDEX_SQL,
            CONVERSATIONS_TABLE_ARCHIVE_STATUS_INDEX_SQL,
            CONVERSATIONS_TABLE_SORT_TIMESTAMP_INDEX_SQL,
            MESSAGES_TABLE_SORT_INDEX_SQL,
            MESSAGES_TABLE_STATUS_SEEN_INDEX_SQL,
            PARTS_TABLE_MESSAGE_INDEX_SQL,
            CONVERSATION_PARTICIPANTS_TABLE_CONVERSATION_ID_INDEX_SQL,
        )

        // List of all our SQL triggers
        private val CREATE_TRIGGER_SQLS = arrayOf(
            CREATE_PARTS_TRIGGER_SQL,
            CREATE_MESSAGES_TRIGGER_SQL,
        )

        // List of all our views
        private val CREATE_VIEW_SQLS = arrayOf(
            ConversationListItemData.getConversationListViewSql(),
            ConversationImagePartsView.getCreateSql(),
            DRAFT_PARTS_VIEW_SQL,
        )

        private val sLock = Any()

        // 原为 private static;CharacterizationTestRule 经反射按名重置单例,@JvmField
        // 保证字段落在 DatabaseHelper 类上且同名。
        @JvmField
        internal var sHelperInstance: DatabaseHelper? = null  // Protected by sLock.

        /**
         * Get a (singleton) instance of [DatabaseHelper], creating one if there isn't one yet.
         * This is the only public method for getting a new instance of the class.
         * @param context Should be the application context (or something that will live for the
         * lifetime of the application).
         * @return The current (or a new) DatabaseHelper instance.
         */
        @JvmStatic
        fun getInstance(context: Context): DatabaseHelper {
            synchronized(sLock) {
                if (sHelperInstance == null) {
                    sHelperInstance = DatabaseHelper(context)
                }
                return sHelperInstance!!
            }
        }

        /**
         * Drops and recreates all tables.
         */
        @JvmStatic
        fun rebuildTables(db: SQLiteDatabase) {
            // Drop tables first, then views, and indices.
            dropAllTables(db)
            dropAllViews(db)
            dropAllIndexes(db)
            dropAllTriggers(db)

            // Recreate the whole database.
            createDatabase(db)
        }

        /**
         * Drop and rebuild a given view.
         */
        private fun rebuildView(db: SQLiteDatabase, viewName: String, createViewSql: String) {
            dropView(db, viewName, true /* throwOnFailure */)
            db.execSQL(createViewSql)
        }

        private fun dropView(db: SQLiteDatabase, viewName: String, throwOnFailure: Boolean) {
            val dropPrefix = "DROP VIEW IF EXISTS "
            try {
                db.execSQL(dropPrefix + viewName)
            } catch (ex: SQLException) {
                if (LogUtil.isLoggable(LogUtil.BUGLE_TAG, LogUtil.DEBUG)) {
                    LogUtil.d(LogUtil.BUGLE_TAG, "unable to drop view $viewName $ex")
                }

                if (throwOnFailure) {
                    throw ex
                }
            }
        }

        @JvmStatic
        fun rebuildAllViews(db: DatabaseWrapper) {
            for (sql in CREATE_VIEW_SQLS) {
                db.execSQL(sql)
            }
        }

        /**
         * Drops all user-defined tables from the given database.
         */
        private fun dropAllTables(db: SQLiteDatabase) {
            val tableCursor = db.query(
                PRIMARY_TABLE, PRIMARY_COLUMNS, "type='table'", null, null, null, null)
            if (tableCursor != null) {
                try {
                    val dropPrefix = "DROP TABLE IF EXISTS "
                    while (tableCursor.moveToNext()) {
                        val tableName = tableCursor.getString(0)

                        // Skip special tables
                        if (tableName.startsWith("android_") || tableName.startsWith("sqlite_")) {
                            continue
                        }
                        try {
                            db.execSQL(dropPrefix + tableName)
                        } catch (ex: SQLException) {
                            if (LogUtil.isLoggable(LogUtil.BUGLE_TAG, LogUtil.DEBUG)) {
                                LogUtil.d(LogUtil.BUGLE_TAG, "unable to drop table $tableName $ex")
                            }
                        }
                    }
                } finally {
                    tableCursor.close()
                }
            }
        }

        /**
         * Drops all user-defined triggers from the given database.
         */
        private fun dropAllTriggers(db: SQLiteDatabase) {
            val triggerCursor = db.query(
                PRIMARY_TABLE, PRIMARY_COLUMNS, "type='trigger'", null, null, null, null)
            if (triggerCursor != null) {
                try {
                    val dropPrefix = "DROP TRIGGER IF EXISTS "
                    while (triggerCursor.moveToNext()) {
                        val triggerName = triggerCursor.getString(0)

                        // Skip special tables
                        if (triggerName.startsWith("android_") || triggerName.startsWith("sqlite_")) {
                            continue
                        }
                        try {
                            db.execSQL(dropPrefix + triggerName)
                        } catch (ex: SQLException) {
                            if (LogUtil.isLoggable(LogUtil.BUGLE_TAG, LogUtil.DEBUG)) {
                                LogUtil.d(LogUtil.BUGLE_TAG,
                                    "unable to drop trigger $triggerName $ex")
                            }
                        }
                    }
                } finally {
                    triggerCursor.close()
                }
            }
        }

        /**
         * Drops all user-defined views from the given database.
         */
        @JvmStatic
        fun dropAllViews(db: SQLiteDatabase) {
            val viewCursor = db.query(
                PRIMARY_TABLE, PRIMARY_COLUMNS, "type='view'", null, null, null, null)
            if (viewCursor != null) {
                try {
                    while (viewCursor.moveToNext()) {
                        val viewName = viewCursor.getString(0)
                        dropView(db, viewName, false /* throwOnFailure */)
                    }
                } finally {
                    viewCursor.close()
                }
            }
        }

        /**
         * Drops all user-defined views from the given database.
         */
        private fun dropAllIndexes(db: SQLiteDatabase) {
            val indexCursor = db.query(
                PRIMARY_TABLE, PRIMARY_COLUMNS, "type='index'", null, null, null, null)
            if (indexCursor != null) {
                try {
                    val dropPrefix = "DROP INDEX IF EXISTS "
                    while (indexCursor.moveToNext()) {
                        val indexName = indexCursor.getString(0)
                        try {
                            db.execSQL(dropPrefix + indexName)
                        } catch (ex: SQLException) {
                            if (LogUtil.isLoggable(LogUtil.BUGLE_TAG, LogUtil.DEBUG)) {
                                LogUtil.d(LogUtil.BUGLE_TAG, "unable to drop index $indexName $ex")
                            }
                        }
                    }
                } finally {
                    indexCursor.close()
                }
            }
        }

        private fun createDatabase(db: SQLiteDatabase) {
            for (sql in CREATE_TABLE_SQLS) {
                db.execSQL(sql)
            }

            for (sql in CREATE_INDEX_SQLS) {
                db.execSQL(sql)
            }

            for (sql in CREATE_VIEW_SQLS) {
                db.execSQL(sql)
            }

            for (sql in CREATE_TRIGGER_SQLS) {
                db.execSQL(sql)
            }

            // Enable foreign key constraints
            db.execSQL("PRAGMA foreign_keys=ON;")

            // Add the default self participant. The default self will be assigned a proper slot id
            // during participant refresh.
            db.execSQL(getCreateSelfParticipantSql(ParticipantData.DEFAULT_SELF_SUB_ID))

            DataModel.get().onCreateTables(db)
        }
    }
}
