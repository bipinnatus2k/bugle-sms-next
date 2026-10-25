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
package com.android.messaging.ui

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.compose.ui.platform.ComposeView
import dagger.hilt.android.AndroidEntryPoint
import dev.bipinnatus.messaging.core.domain.ConversationWidgetBindings
import javax.inject.Inject

/**
 * S14/T14.2:@AndroidEntryPoint 壳(manifest 不动);T14.4:widget 绑定真相写入经
 * [ConversationWidgetBindings] 域契约注入(hygiene T2.3 方向:读写同契约,实现留在
 * :core:data),选人桥 [ConversationPickerAccess.bindWidgetPickPicker] 只管 UI 路由。
 */
@AndroidEntryPoint
class WidgetPickConversationActivity : BaseBugleActivity() {
    @Inject lateinit var conversationWidgetBindings: ConversationWidgetBindings

    private var mAppWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Set the result to CANCELED.  This will cause the widget host to cancel
        // out of the widget placement if they press the back button.
        setResult(RESULT_CANCELED)

        // Find the widget id from the intent.
        val intent = intent
        val extras = intent.extras
        if (extras != null) {
            mAppWidgetId = extras.getInt(
                AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID
            )
        }

        // If they gave us an intent without the widget id, just bail.
        if (mAppWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
        }

        // S3b flip (ticket s3b-entry-flips): the ShareIntentFragment picker below is replaced
        // by a ComposeView picker (T14.4: pick handling + widget binding write + result live
        // in this Activity's [onConversationPicked]; the Kotlin bridge is pure routing).
        val composeView = ComposeView(this)
        composeView.bindWidgetPickPicker(this, ::onConversationPicked)
        setContentView(composeView)
    }

    /** 选中回调(S3b 旧桥内嵌体上提,原样零漂移;S7a/P6 语义见内注释)。 */
    private fun onConversationPicked(conversationId: String) {
        // S7a/P6:DataStore 真相写入(S5 Glance 读点;经 ConversationWidgetBindings 域
        // 契约)。S7b L2.2:legacy BuglePrefs 镜像与 WidgetConversationProvider.rebuildWidget
        // 随 legacy RemoteViews widget 四件套删除;配置完成后系统会向 Glance provider 派发
        // 更新,DataStore 写点须先于 finish() 落盘,故保留 runBlocking 保序。
        kotlinx.coroutines.runBlocking {
            conversationWidgetBindings.setWidgetConversationId(mAppWidgetId, conversationId)
        }
        setResult(
            RESULT_OK,
            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, mAppWidgetId),
        )
        finish()
    }
}
