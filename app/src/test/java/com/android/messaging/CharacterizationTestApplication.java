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
package com.android.messaging;

import android.app.Application;

/**
 * No-op {@link Application} used via Robolectric {@code @Config(application=...)} so that the
 * runner never instantiates the real {@link BugleApplication} (whose onCreate calls
 * {@code FactoryImpl.register} + {@code onRequiredPermissionsAcquired} and would fight with the
 * per-test {@link TestFactory} registrations performed by {@link CharacterizationTestRule}).
 */
public class CharacterizationTestApplication extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        // Deliberately empty: factory registration is owned by CharacterizationTestRule.
    }
}
