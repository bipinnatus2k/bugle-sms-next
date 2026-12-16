package dev.bipinnatus.messaging.arch.model

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

enum class DecodeIssue {
    DECLARED_CHARSET_INVALID,
    FALLBACK_CHARSET,
    INVALID_BYTES,
    MISSING_SEGMENT,
    DUPLICATE_SEGMENT,
    OUT_OF_ORDER,
}

data class DecodedText(
    val text: String,
    val charsetUsed: String,
    val issues: List<DecodeIssue>,
)

data class SmsSegment(
    val seq: Int,
    val total: Int,
    val bytes: ByteArray,
    val declaredCharset: String? = null,
)

data class DecodedSms(
    val text: String,
    val charsetsUsed: Set<String>,
    val issues: List<DecodeIssue>,
    val complete: Boolean,
)

/**
 * Single decode boundary for inbound content. Charset resolution ladder:
 * declared charset (strict) -> BOM -> strict UTF-8 -> GB18030 heuristic -> ISO-8859-1.
 * Unknown/unsupported input never throws; every deviation is reported as an issue.
 */
object InboundDecoder {

    fun charsetNameForMib(mib: Int): String? = when (mib) {
        0x03 -> "US-ASCII"
        0x04 -> "ISO-8859-1"
        0x11 -> "Shift_JIS"
        0x6A -> "UTF-8"
        0x71 -> "GBK"
        0x72 -> "GB18030"
        0x03F7 -> "UTF-16"
        else -> null
    }

    fun decodeMib(bytes: ByteArray, mib: Int): DecodedText {
        val declared = charsetNameForMib(mib)
            ?: return decodeBytes(bytes, null).let { decoded ->
                decoded.copy(issues = (listOf(DecodeIssue.FALLBACK_CHARSET) + decoded.issues).distinct())
            }
        return decodeBytes(bytes, declared)
    }

    fun decodeBytes(bytes: ByteArray, declaredCharset: String? = null): DecodedText {
        val issues = ArrayList<DecodeIssue>()
        if (declaredCharset != null) {
            val charset = runCatching { Charset.forName(declaredCharset) }.getOrNull()
            if (charset == null) {
                issues.add(DecodeIssue.DECLARED_CHARSET_INVALID)
            } else {
                strictDecode(bytes, charset, dropBom = false)?.let {
                    return DecodedText(it, charset.name(), issues)
                }
                issues.add(DecodeIssue.DECLARED_CHARSET_INVALID)
            }
        }

        decodeWithBom(bytes)?.let { (text, name) ->
            issues.add(DecodeIssue.FALLBACK_CHARSET)
            return DecodedText(text, name, issues.distinct())
        }

        strictDecode(bytes, StandardCharsets.UTF_8, dropBom = false)?.let { text ->
            if (issues.isNotEmpty()) issues.add(DecodeIssue.FALLBACK_CHARSET)
            return DecodedText(text, "UTF-8", issues.distinct())
        }

        if (bytes.any { (it.toInt() and 0x80) != 0 }) {
            strictDecode(bytes, Charset.forName("GB18030"), dropBom = false)?.let { text ->
                issues.add(DecodeIssue.FALLBACK_CHARSET)
                return DecodedText(text, "GB18030", issues.distinct())
            }
        }

        issues.add(DecodeIssue.INVALID_BYTES)
        return DecodedText(String(bytes, StandardCharsets.ISO_8859_1), "ISO-8859-1", issues.distinct())
    }

    /** Reassembles any-order multipart SMS; missing/duplicate segments are surfaced. */
    fun decodeSms(segments: List<SmsSegment>): DecodedSms {
        if (segments.isEmpty()) {
            return DecodedSms("", emptySet(), emptyList(), complete = true)
        }
        val issues = ArrayList<DecodeIssue>()
        val sorted = segments.sortedBy { it.seq }
        if (segments.map { it.seq } != sorted.map { it.seq }) issues.add(DecodeIssue.OUT_OF_ORDER)
        val deduped = ArrayList<SmsSegment>()
        val seen = HashSet<Int>()
        for (segment in sorted) {
            if (!seen.add(segment.seq)) issues.add(DecodeIssue.DUPLICATE_SEGMENT) else deduped.add(segment)
        }
        val total = deduped.maxOf { it.total }
        val sequences = deduped.map { it.seq }.toSet()
        var complete = true
        for (seq in 1..total) {
            if (seq !in sequences) {
                complete = false
                issues.add(DecodeIssue.MISSING_SEGMENT)
            }
        }
        val charsets = LinkedHashSet<String>()
        val text = StringBuilder()
        for (segment in deduped) {
            val decoded = decodeBytes(segment.bytes, segment.declaredCharset)
            text.append(decoded.text)
            charsets.add(decoded.charsetUsed)
            issues.addAll(decoded.issues)
        }
        return DecodedSms(text.toString(), charsets, issues.distinct(), complete)
    }

    /** Truncates on code point boundaries so UTF-16 surrogate pairs are never split. */
    fun safeTruncate(text: String, maxCodePoints: Int): String {
        if (maxCodePoints <= 0) return ""
        var count = 0
        var index = 0
        while (index < text.length && count < maxCodePoints) {
            val cp = text.codePointAt(index)
            index += Character.charCount(cp)
            count++
        }
        return if (index >= text.length) text else text.substring(0, index)
    }

    private fun decodeWithBom(bytes: ByteArray): Pair<String, String>? {
        fun starts(vararg prefix: Int): Boolean =
            bytes.size >= prefix.size && prefix.indices.all { (bytes[it].toInt() and 0xFF) == prefix[it] }

        return when {
            starts(0xEF, 0xBB, 0xBF) ->
                strictDecode(bytes.copyOfRange(3, bytes.size), StandardCharsets.UTF_8, dropBom = false)
                    ?.let { it to "UTF-8" }
            starts(0xFF, 0xFE) ->
                strictDecode(bytes.copyOfRange(2, bytes.size), StandardCharsets.UTF_16LE, dropBom = false)
                    ?.let { it to "UTF-16LE" }
            starts(0xFE, 0xFF) ->
                strictDecode(bytes.copyOfRange(2, bytes.size), StandardCharsets.UTF_16BE, dropBom = false)
                    ?.let { it to "UTF-16BE" }
            else -> null
        }
    }

    private fun strictDecode(bytes: ByteArray, charset: Charset, dropBom: Boolean): String? = try {
        val decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val buffer = ByteBuffer.wrap(bytes)
        var text = decoder.decode(buffer).toString()
        if (dropBom && text.isNotEmpty() && text[0] == '\uFEFF') text = text.substring(1)
        text
    } catch (_: CharacterCodingException) {
        null
    }
}
