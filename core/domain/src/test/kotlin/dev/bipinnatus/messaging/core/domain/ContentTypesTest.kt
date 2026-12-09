package dev.bipinnatus.messaging.core.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [ContentTypes] 判定表:与旧 `ContentType.java:92-134` 的五个谓词逐条对齐。
 * 这些值同时是:core:mms-protocol 的 PduFacade 分派依据、会话页移植层的部件渲染分派依据。
 */
class ContentTypesTest {

    @Test
    fun `text types are the three legacy values only`() {
        assertTrue(ContentTypes.isTextType("text/plain"))
        assertTrue(ContentTypes.isTextType("text/html"))
        assertTrue(ContentTypes.isTextType("application/vnd.wap.xhtml+xml"))
        assertFalse(ContentTypes.isTextType("text/x-vCard"))
        assertFalse(ContentTypes.isTextType(null))
    }

    @Test
    fun `image and video and vcard match by prefix or single value`() {
        assertTrue(ContentTypes.isImageType("image/jpeg"))
        assertTrue(ContentTypes.isImageType("image/png"))
        assertFalse(ContentTypes.isImageType("audio/mpeg"))

        assertTrue(ContentTypes.isVideoType("video/mp4"))
        assertFalse(ContentTypes.isVideoType("image/gif"))

        assertTrue(ContentTypes.isVCardType("text/x-vCard"))
        assertTrue(ContentTypes.isVCardType("TEXT/X-VCARD"))
        assertFalse(ContentTypes.isVCardType("text/plain"))
    }

    @Test
    fun `audio accepts audio prefix and ogg container`() {
        assertTrue(ContentTypes.isAudioType("audio/mpeg"))
        assertTrue(ContentTypes.isAudioType("application/ogg"))
        assertFalse(ContentTypes.isAudioType("video/3gpp"))
        assertFalse(ContentTypes.isAudioType(null))
    }

    @Test
    fun `media type covers image audio video vcard`() {
        assertTrue(ContentTypes.isMediaType("image/jpeg"))
        assertTrue(ContentTypes.isMediaType("audio/amr"))
        assertTrue(ContentTypes.isMediaType("video/3gpp"))
        assertTrue(ContentTypes.isMediaType("text/x-vCard"))
        assertFalse(ContentTypes.isMediaType("text/plain"))
        assertFalse(ContentTypes.isMediaType(null))
    }
}
