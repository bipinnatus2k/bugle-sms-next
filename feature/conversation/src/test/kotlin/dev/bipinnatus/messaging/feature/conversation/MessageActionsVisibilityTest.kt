package dev.bipinnatus.messaging.feature.conversation

import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.Protocol
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 用户可见的「下载」入口门:旧 `getShowDownloadMessage`(MessageData.java:576-586)与
 * `ConversationMessageView.java:322-350`——只有 101(待手动下载)/106(下载失败)的彩信
 * 在会话里显示下载入口;107(已过期/不可用)只显示 "Message expired or not available",
 * 不提供重试;次用户不显示入口。选中态文案 "Download or delete"(strings.xml:130)。
 *
 * 这是 OR-12 的业务面(入口可见性),不是内部状态机——此前只测了编排器状态门,没锁
 * 用户能不能看到/点到这个动作。
 */
class MessageActionsVisibilityTest {

    private fun message(state: MessageState) = Message(
        id = "1",
        conversationId = "c",
        senderParticipantId = null,
        selfId = null,
        state = state,
        protocol = Protocol.MMS,
        text = null,
        sentTimestamp = 0L,
        receivedTimestamp = 0L,
    )

    @Test
    fun showDownload_onlyManualPendingAndFailed() {
        assertTrue(
            "待手动下载(101)显示下载",
            message(MessageState.INCOMING_YET_TO_MANUAL_DOWNLOAD).showDownload,
        )
        assertTrue(
            "下载失败(106)显示重试",
            message(MessageState.INCOMING_DOWNLOAD_FAILED).showDownload,
        )

        assertFalse("已完成(100)不提供下载", message(MessageState.INCOMING_COMPLETE).showDownload)
        assertFalse(
            "已过期/不可用(107)不可重试",
            message(MessageState.INCOMING_EXPIRED_OR_NOT_AVAILABLE).showDownload,
        )
        assertFalse(message(MessageState.INCOMING_RETRYING_MANUAL_DOWNLOAD).showDownload)
        assertFalse(message(MessageState.INCOMING_RETRYING_AUTO_DOWNLOAD).showDownload)
        assertFalse(message(MessageState.INCOMING_MANUAL_DOWNLOADING).showDownload)
        assertFalse(message(MessageState.INCOMING_AUTO_DOWNLOADING).showDownload)
        assertFalse("出向失败不显示下载", message(MessageState.OUTGOING_FAILED).showDownload)
    }
}
