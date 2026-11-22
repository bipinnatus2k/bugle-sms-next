/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.messaging.ui

import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.MessageAttachment
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * u8:mergedForwardDraft(转发草稿合并,旧 createForwardedMessage 的现代等价)的
 * 组装不变量:单条 = 旧 startForward 语义逐字节一致(非空文本直传、空归一 null、
 * 附件对同型);批量 = 传入序拼接 + 附件 flatMap(顺序由调用方按时间正序保证,
 * 合并函数只认传入序)。
 *
 * @Config 注记同 DraftMessageParcelTest(不钉 application 会起真 BugleApplication
 * 在无 Hilt 沙箱快速失败,2026-10-30 全模块实测)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = com.android.messaging.CharacterizationTestApplication::class)
class MergedForwardDraftTest {

    private fun message(
        id: String,
        text: String?,
        attachments: List<MessageAttachment> = emptyList(),
    ) = Message(
        id = id,
        conversationId = "conv-1",
        senderParticipantId = null,
        selfId = null,
        state = MessageState.INCOMING_COMPLETE,
        protocol = Protocol.SMS,
        text = text,
        sentTimestamp = 1_000,
        receivedTimestamp = 1_000,
        attachments = attachments,
    )

    @Test
    fun singleMessage_keepsLegacyPassthroughSemantics() {
        val draft = mergedForwardDraft(
            listOf(message("1", "hello", listOf(MessageAttachment("content://part/1", "image/jpeg")))),
        )
        assertEquals("hello", draft.text)
        assertEquals(
            listOf(DraftAttachment("image/jpeg", android.net.Uri.parse("content://part/1"))),
            draft.attachments,
        )
        assertNull("主题列本侧未建,恒 null(Fwd: 前缀偏差同源)", draft.subject)
    }

    @Test
    fun singleMessage_emptyText_normalizesToNull() {
        assertNull(mergedForwardDraft(listOf(message("1", ""))).text)
        assertNull(mergedForwardDraft(listOf(message("1", null))).text)
    }

    @Test
    fun batchMessages_joinsTextsInGivenOrder_skipsBlank() {
        val draft = mergedForwardDraft(
            listOf(
                message("1", "first"),
                message("2", null),
                message("3", "second"),
                message("4", ""),
            ),
        )
        assertEquals("first\nsecond", draft.text)
    }

    @Test
    fun batchMessages_flatMapsAttachmentsInOrder() {
        val draft = mergedForwardDraft(
            listOf(
                message(
                    "1",
                    "a",
                    listOf(
                        MessageAttachment("content://part/1", "image/jpeg"),
                        MessageAttachment("content://part/2", "video/mp4"),
                    ),
                ),
                message("2", null),
                message("3", "b", listOf(MessageAttachment("content://part/3", "text/x-vcard"))),
            ),
        )
        assertEquals(
            listOf(
                DraftAttachment("image/jpeg", android.net.Uri.parse("content://part/1")),
                DraftAttachment("video/mp4", android.net.Uri.parse("content://part/2")),
                DraftAttachment("text/x-vcard", android.net.Uri.parse("content://part/3")),
            ),
            draft.attachments,
        )
    }

    @Test
    fun batchMessages_allTextless_textIsNull() {
        assertNull(
            mergedForwardDraft(
                listOf(message("1", null, listOf(MessageAttachment("content://part/1", "image/jpeg")))),
            ).text,
        )
    }
}
