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
package com.android.messaging.datamodel

import android.content.ContentValues
import android.content.Context
import com.android.messaging.util.PhoneUtils
import dev.bipinnatus.messaging.core.data.di.QueueEngineAccess
import dev.bipinnatus.messaging.core.data.di.ReceiveMmsAccess
import dev.bipinnatus.messaging.core.data.di.ReceiveSmsAccess
import java.util.concurrent.Executors

/**
 * S7b L2.3d:`ReceiveSmsMessageAction` / `ReceiveMmsMessageAction` 删除后的接收直连入口
 * (两个 Action 壳的体 = ReceiveUseCase 调用 + 旧 schedule 队列扳机,分别收编于此)。
 *
 * 消费方:SmsReceiver.deliverSmsMessages(非 CLASS_0 分支)、ClassZeroActivity.saveMessage
 * (CLASS_0 保存)、MmsWapPushDeliverReceiver.mmsReceived。
 *
 * 线程纪律:BroadcastReceiver 主线程 → 后台单发执行器承载(旧 ActionService 工作线程同型)。
 * 队列扳机等价登记:旧 schedule(插入成功后 queueActions→engine.enqueue)翻转为
 * [QueueEngineAccess.pokeSendAndDownload];**默认短信应用门与旧 queueActions 同位**——
 * 非默认时旧逻辑只挂退避闹钟/register(死基建,非默认应用本就不可发/不可下载),不触引擎;
 * 成为默认应用时由启动排水(healOnStartup + pokePendingSubIds)兜底扳机。
 * 特征测试环境(无 SMS 角色、无 Hilt 图)门为 false,不触达引擎——与旧行为等价。
 *
 * S13③:Factory 上下文 ×2 随 Factory 四件消亡——两方法加 context 形参
 * (三个调用方的 onReceive/onCreate 均持 context;executor 内不再经 Factory 取上下文)。
 */
object ReceiveOpsDirect {

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "receive-ops-direct")
    }

    /** 旧 ReceiveSmsMessageAction.executeAction 的直连形态(SMS;SmsReceiver/ClassZeroActivity)。 */
    @JvmStatic
    fun receiveSmsAsync(context: Context, messageValues: ContentValues) {
        executor.execute {
            val result = ReceiveSmsAccess.receiveSms(context, messageValues)
            if (result.inserted && PhoneUtils.getDefault().isDefaultSmsApp()) {
                QueueEngineAccess.pokeSendAndDownload(context, result.subId)
            }
        }
    }

    /**
     * 旧 ReceiveMmsMessageAction.executeAction 的直连形态(MMS 推送;MmsWapPushDeliverReceiver)。
     * auto-download 占位行(RETRYING_AUTO_DOWNLOAD)由 pokeDownload 触发引擎下载车道及时拉取
     * (旧 schedule→findNextMessageToDownload→enqueueDownload 的等价)。
     */
    @JvmStatic
    fun receiveMmsAsync(context: Context, subId: Int, pushData: ByteArray) {
        executor.execute {
            ReceiveMmsAccess.receiveMms(context, subId, pushData)
            if (PhoneUtils.getDefault().isDefaultSmsApp()) {
                QueueEngineAccess.pokeSendAndDownload(context, subId)
            }
        }
    }
}
