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
package dev.bipinnatus.messaging.feature.conversationlist

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * U1(phase-5)的会话列表 Nav3 目的地键(U2-U6 的 NavKey 模式样板):
 *
 *  - 类型化 [NavKey],无 route 字符串(ADR-0004 选型决策);
 *  - **需要外部拉起/任务语义的页面不在此列**——会话页是 Activity(document task,
 *    ADR-0004),点击会话经回调落到 :app 的 `UIIntents`,不进本返回栈;
 *  - 后续票在各自 feature 模块追加键 + entryProvider 片段,:app 聚合。
 */

/** 主入口:未归档会话列表(`archive_status = 0`,旧 WHERE_NOT_ARCHIVED)。 */
@Serializable
data object ConversationListKey : NavKey

/**
 * 归档会话列表(旧 ArchivedConversationListActivity 的 Nav3 翻转目的地;
 * 旧 Activity 本体保留到其翻转票,本键先立目的地)。
 */
@Serializable
data object ArchivedConversationListKey : NavKey
