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
package com.android.messaging.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.android.messaging.ui.conversation.ConversationActivity
import com.android.messaging.ui.photoviewer.BuglePhotoViewActivity
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.feature.photoviewer.PhotoViewerScreen

/**
 * S3a 附件打开桥:会话屏的 [dev.bipinnatus.messaging.feature.conversation
 * .ConversationScreen.onOpenAttachment] 回调经此分流——图片进翻转后的
 * [BuglePhotoViewActivity](Compose 缩放查看);视频走系统外部播放器(旧
 * launchFullScreenVideoViewer 同语义);其余类型系统打开方式。
 */
fun openAttachment(activity: ComponentActivity, uriString: String, contentType: String) {
    val uri = Uri.parse(uriString)
    val intent = when {
        contentType.startsWith("image/") ->
            Intent(activity, BuglePhotoViewActivity::class.java)
                .putExtra(UIIntents.UI_INTENT_EXTRA_ATTACHMENT_URI, uriString)

        else ->
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, contentType)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    activity.startActivity(intent)
}

/** [BuglePhotoViewActivity] 的 ComposeView 桥(仅该 Activity onCreate 一处调用)。 */
fun ComposeView.bindPhotoViewerScreen(activity: ComponentActivity, photoUri: String?) {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    setContent {
        BugleTheme {
            if (photoUri != null) {
                PhotoViewerScreen(photoUri = photoUri, onBack = { activity.finish() })
            } else {
                activity.finish()
            }
        }
    }
}
