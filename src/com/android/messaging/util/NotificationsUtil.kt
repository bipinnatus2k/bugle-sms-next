/*
 * Copyright (C) 2019-2025 The LineageOS Project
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

package com.android.messaging.util

import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * S7b L3.4: Java -> Kotlin 忠实搬移(通道存在性早退/组归属分支原样)。
 */
object NotificationsUtil {
    const val DEFAULT_CHANNEL_ID = "messaging_channel"
    const val CONVERSATION_GROUP_NAME = "conversation_group"

    @JvmStatic
    fun createNotificationChannel(
        context: Context, id: String,
        titleResId: Int, priority: Int, groupId: String?
    ) {
        val title = context.getString(titleResId)
        createNotificationChannel(context, id, title, priority, groupId)
    }

    @JvmStatic
    fun createNotificationChannel(
        context: Context, id: String,
        title: String, priority: Int, groupId: String?
    ) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val existing = manager.getNotificationChannel(id)
        if (existing != null) {
            return
        }

        val newChannel = NotificationChannel(id, title, priority)
        newChannel.enableLights(true)
        if (groupId != null) {
            newChannel.group = groupId
        }
        manager.createNotificationChannel(newChannel)
    }

    @JvmStatic
    fun deleteNotificationChannel(context: Context, id: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.deleteNotificationChannel(id)
    }

    @RequiresApi(Build.VERSION_CODES.P)
    @JvmStatic
    fun createNotificationChannelGroup(context: Context, id: String, titleResId: Int) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val existing = manager.getNotificationChannelGroup(id)
        if (existing != null) {
            return
        }

        val title = context.getString(titleResId)
        val newChannelGroup = NotificationChannelGroup(id, title)
        manager.createNotificationChannelGroup(newChannelGroup)
    }

    @JvmStatic
    fun getNotificationChannel(context: Context, id: String): NotificationChannel? {
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.getNotificationChannel(id)
    }
}
