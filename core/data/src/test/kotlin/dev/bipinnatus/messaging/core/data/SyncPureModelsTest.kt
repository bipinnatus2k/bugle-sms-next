package dev.bipinnatus.messaging.core.data

import android.content.ContentValues
import android.database.MatrixCursor
import dev.bipinnatus.messaging.core.data.sync.SyncMessageText
import dev.bipinnatus.messaging.core.data.sync.SyncParticipant
import dev.bipinnatus.messaging.core.data.sync.SyncPhoneCodec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * Phase 3 纯模型批次:OR-30 / OR-31 / OR-32。
 *
 * 三组都是 sync 链上的纯数据/编解码/文本工具,只经公开(或模块内可见)缝断言:
 * - [SyncParticipant]:unknown sender 列裁剪、fromRow 往返、displayName 回退、值语义;
 * - [SyncPhoneCodec]:SIM/系统国别选择、display 格式、effectiveSubId 负值归并、
 *   Unicode 数字、email 与 `Name <addr>` 解析;
 * - [SyncMessageText]:多 part 拼接(附件/空串跳过)与可预览类型集。
 *
 * 纯 JUnit 不够用:`fromRow` 需要 `MatrixCursor`,`isEmailAddress` 走
 * `android.util.Patterns`(mockable android.jar 下静态字段为 null),因此本类挂
 * Robolectric,与仓库其余 Robolectric 类一致。canonical/format 的国别分支依赖
 * system locale,故 `@Before` 固定为 US、`@After` 恢复。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncPureModelsTest {

    private lateinit var previousLocale: Locale

    @Before
    fun pinSystemLocale() {
        previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
    }

    @After
    fun restoreSystemLocale() {
        Locale.setDefault(previousLocale)
    }

    // ---------------------------------------------------------------------
    // OR-30 SyncParticipant
    // ---------------------------------------------------------------------

    /**
     * 旧 toContentValues(ParticipantData.java:520-541):unknown sender 行只落
     * sub/slot/send + 常量列,display/normalized/姓名四列刻意留空——显示串由读取侧
     * on-the-fly 生成(maybeSetupUnknownSender :313-321)。
     */
    @Test
    fun syncParticipant_unknownSender_cropsDisplayAndNameColumns() {
        val codec = usCodec()
        val participant = SyncParticipant.fromRawPhoneBySimLocale(
            SyncParticipant.UNKNOWN_SENDER_DESTINATION,
            1,
            codec,
        )

        assertTrue(participant.isUnknownSender())
        // 构造面已复位为本地化字面量(R.string.unknown_sender = "Unknown sender")
        assertEquals("Unknown sender", participant.displayName(preferFullName = true))
        assertEquals("Unknown sender", participant.displayName(preferFullName = false))

        val values = participant.toContentValues()
        assertFalse(values.containsKey("display_destination"))
        assertFalse(values.containsKey("normalized_destination"))
        assertFalse(values.containsKey("full_name"))
        assertFalse(values.containsKey("first_name"))
        // 常量列照落:sub_id=-2(OTHER_THAN_SELF)、slot=-1、contact_id=-1(未解析)
        assertEquals(SyncParticipant.UNKNOWN_SENDER_DESTINATION, values.getAsString("send_destination"))
        assertEquals(-2, values.getAsInteger("sub_id")!!)
        assertEquals(-1, values.getAsInteger("sim_slot_id")!!)
        assertEquals(-1L, values.getAsLong("contact_id")!!)
        assertEquals(0, values.getAsInteger("subscription_color")!!)
    }

    /**
     * OR-30 的 fromRow 往返:unknown sender 的显示串不落库,行里三列为 NULL,读回后
     * `isUnknownSender` 仍成立,`displayName` 继续回退到同一字面量。
     */
    @Test
    fun syncParticipant_unknownSender_rowRoundTripFallsBackToUnknownText() {
        val original = SyncParticipant.fromRawPhoneBySimLocale(
            SyncParticipant.UNKNOWN_SENDER_DESTINATION,
            7,
            usCodec(),
        )

        val row = SyncParticipant.fromRow(cursorOf(original.toContentValues()))

        assertTrue(row.isUnknownSender())
        assertEquals(SyncParticipant.UNKNOWN_SENDER_DESTINATION, row.sendDestination)
        // 被裁掉的列在读回时是 NULL(不是构造期的 "Unknown sender")
        assertNull(row.normalizedDestination)
        assertNull(row.displayDestination)
        assertNull(row.fullName)
        assertNull(row.firstName)
        assertEquals("Unknown sender", row.displayName(preferFullName = true))
        assertEquals("Unknown sender", row.displayName(preferFullName = false))
        // 他人行落 sub_id=-2,读回 isSelf=false;slot 仍是 INVALID_SLOT_ID
        assertFalse(row.isSelf)
        assertEquals(-2, row.subId)
        assertEquals(-1, row.slotId)
        assertEquals(-1L, row.contactId)
        assertFalse(row.blocked)
    }

    /**
     * 普通(raw phone)行的往返:normalized/display 落库并原样读回;`contact_destination`
     * 是刷新面列,toContentValues 不写(旧 :520-541 同形),往返后为 NULL。
     */
    @Test
    fun syncParticipant_rawPhone_rowRoundTripKeepsColumnsAndDropsContactDestination() {
        val original = SyncParticipant.fromRawPhoneBySimLocale("2025550123", 1, usCodec())
            .copy(contactDestination = "content://contacts/7")

        assertEquals("+12025550123", original.normalizedDestination)
        assertEquals("(202) 555-0123", original.displayDestination)
        assertFalse(original.isEmail)

        val values = original.toContentValues()
        assertEquals("+12025550123", values.getAsString("normalized_destination"))
        assertEquals("(202) 555-0123", values.getAsString("display_destination"))
        assertFalse(values.containsKey("contact_destination"))

        val row = SyncParticipant.fromRow(cursorOf(values))
        assertEquals("+12025550123", row.normalizedDestination)
        assertEquals("(202) 555-0123", row.displayDestination)
        // 姓名列为空 → displayName 回退到 display_destination
        assertEquals("(202) 555-0123", row.displayName(preferFullName = true))
        assertNull(row.fullName)
        assertNull(row.firstName)
        assertNull(row.contactDestination)
        assertFalse(row.isUnknownSender())
        assertFalse(row.isSelf)
        assertFalse(row.blocked)
        assertEquals(-1L, row.contactId)
        assertFalse(row.isContactIdResolved)
    }

    /** fromRow 的布尔/哨兵映射:sub_id != -2 → self;blocked != 0;slot 决定活跃订阅。 */
    @Test
    fun syncParticipant_fromRow_mapsSelfBlockedAndContactFlags() {
        val otherValues = ContentValues().apply {
            put("sub_id", -2)
            put("sim_slot_id", 0)
            put("send_destination", "2025550123")
            put("normalized_destination", "+12025550123")
            put("display_destination", "(202) 555-0123")
            put("full_name", "Alice Wang")
            put("first_name", "Alice")
            put("profile_photo_uri", "content://photo/7")
            put("contact_id", 42L)
            put("lookup_key", "lk-42")
            put("blocked", 1)
            put("subscription_color", 0x0000FF00)
            put("subscription_name", "Personal")
            put("contact_destination", "content://contacts/7")
        }
        val other = SyncParticipant.fromRow(cursorOf(otherValues))
        assertFalse(other.isSelf)
        assertTrue(other.blocked)
        assertTrue(other.isContactIdResolved)
        assertEquals(42L, other.contactId)
        assertEquals(0, other.slotId)
        assertTrue(other.isActiveSubscription())
        assertEquals("content://contacts/7", other.contactDestination)
        assertEquals("Alice Wang", other.displayName(preferFullName = true))
        assertEquals("Alice", other.displayName(preferFullName = false))

        val selfValues = ContentValues().apply {
            put("sub_id", 1)
            put("sim_slot_id", -1)
            put("send_destination", "+12025550123")
            put("contact_id", -1L)
            put("blocked", 0)
            put("subscription_color", 0)
        }
        val self = SyncParticipant.fromRow(cursorOf(selfValues))
        // 任何 != -2 的 sub_id 都按 self 行读;slot=-1 即非活跃订阅
        assertTrue(self.isSelf)
        assertFalse(self.isActiveSubscription())
        assertFalse(self.blocked)
        assertFalse(self.isContactIdResolved)
    }

    /** 旧 getDisplayName(:347-373):preferFullName 选主序,空串视同缺失,最后回退字面量。 */
    @Test
    fun syncParticipant_displayName_prefersNameThenDisplayThenUnknown() {
        val base = SyncParticipant.selfParticipant(1)
        val bothNames = base.copy(
            fullName = "Full Name",
            firstName = "First",
            displayDestination = "+1 202-555-0123",
        )
        assertEquals("Full Name", bothNames.displayName(preferFullName = true))
        assertEquals("First", bothNames.displayName(preferFullName = false))

        // 空串不算姓名(isNullOrEmpty,不是 isNullOrBlank)
        val emptyFull = base.copy(fullName = "", firstName = "First")
        assertEquals("First", emptyFull.displayName(preferFullName = true))

        val displayOnly = base.copy(displayDestination = "+1 202-555-0123")
        assertEquals("+1 202-555-0123", displayOnly.displayName(preferFullName = true))
        assertEquals("+1 202-555-0123", displayOnly.displayName(preferFullName = false))

        assertEquals("Unknown sender", base.displayName(preferFullName = true))
        assertEquals("Unknown sender", base.displayName(preferFullName = false))
    }

    /** email 收件人不走号码规范化:send = normalized = display = 原地址(:206-207 的 email 腿)。 */
    @Test
    fun syncParticipant_emailDestination_skipsPhoneNormalization() {
        // SIM 国别故意给 CN:email 判定先于国别解析,结果不应受其影响。
        val participant = SyncParticipant.fromRawPhoneBySimLocale(
            "alice@example.com",
            1,
            SyncPhoneCodec(simCountryForSub = { "CN" }, defaultSmsSubscriptionId = { -1 }),
        )

        assertTrue(participant.isEmail)
        assertEquals("alice@example.com", participant.sendDestination)
        assertEquals("alice@example.com", participant.normalizedDestination)
        assertEquals("alice@example.com", participant.displayDestination)
        assertEquals("alice@example.com", participant.displayName(preferFullName = true))
    }

    /**
     * 值语义:SyncParticipant 是普通 class(非 data class),未覆写 equals——同值不同
     * 实例 `==` 为 false,copy() 也是新实例。调用方需逐字段比较(本测试逐字段锁定同值)。
     */
    @Test
    fun syncParticipant_sameValuesAreDistinctInstances() {
        val first = SyncParticipant.fromRawPhoneBySimLocale("2025550123", 1, usCodec())
        val second = SyncParticipant.fromRawPhoneBySimLocale("2025550123", 1, usCodec())

        assertEquals(first.sendDestination, second.sendDestination)
        assertEquals(first.normalizedDestination, second.normalizedDestination)
        assertEquals(first.displayDestination, second.displayDestination)
        assertEquals(first.subId, second.subId)
        assertEquals(first.slotId, second.slotId)
        assertEquals(first.contactId, second.contactId)

        assertNotSame(first, second)
        assertFalse("同值实例不相等(引用语义)", first == second)
        val copied = first.copy()
        assertNotSame(first, copied)
        assertFalse("copy() 返回新实例", first == copied)
        assertEquals(first.displayDestination, copied.displayDestination)
    }

    // ---------------------------------------------------------------------
    // OR-31 SyncPhoneCodec
    // ---------------------------------------------------------------------

    /** SIM 国别优先;无 SIM 国别时回退系统 locale(US)。 */
    @Test
    fun syncPhoneCodec_canonical_prefersSimCountryThenSystemLocale() {
        val perSubSim = SyncPhoneCodec(
            simCountryForSub = { subId -> if (subId == 1) "GB" else null },
            defaultSmsSubscriptionId = { -1 },
        )
        // SIM=GB:带前导 0 的国内号 → E164
        assertEquals("+447911123456", perSubSim.canonicalBySimLocale("07911123456", 1))
        // 同串 sub=2 无 SIM 国别 → 系统 locale(US)判 invalid → 原串
        assertEquals("07911123456", perSubSim.canonicalBySimLocale("07911123456", 2))

        // 无 SIM 国别 → 系统 US 解析
        assertEquals("+12025550123", perSubSim.canonicalBySimLocale("2025550123", 2))
    }

    /** 发送链入口恒用系统国别,即便 SIM 国别可用(:481-495)。 */
    @Test
    fun syncPhoneCodec_canonicalBySystemLocale_ignoresSimCountry() {
        val gbSimCodec = SyncPhoneCodec(
            simCountryForSub = { "GB" },
            defaultSmsSubscriptionId = { -1 },
        )
        // 格式变体先归一为 E164
        assertEquals("+12025550123", gbSimCodec.canonicalBySystemLocale("+1 (202) 555-0123"))
        assertEquals("+12025550123", gbSimCodec.canonicalBySystemLocale("1 202 555 0123"))
        // 若误用 GB,SIM 分支会得 +447911123456;系统 US 判 invalid → 原串
        assertEquals("07911123456", gbSimCodec.canonicalBySystemLocale("07911123456"))
    }

    /** 旧 formatForDisplay(:549-569):同国别 NATIONAL、异国别 INTERNATIONAL、短输入原样。 */
    @Test
    fun syncPhoneCodec_formatForDisplay_nationalInternationalAndShortInput() {
        val codec = usCodec()
        // 1 位国别码与系统 US 相同 → NATIONAL
        assertEquals("(202) 555-0123", codec.formatForDisplay("+12025550123"))
        assertEquals("(202) 555-0123", codec.formatForDisplay("2025550123"))
        // 异国别 → INTERNATIONAL
        assertEquals("+86 138 0013 8000", codec.formatForDisplay("+8613800138000"))
        // 数字 < 6 位 / 空串 → 原样
        assertEquals("12345", codec.formatForDisplay("12345"))
        assertEquals("abc", codec.formatForDisplay("abc"))
        assertEquals("", codec.formatForDisplay(""))
    }

    /** 旧 getEffectiveSubId(PhoneUtils.java:193-198):默认 -1 → 系统默认,系统负值归 -1。 */
    @Test
    fun syncPhoneCodec_effectiveSubId_mapsDefaultAndClampsNegative() {
        val default7 = SyncPhoneCodec(
            simCountryForSub = { null },
            defaultSmsSubscriptionId = { 7 },
        )
        assertEquals(7, default7.effectiveSubId(-1)) // DEFAULT_SELF_SUB_ID → 系统默认
        assertEquals(7, default7.effectiveSubId(7)) // 显式订阅原样
        assertEquals(-2, default7.effectiveSubId(-2)) // OTHER_THAN_SELF_SUB_ID 不归并

        val negativeDefault = SyncPhoneCodec(
            simCountryForSub = { null },
            defaultSmsSubscriptionId = { -3 },
        )
        assertEquals(-1, negativeDefault.effectiveSubId(-1)) // 系统负值一律 -1
    }

    /** 旧 replaceUnicodeDigits(TextUtil.java:46-57):仅数字字符转 ASCII,其余原样。 */
    @Test
    fun syncPhoneCodec_replaceUnicodeDigits_translatesOnlyDigitChars() {
        // 阿拉伯-印度数字 U+0661..U+0665
        assertEquals("12345", SyncPhoneCodec.replaceUnicodeDigits("\u0661\u0662\u0663\u0664\u0665"))
        // 全角数字 U+FF11..U+FF13
        assertEquals("123", SyncPhoneCodec.replaceUnicodeDigits("\uFF11\uFF12\uFF13"))
        // 分隔符/加号/空白保留
        assertEquals("+86 138", SyncPhoneCodec.replaceUnicodeDigits("+\u0668\u0666 \u0661\u0663\u0668"))
        assertEquals("abc", SyncPhoneCodec.replaceUnicodeDigits("abc"))
    }

    /** 旧 isEmailAddress / extractAddrSpec(:78-105):`Name <addr>` 先剥壳,再全串匹配。 */
    @Test
    fun syncPhoneCodec_email_recognitionAndNameAddrExtraction() {
        assertTrue(SyncPhoneCodec.isEmailAddress("alice@example.com"))
        assertTrue(SyncPhoneCodec.isEmailAddress("ALICE@EXAMPLE.COM"))
        assertTrue(SyncPhoneCodec.isEmailAddress("Alice <alice@example.com>"))
        assertTrue(SyncPhoneCodec.isEmailAddress("\"Alice W.\" <alice@example.com>"))
        assertFalse(SyncPhoneCodec.isEmailAddress(null))
        assertFalse(SyncPhoneCodec.isEmailAddress(""))
        assertFalse(SyncPhoneCodec.isEmailAddress("555-0100"))
        assertFalse("无 TLD", SyncPhoneCodec.isEmailAddress("alice@example"))
        assertFalse("壳内不是地址", SyncPhoneCodec.isEmailAddress("Alice <not-an-address>"))

        assertEquals("alice@example.com", SyncPhoneCodec.extractAddrSpec("Alice <alice@example.com>"))
        assertEquals(
            "alice@example.com",
            SyncPhoneCodec.extractAddrSpec("\"Alice W.\" <alice@example.com>"),
        )
        assertEquals("alice@example.com", SyncPhoneCodec.extractAddrSpec("alice@example.com"))
    }

    /** 旧 getValidE164Number(:462-474):非 valid 短号/无法解析的串原样返回。 */
    @Test
    fun syncPhoneCodec_canonical_keepsOriginalWhenNotValidE164() {
        val codec = usCodec()
        assertEquals("12345", codec.canonicalBySimLocale("12345", 1)) // 短号 invalid
        assertEquals("abc", codec.canonicalBySimLocale("abc", 1)) // parse 失败
        assertEquals(
            "+8613800138000",
            codec.canonicalBySimLocale("+86 138 0013 8000", 1), // 格式变体归一
        )
    }

    // ---------------------------------------------------------------------
    // OR-32 SyncMessageText
    // ---------------------------------------------------------------------

    /** 旧 getMessageText(MessageData.java:662-673):文本 part 以系统行分隔符拼接。 */
    @Test
    fun syncMessageText_joinMessageText_joinsPartsWithSystemLineSeparator() {
        val separator = System.lineSeparator()
        assertEquals(
            "first${separator}second${separator}third",
            SyncMessageText.joinMessageText(
                listOf(part("first"), part("second"), part("third")),
            ),
        )
        assertEquals("", SyncMessageText.joinMessageText(emptyList()))
    }

    /** uri 非空即附件(:306-308),与 null/空文本一起跳过。 */
    @Test
    fun syncMessageText_joinMessageText_skipsUriPartsAndEmptyText() {
        val separator = System.lineSeparator()
        assertEquals(
            "first${separator}last",
            SyncMessageText.joinMessageText(
                listOf(
                    part("first"),
                    part("caption", "content://media/1"),
                    part(null),
                    part(""),
                    part("last"),
                ),
            ),
        )
        assertEquals(
            "",
            SyncMessageText.joinMessageText(
                listOf(part(null, "content://media/1"), part("", "content://media/2")),
            ),
        )
    }

    /** 旧实现只跳 null/空串,纯空白算正文(TextUtils.isEmpty("   ") 为 false)。 */
    @Test
    fun syncMessageText_joinMessageText_keepsWhitespaceOnlyText() {
        val separator = System.lineSeparator()
        assertEquals(
            "a$separator   ${separator}b",
            SyncMessageText.joinMessageText(listOf(part("a"), part("   "), part("b"))),
        )
    }

    /** 旧 isConversationListPreviewableType(ContentType.java:127-130):媒体前缀 + vCard 精确型。 */
    @Test
    fun syncMessageText_previewableTypes_mediaPrefixesAndVcardOnly() {
        listOf(
            "image/jpeg",
            "image/png",
            "audio/amr",
            "audio/mpeg",
            "video/3gpp",
            "video/mp4",
            "text/vCard",
            "text/vcard",
            "TEXT/VCARD",
        ).forEach { contentType ->
            assertTrue("可预览: $contentType", SyncMessageText.isConversationListPreviewableType(contentType))
        }
        listOf(
            "text/plain",
            "application/pdf",
            "image",
            "audio",
            "video",
            "text/vCardx",
            "",
        ).forEach { contentType ->
            assertFalse("不可预览: $contentType", SyncMessageText.isConversationListPreviewableType(contentType))
        }
        assertFalse(SyncMessageText.isConversationListPreviewableType(null))
    }

    // ---------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------

    private fun usCodec(): SyncPhoneCodec = SyncPhoneCodec(
        simCountryForSub = { "US" },
        defaultSmsSubscriptionId = { -1 },
    )

    /** participants 表 fromRow 读到的全部列(:129-150)。 */
    private fun cursorOf(values: ContentValues): MatrixCursor {
        val cursor = MatrixCursor(PARTICIPANT_COLUMNS)
        // SQLite 落库形态:ContentValues 里的 Boolean 按 0/1 存储;MatrixCursor 直接
        // 吃 Boolean 会让 getInt 的 Number 强转炸掉,这里先做同形转换。
        cursor.addRow(
            PARTICIPANT_COLUMNS.map { column ->
                when (val value = values.get(column)) {
                    is Boolean -> if (value) 1 else 0
                    else -> value
                }
            }.toTypedArray(),
        )
        cursor.moveToFirst()
        return cursor
    }

    /** 文本 part 载体(TextData.getMessageText 的 part = (text, uri) 对)。 */
    private fun part(text: String?, uri: String? = null): Pair<String?, String?> = text to uri

    private companion object {
        val PARTICIPANT_COLUMNS = arrayOf(
            "sub_id",
            "sim_slot_id",
            "send_destination",
            "normalized_destination",
            "display_destination",
            "full_name",
            "first_name",
            "profile_photo_uri",
            "contact_id",
            "lookup_key",
            "blocked",
            "subscription_color",
            "subscription_name",
            "contact_destination",
        )
    }
}
