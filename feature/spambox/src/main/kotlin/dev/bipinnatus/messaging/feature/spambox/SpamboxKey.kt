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

package dev.bipinnatus.messaging.feature.spambox

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * 垃圾箱目的地的类型化 NavKey(u9 T4;ADR-0004:浏览型页面归 Nav3 返回栈)。
 * `@Serializable` data object 与 messageSearchNavKeys 同形。
 */
@Serializable
data object SpamboxKey : NavKey
