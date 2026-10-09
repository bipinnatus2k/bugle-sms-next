package dev.bipinnatus.messaging.core.data.contacts

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.google.i18n.phonenumbers.PhoneNumberUtil
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.bipinnatus.messaging.core.domain.ContactEntry
import dev.bipinnatus.messaging.core.domain.ContactRepository
import dev.bipinnatus.messaging.core.mmsprotocol.config.MmsConfigStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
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

    /**
     * 全联系人分页读面(S10/T10.3):与旧 allContacts 同行集/排序,窗口化由
     * [ContactsPagingSource] 借 ContactsContract 的 LIMIT 参数("offset,count"
     * 语法,提供方透传为 SQLite LIMIT)承担;排序锚 = SORT_KEY_PRIMARY(全序稳定,
     * OFFSET 切页可重入)。无权限 → 空页(旧 getEmptyQueryData 语义)。
     */
    override fun allContactsPaged(): Flow<PagingData<ContactEntry>> = pagedContacts { offset, limit ->
        ContactsContract.CommonDataKinds.Phone.CONTENT_URI.buildUpon()
            .appendQueryParameter(
                ContactsContract.DIRECTORY_PARAM_KEY,
                ContactsContract.Directory.DEFAULT.toString(),
            )
            .appendQueryParameter(
                ContactsContract.LIMIT_PARAM_KEY,
                "$offset,$limit",
            )
            .build()
    }

    /**
     * 搜索分页读面(S10/T10.3):CONTENT_FILTER_URI 智能匹配 + 同款 LIMIT 窗口化;
     * 空白 query = 空 PagingData(旧"空串即全部"语义由 VM 的 query 分流承载,本面
     * 只收非空 query)。
     */
    override fun searchContactsPaged(query: String): Flow<PagingData<ContactEntry>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return flowOf(PagingData.empty())
        return pagedContacts { offset, limit ->
            ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI
                .buildUpon()
                .appendQueryParameter(
                    ContactsContract.DIRECTORY_PARAM_KEY,
                    ContactsContract.Directory.DEFAULT.toString(),
                )
                .appendEncodedPath(trimmed)
                .appendQueryParameter(
                    ContactsContract.LIMIT_PARAM_KEY,
                    "$offset,$limit",
                )
                .build()
        }
    }

    /** 共用 Pager 构造(S10/T10.3):窗口参数注入 uri,行查询/权限在仓库侧。 */
    private fun pagedContacts(uriFor: (offset: Int, limit: Int) -> Uri): Flow<PagingData<ContactEntry>> =
        Pager(
            // 快滚条适配(与消息流同解,fastscroll + paging):enablePlaceholders=true
            // 让 LazyPagingItems 行数 = 全量行数(total 经 itemsBefore/After 元数据进
            // presenter),滚动条 thumb 分母不随分页加载进度增长;jumpThreshold 配合
            // [ContactsPagingSource.getRefreshKey](OFFSET 源任意键合法)——拖拽落点
            // 远超已装载窗口时环绕落点重开代际。
            config = PagingConfig(
                pageSize = PAGE_SIZE,
                enablePlaceholders = true,
                jumpThreshold = 5 * PAGE_SIZE,
            ),
            pagingSourceFactory = {
                ContactsPagingSource { offset, limit ->
                    if (!hasContactsPermission()) {
                        return@ContactsPagingSource ContactPage(emptyList(), total = 0)
                    }
                    withContext(Dispatchers.IO) {
                        val rows = queryPhoneRows(uriFor(offset, limit))
                        // 满页才查全量行数(短页 = 尽头,total 由行数直接推得,省一次
                        // provider 计数查询)。
                        val total =
                            if (rows.size < limit) offset + rows.size else countPhoneRows(uriFor)
                        ContactPage(rows, total)
                    }
                }
            },
        ).flow

    /**
     * 全量行数(同 [uriFor] 的查询/排序;只取 cursor.count 不搬行——provider 侧执行,
     * 传输仅首窗口)。占位符元数据的 itemsAfter 真值源,快滚条 thumb 稳定的分母。
     */
    private fun countPhoneRows(uriFor: (offset: Int, limit: Int) -> Uri): Int =
        context.contentResolver.query(
            // "0,<上限>" = 全量窗口(provider 透传 SQLite LIMIT,大数合法)。
            uriFor(0, Int.MAX_VALUE),
            arrayOf(ContactsContract.CommonDataKinds.Phone._ID),
            null,
            null,
            SORT_KEY,
        )?.use { it.count } ?: 0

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

    /** 全表行查询(常联系人补号码用;无窗口参数,小面全量)。 */
    private fun queryAllContactRows(): List<ContactEntry> =
        queryPhoneRows(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI.buildUpon()
                .appendQueryParameter(
                    ContactsContract.DIRECTORY_PARAM_KEY,
                    ContactsContract.Directory.DEFAULT.toString(),
                )
                .build(),
        )

    private fun queryPhoneRows(uri: Uri): List<ContactEntry> =
        context.contentResolver.query(
            uri, PHONE_PROJECTION, null, null, SORT_KEY,
        )?.use(::mapPhoneRows) ?: emptyList()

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
        /** 联系人分页页大小(S10/T10.3;与 [ContactsPagingSource] 的 refreshKey 对齐)。 */
        const val PAGE_SIZE = 60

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

/**
 * 联系人行分页源(S10/T10.3):ContentResolver 无 Room 式 PagingSource 生成,自写
 * 窗口推进——每页注入 [loadPage](仓库侧:LIMIT 参数 uri + 权限门 + 行映射),
 * 满页才给 nextKey(短页 = 尽头)。
 *
 * 窗口语义与 room-paging 的 LimitOffsetPagingSource 同款(S10 复审定案):
 *  - **prevKey 恒 null(不做 Prepend)**——OFFSET 键下 Prepend 会按自身 loadSize
 *    切窗,与 Append 键步进(initialLoadSize = 3×pageSize)错位,产生重复行;向上
 *    滚动的重载统一走 refresh([getRefreshKey] 直接回锚 anchorPosition——OFFSET 源
 *    任意键都是合法起点,回锚即从该行起重开窗口,无缺口)。
 *  - nextKey = offset + rows.size,键随实际装载步进,不预设 pageSize 网格。
 *
 * 占位符元数据(快滚条 × paging,与消息流同解):itemsBefore = offset,
 * itemsAfter = total − offset − 行数——enablePlaceholders 下 presenter 由此还原
 * 全量行数,滚动条 thumb 分母恒定;跳转靠 jumpThreshold + [getRefreshKey]。
 *
 * **jumpingSupported 必须显式 true**:PagingConfig.jumpThreshold 的配套约束在
 * PageFetcherSnapshot 收集期 require(缺 true 直接 IAE 崩,真机已踩);OFFSET 键 +
 * getRefreshKey 回锚语义天然满足跳转装载。
 */
internal class ContactsPagingSource(
    private val loadPage: suspend (offset: Int, limit: Int) -> ContactPage,
) : PagingSource<Int, ContactEntry>() {
    override val jumpingSupported: Boolean
        get() = true

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, ContactEntry> {
        val offset = params.key ?: 0
        val page = loadPage(offset, params.loadSize)
        return PagingSource.LoadResult.Page(
            data = page.rows,
            prevKey = null,
            nextKey = if (page.rows.size < params.loadSize) null else offset + page.rows.size,
            itemsBefore = offset,
            itemsAfter = (page.total - offset - page.rows.size).coerceAtLeast(0),
        )
    }

    override fun getRefreshKey(state: PagingState<Int, ContactEntry>): Int? =
        state.anchorPosition
}

/** 单页装载结果:窗口行 + 同查询/同排序的全量行数(占位符元数据真值源)。 */
internal class ContactPage(
    val rows: List<ContactEntry>,
    val total: Int,
)
