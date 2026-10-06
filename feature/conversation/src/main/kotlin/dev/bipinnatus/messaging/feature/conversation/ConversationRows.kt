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
 *
 * 跨日判定与分页路径(S10/T10.2 的 PagingData.insertSeparators)共用
 * [dateSeparatorBetween],两路派生保持同一语义。
 */
internal fun deriveConversationRows(messages: List<Message>): List<ConversationRow> {
    if (messages.isEmpty()) return emptyList()
    val rows = ArrayList<ConversationRow>(messages.size * 2)
    for ((index, message) in messages.withIndex()) {
        rows += ConversationRow.MessageRow(message)
        dateSeparatorBetween(message, messages.getOrNull(index + 1))?.let { rows += it }
    }
    return rows
}

/**
 * 跨日分隔判定(S10/T10.2 从 [deriveConversationRows] 抽出的共享纯函数):展示序下
 * [before](较新一条)与 [after](较旧一条)之间是否要插日期分隔行。
 *
 * 边界与 deriveConversationRows 的循环完全一致:before = null(流首,最新一组之前)
 * 不插;after = null(流尾)对最旧一组也补头部分隔,锚定 [before](dateTimestamp /
 * anchorMessageId 同取它)。分页路径里正好对应 PagingData.insertSeparators 的语义
 * (before 为空→不生成;after 为空→分隔锚在 before 上)。
 */
internal fun dateSeparatorBetween(
    before: Message?,
    after: Message?,
): ConversationRow.DateSeparator? {
    if (before == null) return null
    if (after == null || dayOf(before.receivedTimestamp) != dayOf(after.receivedTimestamp)) {
        return ConversationRow.DateSeparator(
            dateTimestamp = before.receivedTimestamp,
            anchorMessageId = before.id,
        )
    }
    return null
}

private fun dayOf(timestampMillis: Long): LocalDate =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        LocalDate.ofInstant(Instant.ofEpochMilli(timestampMillis), ZoneId.systemDefault())
    } else {
        Instant.ofEpochMilli(timestampMillis)
            .atZone(ZoneId.systemDefault())   // 用哪个时区决定"哪一天"
            .toLocalDate()
    }
