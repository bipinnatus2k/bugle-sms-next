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
package dev.bipinnatus.messaging.core.domain

/**
 * 默认短信应用门(S11/T11.3;旧 PhoneUtils.isDefaultSmsApp 的领域化):非默认时发送
 * 面禁用(legacy ConversationInputManager 的 sendEnabledPreferences 同语义)——发送
 * 入口禁用 + 编排器早退 + 在途行自愈清算,三面共用同一判定。实现 = :app 绑定
 * (PhoneUtils 现查,无缓存——默认应用身份可在系统设置中途变更)。
 */
fun interface DefaultSmsAppGate {
    fun isDefaultSmsApp(): Boolean
}
