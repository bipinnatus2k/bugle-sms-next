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
package com.android.messaging.util

import android.content.Context
import com.android.messaging.Factory

/**
 * S7b L3.4: Java -> Kotlin 忠实搬移(接口面经 Factory 缝 mediaUtil 属性零改;
 * TestFactory.java 的 getMediaUtil() override 与 JVM getter 名零差)。
 */
abstract class MediaUtil {
    interface OnCompletionListener {
        fun onCompletion()
    }

    abstract fun playSound(
        context: Context, resId: Int,
        completionListener: OnCompletionListener?
    )

    companion object {
        @JvmStatic
        fun get(): MediaUtil {
            return Factory.get().mediaUtil
        }
    }
}
