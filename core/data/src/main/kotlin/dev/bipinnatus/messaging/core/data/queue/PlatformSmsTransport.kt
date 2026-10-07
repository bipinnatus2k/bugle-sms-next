package dev.bipinnatus.messaging.core.data.queue

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.telephony.PhoneNumberUtils
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.util.Log
import androidx.core.content.ContextCompat
import dev.bipinnatus.messaging.core.data.debug.RingLog
import dev.bipinnatus.messaging.core.domain.SendOutcome
import dev.bipinnatus.messaging.core.domain.SmsSendRequest
import dev.bipinnatus.messaging.core.domain.SmsTransport
import kotlinx.coroutines.CompletableDeferred

/**
 * [SmsTransport] 的平台实现(phase-3 Y3):旧 `SmsSender.sendMessage` + `SendStatusReceiver`
 * 闭环的协程化移植——票面"挂 PendingIntent 回执(接收器挂起恢复)"。旧调用点
 * (SendMessageAction.doBackgroundWork SMS 分支 → MmsUtils.sendSmsMessage → SmsSender.sendMessage,
 * SmsSender.java:181-244)自本票起由引擎经本类发送;SmsSender 本体保留给 MMS/遗留路径直至删除票。
 *
 * ## 语义锚点(逐条对照旧码)
 *  - **目标地址**:`PhoneNumberUtils.stripSeparators(dest)`(SmsSender.java:204)。旧码的
 *    email/alias 网关改写(SmsSender.java:194-199,依赖 MmsConfig.getEmailGateway)未随迁:
    *    MmsConfig 属 :app 旧栈(Phase 4/删除票迁移),engine 路径的 email 收件人按普通号码
 *    处理(登记于 y3-report 差异表)。
 *  - **分段**:`smsManager.divideMessage(message)`(SmsSender.java:211,真机框架
 *    SmsMessage.fragmentText);分段失败/空正文/空地址 → [SendOutcome.FAILED_PERMANENT]
 *    (旧码抛 Exception → MmsUtils.sendSmsMessage 的 catch-all → MANUAL_RETRY,
 *    MmsUtils.java:2155-2157)。
 *  - **分派**:运营商开关 `sendMultipartSmsAsSeparateMessages`=true 时每 part 一次
 *    `sendTextMessage`,否则一次 `sendMultipartTextMessage`——**单 part 也走 multipart 调用**
 *    (SmsSender.sendInternal,SmsSender.java:278-290;W1b §3.6 锁定"短文本默认配置 → 一次
 *    sendMultipartTextMessage")。开关经构造参数 [separateMultipart] 注入,生产装配
 *    (DataModule)暂以旧码 fallback 默认 false 供给(MmsConfig 供给面归 Phase 4,登记)。
 *  - **PendingIntent**:每 part 一个 **immutable** sent PendingIntent(SmsSender.java:270-275),
 *    intent data = 消息的 telephony 行地址(request.smsMessageUri,回执闭环锚,W1b §6.6)+
 *    EXTRA_PART_ID / EXTRA_SUB_ID;deliveryIntents 仅当 request.deliveryReportRequired 为真
 *    时创建(开启时仅最后一 part 挂 DELIVERED PendingIntent,同型 SmsSender.java:253-269;
 *    false = 旧 delivery_reports_pref_default),回执经 [deliveryReportSink] 交
 *    DeliveryReportProcessor(S6/C6 收口)。
 *  - **等待回执**:运行期注册的 [SentStatusReceiver](ordered broadcast,系统以
 *    `PendingIntent.send(context, resultCode, intent)` 回填 resultCode,与旧
 *    SendStatusReceiver.onReceive 的 getResultCode 同源)逐 part 恢复挂起协程;回执键 =
 *    (data uri, partId)。挂起而非旧码的 `pendingResult.wait`(SmsSender.java:222-238):
 *    硬超时归引擎 `withTimeout`(ADR-0002 决定 3),本类不计时。DELIVERED 回执不参与
 *    sent 闸,收到即交 sink(deliveryIntent 与 sentIntent 相互独立,SmsSender 同型)。
 *  - **结果归并**:取各 part 的**最高失败等级**(旧 SendResult.setHighestFailureLevel,
 *    SmsSender.java:122-127)映射 [SendOutcome]——等级表照抄 getFailureLevel
 *    (SmsSender.java:105-119):RESULT_OK → NONE → [SendOutcome.SENT];
 *    RESULT_ERROR_NO_SERVICE → TEMPORARY → [SendOutcome.FAILED_RETRY];
 *    RADIO_OFF / GENERIC_FAILURE / 未知码 → PERMANENT → [SendOutcome.FAILED_PERMANENT]
 *    (MmsUtils.java:2139-2150 的 SUCCEEDED/AUTO_RETRY/MANUAL_RETRY 三值收编)。
 *
 * 线程模型:挂起等待不占线程;每 send 一次 receiver 注册/反注册(try/finally,无静态
 * 状态——旧 sPendingMessageMap 静态表退役)。
 */
class PlatformSmsTransport(
    private val context: Context,
    /** per-subId 运营商"分段独立发送"开关(见类 KDoc;Y3 装配默认 false)。 */
    private val separateMultipart: (Int) -> Boolean = { false },
    /**
     * DELIVERED 回执落点(S6/C6 收口,ADR-0002 后果节):请求开启送达报告时挂的
     * DELIVERED PendingIntent 收到回执后交此 sink(消费 = [DeliveryReportProcessor],
     * 生产装配在 DataModule 甩 IO 协程)。默认 no-op 保既有传输器/引擎测试零改;
     * **DELIVERED 回执不阻塞 sent 闸**——deliveryIntent 与 sentIntent 相互独立
     * (SmsSender 同型),收到即交 sink、立即返回。
     */
    private val deliveryReportSink: DeliveryReportSink = DeliveryReportSink { _, _, _, _ -> },
    /**
     * 回执武装登记(S11/T11.1):dispatch 前重置台账并登记 part 总数(持久化在
     * send_receipts/expectations,进程死亡后 manifest 接收器仍可按它收齐结算)。
     * 默认 no-op 保既有传输器测试零改;生产装配注入 SendReceiptProcessor。
     */
    private val registerExpectation: suspend (uri: String, partsTotal: Int) -> Unit = { _, _ -> },
) : SmsTransport {

    private val appContext: Context = context.applicationContext

    override suspend fun send(request: SmsSendRequest): SendOutcome {
        // 地址净化(SmsSender.java:202-208;email 网关改写未随迁,见类 KDoc)。
        val dest = PhoneNumberUtils.stripSeparators(request.recipient)
        if (dest.isEmpty()) {
            Log.e(TAG, "empty destination address for message " + request.messageId)
            return SendOutcome.FAILED_PERMANENT
        }
        if (request.text.isEmpty()) {
            Log.e(TAG, "empty text message for message " + request.messageId)
            return SendOutcome.FAILED_PERMANENT
        }

        val smsManager = smsManagerFor(request.subId)
        val parts = smsManager.divideMessage(request.text)
        if (parts == null || parts.isEmpty()) {
            Log.e(TAG, "divideMessage failed for message " + request.messageId)
            return SendOutcome.FAILED_PERMANENT
        }

        // 每 part 一个回执闸(SmsSender 的 SendResult per-part 计数对应物)。
        val partResults = parts.map { CompletableDeferred<Int>() }
        val messageUri = android.net.Uri.parse(request.smsMessageUri)
        val sentIntents = ArrayList<PendingIntent>(parts.size)
        parts.forEachIndexed { index, _ ->
            val partId = if (parts.size <= 1) 0 else index + 1 // SmsSender.java:257
            sentIntents.add(
                PendingIntent.getBroadcast(
                    appContext,
                    partId,
                    Intent(ACTION_SENT)
                        .setPackage(appContext.packageName)
                        .setData(messageUri)
                        .putExtra(EXTRA_PART_ID, partId)
                        .putExtra(EXTRA_SUB_ID, request.subId),
                    PendingIntent.FLAG_IMMUTABLE, // SmsSender.java:270-275
                ),
            )
        }

        // deliveryIntents:与旧 sendInternal(SmsSender.java:253-269)同型 —— 每 part 一个槽位;
        // 请求未开启送达报告(deliveryReportRequired=false = 旧 delivery_reports_pref_default)
        // 时恒 null;开启时仅最后一 part 挂 DELIVERED PendingIntent,回执经
        // [deliveryReportSink] 交引擎侧 DeliveryReportProcessor 收口(S6/C6;ADR-0002 已
        // 修正本处旧登记"回执消费归删除票")。
        val deliveryIntents = ArrayList<PendingIntent?>(parts.size)
        parts.forEachIndexed { index, _ ->
            if (request.deliveryReportRequired && index == parts.size - 1) {
                deliveryIntents.add(
                    PendingIntent.getBroadcast(
                        appContext,
                        if (parts.size <= 1) 0 else index + 1,
                        Intent(ACTION_DELIVERED)
                            .setPackage(appContext.packageName)
                            .setData(messageUri)
                            .putExtra(EXTRA_PART_ID, if (parts.size <= 1) 0 else index + 1)
                            .putExtra(EXTRA_SUB_ID, request.subId),
                        PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
            } else {
                deliveryIntents.add(null)
            }
        }

        // S11/T11.1:武装回执台账(必须在 send 分派前——回执可能先于本协程的下一步到达)。
        registerExpectation(request.smsMessageUri, parts.size)
        RingLog.log(
            "TRANSPORT",
            "arm msg=${request.messageId} uri=${request.smsMessageUri} parts=${parts.size}",
        )

        val receiver = SentStatusReceiver(partResults, deliveryReportSink)
        val filter = IntentFilter(ACTION_SENT)
        filter.addAction(ACTION_DELIVERED)
        ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        try {
            // 分派(SmsSender.sendInternal,SmsSender.java:277-290):异常按旧码 catch-all
            // 归永久失败(MmsUtils.java:2155-2157)。
            try {
                if (separateMultipart(request.subId)) {
                    parts.forEachIndexed { index, part ->
                        smsManager.sendTextMessage(
                            dest, request.serviceCenter, part, sentIntents[index],
                            deliveryIntents[index])
                    }
                } else {
                    smsManager.sendMultipartTextMessage(
                        dest, request.serviceCenter, parts, sentIntents, deliveryIntents)
                }
            } catch (e: Exception) {
                Log.e(TAG, "platform send threw for message " + request.messageId, e)
                return SendOutcome.FAILED_PERMANENT
            }

            // 挂起等全部 part 回执(旧 pendingResult.wait 的协程形态;硬超时在引擎)。
            val results = partResults.map { it.await() }
            RingLog.log(
                "TRANSPORT",
                "receipts msg=${request.messageId} uri=${request.smsMessageUri} codes=$results",
            )
            return outcomeOf(results)
        } finally {
            // 取消(引擎超时/引擎停止)同样反注册;deferred 由取消路径抛弃。
            try {
                appContext.unregisterReceiver(receiver)
            } catch (e: IllegalArgumentException) {
                // 已被并发反注册 — 无害。
            }
        }
    }

    /** 回执接收器:per-send 实例,按 partId 闸恢复挂起;resultCode 语义见类 KDoc。 */
    private class SentStatusReceiver(
        private val partResults: List<CompletableDeferred<Int>>,
        private val deliveryReportSink: DeliveryReportSink,
    ) : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (ACTION_DELIVERED == intent.action) {
                // S6/C6 收口:DELIVERED 回执交注入的 sink(引擎侧 DeliveryReportProcessor;
                // ADR-0002 已修正旧登记"记录即弃/归删除票")。不碰 sent 闸——deliveryIntent
                // 与 sentIntent 相互独立(SmsSender 同型),取数后立即返回。
                val uri = intent.data?.toString()
                if (uri != null) {
                    deliveryReportSink.onDeliveryReport(
                        messageUri = uri,
                        resultCode = getResultCode(), // 平台回填的 TP-Status 原始字节
                        subId = intent.getIntExtra(EXTRA_SUB_ID, NO_SUB_ID),
                        format = intent.getStringExtra(EXTRA_FORMAT),
                    )
                }
                return
            }
            val partId = intent.getIntExtra(EXTRA_PART_ID, NO_PART_ID)
            // partId 约定(SmsSender.java:257):单 part 为 0,多 part 自 1 计——deferred 表
            // 为 0 基,多 part 时按 partId-1 对位。
            val index = if (partResults.size <= 1) 0 else partId - 1
            val deferred = if (index in partResults.indices) partResults[index] else null
            if (deferred == null || !deferred.isActive) {
                Log.w(TAG, "ignoring sent result for part $partId (no pending gate)")
                return
            }
            deferred.complete(getResultCode())
        }
    }

    private fun smsManagerFor(subId: Int): SmsManager {
        // 旧 PhoneUtils.get(subId).getSmsManager()(PhoneUtils.java:212-214 = 恒经
        // getSmsManagerForSubscriptionId(mSubId))的归一化镜像(W1b §4.7;
        // PhoneUtils.getDefaultSmsSubscriptionId:系统负值一律归 DEFAULT_SELF_SUB_ID=-1):
        // DEFAULT_SELF_SUB_ID → 平台默认订阅 id;仍为负 → 一律 -1;实例一律由
        // getSmsManagerForSubscriptionId 取得(不回退 getDefault——ShadowSmsManager 的实例
        // 记录按 (context, subId) 缓存,取错实例即观察不到发送记录)。
        var effective = subId
        if (effective == SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            effective = SmsManager.getDefaultSmsSubscriptionId()
        }
        if (effective < 0) {
            effective = SubscriptionManager.INVALID_SUBSCRIPTION_ID
        }
        return SmsManager.getSmsManagerForSubscriptionId(effective)
    }

    companion object {
        private const val TAG: String = "PlatformSmsTransport"

        /** 引擎路径自有的 sent 回执 action(不与 legacy SendStatusReceiver.MESSAGE_SENT 混用)。 */
        const val ACTION_SENT: String =
            "dev.bipinnatus.messaging.core.data.queue.PlatformSmsTransport.SENT"

        /**
         * 送达报告 action(request.deliveryReportRequired 时最后一 part 挂对应
         * PendingIntent;回执经 [DeliveryReportSink] 消费,S6/C6 收口)。
         */
        const val ACTION_DELIVERED: String =
            "dev.bipinnatus.messaging.core.data.queue.PlatformSmsTransport.DELIVERED"

        /** 旧 SendStatusReceiver.EXTRA_PART_ID 的同义键(平台回执 part 定位,W1b §6.6)。 */
        const val EXTRA_PART_ID: String = "partId"
        const val EXTRA_SUB_ID: String = "subId"
        private const val NO_PART_ID: Int = -1

        /** 平台定义的协议 extra 键(无框架常量;旧 SendStatusReceiver.java:87 的字面量 "format")。 */
        internal const val EXTRA_FORMAT: String = "format"

        /** EXTRA_SUB_ID 缺省哨兵(ParticipantData.DEFAULT_SELF_SUB_ID = -1 的同值常量)。 */
        private const val NO_SUB_ID: Int = -1

        /**
         * 各 part resultCode → [SendOutcome](旧码映射的收编,行号见类 KDoc):取最高失败等级。
         * 可见性 internal 供单测直接验证映射表。
         */
        internal fun outcomeOf(partResultCodes: List<Int>): SendOutcome {
            var highest = FAILURE_LEVEL_NONE
            for (code in partResultCodes) {
                val level = when (code) {
                    Activity.RESULT_OK -> FAILURE_LEVEL_NONE // SmsSender.java:107-108
                    SmsManager.RESULT_ERROR_NO_SERVICE -> FAILURE_LEVEL_TEMPORARY // :109-110
                    // RADIO_OFF / GENERIC_FAILURE / 未知码(SmsSender.java:111-118)。
                    else -> FAILURE_LEVEL_PERMANENT
                }
                if (level > highest) highest = level
            }
            return when (highest) {
                FAILURE_LEVEL_NONE -> SendOutcome.SENT // MMS_REQUEST_SUCCEEDED
                FAILURE_LEVEL_TEMPORARY -> SendOutcome.FAILED_RETRY // MMS_REQUEST_AUTO_RETRY
                else -> SendOutcome.FAILED_PERMANENT // MMS_REQUEST_MANUAL_RETRY
            }
        }

        private const val FAILURE_LEVEL_NONE = 0 // SmsSender.SendResult.FAILURE_LEVEL_NONE
        private const val FAILURE_LEVEL_TEMPORARY = 1 // FAILURE_LEVEL_TEMPORARY
        private const val FAILURE_LEVEL_PERMANENT = 2 // FAILURE_LEVEL_PERMANENT
    }
}
