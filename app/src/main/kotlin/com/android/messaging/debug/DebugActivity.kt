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
package com.android.messaging.debug

import android.content.ContentValues
import android.provider.Telephony.Sms
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.android.messaging.datamodel.MessagingNotifierImpl
import com.android.messaging.ui.BugleActionBarActivity
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.analysis.SpamRulesEngine
import dev.bipinnatus.messaging.core.analysis.VerificationCodeExtractor
import dev.bipinnatus.messaging.core.data.dao.DebugDao
import dev.bipinnatus.messaging.core.data.dao.NotificationDao
import dev.bipinnatus.messaging.core.data.receive.ReceiveSmsUseCase
import dev.bipinnatus.messaging.core.data.subscription.ActiveSubscriptionsSource
import dev.bipinnatus.messaging.core.mmsprotocol.config.MmsConfigStore
import dev.bipinnatus.messaging.core.mmsprotocol.selector.TransportModeStore

/**
 * D1 调试系统(:app;入口 = 设置菜单,仅 debug 构建显示)。
 * 目标:真机上的**内部状态可见**(队列/通知面/数据库/环境)与**场景可控**
 * (不发真短信走完整接收链、强制消息状态触发重试/自愈)。
 *
 * 注入走 [ReceiveSmsUseCase.receive]——与 SmsDeliverReceiver 解析 PDU 后的调用
 * 完全同链(telephony 落库 + bugle 事务 + auto-switch + 通知),零旁路。
 */
class DebugActivity : BugleActionBarActivity() {

    /**
     * u9 分析预览引擎(:core:analysis public 面;无状态,与 AnalysisModule 装配同源)。
     * **T6 落地提醒**:模型适配器换 AnalysisModule 装配时,预览面继续读规则引擎即
     * 与生产判定分叉——届时预览应改走新装配(或双引擎并陈),已登记 u9 票面。
     * u13:预览另并陈生产模型分(经 EntryPoint 取图内 AdaptiveSpamModel 单例,与
     * SmsContentAnalyzerImpl 的 modelScore 同源;规则引擎仍直探拿 hits)。
     */
    private val spamRules = SpamRulesEngine()

    private val codeExtractor = VerificationCodeExtractor()

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val entryPoint = EntryPointAccessors.fromApplication(
            applicationContext, DebugEntryPoint::class.java)
        setContent {
            dev.bipinnatus.messaging.core.designsystem.BugleTheme {
                DebugScreen(
                    debugDao = entryPoint.debugDao(),
                    notificationDao = entryPoint.notificationDao(),
                    receiveSms = { sender, body, subId ->
                        // 键集 = 旧 parseReceivedSmsMessage 产物中 receive() 消费的最小面
                        // (sub_id/address/body/date;ReceiveSmsUseCase.kt:73-88)。
                        val values = ContentValues().apply {
                            put(Sms.ADDRESS, sender)
                            put(Sms.BODY, body)
                            put(Sms.SUBSCRIPTION_ID, subId)
                            put(Sms.DATE, System.currentTimeMillis())
                            // 旧接收链预填面(SmsReceiver 填 DATE/READ/SEEN/SUB_ID);
                            // 新到消息 = 未读未见。
                            put(Sms.Inbox.READ, 0)
                            put(Sms.Inbox.SEEN, 0)
                        }
                        entryPoint.receiveSmsUseCase().receive(values)
                    },
                    transportMode = {
                        entryPoint.transportModeStore().mode().name
                    },
                    // u9 补充交付:分析预览(调试器特权——直探 :core:analysis 两个引擎,
                    // 拿 SpamEvaluation.hits 与验证码;域契约 MessageAnalysis 不带 hits,
                    // 此处不走 SmsContentAnalyzer 契约)。引擎无状态,onCreate 构造。
                    analyzePreview = { body ->
                        val evaluation = spamRules.evaluate(body)
                        val code = codeExtractor.extract(body)
                        // u13:生产模型分并陈(图内单例;未达门槛/未训 = null 显示 -)。
                        val model = entryPoint.adaptiveSpamModel()
                        val modelScore = model.score(body)
                        val status = model.modelStatus()
                        buildString {
                            appendLine(
                                "verdict=${if (evaluation.isSpam) "SPAM" else "CLEAN"} " +
                                    "points=${evaluation.points} " +
                                    "score=${evaluation.normalizedScore}",
                            )
                            appendLine("code=${code ?: "-"}")
                            appendLine(
                                "hits=${evaluation.hits.joinToString(" / ").ifEmpty { "(无)" }}",
                            )
                            appendLine(
                                "model=${modelScore ?: "-"} " +
                                    "(trained=${status.trainedCount} " +
                                    "bias=${status.bias} " +
                                    "nz=${status.nonZeroWeights} " +
                                    "pretrain=${status.fromPretrain})",
                            )
                        }
                    },
                    envInfo = {
                        val mmsConfig = entryPoint.mmsConfigStore()
                        val subs = entryPoint.activeSubscriptions().activeSubIds()
                        buildString {
                            appendLine("活动订阅: ${subs.sorted().joinToString(", ")}")
                            appendLine("彩信传输模式: ${entryPoint.transportModeStore().mode()}")
                            appendLine("recipientLimit(-1): ${mmsConfig.recipientLimit(-1)}")
                            appendLine("maxMessageSize(-1): ${mmsConfig.maxMessageSize(-1)}")
                            appendLine("列表停在最新: ${listScrolledToNewest()}")
                            appendLine("聚焦抑制: 由 ConversationFocusState 判断(会话页打开中)")
                        }
                    },
                    syncStatus = {
                        // S6/D1:Sync 引擎状态(单飞/首启标志经 SyncAccess 取图内 SyncService)
                        // + DataStore 水位。挂起读,由屏幕的 withContext(Dispatchers.IO) 驱动
                        // (主线程零 DataStore 同步读;SyncAccess.hasFirstSyncCompleted 的
                        // runBlocking 路径不经此——直接走服务的挂起面)。
                        val service = dev.bipinnatus.messaging.core.data.di.SyncAccess
                            .syncService(applicationContext)
                        val store = entryPoint.messagingDataStore()
                        buildString {
                            appendLine("同步中: ${service.isSyncing()}")
                            appendLine("首启同步完成: ${service.hasFirstSyncCompleted()}")
                            appendLine("last_sync: ${formatWatermark(store.getLastSyncTimestamp())}")
                            appendLine(
                                "last_full_sync: ${formatWatermark(store.getLastFullSyncTimestamp())}",
                            )
                        }
                    },
                    runUpdateErrors = {
                        entryPoint.messagingNotifier().updateErrors(silent = true)
                    },
                    activeNotifications = {
                        val nm = getSystemService(NOTIFICATION_SERVICE)
                            as android.app.NotificationManager
                        nm.activeNotifications.joinToString("\n") {
                            "${it.tag ?: "-"} : ${it.id}"
                        }
                    },
                    onBack = { finish() },
                )
            }
        }
    }

    private fun listScrolledToNewest(): String =
        // S13③:DataModel 的 try/catch 降级退役——焦点态恒可读
        // (ConversationFocusState 纯内存 object,无 Factory 就绪前提)。
        dev.bipinnatus.messaging.core.data.ConversationFocusState
            .isConversationListScrolledToNewestConversation().toString()

    /** 水位显示:哨兵 -1 = 从未同步(SyncManager/LAST_SYNC_TIME_DEFAULT 语义),否则本地时间。 */
    private fun formatWatermark(millis: Long): String =
        if (millis <= 0) {
            "$millis(从未同步)"
        } else {
            "$millis(" + java.time.Instant.ofEpochMilli(millis)
                .atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")) + ")"
        }

    /** 供屏幕读取的 EntryPoint(DAO/用例/配置;Room 类型不出 :core:data)。 */
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface DebugEntryPoint {
        fun debugDao(): DebugDao
        fun notificationDao(): NotificationDao
        fun receiveSmsUseCase(): ReceiveSmsUseCase
        fun mmsConfigStore(): MmsConfigStore
        fun activeSubscriptions(): ActiveSubscriptionsSource
        fun transportModeStore(): TransportModeStore
        fun messagingNotifier(): dev.bipinnatus.messaging.core.domain.MessagingNotifier

        /** S6/D1:Sync 状态卡的水位读取(DataStore 单例;DataModule @Provides 同源)。 */
        fun messagingDataStore(): dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore

        /** u13:D1 模型状态/模型分并陈(图内 AdaptiveSpamModel 单例,AnalysisModule 同源)。 */
        fun adaptiveSpamModel(): dev.bipinnatus.messaging.core.analysis.AdaptiveSpamModel
    }

    companion object {
        @JvmStatic
        fun intent(context: android.content.Context) =
            android.content.Intent(context, DebugActivity::class.java)
    }
}
