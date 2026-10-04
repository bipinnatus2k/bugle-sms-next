/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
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

/**
 * S7b L3.4: Java -> Kotlin 忠实搬移(const 静态字段,JVM 常量面与 Java 零差)。
 */
object PendingIntentConstants {
    // Notifications
    const val SMS_NOTIFICATION_ID = 0
    const val SMS_SECONDARY_USER_NOTIFICATION_ID = 1
    const val MSG_SEND_ERROR = 2
}
