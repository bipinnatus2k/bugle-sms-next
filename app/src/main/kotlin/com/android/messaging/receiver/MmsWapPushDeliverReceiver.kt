/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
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
package com.android.messaging.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.support.v7.mms.pdu.ContentType
import com.android.messaging.datamodel.ReceiveOpsDirect
import com.android.messaging.util.PhoneUtils

/**
 * Class that handles MMS WAP push intent from telephony on KLP+ Devices.
 *
 * S7b L3a:Java -> Kotlin 逐行搬移(mmsReceived 包内可见、零外部调用方,收拢为私有)。
 */
class MmsWapPushDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION == intent.action &&
            ContentType.MMS_MESSAGE == intent.type
        ) {
            // Always convert negative subIds into -1
            val subId = PhoneUtils.getDefault().getEffectiveIncomingSubIdFromSystem(
                intent, EXTRA_SUBSCRIPTION
            )
            // 旧行为:平台类型 byte[] 直传 Kotlin 非空参数(入口非空检查);!! 同型。
            val data = intent.getByteArrayExtra(EXTRA_DATA)!!
            mmsReceived(context, subId, data)
        }
    }

    // S13③:context 自 onReceive 直传(旧 Factory 上下文的同对象)。
    private fun mmsReceived(context: Context, subId: Int, data: ByteArray) {
        if (!PhoneUtils.getDefault().isSmsEnabled()) {
            return
        }

        // S7b L2.3d:ReceiveMmsMessageAction 删除,直连入口(体=ReceiveMmsUseCase + 引擎扳机,
        // auto-download 占位行由下载车道及时拉取)。
        ReceiveOpsDirect.receiveMmsAsync(context, subId, data)
    }

    companion object {
        const val EXTRA_SUBSCRIPTION = "subscription"
        const val EXTRA_DATA = "data"
    }
}
