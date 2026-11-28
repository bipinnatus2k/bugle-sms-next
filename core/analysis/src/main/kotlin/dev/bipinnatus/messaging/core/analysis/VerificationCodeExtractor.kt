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
 *
 * 本文件派生自 zhidao8/SmsCodeHelper(https://github.com/zhidao8/SmsCodeHelper,
 * 仓库级 Apache License 2.0)。按 Apache-2.0 §4(a) 在此显式保留上游许可声明:
 * 该项目的默认关键词门/候选正则/取优打分(AppPreference.kt 常量 + SmsAnalyzer.kt
 * getBestCode)以 Apache-2.0 许可发布;本移植保留其算法语义并逐条标注来源
 * (类 KDoc 与 docs/tickets/u9-sms-analysis-pipeline.md §2 登记)。
 */
package dev.bipinnatus.messaging.core.analysis

import dev.bipinnatus.messaging.core.domain.CustomCodeRule
import java.util.Calendar
import kotlin.math.abs

/**
 * 验证码提取器(u9 T1;zhidao8/SmsCodeHelper Apache-2.0 移植,登记见票面 §2):
 * 关键词门 → 候选正则收集 → 多候选取优打分,三段管线。
 *
 * 移植面(上游 AppPreference.kt 常量 + SmsAnalyzer.kt 取优,语义逐条保留):
 *  - **关键词门**:「验证类词 × 码类词」组合(繁简英日变体)或独立触发词(口令/Steam)
 *    出现才进入候选阶段——没有码类上下文的裸数字串(时间/金额/单号)不参与;
 *  - **候选正则**(数字/字母数字/英文后置三分支)自带守卫:数字分支 lookbehind 排除
 *    紧邻数字与「联通/尾号/金额/支付/末四位(为)」上下文,lookahead 排除「年/账/动画」
 *    后缀;字母数字分支必须紧跟在「code is/码/コードは(+为/是)(+开括号/冒号/空格)」
 *    之后;英文分支对应「1234 is your code」形态;
 *  - **取优打分**(多候选时,最高分者胜,平分取先现):前缀上下文含触发字(是/为/is/
 *    冒号/开括号/空格)+1;含码类词(码/代码/密码/口令/code)+2;含字母 +1;纯数字
 *    且非「当前年份 ±1」+1(年份排除)。
 *
 * **u10 自定义规则先试**([customRules]):发件人匹配 + 关键词命中 → 用该规则的
 * candidateRegex 首个 find() 直接返回(不进内置管线)——SmsCodeHelper 的自定义
 * 规则库语义;全不中再走内置。正则编译异常按「规则无效」跳过(继续内置管线,
 * 不让用户手滑的正则炸掉提取)。
 *
 * @param currentYear 当前年份取值(打分的年份排除用;注入位 = 测试锚定)。
 * @param customRules 自定义规则快照读(u10;默认空 = 现行为不变;实现 = 缓存读)。
 */
class VerificationCodeExtractor(
    private val currentYear: () -> Int = { Calendar.getInstance().get(Calendar.YEAR) },
    private val customRules: () -> List<CustomCodeRule> = { emptyList() },
) {

    /**
     * 提取 [body] 中的验证码;未命中(自定义规则全不中 + 内置门/候选不中)返回 null。
     * 纯函数:无 IO、无异常出口(正则引擎异常按门禁失败策略由调用方兜底)。
     */
    fun extract(body: String): String? =
        // u10:自定义规则先试——本入口 = 无发件人信息形态,只消费**无限定**规则
        // (带 senderPattern 的规则在无发件人语境无法验证,不参与)。
        extractByRules(customRules().filter { it.senderPattern == null }, body, null)
            ?: extractBuiltin(body)

    /**
     * u10:带发件人限定的提取(接收链形态——senderPattern 非空的自定义规则须与
     * [sender] 匹配(contains)才参与;空 pattern 规则对任意发件人生效)。自定义
     * 全不中再走内置管线。
     */
    fun extract(body: String, sender: String): String? =
        extractByRules(customRules(), body, sender) ?: extractBuiltin(body)

    /** 自定义规则逐条先试(发件人限定 + 关键词门 + 候选正则;首个命中即返回)。 */
    private fun extractByRules(
        rules: List<CustomCodeRule>,
        body: String,
        sender: String?,
    ): String? {
        for (rule in rules) {
            val pattern = rule.senderPattern
            val senderOk = pattern == null || (sender != null && sender.contains(pattern))
            val match = if (senderOk && rule.keyword in body) {
                runCatching { Regex(rule.candidateRegex).find(body) }.getOrNull()
            } else {
                null
            }
            if (match != null) return match.value
        }
        return null
    }

    /** 内置管线(关键词门 → 候选收集 → 取优打分;上游移植语义)。 */
    private fun extractBuiltin(body: String): String? {
        if (!KEYWORD.containsMatchIn(body)) return null
        val candidates = CANDIDATE.findAll(body).map { it.value }.toList()
        return candidates.maxByOrNull { priorityOf(body, it) }
    }

    /**
     * 候选取优打分(上游 getBestCode 的移植):前缀上下文窗口 = 候选前
     * [PREFIX_CONTEXT_CHARS] 字符 + 候选本体。
     */
    private fun priorityOf(body: String, code: String): Int {
        var priority = 0
        val index = body.indexOf(code)
        if (index < 0) return 0
        val prefix = if (index >= PREFIX_CONTEXT_CHARS) {
            body.substring(index - PREFIX_CONTEXT_CHARS, index + code.length)
        } else {
            body.substring(0, index + code.length)
        }
        if (TRIGGER_PREFIX.containsMatchIn(prefix)) priority += TRIGGER_BONUS
        if (CODE_WORD_PREFIX.containsMatchIn(prefix)) priority += CODE_WORD_BONUS
        if (code.any { Character.isLetter(it) }) {
            priority += LETTER_BONUS
        } else {
            val year = code.toIntOrNull()
            if (year != null && abs(currentYear() - year) > YEAR_WINDOW) priority += NON_YEAR_BONUS
        }
        return priority
    }

    private companion object {
        /**
         * 关键词门(上游 defaultSmsKeyword 同串):「验证类词×码类词」组合 + 独立触发词。
         * 拼接处均在 | 边界,串联后与上游字符串逐字符一致。
         */
        private val KEYWORD: Regex = Regex(
            "(验证|確認|驗證|校验|动态|确认|随机|激活|兑换|认证|交易|授权|操作|提取|安全|登陆|登录|" +
                "verification |confirmation )(码|碼|代码|代碼|号码|密码|code|コード)|口令|Steam",
        )

        /** 数字码分支:4-8 位数字,前守卫(金额/卡号上下文)+ 后守卫(年/账/动画),允许 G- 前缀。 */
        private const val DIGIT_CANDIDATE_BRANCH =
            "((?<!\\d|(联通|尾号|金额|支付|末四位)(为)?)(G-)?\\d{4,8}(?!\\d|年|账|动画))"

        /** 字母数字码分支:4-8 位 alnum,须紧跟码类短语之后(lookbehind),前后无 alnum。 */
        private const val ALNUM_CANDIDATE_BRANCH =
            "((?<=(code is|码|碼|コードは)[为為是]?[『「【〖（(：: ]?)" +
                "(?<![a-zA-Z0-9])[a-zA-Z0-9]{4,8}(?![a-zA-Z0-9]))"

        /** 英文后置分支:"1234 is your code" 形态(码在候选之后)。 */
        private const val ENGLISH_CANDIDATE_BRANCH = "((?<!\\w)\\w{4,8}(?!\\w)(?= is your))"

        /** 候选收集正则 = 三分支按上游结构并联(组值 = 整体匹配,外层组不影响取值)。 */
        private val CANDIDATE: Regex = Regex(
            DIGIT_CANDIDATE_BRANCH + "|" + ALNUM_CANDIDATE_BRANCH + "|" + ENGLISH_CANDIDATE_BRANCH,
        )

        /** 触发字前缀(上游同串):是/为/is/は/冒号/开括号/空格 → +1。 */
        private val TRIGGER_PREFIX: Regex =
            Regex("(.|\\n)*(是|为|為|is|は|:|：|『|「|【|〖|（|\\(|\\[| )(.|\\n)*")

        /** 码类词前缀(上游同串):码/代码/号码/密码/口令/code → +2。 */
        private val CODE_WORD_PREFIX: Regex =
            Regex("(.|\\n)*(码|碼|代码|代碼|号码|密码|口令|code|コード)(.|\\n)*")

        /** 取优打分的取值窗口(候选前 5 字符;上游同值)。 */
        private const val PREFIX_CONTEXT_CHARS = 5

        private const val TRIGGER_BONUS = 1

        private const val CODE_WORD_BONUS = 2

        private const val LETTER_BONUS = 1

        private const val NON_YEAR_BONUS = 1

        /** 年份排除窗口:候选纯数字落在当前年份 ±[YEAR_WINDOW] 内不加该分。 */
        private const val YEAR_WINDOW = 1
    }
}
