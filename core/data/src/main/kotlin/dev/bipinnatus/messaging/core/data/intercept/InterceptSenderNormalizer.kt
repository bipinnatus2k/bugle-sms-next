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
package dev.bipinnatus.messaging.core.data.intercept

import dev.bipinnatus.messaging.core.data.entity.InterceptSenderRuleEntity
import dev.bipinnatus.messaging.core.data.sync.SyncPhoneCodec

/**
 * 发件人规则键归一化(u10 后置收尾,票面 §4):写路径与读路径同一变换。
 *
 * - Unicode 数字先转 ASCII([SyncPhoneCodec.replaceUnicodeDigits],接收链同法);
 * - 系统 locale 国别 parse 成功且 `isValidNumber` → E164;否则原串(短号/字母
 *   发件人/email 等解析不了的形态两侧仍精确匹配)。
 *
 * **接收线程成本**:PhoneNumberUtil 单例 + 纯内存 parse(微秒级,元数据一次性
 * 初始化);解析失败内部兜底不抛。
 */
internal fun normalizeSenderDestination(raw: String): String {
    if (raw.isBlank()) return raw
    return SyncPhoneCodec.canonicalForMatching(SyncPhoneCodec.replaceUnicodeDigits(raw).trim())
}

/**
 * 发件人规则行 → 匹配表(归一化键;白优先于黑)。
 *
 * 归一化后两个格式变体可能落在同一个键(u10 前落库的原始串 + 新写路径的 E164),
 * UNIQUE 索引覆盖不了这种跨形态重复,故**白优先在合并处显式落实**(票面 §0.3:
 * 同一发件人白黑双记录取 ALLOW)。
 */
internal fun interceptSenderRuleMap(
    rows: List<InterceptSenderRuleEntity>,
): Map<String, Boolean> {
    val merged = LinkedHashMap<String, Boolean>(rows.size)
    for (row in rows) {
        val key = normalizeSenderDestination(row.destination)
        merged[key] = (merged[key] ?: false) || row.allow
    }
    return merged
}
