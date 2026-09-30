package dev.bipinnatus.messaging.core.mmsprotocol.transport

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Bundle
import android.telephony.SmsManager
import android.util.Log
import androidx.core.content.ContextCompat
import dev.bipinnatus.messaging.core.domain.MmsErrorKind
import dev.bipinnatus.messaging.core.domain.MmsResult
import dev.bipinnatus.messaging.core.domain.MmsTransport
import kotlinx.coroutines.CompletableDeferred

/**
 * [MmsTransport] 的平台实现(Z1 票面 ②,ADR-0003 平台主轨):SmsManager
 * .sendMultimediaMessage / downloadMultimediaMessage + PendingIntent 回执挂起恢复。
 * 协程化移植旧 MmsSender.sendMms/downloadMms + SendStatusReceiver(MMS_SENT/
 * MMS_DOWNLOADED)闭环 —— 与 Y3 PlatformSmsTransport(SMS)同型。
 *
 * ## 语义锚点(逐条对照旧码)
 *  - **发送**:`smsManager.sendMultimediaMessage(context, contentUri, locationUrl,
 *    configOverrides, sentIntent)`(旧 android.support.v7.mms.MmsManager.sendMultimediaMessage,
 *    MmsManager.java:99-105 ← MmsSender.sendMms,MmsSender.java:164-165)。
 *  - **下载**:`downloadMultimediaMessage(context, locationUrl, contentUri,
 *    configOverrides, downloadedIntent)`(MmsManager.java:117-123 ← MmsSender.downloadMms,
 *    MmsSender.java:260-261)。
 *  - **subId 归一**:DEFAULT(-1)→ 平台默认订阅 id;仍为负 → -1(旧
 *    Utils.getEffectiveSubscriptionId,v7 Utils.java:51-59;实例一律
 *    getSmsManagerForSubscriptionId,v7 Utils.java:41-43)。
 *  - **PDU 文件通道**:RawMmsPduStore 的 content uri(MmsFileProvider 同构,
 *    见 RawMmsProvider KDoc);发送前写入请求 PDU(writePduToTempFile,MmsSender.java:168-213):
 *    空 PDU → NO_RETRY(:178-181);超 maxMessageSize → NO_RETRY(旧码带
 *    RAW_TELEPHONY_STATUS_MESSAGE_TOO_BIG,:182-186;错误码细分由消费方经 errorKind 处置)。
 *  - **PendingIntent 可变性**:send 用 FLAG_UPDATE_CURRENT | FLAG_MUTABLE(MmsSender.java:157-161,
 *    平台需向 intent 填 EXTRA_MMS_HTTP_STATUS);download 用 FLAG_UPDATE_CURRENT |
 *    FLAG_IMMUTABLE(MmsSender.java:254-258)—— 与旧码逐位一致。
 *  - **响应读取**:回执 OK 后从同一 uri 读回响应 PDU(平台把 M-Send.conf /
 *    M-Retrieve.conf 写回该 uri;旧 ProcessSentMessageAction.java:93-95 /
 *    ProcessDownloadedMmsAction.java:101-118 的读回路径)。
 *  - **错误归并**:平台回执 resultCode + EXTRA_MMS_HTTP_STATUS → 旧 getErrorResultStatus
 *    映射表(MmsSender.java:284-304):UNABLE_CONNECT_MMS/IO_ERROR → AUTO_RETRY;
 *    INVALID_APN/CONFIGURATION_ERROR/NO_DATA_NETWORK/UNSPECIFIED → MANUAL_RETRY;
 *    HTTP_FAILURE → 404 ? NO_RETRY : AUTO_RETRY;其余 → MANUAL_RETRY。
 *  - **挂起等待**:运行期注册的 per-send 接收器挂起恢复(平台以 PendingIntent.send
 *    回填 resultCode;Y3 PlatformSmsTransport 的回执模式,ADR-0002 决定 3 的硬超时归
 *    引擎,本类不计时)。
 *  - **configOverrides**:旧 MmsManager.getConfigOverrides/computeOverridesLocked
 *    (MmsManager.java:133-179)的接缝化 —— 经 [configOverrides] 注入(生产装配
 *    暂传空 Bundle = 平台默认,Z2 接 MmsConfigStore/UA 的 override 计算,登记 z1-report)。
 *
 * 线程模型:挂起等待不占线程;每请求一次接收器注册/反注册(try/finally),无静态状态。
 */
class PlatformMmsTransport(
    context: Context,
    private val pduStore: RawMmsPduStore,
    /** per-subId 平台覆盖(见类 KDoc;默认空 = 平台默认配置)。 */
    private val configOverrides: (subId: Int) -> Bundle = { Bundle.EMPTY },
    /** per-subId 最大消息字节数(writePduToTempFile 的 TOO_BIG 卫兵;生产装配接 MmsConfigStore)。 */
    private val maxMessageSize: (subId: Int) -> Int = { Int.MAX_VALUE },
) : MmsTransport {

    private val appContext: Context = context.applicationContext

    override suspend fun send(subId: Int, pdu: ByteArray, locationUrl: String?): MmsResult {
        // 空 PDU(MmsSender.java:177-181 的 compose-null → NO_RETRY 同语义)。
        if (pdu.isEmpty()) {
            Log.e(TAG, "Failed to compose PDU (empty request)")
            return MmsResult(MmsErrorKind.NO_RETRY)
        }
        // 超限(MmsSender.java:182-186 → NO_RETRY/TOO_BIG)。
        if (pdu.size > maxMessageSize(subId)) {
            Log.e(TAG, "Composed PDU exceeds max message size " + maxMessageSize(subId))
            return MmsResult(MmsErrorKind.NO_RETRY)
        }
        val pduUri = pduStore.newPduUri()
        if (!pduStore.writePdu(pduUri, pdu)) {
            // IOException 分支(MmsSender.java:188-194 → AUTO_RETRY "Cannot create raw mms file")。
            pduStore.deletePdu(pduUri)
            return MmsResult(MmsErrorKind.AUTO_RETRY)
        }
        val sentIntent = PendingIntent.getBroadcast(
            appContext,
            0 /*request code*/,
            Intent(ACTION_MMS_SENT)
                .setPackage(appContext.packageName)
                .putExtra(EXTRA_PDU_URI, pduUri.toString()),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE, // MmsSender.java:157-161
        )
        val receipt = registerAndAwait(ACTION_MMS_SENT) {
            effectiveSmsManager(subId).sendMultimediaMessage(
                appContext, pduUri, locationUrl, configOverrides(subId), sentIntent,
            ) // MmsManager.java:99-105
        }
        return finishReceipt(receipt, pduUri)
    }

    override suspend fun download(subId: Int, contentLocation: String): MmsResult {
        // 空地址(MmsUtils.downloadMmsMessage 首卫兵,MmsUtils.java:1606-1610 → NO_RETRY)。
        if (contentLocation.isEmpty()) {
            Log.e(TAG, "Download from empty content location URL")
            return MmsResult(MmsErrorKind.NO_RETRY)
        }
        val pduUri = pduStore.newPduUri()
        val downloadedIntent = PendingIntent.getBroadcast(
            appContext,
            0 /*request code*/,
            Intent(ACTION_MMS_DOWNLOADED)
                .setPackage(appContext.packageName)
                .putExtra(EXTRA_PDU_URI, pduUri.toString()),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE, // MmsSender.java:254-258
        )
        val receipt = registerAndAwait(ACTION_MMS_DOWNLOADED) {
            effectiveSmsManager(subId).downloadMultimediaMessage(
                appContext, contentLocation, pduUri, configOverrides(subId), downloadedIntent,
            ) // MmsManager.java:117-123
        }
        return finishReceipt(receipt, pduUri)
    }

    private class Receipt(val resultCode: Int, val extras: Bundle?)

    /**
     * 注册回执接收器 → 派发平台调用 → 挂起等回执。派发异常按旧 catch-all 语义归
     * MANUAL_RETRY(MmsUtils.sendMmsMessage 的 IllegalArgumentException/MmsException
     * 捕获回退,MmsUtils.java:1791-1801 的默认状态;此处保守取平台 UNSPECIFIED 的
     * MANUAL_RETRY 档)。finally 反注册 + uri 清理由调用方 finishReceipt 承担。
     */
    private suspend fun registerAndAwait(action: String, dispatch: () -> Unit): Receipt {
        val deferred = CompletableDeferred<Receipt>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (action != intent.action) {
                    return
                }
                deferred.complete(Receipt(getResultCode(), intent.extras))
            }
        }
        val filter = IntentFilter(action)
        // 平台 PendingIntent.send 的填充者(对齐 Y3 RECEIVER_EXPORTED 的选择)。
        ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        try {
            try {
                dispatch()
            } catch (e: Exception) {
                Log.e(TAG, "platform mms dispatch threw", e)
                return Receipt(SmsManager.MMS_ERROR_UNSPECIFIED, null)
            }
            return deferred.await()
        } finally {
            try {
                appContext.unregisterReceiver(receiver)
            } catch (e: IllegalArgumentException) {
                // 已被并发反注册 — 无害。
            }
        }
    }

    /** 回执归并:OK → 读回响应 PDU;失败 → getErrorResultStatus 映射表。 */
    private fun finishReceipt(receipt: Receipt, pduUri: Uri): MmsResult {
        return try {
            if (receipt.resultCode == Activity.RESULT_OK) {
                val bytes = pduStore.readPdu(pduUri)
                if (bytes == null) {
                    // 平台声称 OK 但读回失败 → 旧 transferResponse 失败路径
                    // (MmsRequest.returnResult 的 MMS_ERROR_IO_ERROR,:255-258)→ AUTO_RETRY。
                    MmsResult(MmsErrorKind.AUTO_RETRY)
                } else {
                    MmsResult(MmsErrorKind.NONE, pduBytes = bytes)
                }
            } else {
                val httpStatus = receipt.extras?.getInt(SmsManager.EXTRA_MMS_HTTP_STATUS, 0) ?: 0
                MmsResult(errorKindOf(receipt.resultCode, httpStatus), httpStatus = httpStatus)
            }
        } finally {
            pduStore.deletePdu(pduUri)
        }
    }

    /**
     * 平台 resultCode/httpStatus → [MmsErrorKind]。映射表照抄
     * MmsSender.getErrorResultStatus(MmsSender.java:284-304;前置断言 resultCode !=
     * RESULT_OK 的调用纪律由 finishReceipt 保证)。
     * 可见性 internal 供单测直验映射表。
     */
    internal fun errorKindOf(resultCode: Int, httpStatusCode: Int): MmsErrorKind = when (resultCode) {
        SmsManager.MMS_ERROR_UNABLE_CONNECT_MMS,
        SmsManager.MMS_ERROR_IO_ERROR,
        -> MmsErrorKind.AUTO_RETRY
        SmsManager.MMS_ERROR_INVALID_APN,
        SmsManager.MMS_ERROR_CONFIGURATION_ERROR,
        SmsManager.MMS_ERROR_NO_DATA_NETWORK,
        SmsManager.MMS_ERROR_UNSPECIFIED,
        -> MmsErrorKind.MANUAL_RETRY
        SmsManager.MMS_ERROR_HTTP_FAILURE ->
            if (httpStatusCode == 404) MmsErrorKind.NO_RETRY else MmsErrorKind.AUTO_RETRY
        else -> MmsErrorKind.MANUAL_RETRY
    }

    private fun effectiveSmsManager(subId: Int): SmsManager {
        // Utils.getEffectiveSubscriptionId(v7 Utils.java:51-59)+ getSmsManager(:41-43)。
        var effective = subId
        if (effective == DEFAULT_SUB_ID) {
            effective = SmsManager.getDefaultSmsSubscriptionId()
        }
        if (effective < 0) {
            effective = DEFAULT_SUB_ID
        }
        return SmsManager.getSmsManagerForSubscriptionId(effective)
    }

    companion object {
        private const val TAG: String = "PlatformMmsTransport"

        /** 旧 MmsManager.DEFAULT_SUB_ID(MmsManager.java:34)。 */
        const val DEFAULT_SUB_ID: Int = -1

        /** 引擎路径自有的回执 action(不与 legacy SendStatusReceiver.MMS_* 混用)。 */
        const val ACTION_MMS_SENT: String =
            "dev.bipinnatus.messaging.core.mmsprotocol.transport.PlatformMmsTransport.SENT"
        const val ACTION_MMS_DOWNLOADED: String =
            "dev.bipinnatus.messaging.core.mmsprotocol.transport.PlatformMmsTransport.DOWNLOADED"

        /** 回执携带的 PDU 临时 uri(读回响应 + 清理锚点)。 */
        const val EXTRA_PDU_URI: String = "pduUri"
    }
}
