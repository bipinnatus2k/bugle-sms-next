/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024-2025 The LineageOS Project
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
package com.android.messaging.ui.photoviewer;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

/**
 * Full-screen photo viewer host. S3a flip: the vendored photoviewer controller
 * (com.android.ex.photo.PhotoViewActivity) is replaced by a ComposeView hosting
 * feature/photoviewer's PhotoViewerScreen (Coil + pinch zoom). The activity class and
 * manifest entry are unchanged; the intent extra carrying the photo uri is the existing
 * {@link com.android.messaging.ui.UIIntents#UI_INTENT_EXTRA_ATTACHMENT_URI} (exemption
 * filed in ticket s3a-media-photoviewer).
 */
public class BuglePhotoViewActivity extends AppCompatActivity {
    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 新入口(S3a 桥)用 UI_INTENT_EXTRA_ATTACHMENT_URI;旧 widget 入口仍经
        // vendor Intents builder 传 EXTRA_INITIAL_PHOTO_URI("initial_photo_uri"),
        // 两个 extra 都认,单张展示该 uri。
        String photoUri = getIntent().getStringExtra(
                com.android.messaging.ui.UIIntents.UI_INTENT_EXTRA_ATTACHMENT_URI);
        if (photoUri == null) {
            photoUri = getIntent().getStringExtra("initial_photo_uri");
        }
        final androidx.compose.ui.platform.ComposeView composeView =
                new androidx.compose.ui.platform.ComposeView(this);
        com.android.messaging.ui.PhotoViewerAccessKt.bindPhotoViewerScreen(
                composeView, this, photoUri);
        setContentView(composeView);
    }
}
