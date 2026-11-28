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
package dev.bipinnatus.messaging.core.analysis

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.domain.MessageAnalysis
import dev.bipinnatus.messaging.core.domain.SmsContentAnalyzer
import dev.bipinnatus.messaging.core.domain.SpamSource
import dev.bipinnatus.messaging.core.domain.SpamVerdict
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Singleton

/**
 * [SmsContentAnalyzer] 实现(u9 T1):规则包组合 + 失败策略门。
 *
 * 组合面(构造注入的函数缝,测试以 lambda 替身驱动同一组合逻辑):
 *  - [extractCode] = [VerificationCodeExtractor.extract](验证码提取);
 *  - [evaluateSpam] = [SpamRulesEngine.evaluate](垃圾计分);
 *  - **码守卫**(产品裁定,票面 §3.2):验证码非空 → verdict 恒 CLEAN——用户在等的
 *    码永不拦,是门禁最重要的误报兜底;计分照常保留(观测)。
 *
 * 失败策略(票面 §3.1:分析层永远不能成为丢短信/丢通知的原因):
 *  - 超时([withTimeoutOrNull] 归一 null)→ [MessageAnalysis.unknown];
 *  - 分析体任何异常 → unknown;**外层取消**([CancellationException])原样重抛——
 *    接收链自身被取消时不能吞取消;
 *  - 超时门的诚实边界:withTimeout 只能在挂起点打断——T1 规则正则是同步微秒级,
 *    门在实时上永不触发,预算是 T6 模型腿(可挂起推理)的预留位;同步重推理须
 *    自带预算,T6 落地时复核。
 *
 * [sender]/[subId] 在 T1 规则包不消费(契约签名预留的模型特征位,票面 §3.1)。
 */
class SmsContentAnalyzerImpl(
    private val extractCode: (sender: String, body: String) -> String?,
    private val evaluateSpam: (String) -> SpamEvaluation,
    private val timeoutMillis: Long,
) : SmsContentAnalyzer {

    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    // 门禁失败策略:任何分析异常归一 unknown,放行消息——见类 KDoc。
    override suspend fun analyze(sender: String, body: String, subId: Int): MessageAnalysis =
        try {
            withTimeoutOrNull(timeoutMillis) { analyzeBody(sender, body) } ?: MessageAnalysis.unknown()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            MessageAnalysis.unknown()
        }

    private fun analyzeBody(sender: String, body: String): MessageAnalysis {
        val code = extractCode(sender, body)
        val evaluation = evaluateSpam(body)
        val verdict = when {
            code != null -> SpamVerdict.CLEAN
            evaluation.isSpam -> SpamVerdict.SPAM
            else -> SpamVerdict.CLEAN
        }
        val source = if (evaluation.points > 0) SpamSource.RULES else SpamSource.NONE
        return MessageAnalysis(
            spamVerdict = verdict,
            spamScore = evaluation.normalizedScore,
            spamSource = source,
            verificationCode = code,
        )
    }
}

/** 超时门预算(毫秒;票面 §3.1 的 100ms 硬顶——诚实边界见 [SmsContentAnalyzerImpl])。 */
private const val ANALYSIS_TIMEOUT_MILLIS = 100L

/**
 * 分析器 Hilt 装配(u9 T1):规则引擎是无状态纯函数体,直接以方法引用入缝;
 * [SmsContentAnalyzer] 契约绑定进 SingletonComponent(:core:data 的 DataModule 在
 * T2 注入 ReceiveSmsUseCase,Y1/mms-protocol 同款纪律)。T6 模型适配器落地时,
 * 本模块换装配即可,契约面零改。
 *
 * u10:两引擎注入 `InterceptRulesSource` 快照读(缓存实现绑定在 :core:data
 * DataModule;默认空规则 = 现行为不变)——自定义验证码规则先试 + 自定义垃圾规则
 * 合并计分;提取走带发件人限定形态([VerificationCodeExtractor.extract] 两参版,
 * 接收链 sender 在 use case 侧传入契约面的 body/sender 分离见 §1.4)。
 */
@Module
@InstallIn(SingletonComponent::class)
object AnalysisModule {

    @Provides
    @Singleton
    fun smsContentAnalyzer(
        rulesSource: dev.bipinnatus.messaging.core.domain.InterceptRulesSource,
    ): SmsContentAnalyzer = SmsContentAnalyzerImpl(
        // u10:接收链 sender 直传两参 extract——带发件人限定的自定义验证码规则在
        // 接收链真实生效(senderPattern contains 匹配;无限定规则对任意发件人生效)。
        extractCode = { sender, body ->
            VerificationCodeExtractor(customRules = rulesSource::codeRules)
                .extract(body, sender)
        },
        evaluateSpam = { body ->
            SpamRulesEngine(customSpamRules = rulesSource::spamRules).evaluate(body)
        },
        timeoutMillis = ANALYSIS_TIMEOUT_MILLIS,
    )
}
