package dev.bipinnatus.messaging.core.domain

import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow

/**
 * 联系人选人域契约(S2/U3):新建会话的联系人数据 + 原始号码校验 + 收件人数上限。
 *
 * 语义锚点(实现侧负责,零漂移):
 *  - 常联系人 = 旧 `ContactUtil.getFrequentContacts`(CONTENT_STREQUENT_URI,加星/常联系,
 *    ContactUtil.java:333-340)经 `FrequentContactsCursorBuilder` 与全表按 lookup key
 *    合并补号码、滤除无电话条目的语义;
 *  - 全联系人 = 旧 `ContactUtil.getPhones`(Phone.CONTENT_URI + DIRECTORY_DEFAULT,
 *    每号码一行,按 SORT_KEY_PRIMARY 排,ContactUtil.java:221-236);
 *  - 搜索 = 旧 `ContactUtil.filterPhones`(Phone.CONTENT_FILTER_URI,联系人提供方的
 *    名字/号码智能匹配);
 *  - 上限 = 旧 `ContactPickerData.isTooManyParticipants`(MmsConfig recipientLimit,
 *    ContactPickerData.java:188-192);
 *  - 无 READ_CONTACTS 权限时返回空列表(旧 getEmptyQueryData 语义)。
 */

/** 选人列表的一行(一个联系人号码;同一联系人多号码 = 多行,同旧全表语义)。 */
data class ContactEntry(
    val contactId: Long,
    val lookupKey: String?,
    val displayName: String,
    /** 该行的号码/目的地(点击加入 chip 的值)。 */
    val destination: String,
    val photoUri: String?,
)

interface ContactRepository {

    /**
     * 常联系人(加星/常联系,保序;已滤除无电话号码条目)。strequent 集合小,
     * 保持全量读(S10/T10.3)。
     */
    suspend fun frequentContacts(): List<ContactEntry>

    /**
     * 全联系人的**分页流**(S10/T10.3):与旧 allContacts 同行集(每号码一行,
     * SORT_KEY_PRIMARY 序),窗口化(LIMIT/OFFSET)由实现侧完成——长通讯录不再
     * 整表入内存。领域面只持有不可变的懒流描述(PagingData)。无权限 → 空页。
     */
    fun allContactsPaged(): Flow<PagingData<ContactEntry>>

    /**
     * 名字/号码搜索的**分页流**(S10/T10.3):联系提供方智能匹配(CONTENT_FILTER_URI)
     * + 窗口化。空白 query = 空 PagingData。
     */
    fun searchContactsPaged(query: String): Flow<PagingData<ContactEntry>>

    /**
     * 原始输入是否可作为收件人(电话 = 可能号码;含 "@" 视为邮件地址——旧 chips 的
     * 双通道目的地语义)。用于"输入完整号码直接回车加 chip"。
     */
    fun isPossibleDestination(raw: String): Boolean

    /** 单会话收件人数上限(旧 MmsConfig recipientLimit;建会话走默认订阅)。 */
    fun recipientLimit(): Int
}
