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
package com.android.messaging.util

import android.content.Context

/**
 * S13③ Factory 缝消亡后的引导装配静态上下文(NotifierAccess/QueueEngineAccess 先例模式)。
 *
 * 幸存 src 件(PhoneUtils/BuglePrefs 家族/MmsConfig/UriUtil/ImageUtils/OsUtil/
 * AccessibilityUtil/FileUtil/UiUtils/MediaMetadataRetrieverWrapper/MmsFileProvider/
 * MediaScratchFileProvider/DatabaseMessages/BugleSubscriptionPrefs/MmsUtils 幸存四函数)的
 * 的 Factory 上下文行统一改读本持有——Factory 四件删除后这些 accessor
 * 的唯一上下文来路。装配点 = [com.android.messaging.BugleApplication.onCreate] 一行
 * (FactoryImpl.register 的原时序位);Robolectric 特征测试由 CharacterizationTestRule
 * 在 setUp 重装、tearDown 复位(testOverride 同款 finally 纪律)。
 *
 * 未装配快速失败 = QueueEngineAccess 纪律:静默兜底会把"漏接"伪装成正常。
 */
object BugleStaticContext {

    @Volatile
    private var sApplicationContext: Context? = null

    /** BugleApplication.onCreate 引导调用(幂等;测试 rule 每测试重装)。 */
    @JvmStatic
    fun install(context: Context) {
        sApplicationContext = context.applicationContext
    }

    /**
     * 静态 accessor 的上下文来路;未装配即抛(诊断指向装配点)。
     * 原 Factory 上下文取例在未注册时同位抛(Kotlin `!!` 语义)。
     */
    @JvmStatic
    fun get(): Context = sApplicationContext
        ?: throw IllegalStateException(
            "BugleStaticContext: application context not wired. BugleApplication.onCreate " +
                "(or CharacterizationTestRule in tests) must install it before any static " +
                "accessor reads it; see Factory.kt history for the previous registration seam.")

    /**
     * 测试复位(rule tearDown;生产不调用)。public 而非 internal:CharacterizationTestRule
     * 为 Java 源集,Kotlin internal 名修饰不可见(与 QueueEngineAccess.testOverride 的
     * public-测试缝同一权衡)。
     */
    @JvmStatic
    fun resetForTest() {
        sApplicationContext = null
    }
}
