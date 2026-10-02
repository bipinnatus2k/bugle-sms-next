package dev.bipinnatus.messaging.core.data.participant

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.ContactsContract
import dev.bipinnatus.messaging.core.data.participant.FakeContactsProvider.Contact

/**
 * S6/C5 的 CP2 替身(模式照 [dev.bipinnatus.messaging.core.data.FakeTelephonyProvider]:
 * ContentProviderController 注册进 shadow,查询面按旧 ContactUtil 的 URI 形态应答):
 *  - PhoneLookup 企业过滤(`content://com.android.contacts/phone_lookup_enterprise/<号码>`,
 *    ContactUtil.java:326-329 的查询落点;7 列投影 = PhoneLookupQuery.PROJECTION :96-110);
 *  - StructuredName(`content://com.android.contacts/contacts/<id>/data`,ContactUtil.java:
 *    397-405;6 列投影 = StructuredNameQuery.PROJECTION :159-166)。
 * 未登记的号码/联系人 → 空游标(= 旧"无匹配"分支);未登记的 URI → null。
 */
class FakeContactsProvider private constructor() : ContentProvider() {

    data class Contact(
        val contactId: Long,
        val displayName: String?,
        val givenName: String?,
        val photoUri: String?,
        val number: String,
        val lookupKey: String?,
    )

    private val contactsByNumber = LinkedHashMap<String, Contact>()

    fun put(contact: Contact) {
        contactsByNumber[contact.number] = contact
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val path = uri.path ?: return null
        return when {
            path.startsWith("/phone_lookup_enterprise/") -> {
                val contact = contactsByNumber[uri.lastPathSegment]
                MatrixCursor(
                    arrayOf(
                        ContactsContract.PhoneLookup._ID,
                        ContactsContract.PhoneLookup.DISPLAY_NAME,
                        ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI,
                        ContactsContract.PhoneLookup.NUMBER,
                        ContactsContract.PhoneLookup.TYPE,
                        ContactsContract.PhoneLookup.LABEL,
                        ContactsContract.PhoneLookup.LOOKUP_KEY,
                    ),
                ).apply {
                    if (contact != null) {
                        addRow(
                            arrayOf<Any?>(
                                contact.contactId,
                                contact.displayName,
                                contact.photoUri,
                                contact.number,
                                2,
                                null,
                                contact.lookupKey,
                            ),
                        )
                    }
                }
            }

            Regex("^/contacts/\\d+/data").matches(path) -> {
                val contactId = path.split("/")[2].toLong()
                val contact = contactsByNumber.values.firstOrNull { it.contactId == contactId }
                MatrixCursor(
                    arrayOf(
                        ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME,
                        ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME,
                        ContactsContract.CommonDataKinds.StructuredName.PREFIX,
                        ContactsContract.CommonDataKinds.StructuredName.MIDDLE_NAME,
                        ContactsContract.CommonDataKinds.StructuredName.SUFFIX,
                    ),
                ).apply {
                    if (contact != null) {
                        addRow(
                            arrayOf<Any?>(
                                contact.displayName,
                                contact.givenName,
                                null,
                                null,
                                null,
                                null,
                            ),
                        )
                    }
                }
            }

            else -> null
        }
    }

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    companion object {
        /** 注册进 shadow(权威 = CP2 主联系人包名;ContentProviderController 模式)。 */
        fun register(): FakeContactsProvider =
            FakeContactsProvider().also {
                org.robolectric.android.controller.ContentProviderController
                    .of(it).create("com.android.contacts")
            }
    }
}
