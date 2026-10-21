/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024-2025 The LineageOS Project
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
package com.android.messaging.ui.photoviewer

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.android.messaging.ui.BugleActionBarActivity
import com.android.messaging.ui.UIIntents
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.feature.photoviewer.PhotoViewerScreen

/**
 * Full-screen photo viewer host. S3a flip: the vendored photoviewer controller
 * (com.android.ex.photo.PhotoViewActivity) is replaced by a ComposeView hosting
 * feature/photoviewer's PhotoViewerScreen (Coil + pinch zoom). The activity class and
 * manifest entry are unchanged; the intent extra carrying the photo uri is the existing
 * [UIIntents.UI_INTENT_EXTRA_ATTACHMENT_URI] (exemption filed in ticket s3a-media-photoviewer).
 */
class BuglePhotoViewActivity : BugleActionBarActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 新入口(S3a 桥)用 UI_INTENT_EXTRA_ATTACHMENT_URI。S7b L2.2:vendor builder
        // 的 EXTRA_INITIAL_PHOTO_URI 兜底删除(唯一生产者 launchFullScreenPhotoViewer
        // 已改直连;widget 入口随 legacy widget 四件套删除)。
        val photoUri = intent.getStringExtra(UIIntents.UI_INTENT_EXTRA_ATTACHMENT_URI)
        setContent {
            BugleTheme {
                this.let { activity ->
                    if (photoUri != null) {
                        PhotoViewerScreen(photoUri = photoUri, onBack = { activity.finish() })
                    } else {
                        activity.finish()
                    }
                }
            }
        }
    }
}
