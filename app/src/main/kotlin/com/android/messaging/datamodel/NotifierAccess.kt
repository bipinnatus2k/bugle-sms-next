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
 * S4 通知收口引导:把 Hilt 图里的 [dev.bipinnatus.messaging.core.domain.MessagingNotifier]
 * 注册进 legacy `BugleNotifications` 的静态转发钩子——此后 legacy/现代所有
 * `update(...)` 调用(SMS/MMS 接收、引擎失败、MarkAsRead/NoConfirmation/Boot 等)
 * 都由现代实现出通知,防双通知。QueueEngineAccess 同款 EntryPoint 接缝纪律。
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
        BugleNotifications.setModernNotifier(notifier)
    }
}
