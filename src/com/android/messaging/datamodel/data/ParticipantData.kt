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

import android.content.ContentValues
import android.content.res.Resources
import android.database.Cursor
import android.graphics.Color
import android.os.Parcel
import android.os.Parcelable
import android.telephony.SubscriptionInfo
import android.text.TextUtils

import android.support.v7.mms.MmsManager
import androidx.collection.ArrayMap

import com.android.messaging.Factory
import com.android.messaging.R
import com.android.messaging.datamodel.DatabaseHelper
import com.android.messaging.datamodel.DatabaseHelper.ParticipantColumns
import com.android.messaging.datamodel.DatabaseWrapper
import com.android.messaging.sms.MmsSmsUtils
import com.android.messaging.util.Assert
import com.android.messaging.util.PhoneUtils
import com.android.messaging.util.TextUtil

/**
 * A class that encapsulates all of the data for a specific participant in a conversation.
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移。getFromRawPhoneBySimLocale 的归一化链
 * (replaceUnicodeDigits -> getCanonicalBySimLocale -> formatForDisplay)逐行保留;
 * sSubIdtoParticipantIdCache 以 @JvmField 暴露同名字段(CharacterizationTestRule 反射重置);
 * parcel 序列化顺序逐字节保留。
 */
class ParticipantData private constructor() : Parcelable {
    private var mParticipantId: String? = null
    private var mSubId = 0
    private var mSlotId = 0
    private var mNormalizedDestination: String? = null
    private var mSendDestination: String? = null
    private var mDisplayDestination: String? = null
    private var mContactDestination: String? = null
    private var mFullName: String? = null
    private var mFirstName: String? = null
    private var mProfilePhotoUri: String? = null
    private var mContactId: Long = 0
    private var mLookupKey: String? = null
    private var mSubscriptionColor = 0
    private var mSubscriptionName: String? = null
    private var mIsEmailAddress = false
    private var mBlocked = false

    fun getNormalizedDestination(): String? {
        return mNormalizedDestination
    }

    fun getSendDestination(): String? {
        return mSendDestination
    }

    fun getDisplayDestination(): String? {
        return mDisplayDestination
    }

    fun getContactDestination(): String? {
        return mContactDestination
    }

    fun getFullName(): String? {
        return mFullName
    }

    fun getFirstName(): String? {
        return mFirstName
    }

    fun getDisplayName(preferFullName: Boolean): String {
        if (preferFullName) {
            // Prefer full name over first name
            if (!TextUtils.isEmpty(mFullName)) {
                return mFullName!!
            }
            if (!TextUtils.isEmpty(mFirstName)) {
                return mFirstName!!
            }
        } else {
            // Prefer first name over full name
            if (!TextUtils.isEmpty(mFirstName)) {
                return mFirstName!!
            }
            if (!TextUtils.isEmpty(mFullName)) {
                return mFullName!!
            }
        }

        // Fallback to the display destination
        if (!TextUtils.isEmpty(mDisplayDestination)) {
            return mDisplayDestination!!
        }

        return Factory.get().applicationContext.resources.getString(
            R.string.unknown_sender)
    }

    fun getProfilePhotoUri(): String? {
        return mProfilePhotoUri
    }

    fun getContactId(): Long {
        return mContactId
    }

    fun getLookupKey(): String? {
        return mLookupKey
    }

    fun updatePhoneNumberForSelfIfChanged(): Boolean {
        val phoneNumber =
            PhoneUtils.get(mSubId).getCanonicalForSelf(true /*allowOverride*/)
        var changed = false
        if (isSelf() && !TextUtils.equals(phoneNumber, mNormalizedDestination)) {
            mNormalizedDestination = phoneNumber
            mSendDestination = phoneNumber
            mDisplayDestination = if (mIsEmailAddress) {
                phoneNumber
            } else {
                PhoneUtils.getDefault().formatForDisplay(phoneNumber)
            }
            changed = true
        }
        return changed
    }

    fun updateSubscriptionInfoForSelfIfChanged(subscriptionInfo: SubscriptionInfo?): Boolean {
        var changed = false
        if (isSelf()) {
            if (subscriptionInfo == null) {
                // The subscription is inactive. Check if the participant is still active.
                if (isActiveSubscription()) {
                    mSlotId = INVALID_SLOT_ID
                    mSubscriptionColor = Color.TRANSPARENT
                    mSubscriptionName = ""
                    changed = true
                }
            } else {
                val slotId = subscriptionInfo.simSlotIndex
                val color = subscriptionInfo.iconTint
                val name: CharSequence = subscriptionInfo.displayName
                // 原文为 Java 引用比较(!=);忠实保留为 !==(非内容比较)。
                if (mSlotId != slotId || mSubscriptionColor != color || mSubscriptionName !== name) {
                    mSlotId = slotId
                    mSubscriptionColor = color
                    mSubscriptionName = name.toString()
                    changed = true
                }
            }
        }
        return changed
    }

    fun setFullName(fullName: String?) {
        mFullName = fullName
    }

    fun setFirstName(firstName: String?) {
        mFirstName = firstName
    }

    fun setProfilePhotoUri(profilePhotoUri: String?) {
        mProfilePhotoUri = profilePhotoUri
    }

    fun setContactId(contactId: Long) {
        mContactId = contactId
    }

    fun setLookupKey(lookupKey: String?) {
        mLookupKey = lookupKey
    }

    fun setSendDestination(destination: String?) {
        mSendDestination = destination
    }

    fun setContactDestination(destination: String?) {
        mContactDestination = destination
    }

    fun getSubId(): Int {
        return mSubId
    }

    /**
     * @return whether this sub is active. Note that [DEFAULT_SELF_SUB_ID] is
     * is considered as active if there is any active SIM.
     */
    fun isActiveSubscription(): Boolean {
        return mSlotId != INVALID_SLOT_ID
    }

    fun isDefaultSelf(): Boolean {
        return mSubId == DEFAULT_SELF_SUB_ID
    }

    fun getSlotId(): Int {
        return mSlotId
    }

    /**
     * Slot IDs in the subscription manager is zero-based, but we want to show it
     * as 1-based in UI.
     */
    fun getDisplaySlotId(): Int {
        return getSlotId() + 1
    }

    fun getSubscriptionColor(): Int {
        Assert.isTrue(isActiveSubscription())
        // Force the alpha channel to 0xff to ensure the returned color is solid.
        return mSubscriptionColor or 0xff000000.toInt()
    }

    fun getSubscriptionName(): String? {
        Assert.isTrue(isActiveSubscription())
        return mSubscriptionName
    }

    fun getId(): String? {
        return mParticipantId
    }

    fun isSelf(): Boolean {
        return mSubId != OTHER_THAN_SELF_SUB_ID
    }

    fun isEmail(): Boolean {
        return mIsEmailAddress
    }

    fun isContactIdResolved(): Boolean {
        return mContactId != PARTICIPANT_CONTACT_ID_NOT_RESOLVED
    }

    fun isBlocked(): Boolean {
        return mBlocked
    }

    fun isUnknownSender(): Boolean {
        val unknownSender = getUnknownSenderDestination()
        return TextUtils.equals(mSendDestination, unknownSender)
    }

    fun toContentValues(): ContentValues {
        val values = ContentValues()
        values.put(ParticipantColumns.SUB_ID, mSubId)
        values.put(ParticipantColumns.SIM_SLOT_ID, mSlotId)
        values.put(DatabaseHelper.ParticipantColumns.SEND_DESTINATION, mSendDestination)

        if (!isUnknownSender()) {
            values.put(DatabaseHelper.ParticipantColumns.DISPLAY_DESTINATION, mDisplayDestination)
            values.put(DatabaseHelper.ParticipantColumns.NORMALIZED_DESTINATION,
                mNormalizedDestination)
            values.put(ParticipantColumns.FULL_NAME, mFullName)
            values.put(ParticipantColumns.FIRST_NAME, mFirstName)
        }

        values.put(ParticipantColumns.PROFILE_PHOTO_URI, mProfilePhotoUri)
        values.put(ParticipantColumns.CONTACT_ID, mContactId)
        values.put(ParticipantColumns.LOOKUP_KEY, mLookupKey)
        values.put(ParticipantColumns.BLOCKED, mBlocked)
        values.put(ParticipantColumns.SUBSCRIPTION_COLOR, mSubscriptionColor)
        values.put(ParticipantColumns.SUBSCRIPTION_NAME, mSubscriptionName)
        return values
    }

    private fun maybeSetupUnknownSender() {
        if (isUnknownSender()) {
            // Because your locale may change, we setup the display string for the unknown sender
            // on the fly rather than relying on the version in the database.
            val resources: Resources = Factory.get().applicationContext.resources
            mDisplayDestination = resources.getString(R.string.unknown_sender)
            mFullName = mDisplayDestination
        }
    }

    constructor(`in`: Parcel) : this() {
        mParticipantId = `in`.readString()
        mSubId = `in`.readInt()
        mSlotId = `in`.readInt()
        mNormalizedDestination = `in`.readString()
        mSendDestination = `in`.readString()
        mDisplayDestination = `in`.readString()
        mFullName = `in`.readString()
        mFirstName = `in`.readString()
        mProfilePhotoUri = `in`.readString()
        mContactId = `in`.readLong()
        mLookupKey = `in`.readString()
        mIsEmailAddress = `in`.readInt() != 0
        mBlocked = `in`.readInt() != 0
        mSubscriptionColor = `in`.readInt()
        mSubscriptionName = `in`.readString()
    }

    override fun describeContents(): Int {
        return 0
    }

    override fun writeToParcel(dest: Parcel, flags: Int) {
        dest.writeString(mParticipantId)
        dest.writeInt(mSubId)
        dest.writeInt(mSlotId)
        dest.writeString(mNormalizedDestination)
        dest.writeString(mSendDestination)
        dest.writeString(mDisplayDestination)
        dest.writeString(mFullName)
        dest.writeString(mFirstName)
        dest.writeString(mProfilePhotoUri)
        dest.writeLong(mContactId)
        dest.writeString(mLookupKey)
        dest.writeInt(if (mIsEmailAddress) 1 else 0)
        dest.writeInt(if (mBlocked) 1 else 0)
        dest.writeInt(mSubscriptionColor)
        dest.writeString(mSubscriptionName)
    }

    class ParticipantsQuery {
        companion object {
            @JvmField
            val PROJECTION = arrayOf(
                ParticipantColumns._ID,
                ParticipantColumns.SUB_ID,
                ParticipantColumns.SIM_SLOT_ID,
                ParticipantColumns.NORMALIZED_DESTINATION,
                ParticipantColumns.SEND_DESTINATION,
                ParticipantColumns.DISPLAY_DESTINATION,
                ParticipantColumns.FULL_NAME,
                ParticipantColumns.FIRST_NAME,
                ParticipantColumns.PROFILE_PHOTO_URI,
                ParticipantColumns.CONTACT_ID,
                ParticipantColumns.LOOKUP_KEY,
                ParticipantColumns.BLOCKED,
                ParticipantColumns.SUBSCRIPTION_COLOR,
                ParticipantColumns.SUBSCRIPTION_NAME,
                ParticipantColumns.CONTACT_DESTINATION,
            )

            const val INDEX_ID = 0
            const val INDEX_SUB_ID = 1
            const val INDEX_SIM_SLOT_ID = 2
            const val INDEX_NORMALIZED_DESTINATION = 3
            const val INDEX_SEND_DESTINATION = 4
            const val INDEX_DISPLAY_DESTINATION = 5
            const val INDEX_FULL_NAME = 6
            const val INDEX_FIRST_NAME = 7
            const val INDEX_PROFILE_PHOTO_URI = 8
            const val INDEX_CONTACT_ID = 9
            const val INDEX_LOOKUP_KEY = 10
            const val INDEX_BLOCKED = 11
            const val INDEX_SUBSCRIPTION_COLOR = 12
            const val INDEX_SUBSCRIPTION_NAME = 13
            const val INDEX_CONTACT_DESTINATION = 14
        }
    }

    companion object {
        // 原为 private static;CharacterizationTestRule 经反射按名清空(@JvmField 同名落类)。
        @JvmField
        internal val sSubIdtoParticipantIdCache = ArrayMap<Int, String>()

        // We always use -1 as default/invalid sub id although system may give us anything negative
        const val DEFAULT_SELF_SUB_ID = MmsManager.DEFAULT_SUB_ID

        // This needs to be something apart from valid or DEFAULT_SELF_SUB_ID
        const val OTHER_THAN_SELF_SUB_ID = DEFAULT_SELF_SUB_ID - 1

        // Active slot ids are non-negative. Using -1 to designate to inactive self participants.
        const val INVALID_SLOT_ID = -1

        // TODO: may make sense to move this to common place?
        const val PARTICIPANT_CONTACT_ID_NOT_RESOLVED = -1L
        const val PARTICIPANT_CONTACT_ID_NOT_FOUND = -2L

        /**
         * @return The MMS unknown sender participant entity
         */
        @JvmStatic
        fun getUnknownSenderDestination(): String {
            // This is a hard coded string rather than a localized one because we don't want it to
            // change when you change locale.
            return "\u02BCUNKNOWN_SENDER!\u02BC"
        }

        @JvmStatic
        fun getFromCursor(cursor: Cursor): ParticipantData {
            val pd = ParticipantData()
            pd.mParticipantId = cursor.getString(ParticipantsQuery.INDEX_ID)
            pd.mSubId = cursor.getInt(ParticipantsQuery.INDEX_SUB_ID)
            pd.mSlotId = cursor.getInt(ParticipantsQuery.INDEX_SIM_SLOT_ID)
            pd.mNormalizedDestination = cursor.getString(
                ParticipantsQuery.INDEX_NORMALIZED_DESTINATION)
            pd.mSendDestination = cursor.getString(ParticipantsQuery.INDEX_SEND_DESTINATION)
            pd.mDisplayDestination = cursor.getString(ParticipantsQuery.INDEX_DISPLAY_DESTINATION)
            pd.mContactDestination = cursor.getString(ParticipantsQuery.INDEX_CONTACT_DESTINATION)
            pd.mFullName = cursor.getString(ParticipantsQuery.INDEX_FULL_NAME)
            pd.mFirstName = cursor.getString(ParticipantsQuery.INDEX_FIRST_NAME)
            pd.mProfilePhotoUri = cursor.getString(ParticipantsQuery.INDEX_PROFILE_PHOTO_URI)
            pd.mContactId = cursor.getLong(ParticipantsQuery.INDEX_CONTACT_ID)
            pd.mLookupKey = cursor.getString(ParticipantsQuery.INDEX_LOOKUP_KEY)
            pd.mIsEmailAddress = MmsSmsUtils.isEmailAddress(pd.mSendDestination)
            pd.mBlocked = cursor.getInt(ParticipantsQuery.INDEX_BLOCKED) != 0
            pd.mSubscriptionColor = cursor.getInt(ParticipantsQuery.INDEX_SUBSCRIPTION_COLOR)
            pd.mSubscriptionName = cursor.getString(ParticipantsQuery.INDEX_SUBSCRIPTION_NAME)
            pd.maybeSetupUnknownSender()
            return pd
        }

        @JvmStatic
        fun getFromId(dbWrapper: DatabaseWrapper, participantId: String?): ParticipantData? {
            // 原文参数可空直传(Java 平台类型);Kotlin 侧以受检转换保形——null 参数沿旧路径
            // 绑定为 SQL NULL(匹配零行,返回 null),不引入新的崩溃点。
            @Suppress("UNCHECKED_CAST")
            val args = arrayOf(participantId) as Array<String>
            dbWrapper.query(DatabaseHelper.PARTICIPANTS_TABLE,
                ParticipantsQuery.PROJECTION,
                ParticipantColumns._ID + " =?",
                args, null, null, null).use { cursor ->
                return if (cursor.moveToFirst()) {
                    getFromCursor(cursor)
                } else {
                    null
                }
            }
        }

        // Shared code for getFromRawPhoneBySystemLocale and getFromRawPhoneBySimLocale
        private fun getFromRawPhone(phoneNumber: String?): ParticipantData {
            Assert.isTrue(phoneNumber != null)
            val pd = ParticipantData()
            pd.mParticipantId = null
            pd.mSubId = OTHER_THAN_SELF_SUB_ID
            pd.mSlotId = INVALID_SLOT_ID
            pd.mSendDestination = TextUtil.replaceUnicodeDigits(phoneNumber!!)
            pd.mIsEmailAddress = MmsSmsUtils.isEmailAddress(pd.mSendDestination)
            pd.mFullName = null
            pd.mFirstName = null
            pd.mProfilePhotoUri = null
            pd.mContactId = PARTICIPANT_CONTACT_ID_NOT_RESOLVED
            pd.mLookupKey = null
            pd.mBlocked = false
            pd.mSubscriptionColor = Color.TRANSPARENT
            pd.mSubscriptionName = null
            return pd
        }

        /**
         * Get an instance from a raw phone number and using system locale to normalize it.
         *
         * Use this when creating a participant that is for displaying UI and not associated
         * with a specific SIM. For example, when creating a conversation using user entered
         * phone number.
         *
         * @param phoneNumber The raw phone number
         * @return instance
         */
        @JvmStatic
        fun getFromRawPhoneBySystemLocale(phoneNumber: String?): ParticipantData {
            val pd = getFromRawPhone(phoneNumber)
            pd.mNormalizedDestination = if (pd.mIsEmailAddress) {
                pd.mSendDestination
            } else {
                PhoneUtils.getDefault().getCanonicalBySystemLocale(pd.mSendDestination!!)
            }
            pd.mDisplayDestination = if (pd.mIsEmailAddress) {
                pd.mNormalizedDestination
            } else {
                PhoneUtils.getDefault().formatForDisplay(pd.mNormalizedDestination!!)
            }
            pd.maybeSetupUnknownSender()
            return pd
        }

        /**
         * Get an instance from a raw phone number and using SIM or system locale to normalize it.
         *
         * Use this when creating a participant that is associated with a specific SIM. For example,
         * the sender of a received message or the recipient of a sending message that is already
         * targeted at a specific SIM.
         *
         * @param phoneNumber The raw phone number
         * @return instance
         */
        @JvmStatic
        fun getFromRawPhoneBySimLocale(
            phoneNumber: String?,
            subId: Int,
        ): ParticipantData {
            val pd = getFromRawPhone(phoneNumber)
            pd.mNormalizedDestination = if (pd.mIsEmailAddress) {
                pd.mSendDestination
            } else {
                PhoneUtils.get(subId).getCanonicalBySimLocale(pd.mSendDestination!!)
            }
            pd.mDisplayDestination = if (pd.mIsEmailAddress) {
                pd.mNormalizedDestination
            } else {
                PhoneUtils.getDefault().formatForDisplay(pd.mNormalizedDestination!!)
            }
            pd.maybeSetupUnknownSender()
            return pd
        }

        @JvmStatic
        fun getSelfParticipant(subId: Int): ParticipantData {
            Assert.isTrue(subId != OTHER_THAN_SELF_SUB_ID)
            val pd = ParticipantData()
            pd.mParticipantId = null
            pd.mSubId = subId
            pd.mSlotId = INVALID_SLOT_ID
            pd.mIsEmailAddress = false
            pd.mSendDestination = null
            pd.mNormalizedDestination = null
            pd.mDisplayDestination = null
            pd.mFullName = null
            pd.mFirstName = null
            pd.mProfilePhotoUri = null
            pd.mContactId = PARTICIPANT_CONTACT_ID_NOT_RESOLVED
            pd.mLookupKey = null
            pd.mBlocked = false
            pd.mSubscriptionColor = Color.TRANSPARENT
            pd.mSubscriptionName = null
            return pd
        }

        @JvmStatic
        fun getParticipantId(db: DatabaseWrapper, subId: Int): String? {
            var id: String?
            synchronized(sSubIdtoParticipantIdCache) {
                id = sSubIdtoParticipantIdCache[subId]
            }

            if (id != null) {
                return id
            }

            db.query(DatabaseHelper.PARTICIPANTS_TABLE,
                arrayOf(ParticipantColumns._ID),
                ParticipantColumns.SUB_ID + " =?",
                arrayOf(Integer.toString(subId)), null, null, null).use { cursor ->
                if (cursor.moveToFirst()) {
                    // We found an existing participant in the database
                    id = cursor.getString(0)
                    synchronized(sSubIdtoParticipantIdCache) {
                        // Add it to the cache for next time
                        sSubIdtoParticipantIdCache.put(subId, id)
                    }
                }
            }
            return id
        }
    }
}
