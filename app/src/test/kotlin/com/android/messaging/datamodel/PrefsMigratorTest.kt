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
import com.android.messaging.CharacterizationTestApplication
import com.android.messaging.R
import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import dev.bipinnatus.messaging.core.data.datastore.SubscriptionDataStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * S7a/P6 一次性偏好迁移守卫:legacy SharedPreferences → DataStore 的三段迁移
 * (应用键 / 每卡键 / 小部件绑定),含幂等(二次调用不回灌 legacy 之后的变化)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = CharacterizationTestApplication::class)
class PrefsMigratorTest {

    private fun context(): Context = RuntimeEnvironment.getApplication()

    /** 一次性具名库:companion 实例缓存与 androidx per-file 单实例锁都按文件名隔离。 */
    private fun freshStore(): MessagingDataStore =
        MessagingDataStore.createNamed(
            context(), "bugle_p6_test_" + java.util.UUID.randomUUID())

    @Test
    fun migratesAppPerSubAndWidgetKeysThenMarksVersion() = runTest {
        val context = context()
        val res = context.resources
        // 唯一 id:SubscriptionDataStore/MessagingDataStore 的 companion 实例缓存跨测试存活,
        // 用独立 id 避免(仓内既有坑:静态缓存 + DataStore 内存态不随 Robolectric filesDir 重置)。
        val subId = 424241
        val legacySub = context.getSharedPreferences("buglesub_$subId", Context.MODE_PRIVATE)
        val legacyWidget = context.getSharedPreferences("bugle_widgets", Context.MODE_PRIVATE)

        // ---- 种子 legacy 值(含缺省路径:roaming 不写,走资源默认)----
        legacySub.edit()
            .putBoolean(res.getString(R.string.group_mms_pref_key), false)
            .putBoolean(res.getString(R.string.auto_retrieve_mms_pref_key), true)
            .putBoolean(res.getString(R.string.delivery_reports_pref_key), true)
            .putString(res.getString(R.string.mms_phone_number_pref_key), "+15550001111")
            .commit()
        legacyWidget.edit().putString("conversation_id424242", "conv-424242").commit()

        val appStore = freshStore()
        PrefsMigrator.migrate(context, appStore)

        val subStore = SubscriptionDataStore.create(context, subId)
        assertEquals(
            "app key: absent legacy send_sound → resource default",
            res.getBoolean(R.bool.send_sound_pref_default),
            appStore.getSendSound(!res.getBoolean(R.bool.send_sound_pref_default)),
        )
        assertEquals(false, subStore.getGroupMms(true))
        assertEquals(true, subStore.getAutoRetrieveMms(false))
        assertEquals(
            "absent legacy roaming key → resource default",
            res.getBoolean(R.bool.auto_retrieve_mms_when_roaming_pref_default),
            subStore.getAutoRetrieveMmsWhenRoaming(
                !res.getBoolean(R.bool.auto_retrieve_mms_when_roaming_pref_default)),
        )
        assertEquals(true, subStore.getDeliveryReports(false))
        assertEquals("+15550001111", subStore.getPhoneNumber())
        assertEquals("conv-424242", appStore.getWidgetConversationId(424242))
        assertEquals(1, appStore.getPrefsMigrationVersion())
    }

    @Test
    fun secondRunDoesNotReimportLegacyChanges() = runTest {
        val context = context()
        val legacyWidget = context.getSharedPreferences("bugle_widgets", Context.MODE_PRIVATE)
        legacyWidget.edit().putString("conversation_id424243", "conv-424243").commit()

        val store = freshStore()
        PrefsMigrator.migrate(context, store)
        assertEquals("conv-424243", store.getWidgetConversationId(424243))

        // 真相源切换后 legacy 再变 → 不回灌(legacy 文件自此只是镜像);同一库上重跑,
        // 版本门拦截(幂等的真实形态:同一真相库不会被二次迁移)。
        legacyWidget.edit().putString("conversation_id424243", "conv-424243-NEW").commit()
        PrefsMigrator.migrate(context, store)
        assertEquals(
            "idempotent: version gate blocks re-import",
            "conv-424243",
            store.getWidgetConversationId(424243),
        )
    }

    @Test
    fun absentLegacyFilesAreSafe() = runTest {
        // 不种任何 legacy 文件:迁移按资源默认落 DataStore,不抛异常。
        val context = context()
        val store = freshStore()
        PrefsMigrator.migrate(context, store)
        val res = context.resources
        assertEquals(
            res.getBoolean(R.bool.delivery_reports_pref_default),
            SubscriptionDataStore.create(context, 424244).getDeliveryReports(
                res.getBoolean(R.bool.delivery_reports_pref_default)),
        )
        assertNull(store.getWidgetConversationId(424245))
    }
}
