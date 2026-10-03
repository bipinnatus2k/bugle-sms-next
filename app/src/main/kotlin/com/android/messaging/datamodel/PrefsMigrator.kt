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
import com.android.messaging.R
import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import dev.bipinnatus.messaging.core.data.datastore.SubscriptionDataStore
import java.io.File
import kotlinx.coroutines.runBlocking

/**
 * 一次性偏好迁移(S7a/P6):legacy SharedPreferences("bugle" / "buglesub_<subId>" /
 * "bugle_widgets")中**有现代消费方**的键 → DataStore(键位对照表见
 * docs/tickets/s7a-predelete-flips.md 的 P6 回写)。
 *
 * 迁移范围裁定(票面"全量"的落地口径):
 *  - **迁**:应用级 send_sound / swipe_right_deletes_conversation;每卡 group_messaging /
 *    auto_retrieve_mms / auto_retrieve_mms_when_roaming / delivery_reports / mms_phone_number;
 *    小部件绑定 conversation_id<appWidgetId(现代读者 = SettingsRepository 新实现 +
 *    GlanceConversationWidget);
 *  - **不迁**(legacy 独占键,随其读者在 S7b 消亡):LATEST_NOTIFICATION_MESSAGE_TIMESTAMP、
 *    PROCESS_PENDING_MESSAGES_RETRY_COUNT(引擎侧已有 SubscriptionDataStore 新账本)、
 *    SELECTED_MEDIA_PICKER_CHOOSER_INDEX、SHARED_PREFERENCES_VERSION、PhoneUtils self
 *    号码缓存键、通知 Wear 分组键。
 *
 * 幂等:DataStore 版本键(prefs_migration_version)守门,>= 1 即跳过(遗留 xml 之后的变化
 * 不再回灌——真相源已切换,legacy 文件自此只作镜像)。
 *
 * 线程:同步 runBlocking,仅在 BugleApplication.initializeSync 启动早期调用一次;
 * 首启为几次小 xml 读 + ≤12 次 DataStore 写,二次启动仅版本短读(个位毫秒)。
 * 任何一项 legacy 文件缺失都安全(contains/getString-null 分支)。
 */
object PrefsMigrator {

    /** 当前迁移版本(键位对照表演进时递增)。 */
    private const val MIGRATION_VERSION = 1

    /** 应用/每卡/小部件三个 legacy SharedPreferences 文件名(BuglePrefs.java:28/37 + :25)。 */
    private const val LEGACY_APP_FILE = "bugle"
    private const val LEGACY_SUB_PREFIX = "buglesub_"
    private const val LEGACY_WIDGET_FILE = "bugle_widgets"

    @JvmStatic
    fun migrate(context: Context) {
        migrate(context, MessagingDataStore.create(context))
    }

    /**
     * 可注入应用库的重载(测试用一次性具名库隔离 companion 实例缓存与 androidx
     * per-file 单实例锁;生产走 [migrate] 默认重载)。
     */
    fun migrate(context: Context, store: MessagingDataStore) = runBlocking {
        val appContext = context.applicationContext
        if (store.getPrefsMigrationVersion() >= MIGRATION_VERSION) {
            return@runBlocking
        }
        val res = appContext.resources

        // ---- 应用级(S7a/P6 键位对照表 #1-#2)----
        val appPrefs = appContext.getSharedPreferences(LEGACY_APP_FILE, Context.MODE_PRIVATE)
        store.setSendSound(
            appPrefs.getBoolean(
                res.getString(R.string.send_sound_pref_key),
                res.getBoolean(R.bool.send_sound_pref_default),
            ),
        )
        store.setSwipeToDelete(
            appPrefs.getBoolean(
                res.getString(R.string.swipe_right_deletes_conversation_key),
                false, /* 旧 XML defaultValue=false(S1 零漂移清单) */
            ),
        )

        // ---- 每卡(S7a/P6 键位对照表 #3-#7;按 shared_prefs 目录枚举既有卡文件)----
        val sharedPrefsDir = File(appContext.applicationInfo.dataDir, "shared_prefs")
        val subIds = sharedPrefsDir.listFiles()
            ?.mapNotNull { file ->
                Regex("^$LEGACY_SUB_PREFIX(\\d+)\\.xml$").find(file.name)
                    ?.groupValues?.get(1)?.toIntOrNull()
            }
            ?.sorted()
            ?: emptyList()
        for (subId in subIds) {
            val subPrefs = appContext.getSharedPreferences(
                LEGACY_SUB_PREFIX + subId, Context.MODE_PRIVATE)
            val subStore = SubscriptionDataStore.create(appContext, subId)
            subStore.setGroupMms(
                subPrefs.getBoolean(
                    res.getString(R.string.group_mms_pref_key),
                    res.getBoolean(R.bool.group_mms_pref_default),
                ),
            )
            subStore.setAutoRetrieveMms(
                subPrefs.getBoolean(
                    res.getString(R.string.auto_retrieve_mms_pref_key),
                    res.getBoolean(R.bool.auto_retrieve_mms_pref_default),
                ),
            )
            subStore.setAutoRetrieveMmsWhenRoaming(
                subPrefs.getBoolean(
                    res.getString(R.string.auto_retrieve_mms_when_roaming_pref_key),
                    res.getBoolean(R.bool.auto_retrieve_mms_when_roaming_pref_default),
                ),
            )
            subStore.setDeliveryReports(
                subPrefs.getBoolean(
                    res.getString(R.string.delivery_reports_pref_key),
                    res.getBoolean(R.bool.delivery_reports_pref_default),
                ),
            )
            subStore.setPhoneNumber(
                subPrefs.getString(res.getString(R.string.mms_phone_number_pref_key), null),
            )
        }

        // ---- 小部件绑定(S7a/P6 键位对照表 #8;键形 = "conversation_id<appWidgetId>",
        // WidgetPickConversationActivity.java:73-85 与 GlanceConversationWidget 同键)----
        val widgetPrefs = appContext.getSharedPreferences(LEGACY_WIDGET_FILE, Context.MODE_PRIVATE)
        val widgetKeyPrefix = com.android.messaging.ui.UIIntents.UI_INTENT_EXTRA_CONVERSATION_ID
        for ((key, value) in widgetPrefs.all) {
            if (!key.startsWith(widgetKeyPrefix)) {
                continue
            }
            val appWidgetId = key.removePrefix(widgetKeyPrefix).toIntOrNull() ?: continue
            store.setWidgetConversationId(appWidgetId, value as? String)
        }

        store.setPrefsMigrationVersion(MIGRATION_VERSION)
    }
}
