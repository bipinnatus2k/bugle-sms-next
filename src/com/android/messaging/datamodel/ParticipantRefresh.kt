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

import android.content.ContentValues
import android.database.ContentObserver
import android.database.Cursor
import android.database.DatabaseUtils
import android.graphics.Color
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.telephony.SubscriptionInfo
import android.text.TextUtils

import androidx.collection.ArrayMap

import com.android.messaging.Factory
import com.android.messaging.datamodel.DatabaseHelper.ConversationColumns
import com.android.messaging.datamodel.DatabaseHelper.ParticipantColumns
import com.android.messaging.datamodel.data.ParticipantData
import com.android.messaging.datamodel.data.ParticipantData.ParticipantsQuery
import com.android.messaging.ui.UIIntents
import com.android.messaging.util.Assert
import com.android.messaging.util.ContactUtil
import com.android.messaging.util.LogUtil
import com.android.messaging.util.OsUtil
import com.android.messaging.util.PhoneUtils
import com.google.common.base.Joiner

import java.util.ArrayList
import java.util.HashSet
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Utility class for refreshing participant information based on matching contact. This updates
 *     1. name, photo_uri, matching contact_id of participants.
 *     2. generated_name of conversations.
 *
 * There are two kinds of participant refreshes,
 *     1. Full refresh, this is triggered at application start or activity resumes after contact
 *        change is detected.
 *     2. Partial refresh, this is triggered when a participant is added to a conversation. This
 *        normally happens during SMS sync.
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移(单发执行器/AtomicBoolean 去重/observer 懒初始化锁逐行保留)。
 */
object ParticipantRefresh {
    private val TAG = LogUtil.BUGLE_DATAMODEL_TAG

    /**
     * Refresh all participants including ones that were resolved before.
     */
    const val REFRESH_MODE_FULL = 0

    /**
     * Refresh all unresolved participants.
     */
    const val REFRESH_MODE_INCREMENTAL = 1

    /**
     * Force refresh all self participants.
     */
    const val REFRESH_MODE_SELF_ONLY = 2

    class ConversationParticipantsQuery {
        companion object {
            @JvmField
            val PROJECTION = arrayOf(
                DatabaseHelper.ConversationParticipantsColumns._ID,
                DatabaseHelper.ConversationParticipantsColumns.CONVERSATION_ID,
                DatabaseHelper.ConversationParticipantsColumns.PARTICIPANT_ID
            )

            const val INDEX_ID = 0
            const val INDEX_CONVERSATION_ID = 1
            const val INDEX_PARTICIPANT_ID = 2
        }
    }

    // Track whether observer is initialized or not.
    @Volatile
    private var sObserverInitialized = false
    private val sLock = Any()
    private val sFullRefreshScheduled = AtomicBoolean(false)
    private val sFullRefreshRunnable = Runnable {
        val oldScheduled = sFullRefreshScheduled.getAndSet(false)
        Assert.isTrue(oldScheduled)
        refreshParticipants(REFRESH_MODE_FULL)
    }
    private val sSelfOnlyRefreshRunnable = Runnable {
        refreshParticipants(REFRESH_MODE_SELF_ONLY)
    }

    /**
     * A customized content resolver to track contact changes.
     */
    class ContactContentObserver : ContentObserver(null) {
        @Volatile
        private var mContactChanged = false

        override fun onChange(selfChange: Boolean) {
            super.onChange(selfChange)
            LogUtil.v(TAG, "Contacts changed")
            mContactChanged = true
        }

        fun getContactChanged(): Boolean {
            return mContactChanged
        }

        fun resetContactChanged() {
            mContactChanged = false
        }

        fun initialize() {
            // TODO: Handle enterprise contacts post M once contacts provider supports it
            Factory.get().applicationContext.contentResolver.registerContentObserver(
                Phone.CONTENT_URI, true, this)
            mContactChanged = true // Force a full refresh on initialization.
        }
    }

    /**
     * Refresh participants only if needed, i.e., application start or contact changed.
     */
    @JvmStatic
    fun refreshParticipantsIfNeeded() {
        if (getNeedFullRefresh() &&
            sFullRefreshScheduled.compareAndSet(false, true)
        ) {
            LogUtil.v(TAG, "Started full participant refresh")
            Executors.newSingleThreadExecutor().execute(sFullRefreshRunnable)
        } else {
            LogUtil.v(TAG, "Skipped full participant refresh")
        }
    }

    /**
     * Refresh self participants on subscription or settings change.
     */
    @JvmStatic
    fun refreshSelfParticipants() {
        Executors.newSingleThreadExecutor().execute(sSelfOnlyRefreshRunnable)
    }

    private fun getNeedFullRefresh(): Boolean {
        val observer = Factory.get().contactContentObserver
        if (observer == null) {
            // If there is no observer (for unittest cases), we don't need to refresh participants.
            return false
        }

        if (!sObserverInitialized) {
            synchronized(sLock) {
                if (!sObserverInitialized) {
                    observer.initialize()
                    sObserverInitialized = true
                }
            }
        }

        return observer.getContactChanged()
    }

    private fun resetNeedFullRefresh() {
        val observer = Factory.get().contactContentObserver
        observer?.resetContactChanged()
    }

    private val SELF_PARTICIPANTS_CLAUSE = ParticipantColumns.SUB_ID +
        " NOT IN ( " +
        ParticipantData.OTHER_THAN_SELF_SUB_ID +
        " )"

    /**
     * Refresh participants in Bugle.
     *
     * @param refreshMode the refresh mode desired. See [REFRESH_MODE_FULL],
     * [REFRESH_MODE_INCREMENTAL], and [REFRESH_MODE_SELF_ONLY]
     */
    internal fun refreshParticipants(refreshMode: Int) {
        Assert.inRange(refreshMode, REFRESH_MODE_FULL, REFRESH_MODE_SELF_ONLY)
        when (refreshMode) {
            REFRESH_MODE_FULL -> LogUtil.v(TAG, "Start full participant refresh")
            REFRESH_MODE_INCREMENTAL -> LogUtil.v(TAG, "Start partial participant refresh")
            REFRESH_MODE_SELF_ONLY -> LogUtil.v(TAG, "Start self participant refresh")
        }

        if (!ContactUtil.hasReadContactsPermission() || !OsUtil.hasPhonePermission()) {
            LogUtil.v(TAG, "Skipping participant referesh because of permissions")
            return
        }

        if (refreshMode == REFRESH_MODE_FULL) {
            // resetNeedFullRefresh right away so that we will skip duplicated full refresh
            // requests.
            resetNeedFullRefresh()
        }

        if (refreshMode == REFRESH_MODE_FULL || refreshMode == REFRESH_MODE_SELF_ONLY) {
            refreshSelfParticipantList()
        }

        val changedParticipants = ArrayList<String>()

        var selection: String? = null
        var selectionArgs: Array<String>? = null

        if (refreshMode == REFRESH_MODE_INCREMENTAL) {
            // In case of incremental refresh, filter out participants that are already resolved.
            selection = ParticipantColumns.CONTACT_ID + "=?"
            selectionArgs = arrayOf(
                java.lang.String.valueOf(ParticipantData.PARTICIPANT_CONTACT_ID_NOT_RESOLVED))
        } else if (refreshMode == REFRESH_MODE_SELF_ONLY) {
            // In case of self-only refresh, filter out non-self participants.
            selection = SELF_PARTICIPANTS_CLAUSE
            selectionArgs = null
        }

        val db = DataModel.get().getDatabase()
        var cursor: Cursor? = null
        var selfUpdated = false
        try {
            cursor = db.query(DatabaseHelper.PARTICIPANTS_TABLE,
                ParticipantsQuery.PROJECTION, selection, selectionArgs, null, null, null)

            if (cursor != null) {
                while (cursor.moveToNext()) {
                    try {
                        val participantData =
                            ParticipantData.getFromCursor(cursor)
                        if (refreshParticipant(db, participantData)) {
                            if (participantData.isSelf()) {
                                selfUpdated = true
                            }
                            updateParticipant(db, participantData)
                            changedParticipants.add(participantData.getId()!!)
                        }
                    } catch (exception: Exception) {
                        // Failure to update one participant shouldn't cancel the entire refresh.
                        // Log the failure so we know what's going on and resume the loop.
                        LogUtil.e(LogUtil.BUGLE_DATAMODEL_TAG, "ParticipantRefresh: Failed to " +
                            "update participant", exception)
                    }
                }
            }
        } finally {
            cursor?.close()
        }

        LogUtil.v(TAG, "Number of participants refreshed:" + changedParticipants.size)

        // Refresh conversations for participants that are changed.
        if (changedParticipants.size > 0) {
            BugleDatabaseOperations.refreshConversationsForParticipants(changedParticipants)
        }
        if (selfUpdated) {
            // S7b L2.2: notifyAllParticipants/AllMessagesChanged 删除——现代读者走 Room
            // 失效桥(QueueEngineAccess.refreshInvalidations 由写监听驱动)。
        }
    }

    private fun getExistingSubIds(): HashSet<Int> {
        val db = DataModel.get().getDatabase()
        val existingSubIds = HashSet<Int>()

        db.query(DatabaseHelper.PARTICIPANTS_TABLE,
            ParticipantsQuery.PROJECTION,
            SELF_PARTICIPANTS_CLAUSE, null, null, null, null).use { cursor ->
            while (cursor.moveToNext()) {
                val subId = cursor.getInt(ParticipantsQuery.INDEX_SUB_ID)
                existingSubIds.add(subId)
            }
        }
        return existingSubIds
    }

    private val UPDATE_SELF_PARTICIPANT_SUBSCRIPTION_SQL =
        "UPDATE " + DatabaseHelper.PARTICIPANTS_TABLE + " SET " +
        ParticipantColumns.SIM_SLOT_ID + " = %d, " +
        ParticipantColumns.SUBSCRIPTION_COLOR + " = %d, " +
        ParticipantColumns.SUBSCRIPTION_NAME + " = %s " +
        " WHERE %s"

    internal fun getUpdateSelfParticipantSubscriptionInfoSql(slotId: Int,
        subscriptionColor: Int, subscriptionName: String, where: String): String {
        return String.format(null as Locale? /* construct SQL string without localization */,
            UPDATE_SELF_PARTICIPANT_SUBSCRIPTION_SQL,
            slotId, subscriptionColor, subscriptionName, where)
    }

    /**
     * Ensure that there is a self participant corresponding to every active SIM. Also, ensure
     * that any other older SIM self participants are marked as inactive.
     */
    private fun refreshSelfParticipantList() {
        val db = DataModel.get().getDatabase()

        val subInfoRecords: List<SubscriptionInfo>? =
            PhoneUtils.getDefault().getActiveSubscriptionInfoList()
        val activeSubscriptionIdToRecordMap =
            ArrayMap<Int, SubscriptionInfo>()
        db.beginTransaction()
        val existingSubIds = getExistingSubIds()

        try {
            if (subInfoRecords != null) {
                for (subInfoRecord in subInfoRecords) {
                    val subId = subInfoRecord.subscriptionId
                    // If its a new subscription, add it to the database.
                    if (!existingSubIds.contains(subId)) {
                        db.execSQL(DatabaseHelper.getCreateSelfParticipantSql(subId))
                        // Add it to the local set to guard against duplicated entries returned
                        // by subscription manager.
                        existingSubIds.add(subId)
                    }
                    activeSubscriptionIdToRecordMap.put(subId, subInfoRecord)

                    if (subId == PhoneUtils.getDefault().getDefaultSmsSubscriptionId()) {
                        // This is the system default subscription, so update the default self.
                        activeSubscriptionIdToRecordMap.put(ParticipantData.DEFAULT_SELF_SUB_ID,
                            subInfoRecord)
                    }
                }
            }

            // For subscriptions already in the database, refresh ParticipantColumns.SIM_SLOT_ID.
            for (i in 0 until activeSubscriptionIdToRecordMap.size) {
                val subId = activeSubscriptionIdToRecordMap.keyAt(i)
                val record = activeSubscriptionIdToRecordMap.get(subId)
                val displayName =
                    DatabaseUtils.sqlEscapeString(record!!.getDisplayName().toString())
                db.execSQL(getUpdateSelfParticipantSubscriptionInfoSql(record.simSlotIndex,
                    record.iconTint, displayName,
                    ParticipantColumns.SUB_ID + " = " + subId))
            }
            val activeSubIdList = StringBuilder()
            for (i in 0 until activeSubscriptionIdToRecordMap.size) {
                if (i > 0) {
                    activeSubIdList.append(", ")
                }
                activeSubIdList.append(activeSubscriptionIdToRecordMap.keyAt(i))
            }
            db.execSQL(getUpdateSelfParticipantSubscriptionInfoSql(
                ParticipantData.INVALID_SLOT_ID, Color.TRANSPARENT, "''",
                ParticipantColumns.SUB_ID + " NOT IN (" + activeSubIdList + ")"))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        // Fix up conversation self ids by reverting to default self for conversations whose self
        // ids are no longer active.
        refreshConversationSelfIds()
    }

    /**
     * Refresh one participant.
     * @return true if the ParticipantData was changed
     */
    @JvmStatic
    fun refreshParticipant(db: DatabaseWrapper,
        participantData: ParticipantData): Boolean {
        var updated = false

        if (participantData.isSelf()) {
            val selfChange = refreshFromSelfProfile(db, participantData)

            if (selfChange == SELF_PROFILE_EXISTS) {
                // If a self-profile exists, it takes precedence over Contacts data. So we are done.
                return true
            }

            updated = selfChange == SELF_PHONE_NUMBER_OR_SUBSCRIPTION_CHANGED

            // Fall-through and try to update based on Contacts data
        }

        updated = refreshFromContacts(db, participantData) or updated
        return updated
    }

    private const val SELF_PHONE_NUMBER_OR_SUBSCRIPTION_CHANGED = 1
    private const val SELF_PROFILE_EXISTS = 2

    private fun refreshFromSelfProfile(db: DatabaseWrapper,
        participantData: ParticipantData): Int {
        var changed = 0
        // Refresh the phone number based on information from telephony
        if (participantData.updatePhoneNumberForSelfIfChanged()) {
            changed = SELF_PHONE_NUMBER_OR_SUBSCRIPTION_CHANGED
        }

        // Refresh the subscription info based on information from SubscriptionManager.
        val subscriptionInfo =
            PhoneUtils.get(participantData.getSubId()).getActiveSubscriptionInfo()
        if (participantData.updateSubscriptionInfoForSelfIfChanged(subscriptionInfo)) {
            changed = SELF_PHONE_NUMBER_OR_SUBSCRIPTION_CHANGED
        }

        // For self participant, try getting name/avatar from self profile in CP2 first.
        // TODO: in case of multi-sim, profile would not be able to be used for
        // different numbers. Need to figure out that.
        try {
            ContactUtil.getSelf(db.context).performSynchronousQuery().use { selfCursor ->
                if (selfCursor != null && selfCursor.count > 0) {
                    selfCursor.moveToNext()
                    val selfContactId = selfCursor.getLong(ContactUtil.INDEX_CONTACT_ID)
                    participantData.setContactId(selfContactId)
                    participantData.setFullName(selfCursor.getString(
                        ContactUtil.INDEX_DISPLAY_NAME))
                    participantData.setFirstName(
                        ContactUtil.lookupFirstName(db.context, selfContactId))
                    participantData.setProfilePhotoUri(selfCursor.getString(
                        ContactUtil.INDEX_PHOTO_URI))
                    participantData.setLookupKey(selfCursor.getString(
                        ContactUtil.INDEX_SELF_QUERY_LOOKUP_KEY))
                    return SELF_PROFILE_EXISTS
                }
            }
        } catch (exception: Exception) {
            // It's possible for contact query to fail and we don't want that to crash our app.
            // However, we need to at least log the exception so we know something was wrong.
            LogUtil.e(LogUtil.BUGLE_DATAMODEL_TAG, "Participant refresh: failed to refresh " +
                "participant. exception=" + exception)
        }
        return changed
    }

    private fun refreshFromContacts(db: DatabaseWrapper,
        participantData: ParticipantData): Boolean {
        val normalizedDestination = participantData.getNormalizedDestination()
        val currentContactId = participantData.getContactId()
        val currentDisplayName = participantData.getFullName()
        val currentFirstName = participantData.getFirstName()
        val currentPhotoUri = participantData.getProfilePhotoUri()
        val currentContactDestination = participantData.getContactDestination()

        var matchingContactCursor: Cursor? = null
        var matchingContactId: Long = -1
        var matchingDisplayName: String? = null
        var matchingFirstName: String? = null
        var matchingPhotoUri: String? = null
        var matchingLookupKey: String? = null
        var matchingDestination: String? = null
        var updated = false

        if (TextUtils.isEmpty(normalizedDestination)) {
            // The normalized destination can be "" for the self id if we can't get it from the
            // SIM.  Some contact providers throw an IllegalArgumentException if you lookup "",
            // so we early out.
            return false
        }

        try {
            matchingContactCursor = ContactUtil.lookupDestination(db.context,
                normalizedDestination!!).performSynchronousQuery()
            if (matchingContactCursor == null || matchingContactCursor.count == 0) {
                // If there is no match, mark the participant as contact not found.
                if (currentContactId != ParticipantData.PARTICIPANT_CONTACT_ID_NOT_FOUND) {
                    participantData.setContactId(ParticipantData.PARTICIPANT_CONTACT_ID_NOT_FOUND)
                    participantData.setFullName(null)
                    participantData.setFirstName(null)
                    participantData.setProfilePhotoUri(null)
                    participantData.setLookupKey(null)
                    updated = true
                }
                return updated
            }

            while (matchingContactCursor.moveToNext()) {
                val contactId = matchingContactCursor.getLong(ContactUtil.INDEX_CONTACT_ID)
                // Pick either the first contact or the contact with same id as previous matched
                // contact id.
                if (matchingContactId == -1L || currentContactId == contactId) {
                    matchingContactId = contactId
                    matchingDisplayName = matchingContactCursor.getString(
                        ContactUtil.INDEX_DISPLAY_NAME)
                    matchingFirstName = ContactUtil.lookupFirstName(db.context, contactId)
                    matchingPhotoUri = matchingContactCursor.getString(
                        ContactUtil.INDEX_PHOTO_URI)
                    matchingLookupKey = matchingContactCursor.getString(
                        ContactUtil.INDEX_LOOKUP_KEY)
                    matchingDestination = matchingContactCursor.getString(
                        ContactUtil.INDEX_PHONE_EMAIL)
                }

                // There is no need to try other contacts if the current contactId was not filled...
                if (currentContactId < 0 ||
                    currentContactId == contactId
                ) {
                    break
                }
            }
        } catch (exception: Exception) {
            // It's possible for contact query to fail and we don't want that to crash our app.
            // However, we need to at least log the exception so we know something was wrong.
            LogUtil.e(LogUtil.BUGLE_DATAMODEL_TAG, "Participant refresh: failed to refresh " +
                "participant. exception=" + exception)
            return false
        } finally {
            matchingContactCursor?.close()
        }

        // Update participant only if something changed.
        val isContactIdChanged = matchingContactId != currentContactId
        val isDisplayNameChanged =
            !TextUtils.equals(matchingDisplayName, currentDisplayName)
        val isFirstNameChanged = !TextUtils.equals(matchingFirstName, currentFirstName)
        val isPhotoUrlChanged = !TextUtils.equals(matchingPhotoUri, currentPhotoUri)
        val isDestinationChanged = !TextUtils.equals(matchingDestination,
            currentContactDestination)

        if (isContactIdChanged || isDisplayNameChanged || isFirstNameChanged || isPhotoUrlChanged ||
            isDestinationChanged
        ) {
            participantData.setContactId(matchingContactId)
            participantData.setFullName(matchingDisplayName)
            participantData.setFirstName(matchingFirstName)
            participantData.setProfilePhotoUri(matchingPhotoUri)
            participantData.setLookupKey(matchingLookupKey)
            participantData.setContactDestination(matchingDestination)
            if (isDestinationChanged) {
                // Update the send destination to the new one entered by user in Contacts.
                participantData.setSendDestination(matchingDestination)
            }
            updated = true
        }

        return updated
    }

    /**
     * Update participant with matching contact's contactId, displayName and photoUri.
     */
    private fun updateParticipant(db: DatabaseWrapper,
        participantData: ParticipantData) {
        val values = ContentValues()
        if (participantData.isSelf()) {
            // Self participants can refresh their normalized phone numbers
            values.put(ParticipantColumns.NORMALIZED_DESTINATION,
                participantData.getNormalizedDestination())
            values.put(ParticipantColumns.DISPLAY_DESTINATION,
                participantData.getDisplayDestination())
        }
        values.put(ParticipantColumns.CONTACT_ID, participantData.getContactId())
        values.put(ParticipantColumns.LOOKUP_KEY, participantData.getLookupKey())
        values.put(ParticipantColumns.FULL_NAME, participantData.getFullName())
        values.put(ParticipantColumns.FIRST_NAME, participantData.getFirstName())
        values.put(ParticipantColumns.PROFILE_PHOTO_URI, participantData.getProfilePhotoUri())
        values.put(ParticipantColumns.CONTACT_DESTINATION, participantData.getContactDestination())
        values.put(ParticipantColumns.SEND_DESTINATION, participantData.getSendDestination())

        db.beginTransaction()
        try {
            db.update(DatabaseHelper.PARTICIPANTS_TABLE, values, ParticipantColumns._ID + "=?",
                @Suppress("UNCHECKED_CAST")
            arrayOf(participantData.getId()!!))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Get a list of inactive self ids in the participants table.
     */
    private fun getInactiveSelfParticipantIds(): List<String> {
        val db = DataModel.get().getDatabase()
        val inactiveSelf = ArrayList<String>()

        val selection = ParticipantColumns.SIM_SLOT_ID + "=? AND " +
            SELF_PARTICIPANTS_CLAUSE
        db.query(DatabaseHelper.PARTICIPANTS_TABLE,
            arrayOf(ParticipantColumns._ID),
            selection, arrayOf(java.lang.String.valueOf(ParticipantData.INVALID_SLOT_ID)),
            null, null, null).use { cursor ->
            while (cursor.moveToNext()) {
                inactiveSelf.add(cursor.getString(0))
            }
        }

        return inactiveSelf
    }

    /**
     * Gets a list of conversations with the given self ids.
     */
    private fun getConversationsWithSelfParticipantIds(selfIds: List<String>): List<String> {
        val db = DataModel.get().getDatabase()
        val conversationIds = ArrayList<String>()

        try {
            val selectionList = StringBuilder()
            for (i in selfIds.indices) {
                selectionList.append('?')
                if (i < selfIds.size - 1) {
                    selectionList.append(',')
                }
            }
            val selection =
                ConversationColumns.CURRENT_SELF_ID + " IN (" + selectionList + ")"
            db.query(DatabaseHelper.CONVERSATIONS_TABLE,
                arrayOf(ConversationColumns._ID),
                selection, selfIds.toTypedArray(),
                null, null, null).use { cursor ->
                while (cursor.moveToNext()) {
                    conversationIds.add(cursor.getString(0))
                }
            }
        } finally {
        }
        return conversationIds
    }

    /**
     * Refresh one conversation's self id.
     */
    private fun updateConversationSelfId(conversationId: String?,
        selfId: String?) {
        val db = DataModel.get().getDatabase()

        db.beginTransaction()
        try {
            BugleDatabaseOperations.updateConversationSelfIdInTransaction(db, conversationId,
                selfId)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        UIIntents.get().broadcastConversationSelfIdChange(db.context, conversationId, selfId)
    }

    /**
     * After refreshing the self participant list, find all conversations with inactive self ids,
     * and switch them back to system default.
     */
    private fun refreshConversationSelfIds() {
        val inactiveSelfs = getInactiveSelfParticipantIds()
        if (inactiveSelfs.size == 0) {
            return
        }
        val conversationsToRefresh =
            getConversationsWithSelfParticipantIds(inactiveSelfs)
        if (conversationsToRefresh.size == 0) {
            return
        }
        val db = DataModel.get().getDatabase()
        val defaultSelf =
            BugleDatabaseOperations.getOrCreateSelf(db, ParticipantData.DEFAULT_SELF_SUB_ID)

        if (defaultSelf != null) {
            for (conversationId in conversationsToRefresh) {
                updateConversationSelfId(conversationId, defaultSelf.getId())
            }
        }
    }
}
