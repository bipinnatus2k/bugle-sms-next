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
package dev.bipinnatus.messaging.feature.conversation

import android.os.Build
import dev.bipinnatus.messaging.core.domain.Message
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 会话流行模型(S7a.5 P-D):消息行或居中日期分隔行。
 *
 * legacy **没有**日期分隔行(全库无 Today/Yesterday 资源与分隔逻辑,分组只有一分钟
 * 聚簇)——本行模型是用户设备批注 TODO「居中时间分组」驱动的新增,格式按票据规格
 * (今天/昨天/地区短日期),取词见 [dateSeparatorLabel]。
 */
internal sealed class ConversationRow {
    abstract val key: String

    data class MessageRow(val message: Message) : ConversationRow() {
        override val key: String get() = message.id
    }

    /**
     * 日期分隔行。[dateTimestamp] = 该分隔所引 journée 组内任一消息的 received_timestamp
     * (渲染时经 [dateSeparatorLabel] 取文案);[anchorMessageId] = 锚定消息 id(作 key,
     * 保证同会话唯一且重组稳定)。
     */
    data class DateSeparator(val dateTimestamp: Long, val anchorMessageId: String) :
        ConversationRow() {
        override val key: String get() = "sep-$anchorMessageId"
    }
}

/**
 * 从新→旧消息流派生会话行(纯函数,无 Android 依赖;跨日边界插分隔行,最旧一组也带
 * 头部分隔)。入参契约 = [dev.bipinnatus.messaging.core.domain.ConversationRepository]
 * .observeMessages 的 DESC 输出;输出保持同序,reverseLayout 的视觉翻转由 LazyColumn
 * 承载(分隔行出现在视觉上其日期组之上)。
 */
internal fun deriveConversationRows(messages: List<Message>): List<ConversationRow> {
    if (messages.isEmpty()) return emptyList()
    val rows = ArrayList<ConversationRow>(messages.size * 2)
    for ((index, message) in messages.withIndex()) {
        rows += ConversationRow.MessageRow(message)
        val older = messages.getOrNull(index + 1)
        if (older == null || dayOf(message.receivedTimestamp) != dayOf(older.receivedTimestamp)) {
            rows += ConversationRow.DateSeparator(
                dateTimestamp = message.receivedTimestamp,
                anchorMessageId = message.id,
            )
        }
    }
    return rows
}

private fun dayOf(timestampMillis: Long): LocalDate =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        LocalDate.ofInstant(Instant.ofEpochMilli(timestampMillis), ZoneId.systemDefault())
    } else {
        Instant.ofEpochMilli(timestampMillis)
            .atZone(ZoneId.systemDefault())   // 用哪个时区决定"哪一天"
            .toLocalDate()
    }
