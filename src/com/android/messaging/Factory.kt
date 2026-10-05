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

import com.android.messaging.datamodel.DataModel
import com.android.messaging.datamodel.MemoryCacheManager
import com.android.messaging.datamodel.ParticipantRefresh.ContactContentObserver
//import com.android.messaging.datamodel.media.MediaCacheManager
//import com.android.messaging.datamodel.media.MediaResourceManager
import com.android.messaging.sms.BugleCarrierConfigValuesLoader
import com.android.messaging.ui.UIIntents
import com.android.messaging.util.Assert
import com.android.messaging.util.BuglePrefs
import com.android.messaging.util.MediaUtil
import com.android.messaging.util.PhoneUtils

/**
 * S7b L3.3: Java -> Kotlin 忠实搬移。单例缝(Factory.get()/setInstance)原样保留——
 * 特征测试的 TestFactory 机制(setInstance 同包静态注册)依赖本缝,消亡归 L4(票据登记)。
 * Java 侧的可访问面零改:抽象成员以 val/fun 形态暴露同签名的 getter/方法。
 */
abstract class Factory {
    abstract fun onRequiredPermissionsAcquired()

    abstract val applicationContext: Context
    abstract val dataModel: DataModel
    abstract val applicationPrefs: BuglePrefs
    abstract fun getSubscriptionPrefs(subId: Int): BuglePrefs
    // 保持函数形态(getUIIntents):Kotlin 属性化会生成 getUiIntents,与 TestFactory 的
    // Java override 失配(@get:JvmName 对 abstract 声明不可用)。
    abstract fun getUIIntents(): UIIntents
    abstract val memoryCacheManager: MemoryCacheManager
//    abstract val mediaResourceManager: MediaResourceManager
//    abstract val mediaCacheManager: MediaCacheManager
    abstract val contactContentObserver: ContactContentObserver
    abstract fun getPhoneUtils(subId: Int): PhoneUtils
    abstract val mediaUtil: MediaUtil
    abstract val carrierConfigValuesLoader: BugleCarrierConfigValuesLoader

    // Note this needs to run from any thread
    abstract fun reclaimMemory()

    companion object {
        // Making this volatile because on the unit tests, setInstance is called from a unit test
        // thread, and then it's read on the UI thread.
        // internal(原 private):FactoryImpl.register 的 Assert.isNull(Factory.sInstance)
        // 需要在未注册(null)状态下做判空——get() 的非空返回在未注册时会先抛,语义同 Java
        // 的"解引用点 NPE",但判空路径必须读到原始字段。
        @Volatile
        internal var sInstance: Factory? = null

        // 原为 protected static(Kotlin companion 不允许 protected);仅 FactoryImpl 写、
        // 测试 javadoc 引用,收窄为 module-internal 同义。
        internal var sRegistered = false
        internal var sInitialized = false

        // 原 protected static setInstance(TestFactory 依赖同包静态调用);companion 内
        // protected 不可表达,放宽为 public——Assert 守卫原样保留(登记:可见性放宽)。
        @JvmStatic
        fun setInstance(factory: Factory) {
            // Not allowed to call this after real application initialization is complete
            Assert.isTrue(!sRegistered)
            Assert.isTrue(!sInitialized)
            sInstance = factory
        }

        @JvmStatic
        fun get(): Factory = sInstance!!
    }
}
