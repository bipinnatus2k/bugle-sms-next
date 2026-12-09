package dev.bipinnatus.messaging.feature.conversation.port.util

import dev.bipinnatus.messaging.core.domain.ContentTypes

/**
 * 移植门面:上游 `util/ContentType` 的调用点保持不变,判定逻辑统一委托
 * 本仓 `:core:domain` 的 [ContentTypes](与 legacy `mmslib` 的
 * `android.support.v7.mms.pdu.ContentType` 同逻辑,来源 `ContentType.java:92-134`)。
 *
 * 这样 UI 侧与协议侧共享同一套 MIME 判定,不再维护第二份字符串常量;
 * 上游代码零改动(仍按 `ContentType.isXxxType(...)` 调用)。
 */
internal object ContentType {
    const val TEXT_PLAIN = ContentTypes.TEXT_PLAIN
    const val TEXT_HTML = ContentTypes.TEXT_HTML
    const val TEXT_VCARD = ContentTypes.TEXT_VCARD
    const val IMAGE_JPEG = ContentTypes.IMAGE_JPEG

    fun isTextType(contentType: String?): Boolean = ContentTypes.isTextType(contentType)

    fun isImageType(contentType: String?): Boolean = ContentTypes.isImageType(contentType)

    fun isAudioType(contentType: String?): Boolean = ContentTypes.isAudioType(contentType)

    fun isVideoType(contentType: String?): Boolean = ContentTypes.isVideoType(contentType)

    fun isVCardType(contentType: String?): Boolean = ContentTypes.isVCardType(contentType)

    fun isMediaType(contentType: String?): Boolean = ContentTypes.isMediaType(contentType)
}
