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

import android.content.Context
import dagger.hilt.EntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * S4 通知收口引导。S13③:legacy `BugleNotifications` 转发壳终结(setModernNotifier/
 * sModernNotifier 随壳消亡),本引导只剩**启动未读重建腿**——S11/T11.5:启动按未读重建
 * (用户规格"app 首次启动就应显示未读通知")——进程死亡期间收到的消息/未处理通知在下次
 * 进程创建时恢复(静默,避免每次进程冷启动响铃;通知已在栏的重复 notify 同 id = 原位更新
 * 不重复弹)。**显式保留,误删 = 进程冷启动不恢复未读通知(用户规格回退)**。
 * 引导线程 runBlocking:rebuild 是小 DAO 读 + 通知重发,启动屏障内可承受。
 */
object NotifierAccess {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface NotifierEntryPoint {
        fun messagingNotifier(): dev.bipinnatus.messaging.core.domain.MessagingNotifier
    }

    /** BugleApplication 引导线程调用一次。 */
    @JvmStatic
    fun wireModernNotifierAtStartup(context: Context) {
        val notifier = EntryPointAccessors.fromApplication(
            context.applicationContext, NotifierEntryPoint::class.java,
        ).messagingNotifier()
        kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { notifier.updateMessages(silent = true) }
            }
        }
    }
}
