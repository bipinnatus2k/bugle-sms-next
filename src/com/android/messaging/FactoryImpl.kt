/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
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

package com.android.messaging

import android.content.Context
import android.os.Process
import android.telephony.SmsManager
import android.util.SparseArray
import com.android.messaging.datamodel.DataModel
import com.android.messaging.datamodel.DataModelImpl
import com.android.messaging.datamodel.MemoryCacheManager
import com.android.messaging.datamodel.ParticipantRefresh.ContactContentObserver
import com.android.messaging.datamodel.data.ParticipantData
//import com.android.messaging.datamodel.media.BugleMediaCacheManager
//import com.android.messaging.datamodel.media.MediaCacheManager
//import com.android.messaging.datamodel.media.MediaResourceManager
import com.android.messaging.sms.BugleCarrierConfigValuesLoader
import com.android.messaging.ui.UIIntents
import com.android.messaging.ui.UIIntentsImpl
import com.android.messaging.util.Assert
import com.android.messaging.util.BugleApplicationPrefs
import com.android.messaging.util.BuglePrefs
import com.android.messaging.util.BugleSubscriptionPrefs
import com.android.messaging.util.LogUtil
import com.android.messaging.util.MediaUtil
import com.android.messaging.util.MediaUtilImpl
import com.android.messaging.util.OsUtil
import com.android.messaging.util.PhoneUtils
import java.util.concurrent.ConcurrentHashMap

/**
 * S7b L3.3: Java -> Kotlin 忠实搬移。register 的 setInstance-first 发布时序、
 * lateinit 字段的赋值顺序与原 Java 字段写序逐行对应(BugleMediaCacheManager 构造器
 * 经 MemoryCacheManager.get() -> Factory.get() 读到的是先一行赋好的实例)。
 */
internal class FactoryImpl private constructor() : Factory() {
    private lateinit var mApplication: BugleApplication
    private lateinit var mDataModel: DataModel
    private lateinit var mBugleApplicationPrefs: BugleApplicationPrefs
    private lateinit var mApplicationContext: Context
    private lateinit var mUIIntents: UIIntents
    private lateinit var mMemoryCacheManager: MemoryCacheManager
//    private lateinit var mMediaResourceManager: MediaResourceManager
//    private lateinit var mMediaCacheManager: MediaCacheManager
    private lateinit var mContactContentObserver: ContactContentObserver
    private lateinit var mMediaUtil: MediaUtil
    private lateinit var mSubscriptionPrefs: SparseArray<BugleSubscriptionPrefs>
    private lateinit var mCarrierConfigValuesLoader: BugleCarrierConfigValuesLoader

    override fun onRequiredPermissionsAcquired() {
        if (Factory.sInitialized) {
            return
        }
        Factory.sInitialized = true

        mApplication.initializeSync(this)

        val asyncInitialization = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            mApplication.initializeAsync(this)
        }
        asyncInitialization.start()
    }

    override val applicationContext: Context
        get() = mApplicationContext

    override val dataModel: DataModel
        get() = mDataModel

    override val applicationPrefs: BuglePrefs
        get() = mBugleApplicationPrefs

    override fun getSubscriptionPrefs(subId: Int): BuglePrefs {
        var effectiveSubId = PhoneUtils.getDefault().getEffectiveSubId(subId)
        var pref = mSubscriptionPrefs.get(effectiveSubId)
        if (pref == null) {
            synchronized(this) {
                pref = mSubscriptionPrefs.get(effectiveSubId)
                if (pref == null) {
                    pref = BugleSubscriptionPrefs(mApplicationContext, effectiveSubId)
                    mSubscriptionPrefs.put(effectiveSubId, pref)
                }
            }
        }
        return pref!!
    }

    override fun getUIIntents(): UIIntents {
        return mUIIntents
    }

    override val memoryCacheManager: MemoryCacheManager
        get() = mMemoryCacheManager

//    override val mediaResourceManager: MediaResourceManager
//        get() = mMediaResourceManager
//
//    override val mediaCacheManager: MediaCacheManager
//        get() = mMediaCacheManager

    override val contactContentObserver: ContactContentObserver
        get() = mContactContentObserver

    override fun getPhoneUtils(subId: Int): PhoneUtils {
        var effectiveSubId = subId
        if (effectiveSubId == ParticipantData.DEFAULT_SELF_SUB_ID) {
            effectiveSubId = SmsManager.getDefaultSmsSubscriptionId()
        }
        if (effectiveSubId < 0) {
            LogUtil.w(LogUtil.BUGLE_TAG, "PhoneUtils.getForLMR1(): invalid subId = $effectiveSubId")
            effectiveSubId = ParticipantData.DEFAULT_SELF_SUB_ID
        }
        var instance = sPhoneUtilsInstanceCacheLMR1[effectiveSubId]
        if (instance == null) {
            instance = PhoneUtils(effectiveSubId)
            sPhoneUtilsInstanceCacheLMR1.putIfAbsent(effectiveSubId, instance)
        }
        return instance
    }

    override fun reclaimMemory() {
        mMemoryCacheManager.reclaimMemory()
    }

    override val mediaUtil: MediaUtil
        get() = mMediaUtil

    override val carrierConfigValuesLoader: BugleCarrierConfigValuesLoader
        get() = mCarrierConfigValuesLoader

    companion object {
        // Cached subId->instance for L_MR1 and beyond
        private val sPhoneUtilsInstanceCacheLMR1 =
            ConcurrentHashMap<Int, PhoneUtils>()

        @JvmStatic
        fun register(applicationContext: Context, application: BugleApplication): Factory {
            // This only gets called once (from BugleApplication.onCreate), but its not called in tests.
            Assert.isTrue(!Factory.sRegistered)
            // 原文 Assert.isNull(Factory.get())——get() 在未注册时已先抛(Kotlin !! 语义),
            // 判空改读原始字段,同一判据零漂移。
            Assert.isNull(Factory.sInstance)

            val factory = FactoryImpl()
            Factory.setInstance(factory)
            Factory.sRegistered = true

            // At this point Factory is published. Services can now get initialized and depend on
            // Factory.get().
            factory.mApplication = application
            factory.mApplicationContext = applicationContext
            factory.mMemoryCacheManager = MemoryCacheManager()
//            factory.mMediaCacheManager = BugleMediaCacheManager()
//            factory.mMediaResourceManager = MediaResourceManager()
            factory.mBugleApplicationPrefs = BugleApplicationPrefs(applicationContext)
            factory.mDataModel = DataModelImpl(applicationContext)
            factory.mUIIntents = UIIntentsImpl()
            factory.mContactContentObserver = ContactContentObserver()
            factory.mMediaUtil = MediaUtilImpl()
            factory.mSubscriptionPrefs = SparseArray()
            factory.mCarrierConfigValuesLoader = BugleCarrierConfigValuesLoader(applicationContext)

            if (OsUtil.hasRequiredPermissions()) {
                factory.onRequiredPermissionsAcquired()
            }

            return factory
        }
    }
}
