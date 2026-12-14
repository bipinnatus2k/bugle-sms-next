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
package dev.bipinnatus.messaging.core.domain

/**
 * 内容归类标签(T5 异步打标腿,u15):分类学取 FBS 数据集 14 类原样
 * (CCS'20《Lies in the Air》伪基站垃圾短信人工标注,用户裁定 14 类原样)。
 * tags 列存其名的 JSON 数组;门禁不读,仅 UI 消费面(垃圾箱子分类展示)。
 *
 * 命名 = FBS 文件名(AD = 广告 / FR = 欺诈 / IL = 非法内容;括号类名入枚举名
 * 时 Bank/Other 后缀区分,见 [fromName] 映射)。
 */
enum class MessageTag {
    AD_LOAN,
    AD_NETWORK_SERVICE,
    AD_OTHER,
    AD_REAL_ESTATE,
    AD_RETAIL,
    FR_FINANCIAL,
    FR_OTHER,
    FR_PHISHING_BANK,
    FR_PHISHING_OTHER,
    IL_ESCORT_SERVICE,
    IL_FAKE_ID_AND_INVOICE,
    IL_GAMBLING,
    IL_POLITICAL_PROPAGANDA,
    OTHER,
    ;

    companion object {
        /** JSON/tags 串 → 枚举(FBS 原文件名形兼容;未知串 = null 容错跳过)。 */
        fun fromName(name: String): MessageTag? = entries.firstOrNull { it.name == name }
    }
}

/**
 * 异步内容归类分类器契约(T5,u15):对正文产打标标签(通知落定后异步调用,
 * 结果写 message_analysis.tags;门禁不读)。实现 = :core:analysis 的
 * MessageTagClassifier(词面起步,失败安全 = null 不写)。
 *
 * 依赖方向守恒::core:data 经本接口消费,:core:analysis 实现并自带 Hilt 绑定
 * (同 SpamFeedbackTrainer 先例)。
 */
fun interface MessageTagClassifier {
    /** 对 [body] 分类;无命中/空白 = null(调用方不写 tags)。 */
    fun classify(body: String): List<MessageTag>?
}

/** tags 列的 JSON 数组编解码(仅枚举名数组;手写极简解析,零 JSON 依赖)。 */
object MessageTagsJson {

    /** 标签列表 → JSON 数组串(如 `["AD_LOAN"]`);空 = null(失败安全 = 不写)。 */
    fun encode(tags: List<MessageTag>): String? =
        if (tags.isEmpty()) null else tags.joinToString(",", "[", "]") { "\"${it.name}\"" }

    /** JSON 数组串 → 标签列表(坏串/未知标签容错跳过;null/空 = 空列表)。 */
    fun decode(json: String?): List<MessageTag> {
        if (json.isNullOrBlank()) return emptyList()
        return Regex("\"([A-Z_]+)\"").findAll(json)
            .mapNotNull { MessageTag.fromName(it.groupValues[1]) }
            .toList()
    }
}
