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

import android.content.Context;
import android.telephony.SmsManager;

import com.android.messaging.datamodel.DataModel;
import com.android.messaging.datamodel.DataModelImpl;
import com.android.messaging.datamodel.MemoryCacheManager;
import com.android.messaging.datamodel.ParticipantRefresh.ContactContentObserver;
import com.android.messaging.datamodel.data.ParticipantData;
import com.android.messaging.datamodel.media.BugleMediaCacheManager;
import com.android.messaging.datamodel.media.MediaCacheManager;
import com.android.messaging.datamodel.media.MediaResourceManager;
import com.android.messaging.sms.BugleCarrierConfigValuesLoader;
import com.android.messaging.ui.UIIntents;
import com.android.messaging.ui.UIIntentsImpl;
import com.android.messaging.util.BugleApplicationPrefs;
import com.android.messaging.util.BuglePrefs;
import com.android.messaging.util.BugleSubscriptionPrefs;
import com.android.messaging.util.BugleWidgetPrefs;
import com.android.messaging.util.MediaUtil;
import com.android.messaging.util.MediaUtilImpl;
import com.android.messaging.util.PhoneUtils;

import java.util.HashMap;
import java.util.Map;

/**
 * Test double for {@link FactoryImpl} (which is package-private and refuses to register twice).
 *
 * <p>Registration path: {@link Factory#setInstance} is a {@code protected static} method, which
 * from Java is also callable from any class in the same package. {@code Factory.sRegistered /
 * sInitialized} are never set here (only {@code FactoryImpl.register} and
 * {@code onRequiredPermissionsAcquired} set them), so {@code setInstance} can be invoked fresh
 * once per test even when Robolectric reuses the sandbox classloader across tests.
 *
 * <p>Characterization fidelity: everything that is cheaply constructible is the REAL production
 * object ({@link DataModelImpl}, {@link PhoneUtils}, prefs, media stack, UIIntentsImpl), fed by
 * Robolectric shadows (ShadowTelephonyManager / ShadowSubscriptionManager / SharedPreferences).
 * Only the application lifecycle hooks ({@link #onRequiredPermissionsAcquired()}) are no-ops.
 */
public class TestFactory extends Factory {
    private final Context mApplicationContext;
    private DataModel mDataModel;
    private BuglePrefs mApplicationPrefs;
    private BuglePrefs mWidgetPrefs;
    private UIIntents mUIIntents;
    private MemoryCacheManager mMemoryCacheManager;
    private MediaResourceManager mMediaResourceManager;
    private MediaCacheManager mMediaCacheManager;
    private ContactContentObserver mContactContentObserver;
    private MediaUtil mMediaUtil;
    private BugleCarrierConfigValuesLoader mCarrierConfigValuesLoader;
    private final Map<Integer, PhoneUtils> mPhoneUtilsCache = new HashMap<>();
    private final Map<Integer, BuglePrefs> mSubscriptionPrefsCache = new HashMap<>();

    private TestFactory(final Context applicationContext) {
        // Deliberately light: publication MUST happen before the service wiring below
        // (BugleMediaCacheManager's constructor resolves MemoryCacheManager.get() ->
        // Factory.get()), mirroring FactoryImpl.register's setInstance-first ordering.
        mApplicationContext = applicationContext;
    }

    private void wire() {
        // NOTE: DataModelImpl's constructor resolves DatabaseHelper.getInstance(context), so the
        // DatabaseHelper singleton must have been reset BEFORE this registration (the rule does).
        mDataModel = new DataModelImpl(mApplicationContext);
        mApplicationPrefs = new BugleApplicationPrefs(mApplicationContext);
        mWidgetPrefs = new BugleWidgetPrefs(mApplicationContext);
        mUIIntents = new UIIntentsImpl();
        mMemoryCacheManager = new MemoryCacheManager();
        mMediaCacheManager = new BugleMediaCacheManager();
        mMediaResourceManager = new MediaResourceManager();
        mContactContentObserver = new ContactContentObserver();
        mMediaUtil = new MediaUtilImpl();
        mCarrierConfigValuesLoader = new BugleCarrierConfigValuesLoader(mApplicationContext);
    }

    /**
     * Registers a fresh factory for the current test's application context.
     * Safe to call once per test: {@code Factory.sRegistered} stays false because only
     * {@code FactoryImpl.register} sets it, and it is never called from tests.
     */
    public static TestFactory register(final Context applicationContext) {
        final TestFactory factory = new TestFactory(applicationContext);
        Factory.setInstance(factory);
        factory.wire();
        return factory;
    }

    @Override
    public void onRequiredPermissionsAcquired() {
        // No-op on purpose. The real implementation flips Factory.sInitialized and starts async
        // initialization; tests want the factory re-registrable and side-effect free.
    }

    @Override
    public Context getApplicationContext() {
        return mApplicationContext;
    }

    @Override
    public DataModel getDataModel() {
        return mDataModel;
    }

    @Override
    public BuglePrefs getApplicationPrefs() {
        return mApplicationPrefs;
    }

    @Override
    public BuglePrefs getSubscriptionPrefs(final int subId) {
        // Mirrors FactoryImpl: normalize through the effective sub id, cache per sub id.
        final int effectiveSubId = PhoneUtils.getDefault().getEffectiveSubId(subId);
        return mSubscriptionPrefsCache.computeIfAbsent(effectiveSubId,
                id -> new BugleSubscriptionPrefs(mApplicationContext, id));
    }

    @Override
    public BuglePrefs getWidgetPrefs() {
        return mWidgetPrefs;
    }

    @Override
    public UIIntents getUIIntents() {
        return mUIIntents;
    }

    @Override
    public MemoryCacheManager getMemoryCacheManager() {
        return mMemoryCacheManager;
    }

    @Override
    public MediaResourceManager getMediaResourceManager() {
        return mMediaResourceManager;
    }

    @Override
    public MediaCacheManager getMediaCacheManager() {
        return mMediaCacheManager;
    }

    @Override
    public ContactContentObserver getContactContentObserver() {
        return mContactContentObserver;
    }

    @Override
    public PhoneUtils getPhoneUtils(final int subId) {
        // Mirrors FactoryImpl.getPhoneUtils (minus the static cross-test cache).
        int effectiveSubId = subId;
        if (effectiveSubId == ParticipantData.DEFAULT_SELF_SUB_ID) {
            effectiveSubId = SmsManager.getDefaultSmsSubscriptionId();
        }
        if (effectiveSubId < 0) {
            effectiveSubId = ParticipantData.DEFAULT_SELF_SUB_ID;
        }
        return mPhoneUtilsCache.computeIfAbsent(effectiveSubId, PhoneUtils::new);
    }

    @Override
    public void reclaimMemory() {
        mMemoryCacheManager.reclaimMemory();
    }

    @Override
    public MediaUtil getMediaUtil() {
        return mMediaUtil;
    }

    @Override
    public BugleCarrierConfigValuesLoader getCarrierConfigValuesLoader() {
        return mCarrierConfigValuesLoader;
    }
}
