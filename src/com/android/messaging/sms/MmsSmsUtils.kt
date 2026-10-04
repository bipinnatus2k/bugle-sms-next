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

package com.android.messaging.sms

import android.content.Context
import android.net.Uri
import android.provider.BaseColumns
import android.text.TextUtils
import android.util.Patterns

import com.android.messaging.mmslib.SqliteWrapper
import com.android.messaging.util.LogUtil

import java.util.HashSet
import java.util.regex.Pattern

/**
 * Utility functions for the Messaging Service
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移(邮箱/号码判别链与 Threads.getOrCreateThreadId
 * 的 uri 拼装逐行保留)。
 */
object MmsSmsUtils {
    // An alias (or commonly called "nickname") is:
    // Nickname must begin with a letter.
    // Only letters a-z, numbers 0-9, or . are allowed in Nickname field.
    @JvmStatic
    fun isAlias(string: String?, subId: Int): Boolean {
        if (!MmsConfig.get(subId).isAliasEnabled()) {
            return false
        }

        val len = if (string == null) 0 else string.length

        if (len < MmsConfig.get(subId).getAliasMinChars() ||
            len > MmsConfig.get(subId).getAliasMaxChars()
        ) {
            return false
        }

        if (!Character.isLetter(string!![0])) { // Nickname begins with a letter
            return false
        }
        for (i in 1 until len) {
            val c = string[i]
            if (!(Character.isLetterOrDigit(c) || c == '.')) {
                return false
            }
        }

        return true
    }

    /**
     * mailbox         =       name-addr
     * name-addr       =       [display-name] angle-addr
     * angle-addr      =       [CFWS] "<" addr-spec ">" [CFWS]
     */
    @JvmField
    val NAME_ADDR_EMAIL_PATTERN =
        Pattern.compile("\\s*(\"[^\"]*\"|[^<>\"]+)\\s*<([^<>]+)>\\s*")

    @JvmStatic
    fun extractAddrSpec(address: String): String? {
        val match = NAME_ADDR_EMAIL_PATTERN.matcher(address)

        return if (match.matches()) {
            match.group(2)
        } else {
            address
        }
    }

    /**
     * Returns true if the address is an email address
     *
     * @param address the input address to be tested
     * @return true if address is an email address
     */
    @JvmStatic
    fun isEmailAddress(address: String?): Boolean {
        if (TextUtils.isEmpty(address)) {
            return false
        }

        val s = extractAddrSpec(address!!)
        val match = Patterns.EMAIL_ADDRESS.matcher(s)
        return match.matches()
    }

    /**
     * This pattern is intended for searching for carrier specific phone numbers starting with star
     * sign and digits such as the voice mail number.
     * (e.g. *20 Chile Claro)
     */
    private val PHONE_NUMBER_STARTING_WITH_STAR_PATTERN =
        Pattern.compile("\\*[0-9]+")

    /**
     * Returns true if the number is a Phone number
     *
     * @param number the input number to be tested
     * @return true if number is a Phone number
     */
    @JvmStatic
    fun isPhoneNumber(number: String?): Boolean {
        if (TextUtils.isEmpty(number)) {
            return false
        }

        var match = Patterns.PHONE.matcher(number)
        if (!match.matches()) {
            match = PHONE_NUMBER_STARTING_WITH_STAR_PATTERN.matcher(number)
            return match.matches()
        }
        return true
    }

    /**
     * Check if MMS is required when sending to email address
     *
     * @param destinationHasEmailAddress destination includes an email address
     * @return true if MMS is required.
     */
    @JvmStatic
    fun getRequireMmsForEmailAddress(destinationHasEmailAddress: Boolean,
        subId: Int): Boolean {
        return if (!TextUtils.isEmpty(MmsConfig.get(subId).getEmailGateway())) {
            false
        } else {
            destinationHasEmailAddress
        }
    }

    /**
     * Helper functions for the "threads" table used by MMS and SMS.
     */
    class Threads : android.provider.Telephony.ThreadsColumns {
        companion object {
            private val ID_PROJECTION = arrayOf(BaseColumns._ID)
            private val THREAD_ID_CONTENT_URI = Uri.parse(
                "content://mms-sms/threadID")
            val CONTENT_URI = Uri.withAppendedPath(
                android.provider.Telephony.MmsSms.CONTENT_URI, "conversations")

            /**
             * This is a single-recipient version of
             * getOrCreateThreadId.  It's convenient for use with SMS
             * messages.
             */
            @JvmStatic
            fun getOrCreateThreadId(context: Context, recipient: String?): Long {
                val recipients = HashSet<String>()

                // null 收件人在下游 appendQueryParameter 必崩(Java 同),此处快速失败
                recipients.add(recipient!!)
                return getOrCreateThreadId(context, recipients)
            }

            /**
             * Given the recipients list and subject of an unsaved message,
             * return its thread ID.  If the message starts a new thread,
             * allocate a new thread ID.  Otherwise, use the appropriate
             * existing thread ID.
             *
             * Find the thread ID of the same set of recipients (in
             * any order, without any additions). If one
             * is found, return it.  Otherwise, return a unique thread ID.
             */
            @JvmStatic
            fun getOrCreateThreadId(
                context: Context, recipients: Set<String>): Long {
                val uriBuilder = THREAD_ID_CONTENT_URI.buildUpon()

                for (recipient in recipients) {
                    var r = recipient
                    if (isEmailAddress(r)) {
                        r = extractAddrSpec(r)!!
                    }

                    uriBuilder.appendQueryParameter("recipient", r)
                }

                val uri = uriBuilder.build()
                //if (DEBUG) Rlog.v(TAG, "getOrCreateThreadId uri: " + uri);

                val cursor = SqliteWrapper.query(context, context.contentResolver,
                    uri, ID_PROJECTION, null, null, null)
                if (cursor != null) {
                    cursor.use {
                        if (it.moveToFirst()) {
                            return it.getLong(0)
                        } else {
                            LogUtil.e(LogUtil.BUGLE_DATAMODEL_TAG,
                                "getOrCreateThreadId returned no rows!")
                        }
                    }
                }

                LogUtil.e(LogUtil.BUGLE_DATAMODEL_TAG, "getOrCreateThreadId failed with " +
                    LogUtil.sanitizePII(recipients.toString()))
                throw IllegalArgumentException("Unable to find or allocate a thread ID.")
            }
        }
    }
}
