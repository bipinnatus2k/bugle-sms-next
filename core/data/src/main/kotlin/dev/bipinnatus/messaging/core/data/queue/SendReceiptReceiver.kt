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
package dev.bipinnatus.messaging.core.data.queue

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.bipinnatus.messaging.core.data.debug.RingLog
import dagger.hilt.EntryPoint
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** 平台 format extra 键(旧 SendStatusReceiver.java:87 的字面量;transport 同值)。 */
private const val EXTRA_FORMAT: String = "format"

/**
 * 发送回执的 manifest 声明接收器(S11/T11.1):**进程死亡后系统拉活进程投递回执**——
 * 修复旧实现"运行期注册 receiver 随进程消失,armed sentIntent 回执永久丢失"的缺陷
 * (飞行模式 + 划卡场景:RADIO_OFF 回执丢失 → 行卡 SENDING 假"在途";实发成功回执
 * 丢失 → 引擎重发致重复)。
 *
 * 与进程内 transport 的 [SentStatusReceiver] 并行工作,写同一台账
 * ([SendReceiptProcessor],INSERT OR IGNORE + 状态守卫 = 双路幂等):进程活着时两路
 * 都收到,结算只发生一次(引擎快路径或本接收器,看谁先收齐);进程死亡时本接收器
 * 独立收齐并结算(legacy SendStatusReceiver 的 manifest 形态对应物,AndroidManifest
 * .xml:377 删除注记的语义回归)。
 *
 * ordered broadcast 的 resultCode 经 [getResultCode] 取(系统
 * `PendingIntent.send(context, resultCode, intent)` 回填,同旧码);goAsync + runBlocking:
 * 结算是小事务(Room + telephony 回写),广播 10s 预算内,同步完成 = 拒绝"投递后进程
 * 再死"的窗口。
 */
@AndroidEntryPoint
class SendReceiptReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        RingLog.attach(context)
        val entry = EntryPointAccessors.fromApplication(
            context.applicationContext,
            ReceiptEntryPoint::class.java,
        )
        val uri = intent.dataString
        val partId = intent.getIntExtra(PlatformSmsTransport.EXTRA_PART_ID, -1)
        val subId = intent.getIntExtra(PlatformSmsTransport.EXTRA_SUB_ID, -1)
        val pending = goAsync()
        try {
            runBlocking(Dispatchers.IO) {
                when (intent.action) {
                    PlatformSmsTransport.ACTION_SENT ->
                        if (uri != null && partId >= 0) {
                            entry.sendReceiptProcessor().onSentReceipt(uri, partId, resultCode)
                        }

                    PlatformSmsTransport.ACTION_DELIVERED ->
                        // 送达报告与 sent 闸相互独立(SmsSender 同型):走同一
                        // DeliveryReportProcessor(与运行期 sink 同一实现,幂等读回校验)。
                        if (uri != null) {
                            entry.deliveryReportProcessor().process(
                                uri,
                                resultCode,
                                subId,
                                intent.getStringExtra(EXTRA_FORMAT),
                            )
                        }
                }
            }
        } finally {
            pending.finish()
        }
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ReceiptEntryPoint {
        fun sendReceiptProcessor(): SendReceiptProcessor

        fun deliveryReportProcessor(): DeliveryReportProcessor
    }
}
