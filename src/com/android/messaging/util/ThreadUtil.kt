/*
 * Copyright (C) 2015 The Android Open Source Project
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

import android.os.Handler
import android.os.Looper

/**
 * S7b L3.4: Java -> Kotlin 忠实搬移(单例主线程 Handler 语义原样)。
 */
object ThreadUtil {
    private val sHandler = Handler(Looper.getMainLooper())

    @JvmStatic
    fun getMainThreadHandler(): Handler {
        return sHandler
    }
}
