package dev.bipinnatus.messaging.arch.model

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InboundDecoderTest {

    private val utf8: Charset = StandardCharsets.UTF_8
    private val gbk: Charset = Charset.forName("GBK")
    private val gb18030: Charset = Charset.forName("GB18030")
    private val shiftJis: Charset = Charset.forName("Shift_JIS")
    private val isoLatin1: Charset = StandardCharsets.ISO_8859_1
    private val utf16Le: Charset = StandardCharsets.UTF_16LE
    private val utf16Be: Charset = StandardCharsets.UTF_16BE

    // ---- decodeBytes: charset ladder ----

    @Test
    fun decodeUtf8_declaredAndUndeclared() {
        val text = "你好，世界 😀"
        val bytes = text.toByteArray(utf8)

        val declared = InboundDecoder.decodeBytes(bytes, "UTF-8")
        assertEquals(text, declared.text)
        assertEquals("UTF-8", declared.charsetUsed)
        assertTrue(declared.issues.isEmpty())

        val undeclared = InboundDecoder.decodeBytes(bytes)
        assertEquals(text, undeclared.text)
        assertEquals("UTF-8", undeclared.charsetUsed)
        assertTrue(undeclared.issues.isEmpty())
    }

    @Test
    fun decodeUtf8Bom_stripsBom() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "你好".toByteArray(utf8)

        val decoded = InboundDecoder.decodeBytes(bytes)

        assertEquals("你好", decoded.text)
        assertEquals("UTF-8", decoded.charsetUsed)
        assertTrue(decoded.issues.contains(DecodeIssue.FALLBACK_CHARSET))
    }

    @Test
    fun decodeUtf16LeBom_decodesText() {
        val text = "你好😀"
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(utf16Le)

        val decoded = InboundDecoder.decodeBytes(bytes)

        assertEquals(text, decoded.text)
        assertEquals("UTF-16LE", decoded.charsetUsed)
        assertTrue(decoded.issues.contains(DecodeIssue.FALLBACK_CHARSET))
    }

    @Test
    fun decodeUtf16BeBom_decodesText() {
        val text = "你好😀"
        val bytes = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + text.toByteArray(utf16Be)

        val decoded = InboundDecoder.decodeBytes(bytes)

        assertEquals(text, decoded.text)
        assertEquals("UTF-16BE", decoded.charsetUsed)
        assertTrue(decoded.issues.contains(DecodeIssue.FALLBACK_CHARSET))
    }

    @Test
    fun decodeShiftJis_declared() {
        val text = "こんにちは"
        val bytes = text.toByteArray(shiftJis)

        val decoded = InboundDecoder.decodeBytes(bytes, "Shift_JIS")

        assertEquals(text, decoded.text)
        assertEquals("Shift_JIS", decoded.charsetUsed)
        assertTrue(decoded.issues.isEmpty())
    }

    @Test
    fun decodeIso88591_declared() {
        val text = "café"
        val bytes = text.toByteArray(isoLatin1)

        val decoded = InboundDecoder.decodeBytes(bytes, "ISO-8859-1")

        assertEquals(text, decoded.text)
        assertEquals("ISO-8859-1", decoded.charsetUsed)
        assertTrue(decoded.issues.isEmpty())
    }

    @Test
    fun decodeGbkAndGb18030_declaredChineseBytes() {
        val gbkBytes = "验证码".toByteArray(Charset.forName("GBK"))
        val expected = String(gbkBytes, Charset.forName("GBK"))
        assertEquals("验证码", expected)

        val decodedGbk = InboundDecoder.decodeBytes(gbkBytes, "GBK")
        assertEquals(expected, decodedGbk.text)
        assertEquals("GBK", decodedGbk.charsetUsed)
        assertTrue(decodedGbk.issues.isEmpty())

        val decodedGb18030 = InboundDecoder.decodeBytes(gbkBytes, "GB18030")
        assertEquals(expected, decodedGb18030.text)
        assertEquals("GB18030", decodedGb18030.charsetUsed)
        assertTrue(decodedGb18030.issues.isEmpty())
    }

    @Test
    fun undeclaredGbkBytes_fallsBackToGb18030WithIssue() {
        val gbkBytes = "验证码".toByteArray(gbk)

        val decoded = InboundDecoder.decodeBytes(gbkBytes)

        assertEquals("验证码", decoded.text)
        assertEquals("GB18030", decoded.charsetUsed)
        assertTrue(decoded.issues.contains(DecodeIssue.FALLBACK_CHARSET))
        assertFalse(decoded.issues.contains(DecodeIssue.DECLARED_CHARSET_INVALID))
    }

    @Test
    fun declaredWrongCharset_reportsInvalidAndFallsBack() {
        val gbkBytes = "验证码".toByteArray(gbk)

        val decoded = InboundDecoder.decodeBytes(gbkBytes, "UTF-8")

        assertEquals("验证码", decoded.text)
        assertEquals("GB18030", decoded.charsetUsed)
        assertTrue(decoded.issues.contains(DecodeIssue.DECLARED_CHARSET_INVALID))
        assertTrue(decoded.issues.contains(DecodeIssue.FALLBACK_CHARSET))
    }

    @Test
    fun unknownCharsetName_reportsIssueAndFallsBack() {
        val text = "hello"
        val bytes = text.toByteArray(utf8)

        val decoded = InboundDecoder.decodeBytes(bytes, "X-NO-SUCH-CHARSET")

        assertEquals(text, decoded.text)
        assertEquals("UTF-8", decoded.charsetUsed)
        assertTrue(decoded.issues.contains(DecodeIssue.DECLARED_CHARSET_INVALID))
        assertTrue(decoded.issues.contains(DecodeIssue.FALLBACK_CHARSET))
    }

    @Test
    fun invalidBytes_neverThrowsAndReturnsText() {
        val invalid = byteArrayOf(0xFF.toByte(), 0x80.toByte(), 0xFE.toByte())

        val decoded = InboundDecoder.decodeBytes(invalid)

        assertEquals(String(invalid, isoLatin1), decoded.text)
        assertEquals("ISO-8859-1", decoded.charsetUsed)
        assertTrue(decoded.issues.contains(DecodeIssue.INVALID_BYTES))

        val arbitrary = byteArrayOf(0x81.toByte(), 0xF0.toByte(), 0x28.toByte(), 0x8C.toByte(), 0x28.toByte())
        val arbitraryDecoded = InboundDecoder.decodeBytes(arbitrary)
        assertNotNull(arbitraryDecoded.text)
        assertTrue(arbitraryDecoded.text.isNotEmpty())
    }

    // ---- decodeMib ----

    @Test
    fun decodeMib_knownCharsets() {
        val utf8Text = "你好"
        val utf8Decoded = InboundDecoder.decodeMib(utf8Text.toByteArray(utf8), 0x6A)
        assertEquals(utf8Text, utf8Decoded.text)
        assertEquals("UTF-8", utf8Decoded.charsetUsed)
        assertTrue(utf8Decoded.issues.isEmpty())

        val gbkBytes = "验证码".toByteArray(gbk)
        val gbkDecoded = InboundDecoder.decodeMib(gbkBytes, 0x71)
        assertEquals("验证码", gbkDecoded.text)
        assertEquals("GBK", gbkDecoded.charsetUsed)
        assertTrue(gbkDecoded.issues.isEmpty())

        val gb18030Decoded = InboundDecoder.decodeMib(gbkBytes, 0x72)
        assertEquals("验证码", gb18030Decoded.text)
        assertEquals("GB18030", gb18030Decoded.charsetUsed)
        assertTrue(gb18030Decoded.issues.isEmpty())

        val sjisText = "こんにちは"
        val sjisDecoded = InboundDecoder.decodeMib(sjisText.toByteArray(shiftJis), 0x11)
        assertEquals(sjisText, sjisDecoded.text)
        assertEquals("Shift_JIS", sjisDecoded.charsetUsed)
        assertTrue(sjisDecoded.issues.isEmpty())

        val latinText = "café"
        val latinDecoded = InboundDecoder.decodeMib(latinText.toByteArray(isoLatin1), 0x04)
        assertEquals(latinText, latinDecoded.text)
        assertEquals("ISO-8859-1", latinDecoded.charsetUsed)
        assertTrue(latinDecoded.issues.isEmpty())
    }

    @Test
    fun decodeMib_unknownMib_reportsFallbackIssueAndDecodes() {
        val utf8Text = "你好"
        val utf8Decoded = InboundDecoder.decodeMib(utf8Text.toByteArray(utf8), 0x99)
        assertEquals(utf8Text, utf8Decoded.text)
        assertEquals("UTF-8", utf8Decoded.charsetUsed)
        assertTrue(utf8Decoded.issues.contains(DecodeIssue.FALLBACK_CHARSET))

        val gbkBytes = "验证码".toByteArray(gbk)
        val gbkDecoded = InboundDecoder.decodeMib(gbkBytes, 0x99)
        assertEquals("验证码", gbkDecoded.text)
        assertTrue(gbkDecoded.issues.contains(DecodeIssue.FALLBACK_CHARSET))
    }

    // ---- decodeSms ----

    @Test
    fun decodeSms_twoSegmentsInOrder_concatsAndSetsCharsets() {
        val segments = listOf(
            SmsSegment(
                seq = 1,
                total = 2,
                bytes = "你好".toByteArray(utf8),
                declaredCharset = "UTF-8",
            ),
            SmsSegment(
                seq = 2,
                total = 2,
                bytes = "Hello".toByteArray(isoLatin1),
                declaredCharset = "ISO-8859-1",
            ),
        )

        val decoded = InboundDecoder.decodeSms(segments)

        assertEquals("你好Hello", decoded.text)
        assertEquals(setOf("UTF-8", "ISO-8859-1"), decoded.charsetsUsed)
        assertTrue(decoded.issues.isEmpty())
        assertTrue(decoded.complete)
    }

    @Test
    fun decodeSms_outOfOrderInput_reassemblesAndReportsIssue() {
        val segments = listOf(
            SmsSegment(
                seq = 2,
                total = 2,
                bytes = "好".toByteArray(utf8),
                declaredCharset = "UTF-8",
            ),
            SmsSegment(
                seq = 1,
                total = 2,
                bytes = "你".toByteArray(utf8),
                declaredCharset = "UTF-8",
            ),
        )

        val decoded = InboundDecoder.decodeSms(segments)

        assertEquals("你好", decoded.text)
        assertEquals(setOf("UTF-8"), decoded.charsetsUsed)
        assertTrue(decoded.issues.contains(DecodeIssue.OUT_OF_ORDER))
        assertTrue(decoded.complete)
    }

    @Test
    fun decodeSms_duplicateSegment_reportsIssueAndDoesNotDuplicateText() {
        val segments = listOf(
            SmsSegment(seq = 1, total = 2, bytes = "A".toByteArray(utf8)),
            SmsSegment(seq = 1, total = 2, bytes = "A".toByteArray(utf8), declaredCharset = "UTF-8"),
            SmsSegment(seq = 2, total = 2, bytes = "B".toByteArray(utf8)),
        )

        val decoded = InboundDecoder.decodeSms(segments)

        assertEquals("AB", decoded.text)
        assertTrue(decoded.issues.contains(DecodeIssue.DUPLICATE_SEGMENT))
        assertTrue(decoded.complete)
    }

    @Test
    fun decodeSms_missingMiddleSegment_reportsIncompleteWithMissingIssue() {
        val segments = listOf(
            SmsSegment(seq = 1, total = 3, bytes = "A".toByteArray(utf8)),
            SmsSegment(seq = 3, total = 3, bytes = "C".toByteArray(utf8)),
        )

        val decoded = InboundDecoder.decodeSms(segments)

        assertEquals("AC", decoded.text)
        assertEquals(setOf("UTF-8"), decoded.charsetsUsed)
        assertFalse(decoded.complete)
        assertTrue(decoded.issues.contains(DecodeIssue.MISSING_SEGMENT))
    }

    @Test
    fun decodeSms_emptyList_isCompleteEmpty() {
        val decoded = InboundDecoder.decodeSms(emptyList())

        assertEquals("", decoded.text)
        assertTrue(decoded.charsetsUsed.isEmpty())
        assertTrue(decoded.issues.isEmpty())
        assertTrue(decoded.complete)
    }

    // ---- safeTruncate ----

    @Test
    fun safeTruncate_ascii() {
        assertEquals("abc", InboundDecoder.safeTruncate("abcdef", 3))
        assertEquals("ab", InboundDecoder.safeTruncate("abcdef", 2))
    }

    @Test
    fun safeTruncate_chinese() {
        assertEquals("验证码", InboundDecoder.safeTruncate("验证码测试", 3))
        assertEquals("验", InboundDecoder.safeTruncate("验证码测试", 1))
    }

    @Test
    fun safeTruncate_emojiSurrogatePairNotSplit() {
        val truncated = InboundDecoder.safeTruncate("a😀b", 2)

        assertEquals("a😀", truncated)
        assertEquals(2, truncated.codePointCount(0, truncated.length))
        assertEquals(3, truncated.length)
        assertTrue(Character.isLowSurrogate(truncated.last()))
        assertFalse(Character.isHighSurrogate(truncated.last()))
    }

    @Test
    fun safeTruncate_zeroMaxCodePoints_returnsEmpty() {
        assertEquals("", InboundDecoder.safeTruncate("abc", 0))
    }

    @Test
    fun safeTruncate_limitLargerThanString_returnsUnchanged() {
        assertEquals("hi", InboundDecoder.safeTruncate("hi", 10))
        assertEquals("hi", InboundDecoder.safeTruncate("hi", 2))
    }
}
