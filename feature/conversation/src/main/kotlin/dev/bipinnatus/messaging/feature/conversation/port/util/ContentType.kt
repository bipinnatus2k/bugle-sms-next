package dev.bipinnatus.messaging.feature.conversation.port.util

/**
 * 移植兼容:上游 `ContentType` 中 UI/mapper 实际使用的类型判定。
 *
 * 常量值与 `util/ContentType.java` 对齐;上游代码只依赖这几个谓词,
 * 不搬 500 行的完整 Java 类。
 */
internal object ContentType {
    const val TEXT_PLAIN = "text/plain"
    const val TEXT_HTML = "text/html"
    const val TEXT_VCARD = "text/x-vCard"

    private const val APP_WAP_XHTML = "application/vnd.wap.xhtml+xml"
    private const val AUDIO_OGG = "application/ogg"
    const val IMAGE_JPEG = "image/jpeg"
    private const val IMAGE_PREFIX = "image/"
    private const val AUDIO_PREFIX = "audio/"
    private const val VIDEO_PREFIX = "video/"

    fun isTextType(contentType: String?): Boolean {
        return TEXT_PLAIN.equals(contentType) ||
            TEXT_HTML.equals(contentType) ||
            APP_WAP_XHTML.equals(contentType)
    }

    fun isImageType(contentType: String?): Boolean {
        return contentType != null && contentType.startsWith(IMAGE_PREFIX)
    }

    fun isAudioType(contentType: String?): Boolean {
        return contentType != null &&
            (contentType.startsWith(AUDIO_PREFIX) || contentType.equals(AUDIO_OGG, ignoreCase = true))
    }

    fun isVideoType(contentType: String?): Boolean {
        return contentType != null && contentType.startsWith(VIDEO_PREFIX)
    }

    fun isVCardType(contentType: String?): Boolean {
        return contentType != null && contentType.equals(TEXT_VCARD, ignoreCase = true)
    }

    fun isMediaType(contentType: String?): Boolean {
        return isImageType(contentType) ||
            isVideoType(contentType) ||
            isAudioType(contentType) ||
            isVCardType(contentType)
    }
}
