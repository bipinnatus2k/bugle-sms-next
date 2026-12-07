package dev.bipinnatus.messaging.core.data.mms

import android.content.Context
import android.net.Uri
import android.provider.Telephony.Mms
import android.support.v7.mms.pdu.InvalidHeaderValueException
import android.support.v7.mms.pdu.PduHeaders
import android.util.Log
import dev.bipinnatus.messaging.core.data.dao.MmsPartRow
import dev.bipinnatus.messaging.core.data.di.SyncAccess
import dev.bipinnatus.messaging.core.data.dao.QueueDao
import dev.bipinnatus.messaging.core.data.dao.QueueDownloadRow
import dev.bipinnatus.messaging.core.data.dao.QueueMessageRow
import dev.bipinnatus.messaging.core.domain.MmsErrorKind
import dev.bipinnatus.messaging.core.domain.MmsResult
import dev.bipinnatus.messaging.core.domain.MmsTransport
import dev.bipinnatus.messaging.core.domain.SendOutcome
import dev.bipinnatus.messaging.core.mmsprotocol.config.MmsConfigStore
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.MmsPart
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.PduFacade
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.SendReqConfig

/** 引擎 MMS 发送车道的产出(结局 + 落库的 telephony 行地址 + 原始状态)。 */
class MmsSendResult(
    val outcome: SendOutcome,
    /** insertSendReq 产出的 telephony 行地址(写回 bugle 行 + 终态 box 回写的目标)。 */
    val telephonyUri: String?,
    /** 原始状态(response status 或平台 http status;bugle raw_status 列)。 */
    val rawStatus: Int = 0,
)

/** 引擎 MMS 下载车道的产出(语义 = 旧 MmsUtils.MMS_REQUEST_* 四值,MmsUtils.java:99-113)。 */
class MmsDownloadResult(
    /** NONE = 下载并落库成功;AUTO_RETRY/MANUAL_RETRY/NO_RETRY = 失败语义(旧映射表)。 */
    val errorKind: MmsErrorKind,
    /** retrieve-status(M-Retrieve.conf)或平台 http status(bugle raw_status 列)。 */
    val rawStatus: Int = 0,
)

/**
 * 引擎 MMS 通道(phase-4 Z2 发送/下载翻转的协议层):发送通道(组装 → persist 镜像 →
 * transport.send → SendConf → 结局)与下载通道(transport.download → RetrieveConf →
 * NotifyResp/Ack → persist 镜像 → legacy 最终落行)。窗口/超时/状态推进归引擎
 * ([dev.bipinnatus.messaging.core.data.queue.SendQueueEngine])。编排语义逐条锚定旧链:
 *
 *  - **发送** = SendMessageAction.doBackgroundWork(MMS 分支)+ ProcessSentMessageAction
 *    的 MMS 路径:insertSendingMmsMessage(PduFacade.prepareSendReq + insertSendReq 语义
 *    的 persist + READ/SEEN)→ MmsSender.sendMms(空 PDU/超 maxMessageSize 守卫在
 *    PlatformMmsTransport 内,MmsSender.java:177-186)→ parseSendConf →
 *    updateSentMmsMessageStatus(respStatus 映射,MmsUtils.java:1817-1831)。
 *  - **下载** = DownloadMmsAction.doBackgroundWork + ProcessDownloadedMmsAction 的平台
 *    路径:MmsSender.downloadMms(空 contentLocation 守卫,MmsUtils.java:1606-1610)→
 *    parseRetrieveConf → insertDownloadedMessageAndSendResponse(retrieveStatus 映射
 *    :1658-1668 + RETRIEVE_STATUS 回写 + auto→NotifyResp(RETRIEVED)/manual→AckInd
 *    :1674-1686 + insertReceivedMmsMessage 的 DATE/TID/EXPIRY 回写 :934-941)→
 *    processResult 的最终落行(legacy finalize)。
 *  - **控制 PDU**:NotifyResp(DEFERRED/RETRIEVED)/AckInd 的 catch-and-ignore 发送
 *    (MmsUtils.sendNotifyResponseForMmsDownload :1701-1721 /
 *    sendAcknowledgeForMmsDownload :1726-1744;locationUrl 按 notifyWapMMSC 配置,
 *    MmsSender.java:98/:125)。
 */
open class MmsEngineChannels(
    private val context: Context,
    private val pduFacade: PduFacade,
    private val transport: MmsTransport,
    private val config: MmsConfigStore,
    private val mmsGateway: MmsTelephonyGateway,
    protected val legacy: LegacyMmsOperations,
    /** S12:下载失败收尾的 DB 半边(读 toast 载荷 + 会话元数据刷新;UI 面仍经缝)。 */
    protected val placeholderWriter: MmsPlaceholderWriter,
    private val dao: QueueDao,
) {

    // ------------------------------------------------------------------
    // 发送车道
    // ------------------------------------------------------------------

    /**
     * 发送一条 MMS(引擎 MMS 车道的协议段)。任何异常按旧 catch-all 语义归
     * MANUAL_RETRY → FAILED_PERMANENT(旧 MmsUtils.sendMmsMessage 的
     * IllegalArgumentException/MmsException 捕获回退,MmsUtils.java:1791-1801)。
     */
    open suspend fun sendMms(row: QueueMessageRow, subId: Int): MmsSendResult {
        return try {
            sendMmsInner(row, subId)
        } catch (e: Exception) {
            Log.e(TAG, "MMS send failed for message ${row.id}", e)
            MmsSendResult(SendOutcome.FAILED_PERMANENT, null)
        }
    }

    private suspend fun sendMmsInner(row: QueueMessageRow, subId: Int): MmsSendResult {
        // 组装段:图片预算缩放/媒体时长预处理挂在这里(Z1 清单第 5 条;旧 makePduBody
        // :276-387 的装配段)。
        val parts = assembleParts(row, subId)
        val sendConfig = SendReqConfig(
            // MMS 时间戳秒取整(旧 queueAction,SendMessageAction.java:133-135)。
            timestampMillis = 1000 * ((System.currentTimeMillis() + 500) / 1000),
            selfNumber = legacy.selfCanonicalNumber(subId), // createSendReq :2076
        )
        val sendReq = try {
            pduFacade.prepareSendReq(
                recipients = dao.findRecipientsForConversation(row.conversationId)
                    .filterNotNull(),
                subject = dao.findMmsSubject(row.id),
                parts = parts,
                config = sendConfig,
            )
        } catch (e: IllegalArgumentException) {
            // 收件人空(旧 createMmsSendReq :2012-2014 → 异常面 → MANUAL_RETRY)。
            Log.e(TAG, "MMS sendReq has no recipient; message ${row.id}")
            return MmsSendResult(SendOutcome.FAILED_PERMANENT, null)
        }
        // 组包(旧 writePduToTempFile 的 PduComposer.make,MmsSender.java:177-181;
        // null → NO_RETRY 语义 → 终态失败)。超 maxMessageSize 守卫在 transport 轨内(:182-186)。
        val pduBytes = try {
            pduFacade.compose(sendReq)
        } catch (e: InvalidHeaderValueException) {
            Log.e(TAG, "InvalidHeaderValue composing sendReq", e)
            null
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "OOM composing sendReq", e)
            null
        }
        if (pduBytes == null) {
            return MmsSendResult(SendOutcome.FAILED_PERMANENT, null)
        }
        // telephony 镜像先行(旧 insertSendingMmsMessage → insertSendReq:persist 到
        // Sent box + READ/SEEN=1,MmsUtils.java:897-918);失败 → MANUAL_RETRY 终态
        // (旧 :1979-1981 + SendMessageAction.java:284-286)。
        val telephonyUri = pduFacade.persistToTelephony(
            sendReq, Mms.Sent.CONTENT_URI, subId, legacy.selfCanonicalNumber(subId),
        )
        if (telephonyUri == null) {
            return MmsSendResult(SendOutcome.FAILED_PERMANENT, null)
        }
        mmsGateway.markSentRowReadSeen(telephonyUri.toString())
        // 行地址回写(旧 SendMessageAction.updateMessageUri,SendMessageAction.java:296-307)。
        dao.updateSmsMessageUri(row.id, telephonyUri.toString())

        val result = transport.send(subId, pduBytes, null /* locationUrl,旧 sendMms 同 */)
        if (!result.success) {
            // getErrorResultStatus 映射(MmsSender.java:284-304;Z1 已归并为 MmsErrorKind):
            // AUTO_RETRY → FAILED_RETRY;MANUAL_RETRY/NO_RETRY → FAILED_PERMANENT。
            return MmsSendResult(sendOutcomeOf(result), telephonyUri.toString(), result.httpStatus)
        }
        // SendConf 解析(旧 ProcessSentMessageAction.java:157-167:parseSendConf null →
        // status 保持 MANUAL_RETRY 默认 → 终态失败)。
        val sendConf = pduFacade.parseSendConf(result.pduBytes, subId)
            ?: return MmsSendResult(SendOutcome.FAILED_PERMANENT, telephonyUri.toString())
        // respStatus 映射(旧 updateSentMmsMessageStatus,MmsUtils.java:1817-1831)+
        // RESPONSE_STATUS/MESSAGE_ID 回写 telephony(:1809-1816;messageId 为 Iso 串)。
        val respStatus = sendConf.responseStatus
        mmsGateway.updateSentMmsStatus(
            telephonyUri.toString(), respStatus,
            sendConf.messageId?.let { String(it, Charsets.ISO_8859_1) },
        )
        val outcome = when {
            respStatus == PduHeaders.RESPONSE_STATUS_OK -> SendOutcome.SENT
            respStatus >= PduHeaders.RESPONSE_STATUS_ERROR_TRANSIENT_FAILURE &&
                respStatus < PduHeaders.RESPONSE_STATUS_ERROR_PERMANENT_FAILURE ->
                SendOutcome.FAILED_RETRY
            else -> SendOutcome.FAILED_PERMANENT
        }
        return MmsSendResult(outcome, telephonyUri.toString(), respStatus)
    }

    // ------------------------------------------------------------------
    // 下载车道
    // ------------------------------------------------------------------

    /**
     * 下载一条 MMS(引擎下载车道的协议段)。锚点见类 KDoc。窗口裁决/状态推进归引擎。
     */
    open suspend fun downloadMms(row: QueueDownloadRow, subId: Int): MmsDownloadResult {
        val notificationUri = row.notificationUri
        val contentLocation = row.contentLocation
        if (notificationUri == null || contentLocation.isNullOrEmpty()) {
            // 行数据残缺:空 contentLocation 在 transport 轨内同样 NO_RETRY
            // (MmsUtils.java:1606-1610);此处先行短路免一次平台调用。
            return MmsDownloadResult(MmsErrorKind.NO_RETRY)
        }
        val result = transport.download(subId, contentLocation)
        if (!result.success) {
            return MmsDownloadResult(result.errorKind, result.httpStatus)
        }
        val retrieveConf = pduFacade.parseRetrieveConf(result.pduBytes, subId)
            ?: return MmsDownloadResult(MmsErrorKind.MANUAL_RETRY) // 旧 :296-299 无效 PDU

        // retrieveStatus 映射(旧 insertDownloadedMessageAndSendResponse,MmsUtils.java:1658-1668)。
        val retrieveStatus = retrieveConf.retrieveStatus
        val kind = retrieveStatusKind(retrieveStatus)
        mmsGateway.updateRetrieveStatus(notificationUri, retrieveStatus) // :1669-1672
        if (kind != MmsErrorKind.NONE) {
            return MmsDownloadResult(kind, retrieveStatus)
        }
        // auto → NotifyResp(RETRIEVED) / manual → AckInd(旧 :1674-1686;catch-and-ignore)。
        if (row.autoDownload) {
            sendNotifyResponse(
                subId, row.transactionId?.toByteArray(), contentLocation,
                PduHeaders.STATUS_RETRIEVED,
            )
        } else {
            sendAcknowledge(subId, retrieveConf.transactionId, contentLocation)
        }
        // persist 到 telephony Inbox(旧 insertReceivedMmsMessage,MmsUtils.java:921-953;
        // 失败 → 永久失败语义,:947-948 注)。
        val receivedSeconds = (System.currentTimeMillis() + 500) / 1000 // 秒取整(旧 :250-251)
        val inboxUri = pduFacade.persistToTelephony(
            retrieveConf, Mms.Inbox.CONTENT_URI, subId, row.subPhoneNumber,
        ) ?: return MmsDownloadResult(MmsErrorKind.MANUAL_RETRY, retrieveStatus)
        // DATE/TID/EXPIRY 回写(旧 :934-941)。
        mmsGateway.updateReceivedMmsMeta(
            inboxUri.toString(), receivedSeconds, row.transactionId, (row.expiry ?: 0L) / 1000L,
        )
        // sync 通告(旧 ProcessDownloadedMmsAction.java:284-286;S12 起直连 SyncAccess)。
        SyncAccess.onNewMessageInserted(context, receivedSeconds * 1000L)
        // bugle 最终落行(旧 processResult mms != null 分支;false = 占位行被删等异常 →
        // 失败终态兜底)。
        val finalized = legacy.finalizeDownloadedMms(
            MmsDownloadFinalizeParams(
                messageId = row.id.toString(),
                finalMmsUri = inboxUri.toString(),
                notificationUri = notificationUri,
                notificationConversationId = row.conversationId?.toString(),
                notificationParticipantId = row.participantId,
                subId = subId,
                autoDownload = row.autoDownload,
                retrieveStatus = retrieveStatus,
                requestStatus = REQUEST_SUCCEEDED,
            ),
        )
        return if (finalized) {
            MmsDownloadResult(MmsErrorKind.NONE, retrieveStatus)
        } else {
            MmsDownloadResult(MmsErrorKind.MANUAL_RETRY, retrieveStatus)
        }
    }

    // ------------------------------------------------------------------
    // telephony 镜像回写(引擎状态机的 MMS 面;引擎只依赖本类,不直触网关)
    // ------------------------------------------------------------------

    /** 发送态的 MESSAGE_BOX 回写;uri 为 null 时跳过并视为成功(旧 :395-403 的 MMS 分支,
     * E2E-02 缺陷修复:此前表达式 `uri != null && …` 把 null-uri 首发判成 false,引擎
     * dispatchMms 按 telephony-lost 落 8、sendMms 永不触达——与自身 KDoc 及 dispatchMms
     * KDoc「uri 缺失(首发,镜像行由发送通道落库)→ 跳过回写视为成功」矛盾;仓库占位行
     * 正是无 uri 首发,真链路首测即暴露);
     * box 为 null(MESSAGE_BOX_ALL 档)时跳过回写(旧 :396 的守卫)。 */
    open fun updateSendingStatus(uri: String?, box: Int?, timestampMillis: Long): Boolean =
        uri == null ||
            box == null ||
            mmsGateway.updateMmsSendingStatus(uri, box, timestampMillis)

    /**
     * 下载收尾的 legacy 交接(引擎的 onDownloadSettledFailure 路由面;S12 两段式):DB
     * 半边(读 toast 载荷 + 会话元数据刷新)经 [MmsPlaceholderWriter.settleDownloadFailure],
     * toast/错误通知面经缝([LegacyMmsOperations.onDownloadSettledFailureUi])。
     */
    open suspend fun onDownloadSettledFailure(params: MmsDownloadFailureParams) {
        val ui = placeholderWriter.settleDownloadFailure(params)
        legacy.onDownloadSettledFailureUi(params, ui)
    }

    /** 下载分派前的通知行 STATUS 清理(旧 clearMmsStatus;uri 为 null 时跳过)。 */
    open fun clearNotificationStatus(uri: String?) = mmsGateway.clearMmsStatus(uri)

    // ------------------------------------------------------------------
    // 控制 PDU(NotifyResp / AckInd;catch-and-ignore,旧 :1701-1744)
    // ------------------------------------------------------------------

    /** M-NotifyResp.ind 发送(DEFERRED/RETRIEVED;旧 MmsUtils.sendNotifyResponseForMmsDownload)。 */
    open suspend fun sendNotifyResponse(
        subId: Int,
        transactionId: ByteArray?,
        contentLocation: String?,
        status: Int,
    ) {
        try {
            if (contentLocation == null) {
                Log.w(TAG, "Can't send NotifyResp; contentLocation is null") // :1708-1711
                return
            }
            if (transactionId == null) {
                Log.w(TAG, "Can't send NotifyResp; transaction id is null") // :1712-1715
                return
            }
            val bytes = pduFacade.composeNotifyResp(transactionId, status) ?: return
            transport.send(subId, bytes, notifyLocation(contentLocation, subId))
        } catch (e: Exception) {
            Log.e(TAG, "sendNotifyResponseForMmsDownload: failed $e", e) // :1718-1720
        }
    }

    /** 下载失败(auto)的 DEFERRED NotifyResp(旧 ProcessDownloadedMmsAction :224-233)。 */
    open suspend fun sendDeferredNotifyResp(
        subId: Int,
        transactionId: String?,
        contentLocation: String?,
    ) {
        sendNotifyResponse(
            subId, transactionId?.toByteArray(), contentLocation,
            PduHeaders.STATUS_DEFERRED,
        )
    }

    /** M-Acknowledge.ind 发送(manual 下载确认;旧 MmsUtils.sendAcknowledgeForMmsDownload)。 */
    open suspend fun sendAcknowledge(subId: Int, transactionId: ByteArray?, contentLocation: String?) {
        try {
            if (contentLocation == null || transactionId == null) {
                Log.w(TAG, "Can't send AckInd; missing location or transaction id") // :1732-1738
                return
            }
            val bytes = pduFacade.composeAcknowledgeInd(
                transactionId, legacy.selfCanonicalNumber(subId), // MmsSender.java:115
            ) ?: return
            transport.send(subId, bytes, notifyLocation(contentLocation, subId))
        } catch (e: Exception) {
            Log.e(TAG, "sendAcknowledgeForMmsDownload: failed $e", e) // :1741-1743
        }
    }

    /** locationUrl = notifyWapMMSC ? contentLocation : null(MmsSender.java:98/:125)。 */
    private fun notifyLocation(contentLocation: String, subId: Int): String? =
        if (config.notifyWapMmsc(subId)) contentLocation else null

    // ------------------------------------------------------------------
    // 发送组装段(makePduBody 的预算缩放预处理,Z1 清单第 5 条)
    // ------------------------------------------------------------------

    /**
     * bugle parts → [MmsPart](旧 makePduBody :276-387 的装配段):文本槽直载字节;
     * 图片经 [LegacyMmsOperations.prepareImagePart] 按预算缩放(byteBudget/bytesPerImage,
     * :283-303);其余附件按 dataUri 流式(视频/音频的 SMIL dur 由门面构造时的
     * MmsMediaDurationSource 注入,DataModule 装配)。
     */
    private suspend fun assembleParts(row: QueueMessageRow, subId: Int): List<MmsPart> {
        val parts = dao.findMmsParts(row.id)
        // 预算(旧 :283-303):非图片附件总字节 + 图片数 → byteBudget → bytesPerImage。
        var totalLength = 0
        var countImage = 0
        for (part in parts) {
            val contentType = part.contentType ?: continue
            if (part.uri == null) continue
            if (isImage(contentType)) countImage++ else totalLength += attachmentSizeOf(part)
        }
        val minSize = countImage * MIN_IMAGE_BYTE_SIZE
        val byteBudget = config.maxMessageSize(subId) - totalLength - MMS_MAX_SIZE_SLOP
        val budgetFactor = if (minSize > 0) maxOf(1.0, byteBudget / minSize.toDouble()) else 1.0
        val bytesPerImage = (budgetFactor * MIN_IMAGE_BYTE_SIZE).toInt()
        val widthLimit = config.maxImageWidth(subId)
        val heightLimit = config.maxImageHeight(subId)

        val mmsParts = ArrayList<MmsPart>(parts.size)
        for (part in parts) {
            val text = part.text
            if (text != null) {
                // 文本槽(旧 addTextPart :419-437;PduFacade 内定 charset=UTF-8)。
                mmsParts.add(MmsPart(TEXT_PLAIN, data = text.toByteArray()))
                continue
            }
            val uri = part.uri?.let(Uri::parse) ?: continue
            val contentType = part.contentType ?: continue
            if (isImage(contentType)) {
                // 图片:预算缩放(旧 addPicturePart :439-499 的装配层对应物,Z1 清单 5)。
                val prepared = legacy.prepareImagePart(
                    subId, uri, contentType,
                    part.width ?: -1, part.height ?: -1,
                    widthLimit, heightLimit, bytesPerImage,
                )
                if (prepared != null) {
                    mmsParts.add(MmsPart(prepared.contentType, data = prepared.data))
                } else {
                    // 缩放失败(旧抛 OutOfMemoryError → createMmsSendReq catch → null
                    // 组包 → NO_RETRY);此处记日志并跳过该部件,行为面 = 消息仍尝试
                    // 发出但缺图(z2-report 登记差异)。
                    Log.e(TAG, "Can't resize image ${part.uri}")
                }
            } else {
                mmsParts.add(MmsPart(contentType, dataUri = uri))
            }
        }
        return mmsParts
    }

    /**
     * 附件字节数:旧 vcard 走 getDataLength(流 available,:584-605)、视频/其他走
     * getMediaFileSize(statSize,:667-687);此处 statSize 优先、流长兜底(两源并集,
     * z2-report 登记差异)。
     */
    private fun attachmentSizeOf(part: MmsPartRow): Int {
        val uri = part.uri?.let(Uri::parse) ?: return 0
        return try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { fd ->
                fd.parcelFileDescriptor.statSize.toInt()
            } ?: 0
        } catch (e: Exception) {
            try {
                context.contentResolver.openInputStream(uri)?.use { it.available() } ?: 0
            } catch (e2: Exception) {
                0
            }
        }
    }

    private fun isImage(contentType: String): Boolean =
        android.support.v7.mms.pdu.ContentType.isImageType(contentType)

    companion object {
        private const val TAG = "MmsEngineChannels"

        /** 旧 MmsUtils.MMS_REQUEST_SUCCEEDED(finalize 参数的日志/toast 语义)。 */
        const val REQUEST_SUCCEEDED = 0

        /** 旧 MmsUtils.MMS_MAX_SIZE_SLOP(MmsUtils.java:135)。 */
        const val MMS_MAX_SIZE_SLOP = 1024

        /** 旧 MmsUtils.MIN_IMAGE_BYTE_SIZE(MmsUtils.java:273)。 */
        const val MIN_IMAGE_BYTE_SIZE = 16 * 1024

        /** retrieve-status → 失败语义(旧 MmsUtils.java:1658-1668;NONE=OK 段在调用方)。 */
        fun retrieveStatusKind(retrieveStatus: Int): MmsErrorKind = when {
            retrieveStatus == PduHeaders.RETRIEVE_STATUS_OK -> MmsErrorKind.NONE
            retrieveStatus >= PduHeaders.RETRIEVE_STATUS_ERROR_TRANSIENT_FAILURE &&
                retrieveStatus < PduHeaders.RETRIEVE_STATUS_ERROR_PERMANENT_FAILURE ->
                MmsErrorKind.AUTO_RETRY
            else -> MmsErrorKind.NO_RETRY
        }

        /** MmsErrorKind → 发送结局(getErrorResultStatus 语义;超时归引擎路径)。 */
        fun sendOutcomeOf(result: MmsResult): SendOutcome = when (result.errorKind) {
            MmsErrorKind.NONE -> SendOutcome.SENT
            MmsErrorKind.AUTO_RETRY -> SendOutcome.FAILED_RETRY
            MmsErrorKind.MANUAL_RETRY, MmsErrorKind.NO_RETRY -> SendOutcome.FAILED_PERMANENT
        }

        private const val TEXT_PLAIN = "text/plain"
    }
}
