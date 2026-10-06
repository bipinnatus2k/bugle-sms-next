package dev.bipinnatus.messaging.core.data.contacts

import android.content.Context
import android.provider.ContactsContract
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.google.i18n.phonenumbers.PhoneNumberUtil
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.bipinnatus.messaging.core.domain.ContactEntry
import dev.bipinnatus.messaging.core.domain.ContactRepository
import dev.bipinnatus.messaging.core.mmsprotocol.config.MmsConfigStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [ContactRepository] 的 ContactsContract 实现(S2/U3;公共 Android API,非 legacy 耦合)。
 *
 * 查询语义照旧(锚点见 [ContactRepository] KDoc):全表 = Phone.CONTENT_URI +
 * DIRECTORY_DEFAULT 每号码一行按 SORT_KEY_PRIMARY;常联系人 = CONTENT_STREQUENT_URI
 * 保序,按 lookup key 从全表补号码并滤除无电话条目(旧 FrequentContactsCursorBuilder
 * 的核心合并语义);搜索 = Phone.CONTENT_FILTER_URI 智能匹配。
 * 无 READ_CONTACTS 权限 → 空列表(旧 getEmptyQueryData)。
 */
@Singleton
class ContactsContractContactRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mmsConfig: MmsConfigStore,
) : ContactRepository {

    override suspend fun frequentContacts(): List<ContactEntry> = withContext(Dispatchers.IO) {
        if (!hasContactsPermission()) return@withContext emptyList()
        val all = queryAllContactRows()
        val phonesByLookup = all.filter { it.lookupKey != null }
            .associateBy { it.lookupKey!! }
        // 保序遍历 strequent(加星在前、常联系在后),补上号码;无电话的条目跳过。
        queryStrequentRows().mapNotNull { frequent ->
            phonesByLookup[frequent.lookupKey]
        }
    }

    //TODO: paging+flow懒加载
    override suspend fun allContacts(): List<ContactEntry> = withContext(Dispatchers.IO) {
        if (!hasContactsPermission()) return@withContext emptyList()
        queryAllContactRows()
    }

    //TODO: paging+flow懒加载
    override suspend fun searchContacts(query: String): List<ContactEntry> =
        withContext(Dispatchers.IO) {
            if (!hasContactsPermission() || query.isBlank()) return@withContext emptyList()
            val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI
                .buildUpon()
                .appendQueryParameter(
                    ContactsContract.DIRECTORY_PARAM_KEY,
                    ContactsContract.Directory.DEFAULT.toString(),
                )
                .appendEncodedPath(query.trim())
                .build()
            context.contentResolver.query(
                uri, PHONE_PROJECTION, null, null, SORT_KEY,
            )?.use(::mapPhoneRows) ?: emptyList()
        }

    override fun isPossibleDestination(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        // 邮件地址通道(旧 chips 支持邮件目的地;运营商邮件网关)。
        if (trimmed.contains('@')) return true
        return try {
            PhoneNumberUtil.getInstance().isPossibleNumber(
                trimmed,
                currentCountryCode(),
            )
        } catch (_: NumberFormatException) {
            false
        }
    }

    override fun recipientLimit(): Int = mmsConfig.recipientLimit(-1 /* 默认订阅,同旧 */)

    private fun hasContactsPermission(): Boolean = ContextCompat.checkSelfPermission(
        context, android.Manifest.permission.READ_CONTACTS,
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED

    /** 当前国家码(号码可能性判定的地区;网络 → SIM → 空)。 */
    private fun currentCountryCode(): String {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        return (tm?.networkCountryIso ?: tm?.simCountryIso ?: "").uppercase()
    }

    private fun queryAllContactRows(): List<ContactEntry> {
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI.buildUpon()
            .appendQueryParameter(
                ContactsContract.DIRECTORY_PARAM_KEY,
                ContactsContract.Directory.DEFAULT.toString(),
            )
            .build()
        return context.contentResolver.query(
            uri, PHONE_PROJECTION, null, null, SORT_KEY,
        )?.use(::mapPhoneRows) ?: emptyList()
    }

    /** strequent 行只有联系人级字段(无号码),号码靠 lookup key 从全表补。 */
    private fun queryStrequentRows(): List<StrequentRow> {
        return context.contentResolver.query(
            ContactsContract.Contacts.CONTENT_STREQUENT_URI,
            STREQUENT_PROJECTION, null, null, null,
        )?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        StrequentRow(
                            lookupKey = c.getStringOrNull(2),
                        ),
                    )
                }
            }
        } ?: emptyList()
    }

    private fun mapPhoneRows(c: android.database.Cursor): List<ContactEntry> = buildList {
        while (c.moveToNext()) {
            val name = c.getStringOrNull(1) ?: continue
            val number = c.getStringOrNull(3) ?: continue
            add(
                ContactEntry(
                    contactId = c.getLong(0),
                    lookupKey = c.getStringOrNull(6),
                    displayName = name,
                    destination = number,
                    photoUri = c.getStringOrNull(2),
                ),
            )
        }
    }

    private fun android.database.Cursor.getStringOrNull(index: Int): String? =
        if (isNull(index)) null else getString(index)

    private data class StrequentRow(val lookupKey: String?)

    private companion object {
        private val SORT_KEY: String =
            ContactsContract.CommonDataKinds.Phone.SORT_KEY_PRIMARY

        /** 旧 ContactUtil.PhoneQuery.PROJECTION(ContactUtil.java:79-91)。 */
        val PHONE_PROJECTION = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,   // 0
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY, // 1
            ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI,  // 2
            ContactsContract.CommonDataKinds.Phone.NUMBER,       // 3
            ContactsContract.CommonDataKinds.Phone.TYPE,         // 4
            ContactsContract.CommonDataKinds.Phone.LABEL,        // 5
            ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,   // 6
            ContactsContract.CommonDataKinds.Phone._ID,          // 7
            SORT_KEY,                                             // 8
        )

        val STREQUENT_PROJECTION = arrayOf(
            ContactsContract.Contacts._ID,
            ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
            ContactsContract.Contacts.LOOKUP_KEY,
        )

    }
}
