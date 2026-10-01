package dev.bipinnatus.messaging.core.data.mms

import android.provider.Telephony.Mms
import android.support.v7.mms.pdu.NotificationInd
import android.support.v7.mms.pdu.PduHeaders
import android.util.Log
import dev.bipinnatus.messaging.core.domain.EngineClock
import dev.bipinnatus.messaging.core.mmsprotocol.config.MmsConfigStore
import dev.bipinnatus.messaging.core.mmsprotocol.pdu.PduFacade
import kotlinx.coroutines.runBlocking

/** [ReceiveMmsUseCase.receive] 的结果(编排回传面;纯数据)。 */
sealed class ReceiveMmsOutcome {

    /** 通知已落库 + 占位行已建([row]);auto 时调用方扳机引擎下载车道。 */
    class Received(val row: MmsPlaceholderRow) : ReceiveMmsOutcome()

    /** PDU 解析失败/非 NotificationInd(旧 "Invalid PUSH data"/类型收窄失败)。 */
    object InvalidPdu : ReceiveMmsOutcome()

    /** wap push 去重命中(旧 "Received WAP Push is a dup";不落库不建行)。 */
    object Duplicate : ReceiveMmsOutcome()

    /** telephony 落库失败(PduPersisterBridge 缺失/持久化异常,旧 MmsException 分支)。 */
    object NotPersisted : ReceiveMmsOutcome()
}

/**
 * MMS 接收入库用例(phase-4 Z2 接收翻转;锚 = ReceiveMmsMessageAction.executeAction
 * 的编排段 + MmsUtils.processReceivedPdu 的 PDU 编排段)。**编排权在用例,事务语义在
 * legacy**(Y4 ReceiveSmsUseCase 同款分界):
 *
 * ```
 * legacy.selfNormalizedDestination(subId)        [getOrCreateSelf 副作用保留,:71]
 * legacy.onNewMessageInserted(now)               [SyncManager,:74-76,时序照旧]
 * PduFacade.parseNotificationInd(pushData,subId) [processReceivedPdu 解析段 :1893-1900]
 * transId→contentLocation 追加                    [transIdEnabled,:1915-1928]
 * 去重查询 → 命中即弃                             [getDupNotifications,:1849-1885]
 * persist(bridge)→ messageUri                    [:1931-1936]
 * legacy.insertMmsPlaceholderInTransaction        [占位行事务,:82-148 原样搬移]
 * !auto → DEFERRED NotifyResp                     [旧 doBackgroundWork :163-176]
 * ```
 *
 * auto 下载的触发不在用例内:占位行以 RETRYING_AUTO_DOWNLOAD(104)落行后,由调用方
 * (ReceiveMmsMessageAction)尾部的 scheduleProcessPendingMessagesAction → 引擎下载车道
 * 扳机(旧下载选取链的对应物)。**NotifyResp(RETRIEVED)/Ack 决策**(旧
 * insertDownloadedMessageAndSendResponse :1674-1686)在下载成功段
 * ([MmsEngineChannels.downloadMms]),本用例只负责接收侧的 DEFERRED 响应。
 *
 * 调用方为 legacy 工作线程(ActionService 线程),DEFERRED NotifyResp 的挂起传输在
 * 同步方法体内以 runBlocking 收口(Y4 同款过渡态,Phase 5 全协程化时消失)。
 */
class ReceiveMmsUseCase(
    private val pduFacade: PduFacade,
    private val channels: MmsEngineChannels,
    private val config: MmsConfigStore,
    private val mmsGateway: MmsTelephonyGateway,
    private val legacy: LegacyMmsOperations,
    private val clock: EngineClock,
) {

    fun receive(subId: Int, pushData: ByteArray): ReceiveMmsOutcome {
        // self 行保证 + 归一化号码(persist 的 subPhoneNumber;旧 :71,先于解析)。
        val subPhoneNumber = legacy.selfNormalizedDestination(subId)
        // sync 通告(旧 :73-76,时序照旧:先于 PDU 处理)。
        val now = clock.nowMillis()
        legacy.onNewMessageInserted(now)

        val notificationInd = pduFacade.parseNotificationInd(pushData, subId)
            ?: return ReceiveMmsOutcome.InvalidPdu
        // transId→contentLocation 追加(旧 :1915-1928;transIdEnabled 且 contentLocation
        // 以 '=' 结尾时拼事务 id)。
        if (config.transIdEnabled(subId)) {
            appendTransId(notificationInd)
        }
        // wap push 去重(旧 :1929-1945;查询恒不命中的资产 quirk 见 MmsTelephonyGateway)。
        val tid = notificationInd.transactionId?.let { String(it) }
        if (mmsGateway.queryDupNotificationCount(tid, now / 1000) > 0) {
            Log.w(TAG, "Received WAP Push is a dup") // :1941
            return ReceiveMmsOutcome.Duplicate
        }
        // 占位落库(旧 :1931-1936;bridge 缺失/失败 → NotPersisted,同旧 MmsException
        // 分支的 "Skipping processing of incoming PDU")。
        val messageUri = pduFacade.persistToTelephony(
            notificationInd, Mms.Inbox.CONTENT_URI, subId, subPhoneNumber,
        ) ?: return ReceiveMmsOutcome.NotPersisted
        // bugle 占位行事务(旧 :82-148 原样搬移;含 auto/manual 决策与 manual 侧的
        // 会话/通知/toast 收尾)。
        val row = legacy.insertMmsPlaceholderInTransaction(messageUri.toString(), subId)
            ?: return ReceiveMmsOutcome.NotPersisted
        if (!row.autoDownload) {
            // DEFERRED NotifyResp(旧 executeAction 尾的 requestBackgroundWork →
            // doBackgroundWork :163-176;此处同步发送,catch-and-ignore)。
            runBlocking {
                channels.sendNotifyResponse(
                    subId,
                    notificationInd.transactionId,
                    notificationInd.contentLocation?.let { String(it) },
                    PduHeaders.STATUS_DEFERRED,
                )
            }
        }
        return ReceiveMmsOutcome.Received(row)
    }

    /** transId→contentLocation 追加(旧 MmsUtils.java:1915-1928 逐语句)。 */
    private fun appendTransId(nInd: NotificationInd) {
        val contentLocationTemp = nInd.contentLocation ?: return
        if (contentLocationTemp.isEmpty()) return
        if (contentLocationTemp[contentLocationTemp.size - 1] == EQUALS_BYTE) {
            val transactionIdTemp = nInd.transactionId ?: return
            val contentLocationWithId =
                ByteArray(contentLocationTemp.size + transactionIdTemp.size)
            System.arraycopy(
                contentLocationTemp, 0, contentLocationWithId, 0, contentLocationTemp.size,
            )
            System.arraycopy(
                transactionIdTemp, 0, contentLocationWithId, contentLocationTemp.size,
                transactionIdTemp.size,
            )
            nInd.setContentLocation(contentLocationWithId)
        }
    }

    private companion object {
        const val TAG = "ReceiveMmsUseCase"

        /** ByteArray 索引取 Byte;'=' 的 Byte 形(旧码 char 比较的 Kotlin 对应物)。 */
        val EQUALS_BYTE: Byte = '='.code.toByte()
    }
}
