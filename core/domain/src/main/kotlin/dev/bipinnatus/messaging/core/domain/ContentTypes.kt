package dev.bipinnatus.messaging.core.domain

/**
 * 消息部件 MIME 类型判定(旧 AOSP `util/ContentType.java` 的纯 JVM 投影)。
 *
 * 与 `:core:mmslib` 的 `android.support.v7.mms.pdu.ContentType` 同逻辑(文本三值 /
 * image、video、audio 前缀 / audio 特例 `application/ogg` / vCard 单值);放在
 * `:core:domain` 是因为 UI 侧(会话页移植)与协议侧都要用同一套判定,而不应把
 * legacy mmslib 拉进 UI 依赖面。
 *
 * 语义锚点:`ContentType.java:92-134`(isTextType/isImageType/isAudioType/
 * isVideoType/isVCardType)。
 */
object ContentTypes {
    const val TEXT_PLAIN = "text/plain"
    const val TEXT_HTML = "text/html"
    const val TEXT_VCARD = "text/x-vCard"

    const val IMAGE_JPEG = "image/jpeg"

    private const val APP_WAP_XHTML = "application/vnd.wap.xhtml+xml"
    private const val AUDIO_OGG = "application/ogg"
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
            (contentType.startsWith(AUDIO_PREFIX) ||
                contentType.equals(AUDIO_OGG, ignoreCase = true))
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
