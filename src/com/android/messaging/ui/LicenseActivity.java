/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2025 The LineageOS Project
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

package com.android.messaging.ui;

import android.os.Bundle;

/**
 * License notice (S7a P5 flip): content = assets/licenses.html rendered as plain-text
 * sections (LicenseAccess.bindLicenseScreen) instead of a WebView; the manifest entry
 * (exported, Theme.Holo.Light.Dialog) is untouched — plain Activity is promoted to
 * ComponentActivity for the view-tree lifecycle ComposeView needs (same rewrite reason
 * as ClassZeroActivity, ticket s3b).
 */
public class LicenseActivity extends androidx.activity.ComponentActivity {

    @Override
    public void onCreate(final Bundle bundle) {
        super.onCreate(bundle);
        // setContentView(R.layout.license_activity);
        // final WebView webView = findViewById(R.id.content);
        // webView.loadUrl(LICENSE_URL);
        final androidx.compose.ui.platform.ComposeView composeView =
                new androidx.compose.ui.platform.ComposeView(this);
        setContentView(composeView);
        LicenseAccessKt.bindLicenseScreen(composeView, this);
    }
}
