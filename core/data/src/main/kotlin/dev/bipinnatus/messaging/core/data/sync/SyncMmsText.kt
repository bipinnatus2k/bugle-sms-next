package dev.bipinnatus.messaging.core.data.sync

/**
 * PDU 文本编解码(S6/C2):旧 `DatabaseMessages.getDecodedString / getStringBytes`
 * (src/com/android/messaging/sms/DatabaseMessages.java:909-932)与
 * `android.support.v7.mms.pdu.CharacterSets` 的 MIB 枚举表的 Kotlin 移植。
 *
 * 用途(SyncMessagesAction 落库链):
 *  - MMS 主题解码:`MmsMessage.load`(DatabaseMessages.java:336-345)——PduPersister 以
 *    ISO_8859_1 存列,读取时按 `sub_cs` 列还原;
 *  - MMS 部件文本解码:`MmsPart.loadText`(DatabaseMessages.java:612-652)嵌入文本类型
 *    按 `chset` 列解码;
 *  - MMS 发件人地址解码:`MmsAddr.get`(DatabaseMessages.java:894-903)。
 *
 * 语义逐字对齐:charset = ANY_CHARSET(0)→ 平台默认字符集(`new String(data)` /
 * `data.getBytes()`);已知 MIB 枚举 → 对应 MIME 名;未知枚举/不支持的编码 → 回退
 * ISO_8859_1(旧 catch UnsupportedEncodingException 的分支)。
 */
internal object SyncMmsText {

    /** CharacterSets.ANY_CHARSET(DatabaseMessages.java:910 判定输入)。 */
    private const val ANY_CHARSET: Int = 0x00

    /** CharacterSets.ISO_8859_1(主题/地址的存储编码)。 */
    private const val ISO_8859_1: Int = 0x04

    /**
     * MIB 枚举 → MIME 名表(CharacterSets.java:317-342 / 366-391 的两张平行数组,
     * 以 (枚举, 名) 对直书)。
     */
    private val MIBENUM_TO_NAME: Map<Int, String> = mapOf(
        0x00 to "*",
        0x03 to "us-ascii",
        0x04 to "iso-8859-1",
        0x05 to "iso-8859-2",
        0x06 to "iso-8859-3",
        0x07 to "iso-8859-4",
        0x08 to "iso-8859-5",
        0x09 to "iso-8859-6",
        0x0A to "iso-8859-7",
        0x0B to "iso-8859-8",
        0x0C to "iso-8859-9",
        0x11 to "shift_JIS",
        0x12 to "euc-jp",
        0x26 to "euc-kr",
        0x27 to "iso-2022-jp",
        0x28 to "iso-2022-jp-2",
        0x6A to "utf-8",
        0x71 to "gbk",
        0x72 to "gb18030",
        0x07E9 to "gb2312",
        0x07EA to "big5",
        0x03E8 to "iso-10646-ucs-2",
        0x03F7 to "utf-16",
        0x0825 to "hz-gb-2312",
    )

    /**
     * `getDecodedString`(DatabaseMessages.java:909-918):ANY_CHARSET → 平台默认;
     * 已知枚举 → MIME 名解码;未知 → ISO_8859_1 回退。
     */
    fun decode(data: ByteArray, charset: Int): String {
        if (ANY_CHARSET == charset) {
            return String(data) // system default encoding.
        }
        val name = MIBENUM_TO_NAME[charset] ?: return String(data, Charsets.ISO_8859_1)
        return try {
            String(data, charset(name))
        } catch (_: Exception) {
            String(data, Charsets.ISO_8859_1)
        }
    }

    /**
     * `getStringBytes`(DatabaseMessages.java:921-932):ANY_CHARSET → 平台默认;
     * 已知枚举 → MIME 名编码;未知 → 平台默认回退。
     */
    fun bytes(data: String, charset: Int): ByteArray {
        if (ANY_CHARSET == charset) {
            return data.toByteArray()
        }
        val name = MIBENUM_TO_NAME[charset] ?: return data.toByteArray()
        return try {
            data.toByteArray(charset(name))
        } catch (_: Exception) {
            data.toByteArray()
        }
    }

    /**
     * 主题/地址解码(DatabaseMessages.java:343-345 / :899-902 的组合式):
     * 先按 ISO_8859_1 取回存储字节,再按行内 charset 列还原。
     */
    fun decodeSubject(rawColumnValue: String, charset: Int): String =
        decode(bytes(rawColumnValue, ISO_8859_1), charset)
}
