package dev.bipinnatus.messaging.core.domain

/**
 * 一次 MMS 传输(send/download)的结果(phase-4 Z1,ADR-0003 双轨)。四值失败语义
 * 收编旧请求状态(MmsUtils.MMS_REQUEST_*,MmsUtils.java:99-113),错误归并表照抄
 * MmsSender.getErrorResultStatus(MmsSender.java:284-304,平台回执 resultCode +
 * EXTRA_MMS_HTTP_STATUS → 请求状态)。
 */
enum class MmsErrorKind {
    /** 成功(旧 MMS_REQUEST_SUCCEEDED = 0)。 */
    NONE,

    /** 暂时失败,可自动重试(旧 MMS_REQUEST_AUTO_RETRY = 1;如 UNABLE_CONNECT_MMS/IO/非 404 HTTP)。 */
    AUTO_RETRY,

    /** 永久失败,只能手动重试(旧 MMS_REQUEST_MANUAL_RETRY = 2;如 INVALID_APN/UNSPECIFIED)。 */
    MANUAL_RETRY,

    /** 特定失败,不应重试(旧 MMS_REQUEST_NO_RETRY = 3;如 HTTP 404、空 contentLocation)。 */
    NO_RETRY,
}

/**
 * MMS 传输结果载荷(Z1 票面)。纯数据、纯 JVM(domain 零 Android 红线不变)。
 *
 * @property errorKind  失败语义(见 [MmsErrorKind]);NONE = 成功。
 * @property httpStatus HTTP 状态码;仅在 HTTP 语义失败时非 0(镜像平台回执
 *                      EXTRA_MMS_HTTP_STATUS 的默认 0,ProcessSentMessageAction.java:93)。
 * @property pduBytes   响应 PDU(send → M-Send.conf;download → M-Retrieve.conf 字节),
 *                      失败时为 null。
 */
class MmsResult(
    val errorKind: MmsErrorKind,
    val httpStatus: Int = 0,
    val pduBytes: ByteArray? = null,
) {
    /** 成功便捷判定(errorKind == NONE)。 */
    val success: Boolean get() = errorKind == MmsErrorKind.NONE

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MmsResult) return false
        return errorKind == other.errorKind &&
            httpStatus == other.httpStatus &&
            pduBytes.contentEquals(other.pduBytes)
    }

    override fun hashCode(): Int {
        var result = errorKind.hashCode()
        result = 31 * result + httpStatus
        result = 31 * result + (pduBytes?.contentHashCode() ?: 0)
        return result
    }

    override fun toString(): String =
        "MmsResult(errorKind=$errorKind, httpStatus=$httpStatus, pduBytes=${pduBytes?.size ?: -1}B)"
}

/**
 * MMS 传输通道接口(ADR-0003 双轨的抽象;Z1 落接口于 domain,实现全在
 * :core:mms-protocol:平台 [dev.bipinnatus.messaging.core.mmsprotocol.transport.PlatformMmsTransport]
 * 与 HTTP 兜底 [dev.bipinnatus.messaging.core.mmsprotocol.transport.HttpMmsTransport],
 * 选择器 [dev.bipinnatus.messaging.core.mmsprotocol.selector.MmsTransportSelector]
 * 以本接口暴露给消费方)。
 *
 * 语义锚点:send 的 (pdu, locationUrl) 对应旧 MmsSender.sendMms 的 (pdu bytes, locationUrl)
 * (MmsSender.java:141-166);download 的 contentLocation 对应 MmsSender.downloadMms 的
 * contentLocation(MmsSender.java:240-262)。挂起而非旧码的 PendingIntent 广播散转
 * (SendStatusReceiver.MMS_SENT/MMS_DOWNLOADED → ProcessSentMessageAction/
 * ProcessDownloadedMmsAction):结果经挂起恢复返回,调用方(Z2 引擎用例)不再依赖
 * 广播再入。
 */
interface MmsTransport {
    /**
     * 发送一条 MMS(M-Send.req → M-Send.conf)。
     *
     * @param subId       发送所用订阅(负值归一化为平台默认订阅,旧
     *                    android.support.v7.mms.Utils.getEffectiveSubscriptionId 同源)。
     * @param pdu         M-Send.req PDU 字节(PduFacade.composeSendReq 产出)。
     * @param locationUrl 可选 MMSC 覆盖地址(旧 sendMms 的 locationUrl;NotifyResp/
     *                    AckInd 场景按 MmsConfig notifyWapMMSC 决定,普通发送为 null)。
     */
    suspend fun send(subId: Int, pdu: ByteArray, locationUrl: String?): MmsResult

    /**
     * 下载一条 MMS(M-Notification.ind 指向的 M-Retrieve.conf)。
     *
     * @param subId           下载所用订阅。
     * @param contentLocation 通知指示的 content-location(MmsUtils.downloadMmsMessage
     *                        的 contentLocation,MmsUtils.java:1602-1646)。
     */
    suspend fun download(subId: Int, contentLocation: String): MmsResult
}
