/*
 * Copyright (C) 2015 The Android Open Source Project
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

package com.android.messaging.util

import android.Manifest
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Contacts
import android.provider.ContactsContract.Directory
import android.provider.ContactsContract.PhoneLookup
import android.provider.ContactsContract.Profile
import com.android.messaging.datamodel.CursorQueryData
import com.android.messaging.sms.MmsSmsUtils

/**
 * Utility class including logic to list, filter, and lookup phone and emails in CP2.
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(CP2 投影列序/排序键/directory 参数拼接链逐字节
 * 保留;查询常量类保持静态嵌套形态,PROJECTION 以 @JvmField 承载——数组不可 const)。
 */
object ContactUtil {
    /**
     * Index of different columns in phone or email queries. All queries below should confirm to
     * this column content and ordering so that caller can use the uniformed way to process
     * returned cursors.
     */
    const val INDEX_CONTACT_ID = 0
    const val INDEX_DISPLAY_NAME = 1
    const val INDEX_PHOTO_URI = 2
    const val INDEX_PHONE_EMAIL = 3
    const val INDEX_PHONE_EMAIL_TYPE = 4
    const val INDEX_PHONE_EMAIL_LABEL = 5

    // An optional lookup_id column used by PhoneLookupQuery that is needed when querying for
    // contact information.
    const val INDEX_LOOKUP_KEY = 6

    // An optional _id column to query results that need to be displayed in a list view.
    const val INDEX_DATA_ID = 7

    // An optional sort_key column for displaying contact section labels.
    const val INDEX_SORT_KEY = 8

    // Lookup key column index specific to frequent contacts query.
    const val INDEX_LOOKUP_KEY_FREQUENT = 3

    /**
     * Constants for listing and filtering phones.
     */
    class PhoneQuery {
        companion object {
            const val SORT_KEY = Phone.SORT_KEY_PRIMARY

            @JvmField
            val PROJECTION = arrayOf(
                Phone.CONTACT_ID,                   // 0
                Phone.DISPLAY_NAME_PRIMARY,         // 1
                Phone.PHOTO_THUMBNAIL_URI,          // 2
                Phone.NUMBER,                       // 3
                Phone.TYPE,                         // 4
                Phone.LABEL,                        // 5
                Phone.LOOKUP_KEY,                   // 6
                Phone._ID,                          // 7
                PhoneQuery.SORT_KEY                 // 8
            )
        }
    }

    /**
     * Constants for looking up phone numbers.
     */
    class PhoneLookupQuery {
        companion object {
            @JvmField
            val PROJECTION = arrayOf(
                // The _ID field points to the contact id of the content
                PhoneLookup._ID,                          // 0
                PhoneLookup.DISPLAY_NAME,                 // 1
                PhoneLookup.PHOTO_THUMBNAIL_URI,          // 2
                PhoneLookup.NUMBER,                       // 3
                PhoneLookup.TYPE,                         // 4
                PhoneLookup.LABEL,                        // 5
                PhoneLookup.LOOKUP_KEY                    // 6
                // The data id is not included as part of the projection since it's not part of
                // PhoneLookup. This is okay because the _id field serves as both the data id and
                // contact id. Also we never show the results directly in a list view so we are not
                // concerned about duplicated _id's (namely, the same contact has two same phone
                // numbers)
            )
        }
    }

    /**
     * Constants for listing and filtering emails.
     */
    class EmailQuery {
        companion object {
            const val SORT_KEY = Email.SORT_KEY_PRIMARY

            @JvmField
            val PROJECTION = arrayOf(
                Email.CONTACT_ID,                   // 0
                Email.DISPLAY_NAME_PRIMARY,         // 1
                Email.PHOTO_THUMBNAIL_URI,          // 2
                Email.ADDRESS,                      // 3
                Email.TYPE,                         // 4
                Email.LABEL,                        // 5
                Email.LOOKUP_KEY,                   // 6
                Email._ID,                          // 7
                EmailQuery.SORT_KEY                 // 8
            )
        }
    }

    const val INDEX_SELF_QUERY_LOOKUP_KEY = 3

    /**
     * Constants for querying self from CP2.
     */
    class SelfQuery {
        companion object {
            @JvmField
            val PROJECTION = arrayOf(
                Profile._ID,                        // 0
                Profile.DISPLAY_NAME_PRIMARY,       // 1
                Profile.PHOTO_THUMBNAIL_URI,        // 2
                Profile.LOOKUP_KEY                  // 3
                // Phone number, type, label and data_id is not provided in this projection since
                // Profile CONTENT_URI doesn't include this information. Also, we don't need it
                // we just need the name and avatar url.
            )
        }
    }

    class StructuredNameQuery {
        companion object {
            @JvmField
            val PROJECTION = arrayOf(
                StructuredName.DISPLAY_NAME,
                StructuredName.GIVEN_NAME,
                StructuredName.FAMILY_NAME,
                StructuredName.PREFIX,
                StructuredName.MIDDLE_NAME,
                StructuredName.SUFFIX
            )
        }
    }

    const val INDEX_STRUCTURED_NAME_DISPLAY_NAME = 0
    const val INDEX_STRUCTURED_NAME_GIVEN_NAME = 1
    const val INDEX_STRUCTURED_NAME_FAMILY_NAME = 2
    const val INDEX_STRUCTURED_NAME_PREFIX = 3
    const val INDEX_STRUCTURED_NAME_MIDDLE_NAME = 4
    const val INDEX_STRUCTURED_NAME_SUFFIX = 5

    const val INVALID_CONTACT_ID: Long = -1

    @JvmStatic
    fun getSelf(context: Context): CursorQueryData {
        if (!hasReadContactsPermission()) {
            return CursorQueryData.getEmptyQueryData()
        }
        return CursorQueryData(context, Profile.CONTENT_URI, SelfQuery.PROJECTION, null, null, null)
    }

    /**
     * Get a list of phones sorted by contact name. One contact may have multiple phones.
     * In that case, each phone will be returned as a separate record in the result cursor.
     */
    @JvmStatic
    fun getPhones(context: Context): CursorQueryData {
        if (!hasReadContactsPermission()) {
            return CursorQueryData.getEmptyQueryData()
        }

        // The AOSP Contacts provider allows adding a ContactsContract.REMOVE_DUPLICATE_ENTRIES
        // query parameter that removes duplicate (raw) numbers. Unfortunately, we can't use that
        // because it causes the some phones' contacts provider to return incorrect sections.
        val uri = Phone.CONTENT_URI.buildUpon()
            .appendQueryParameter(
                ContactsContract.DIRECTORY_PARAM_KEY, Directory.DEFAULT.toString()
            )
            .appendQueryParameter(Contacts.EXTRA_ADDRESS_BOOK_INDEX, "true")
            .build()

        return CursorQueryData(
            context, uri, PhoneQuery.PROJECTION, null, null,
            PhoneQuery.SORT_KEY
        )
    }

    /**
     * Lookup a destination (phone, email). Supplied destination should be a relatively complete
     * one for this to succeed. PhoneLookup / EmailLookup URI will apply some smartness to do a
     * loose match to see whether there is a contact that matches this destination.
     */
    @JvmStatic
    fun lookupDestination(context: Context, destination: String): CursorQueryData {
        return if (MmsSmsUtils.isEmailAddress(destination)) {
            lookupEmail(context, destination)
        } else {
            lookupPhone(context, destination)
        }
    }

    /**
     * Returns whether the search text indicates an email based search or a phone number based one.
     */
    private fun shouldFilterForEmail(searchText: String?): Boolean {
        return searchText != null && searchText.contains("@")
    }

    /**
     * Get a list of destinations (phone, email) matching the partial destination.
     */
    @JvmStatic
    fun filterDestination(context: Context, destination: String?): CursorQueryData {
        return if (shouldFilterForEmail(destination)) {
            filterEmails(context, destination!!)
        } else {
            filterPhones(context, destination!!)
        }
    }

    /**
     * Get a list of destinations (phone, email) matching the partial destination in work profile.
     */
    @JvmStatic
    fun filterDestinationEnterprise(context: Context, destination: String?): CursorQueryData {
        return if (shouldFilterForEmail(destination)) {
            filterEmailsEnterprise(context, destination!!)
        } else {
            filterPhonesEnterprise(context, destination!!)
        }
    }

    /**
     * Get a list of phones matching a search criteria. The search may be on contact name or
     * phone number. In case search is on contact name, all matching contact's phone number
     * will be returned.
     * NOTE: This is visible for testing only, clients should only call filterDestination() since
     * we support email addresses as well.
     */
    @JvmStatic
    fun filterPhones(context: Context, query: String?): CursorQueryData {
        return filterPhonesInternal(context, Phone.CONTENT_FILTER_URI, query, Directory.DEFAULT)
    }

    /**
     * Similar to [filterPhones], but search in work profile instead.
     */
    @JvmStatic
    fun filterPhonesEnterprise(context: Context, query: String?): CursorQueryData {
        return filterPhonesInternal(
            context, Phone.ENTERPRISE_CONTENT_FILTER_URI, query,
            Directory.ENTERPRISE_DEFAULT
        )
    }

    private fun filterPhonesInternal(
        context: Context,
        phoneFilterBaseUri: Uri, query: String?, directoryId: Long
    ): CursorQueryData {
        if (!hasReadContactsPermission()) {
            return CursorQueryData.getEmptyQueryData()
        }
        val phoneFilterUri = buildDirectorySearchUri(phoneFilterBaseUri, query!!, directoryId)
        return CursorQueryData(
            context,
            phoneFilterUri,
            PhoneQuery.PROJECTION, null, null,
            PhoneQuery.SORT_KEY
        )
    }

    /**
     * Lookup a phone based on a phone number. Supplied phone should be a relatively complete
     * phone number for this to succeed. PhoneLookup URI will apply some smartness to do a
     * loose match to see whether there is a contact that matches this phone.
     * NOTE: This is visible for testing only, clients should only call lookupDestination() since
     * we support email addresses as well.
     */
    @JvmStatic
    fun lookupPhone(context: Context, phone: String): CursorQueryData {
        if (!hasReadContactsPermission()) {
            return CursorQueryData.getEmptyQueryData()
        }

        val uri = getPhoneLookupUri().buildUpon()
            .appendPath(phone).build()

        return CursorQueryData(context, uri, PhoneLookupQuery.PROJECTION, null, null, null)
    }

    /**
     * Get a list of emails matching a search criteria. In Bugle, since email is not a common
     * usage scenario, we should only do email search after user typed in a query indicating
     * an intention to search by email (for example, "joe@").
     * NOTE: This is visible for testing only, clients should only call filterDestination() since
     * we support email addresses as well.
     */
    @JvmStatic
    fun filterEmails(context: Context, query: String?): CursorQueryData {
        return filterEmailsInternal(context, Email.CONTENT_FILTER_URI, query, Directory.DEFAULT)
    }

    /**
     * Similar to [filterEmails], but search in work profile instead.
     */
    @JvmStatic
    fun filterEmailsEnterprise(context: Context, query: String?): CursorQueryData {
        return filterEmailsInternal(
            context, Email.ENTERPRISE_CONTENT_FILTER_URI, query,
            Directory.ENTERPRISE_DEFAULT
        )
    }

    private fun filterEmailsInternal(
        context: Context,
        filterEmailsBaseUri: Uri, query: String?, directoryId: Long
    ): CursorQueryData {
        if (!hasReadContactsPermission()) {
            return CursorQueryData.getEmptyQueryData()
        }
        val filterEmailsUri = buildDirectorySearchUri(filterEmailsBaseUri, query!!, directoryId)
        return CursorQueryData(
            context,
            filterEmailsUri,
            PhoneQuery.PROJECTION, null, null,
            PhoneQuery.SORT_KEY
        )
    }

    /**
     * Lookup emails based a complete email address. Since there is no special logic needed for
     * email lookup, this simply calls filterEmails.
     * NOTE: This is visible for testing only, clients should only call lookupDestination() since
     * we support email addresses as well.
     */
    @JvmStatic
    fun lookupEmail(context: Context, email: String): CursorQueryData {
        if (!hasReadContactsPermission()) {
            return CursorQueryData.getEmptyQueryData()
        }

        val uri = getEmailContentLookupUri().buildUpon()
            .appendPath(email)
            .appendQueryParameter(
                ContactsContract.DIRECTORY_PARAM_KEY, Directory.DEFAULT.toString()
            )
            .build()

        return CursorQueryData(
            context, uri, EmailQuery.PROJECTION, null, null,
            EmailQuery.SORT_KEY
        )
    }

    /**
     * Looks up the structured name for a contact.
     *
     * @param primaryOnly If there are multiple raw contacts, set this flag to return only the
     * name used as the primary display name. Otherwise, this method returns all names.
     */
    private fun lookupStructuredName(
        context: Context, contactId: Long,
        primaryOnly: Boolean
    ): CursorQueryData {
        if (!hasReadContactsPermission()) {
            return CursorQueryData.getEmptyQueryData()
        }

        // TODO: Handle enterprise contacts
        val uri = ContactsContract.Contacts.CONTENT_URI.buildUpon()
            .appendPath(contactId.toString())
            .appendPath(ContactsContract.Contacts.Data.CONTENT_DIRECTORY).build()

        var selection = ContactsContract.Data.MIMETYPE + "=?"
        val selectionArgs = arrayOf(
            StructuredName.CONTENT_ITEM_TYPE
        )
        if (primaryOnly) {
            selection += " AND " + Contacts.DISPLAY_NAME_PRIMARY + "=" +
                StructuredName.DISPLAY_NAME
        }

        return CursorQueryData(
            context, uri,
            StructuredNameQuery.PROJECTION, selection, selectionArgs, null
        )
    }

    /**
     * Looks up the first name for a contact. If there are multiple raw
     * contacts, this returns the name that is associated with the contact's
     * primary display name. The name is null when contact id does not exist
     * (possibly because it is a corp contact) or it does not have a first name.
     */
    @JvmStatic
    fun lookupFirstName(context: Context, contactId: Long): String? {
        if (isEnterpriseContactId(contactId)) {
            return null
        }
        var firstName: String? = null
        lookupStructuredName(context, contactId, true)
            .performSynchronousQuery().use { nameCursor ->
                if (nameCursor != null && nameCursor.moveToFirst()) {
                    firstName = nameCursor.getString(INDEX_STRUCTURED_NAME_GIVEN_NAME)
                }
            }
        return firstName
    }

    /**
     * Returns if a given contact id is valid.
     */
    @JvmStatic
    fun isValidContactId(contactId: Long): Boolean {
        return contactId >= 0
    }

    /**
     * Returns if a given contact id belongs to managed profile.
     */
    @JvmStatic
    fun isEnterpriseContactId(contactId: Long): Boolean {
        return ContactsContract.Contacts.isEnterpriseContactId(contactId)
    }

    /**
     * Returns Email lookup uri that will query both primary and corp profile
     */
    private fun getEmailContentLookupUri(): Uri {
        return Email.ENTERPRISE_CONTENT_LOOKUP_URI
    }

    /**
     * Returns PhoneLookup URI.
     */
    @JvmStatic
    fun getPhoneLookupUri(): Uri {
        return PhoneLookup.ENTERPRISE_CONTENT_FILTER_URI
    }

    @JvmStatic
    fun hasReadContactsPermission(): Boolean {
        return OsUtil.hasPermission(Manifest.permission.READ_CONTACTS)
    }

    private fun buildDirectorySearchUri(uri: Uri, query: String, directoryId: Long): Uri {
        return uri.buildUpon()
            .appendPath(query)
            .appendQueryParameter(
                ContactsContract.DIRECTORY_PARAM_KEY, directoryId.toString()
            )
            .build()
    }
}
