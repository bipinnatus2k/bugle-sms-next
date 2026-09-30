package dev.bipinnatus.messaging.core.mmsprotocol.selector

import android.util.Log
import dev.bipinnatus.messaging.core.domain.MmsResult
import dev.bipinnatus.messaging.core.domain.MmsTransport
import dev.bipinnatus.messaging.core.mmsprotocol.transport.HttpMmsTransport
import dev.bipinnatus.messaging.core.mmsprotocol.transport.PlatformMmsTransport

/**
 * MMS 传输选择器(Z1 票面 ③,ADR-0003):平台 [PlatformMmsTransport] 为主、HTTP
 * [HttpMmsTransport] 兜底;AUTO 模式下平台失败自动降级一次;PLATFORM/HTTP 手动模式
 * 固定单轨。经 DataStore [TransportModeStore] 的 `mms_transport_mode` 开关取模式。
 *
 * **防风暴纪律**(票面"重试计数防风暴"):
 *  - 每次调用(一次 send/download)最多一次降级——尝试总数恒 ≤ 1(主)+ 1(兜底),
 *    不会级联(HTTP 兜底再失败不回切平台、不再第三次尝试);
 *  - 降级是调用内行为,不做跨调用记忆/退避(重试节流归引擎窗口/预算语义,ADR-0002);
 *  - 手动模式(PLATFORM/HTTP)零降级——用户显式指定的轨失败即失败。
 *
 * 双轨皆败时的返回:取**最后一次尝试**(兜底轨)的结果(时序末次语义,登记 z1-report;
 * 两轨 errorKind 均出自同一张 MmsSender.getErrorResultStatus 映射表,消费方语义一致)。
 *
 * @param platform   平台轨(生产装配 PlatformMmsTransport)。
 * @param http       HTTP 兜底轨(生产装配 HttpMmsTransport)。
 * @param modeSource 模式读取接缝(生产装配 TransportModeStore::mode;测试注入常量)。
 */
class MmsTransportSelector(
    private val platform: MmsTransport,
    private val http: MmsTransport,
    private val modeSource: suspend () -> MmsTransportMode,
) : MmsTransport {

    override suspend fun send(subId: Int, pdu: ByteArray, locationUrl: String?): MmsResult =
        dispatch(
            primary = { platform.send(subId, pdu, locationUrl) },
            fallback = { http.send(subId, pdu, locationUrl) },
        )

    override suspend fun download(subId: Int, contentLocation: String): MmsResult =
        dispatch(
            primary = { platform.download(subId, contentLocation) },
            fallback = { http.download(subId, contentLocation) },
        )

    private suspend fun dispatch(
        primary: suspend () -> MmsResult,
        fallback: suspend () -> MmsResult,
    ): MmsResult {
        return when (val mode = modeSource()) {
            MmsTransportMode.PLATFORM -> primary()
            MmsTransportMode.HTTP -> fallback()
            MmsTransportMode.AUTO -> {
                val result = primary()
                if (result.success) {
                    result
                } else if (FALLBACK_BUDGET >= 1) {
                    // 降级预算 = 1:仅此一处兜底尝试,不回切、不级联(防风暴,见类 KDoc)。
                    Log.w(
                        TAG,
                        "platform mms failed (${result.errorKind}); degrading to http once",
                    )
                    fallback()
                } else {
                    result
                }
            }
        }
    }

    companion object {
        private const val TAG: String = "MmsTransportSelector"

        /** 降级预算(票面"自动降级一次"):常量 1,以 dispatch 的单次兜底调用锚定。 */
        internal const val FALLBACK_BUDGET: Int = 1
    }
}
