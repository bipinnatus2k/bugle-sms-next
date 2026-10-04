/*
 * Copyright (C) 2015 The Android Open Source Project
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
 * List of shared preferences keys and default values. These are all internal
 * (not user-visible) preferences. Preferences that are exposed via the Settings
 * activity should be defined in the constants.xml resource file instead.
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(键名字符串逐字节保留;键值常量表达式同形)。
 */
object BuglePrefsKeys {
    /**
     * Bugle's shared preferences version
     */
    const val SHARED_PREFERENCES_VERSION = "shared_preferences_version"
    const val SHARED_PREFERENCES_VERSION_DEFAULT =
        BuglePrefs.NO_SHARED_PREFERENCES_VERSION

    /**
     * Last time that we ran a a sync (in millis)
     */
    const val LAST_SYNC_TIME = "last_sync_time_millis"
    const val LAST_SYNC_TIME_DEFAULT = -1L

    /**
     * Last time that we ran a full sync (in millis)
     */
    const val LAST_FULL_SYNC_TIME = "last_full_sync_time_millis"
    const val LAST_FULL_SYNC_TIME_DEFAULT = -1L

    /**
     * Timestamp of the message for which we last did a message notification.
     */
    const val LATEST_NOTIFICATION_MESSAGE_TIMESTAMP =
        "latest_notification_message_timestamp"

    /**
     * The last selected chooser index in the media picker.
     */
    const val SELECTED_MEDIA_PICKER_CHOOSER_INDEX =
        "selected_media_picker_chooser_index"
    const val SELECTED_MEDIA_PICKER_CHOOSER_INDEX_DEFAULT = -1

    /**
     * The attempt number when retrying ProcessPendingMessagesAction
     */
    const val PROCESS_PENDING_MESSAGES_RETRY_COUNT =
        BuglePrefs.SHARED_PREFERENCES_PER_SUBSCRIPTION_PREFIX + "process_pending_retry"
}
