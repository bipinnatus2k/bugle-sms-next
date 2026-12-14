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

import kotlinx.coroutines.flow.Flow

/**
 * 自定义验证码规则(u10;SmsCodeHelper 先例形):关键词门 + 候选正则成对。
 * 自定义规则**先试**(发件人匹配 + 关键词命中 → 用 candidateRegex 提取),不中
 * 再走内置通用管线。
 *
 * @property id              行 id。
 * @property keyword         关键词门(正文须包含;与内置提取器的关键词门同语义)。
 * @property candidateRegex  候选正则(首个 find() 的整匹配 = 验证码)。
 * @property senderPattern   可选发件人限定(非空 = 发件人地址须包含此串;null = 任意)。
 */
data class CustomCodeRule(
    val id: Long,
    val keyword: String,
    val candidateRegex: String,
    val senderPattern: String? = null,
)

/**
 * 自定义垃圾规则(u10):关键词或正则 + 强/弱档,与内置词表**同一条计分管线**
 * 合并计分(同阈值裁决)。
 *
 * @property id      行 id。
 * @property pattern 关键词(contains)或正则(见 [isRegex])。
 * @property isRegex true = [pattern] 按正则 containsMatchIn;false = 纯 contains。
 * @property weight  1 = 弱(双发才拦)/ 2 = 强(单发即拦),与内置同语义。
 */
data class CustomSpamRule(
    val id: Long,
    val pattern: String,
    val isRegex: Boolean = false,
    val weight: Int = 1,
)

/**
 * 负规则/豁免词(u14,兑现 u10 §4 后置):命中即**强豁免一票否决**——verdict 恒
 * CLEAN、intercepted=0,压过规则计分与模型晋升;仅次于验证码守卫(产品裁定:
 * 有码消息恒 CLEAN,豁免不改变此序)。与发件人白名单分工:白名单管「这个发件人
 * 永不拦」(门禁层),豁免词管「含此词的正文永不拦」(分析层;如银行催收话术里
 * 的正常还款提醒)。
 *
 * @property id      行 id。
 * @property pattern 豁免关键词(contains)或正则(见 [isRegex])。
 * @property isRegex true = [pattern] 按正则 containsMatchIn;false = 纯 contains。
 */
data class CustomExemptRule(
    val id: Long,
    val pattern: String,
    val isRegex: Boolean = false,
)

/**
 * 发件人规则裁决(u10):白名单压过一切判定(ALLOW → intercepted=0 强制);
 * 黑名单压过一切判定(DENY → intercepted=1 强制);无记录 = [NEUTRAL](引擎
 * verdict 照旧)。白优先于黑(同一发件人双记录时取 ALLOW——用户最近意志)。
 */
enum class SenderVerdict { ALLOW, DENY, NEUTRAL }

/**
 * 发件人规则行(白/黑名单;键 = **归一化地址**——E164 或解析不了的原串,u10 收尾
 * 落地的匹配语义:格式变体(+86 前缀/空白/横线/Unicode 数字)两侧同法归一,不再
 * 失效;归一化实现留在 :core:data,域契约只承诺匹配语义)。
 */
data class SenderRule(
    val id: Long,
    val destination: String,
    val allow: Boolean,
)

/**
 * 拦截规则**读面**(u10;同步缓存读——接收线程/门禁 O(1),缓存实现于 :core:data
 * 的 InterceptRulesCache,Room 三流收集 + 写路径同步刷)。**读写分家**(repo 惯例):
 * CRUD 面在 [InterceptRuleRepository]。
 */
interface InterceptRulesSource {
    fun codeRules(): List<CustomCodeRule>

    fun spamRules(): List<CustomSpamRule>

    /** 豁免词表(u14;空表 = 无豁免,现行为不变)。 */
    fun exemptRules(): List<CustomExemptRule> = emptyList()

    /** 发件人裁决(无记录 = [SenderVerdict.NEUTRAL];白优先于黑;入参按归一化
     * 语义匹配——同发件人的格式变体视为同一发件人)。 */
    fun senderVerdict(destination: String): SenderVerdict
}

/**
 * 拦截规则**写面 + 活流**(u10):「拦截规则」屏的 CRUD 面与翻案/标垃圾动作的
 * 发件人规则落点。Flow 由 Room 失效驱动;实现同步刷 [InterceptRulesSource] 缓存。
 */
interface InterceptRuleRepository {

    fun observeCodeRules(): Flow<List<CustomCodeRule>>

    fun observeSpamRules(): Flow<List<CustomSpamRule>>

    fun observeExemptRules(): Flow<List<CustomExemptRule>> = kotlinx.coroutines.flow.flowOf(emptyList())

    fun observeSenderRules(): Flow<List<SenderRule>>

    /** 新增验证码规则(返回行 id)。 */
    suspend fun addCodeRule(keyword: String, candidateRegex: String, senderPattern: String?): Long

    suspend fun removeCodeRule(id: Long)

    /** 新增垃圾规则(返回行 id)。 */
    suspend fun addSpamRule(pattern: String, isRegex: Boolean, weight: Int): Long

    suspend fun removeSpamRule(id: Long)

    /** 新增豁免词(返回行 id;u14)。 */
    suspend fun addExemptRule(pattern: String, isRegex: Boolean): Long = 0L

    suspend fun removeExemptRule(id: Long) = Unit

    /** 设置发件人规则(已存在则覆写 allow;allow 语义见 [SenderRule])。 */
    suspend fun setSenderRule(destination: String, allow: Boolean)

    suspend fun removeSenderRule(destination: String)
}
