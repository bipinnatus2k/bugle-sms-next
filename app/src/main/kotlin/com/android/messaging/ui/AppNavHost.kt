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
package com.android.messaging.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.android.messaging.ui.conversationlist.ConversationListActivity
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.feature.conversationlist.ConversationListKey
import dev.bipinnatus.messaging.feature.conversationlist.conversationListEntries

/**
 * U1(phase-5)确立的 **:app Nav3 脚手架**(ADR-0004:Activity 内浏览流程归 Navigation 3
 * 返回栈;U2-U6 照抄本文件的三件套模式):
 *
 *  1. **单一 NavDisplay + rememberNavBackStack**([AppNavHost]):类型化 NavKey 入栈
 *     (`backStack.add(key)`),出栈 `removeLastOrNull()`(交预测性返回/系统返回);
 *  2. **entryProvider 聚合**:各 feature 模块暴露 `xxxEntries` 的
 *     [EntryProviderBuilder] 扩展,此处按模块拼接——跨模块导航靠回调参数出参,聚合点
 *     就是回调接线处;
 *  3. **BugleTheme 包裹**在宿主内容根(:core:designsystem 的主题入口只在 :app 生效一次,
 *     feature 屏内只用 MaterialTheme 令牌);
 *  4. **Activity 级导航不经本栈**:需要外部拉起/任务语义的页面(会话页、设置页等,
 *     ADR-0004 清单)保持 Activity,由 [UIIntents] 从回调里拉起。
 *
 * 文件在 `app/src/main/kotlin`(新翻转面/导航注册,非被绞杀的 src/ 旧码)。
 */
@Composable
fun AppNavHost(activity: ComponentActivity) {
    BugleTheme {
        val backStack = rememberNavBackStack(ConversationListKey)
        NavDisplay(
            backStack = backStack,
            onBack = { backStack.removeLastOrNull() },
            entryProvider = entryProvider {
                conversationListEntries(
                    onConversationClick = { conversationId ->
                        // 会话页是 document-task Activity(ADR-0004),不是 Nav3 目的地;
                        // 旧 UIIntents 入口原样保留(U2 翻转其内容,拉起面不变)。
                        UIIntents.get().launchConversationActivity(
                            activity, conversationId, null /* draft */,
                            null /* activityOptions */, false /* withCustomTransition */)
                    },
                    onCreateConversation = {
                        UIIntents.get().launchCreateNewConversationActivity(activity, null)
                    },
                    onOpenSettings = {
                        UIIntents.get().launchSettingsActivity(activity)
                    },
                    onOpenArchived = {
                        UIIntents.get().launchArchivedConversationsActivity(activity)
                    },
                    onOpenBlocked = {
                        UIIntents.get().launchBlockedParticipantsActivity(activity)
                    },
                    // S4 对齐修复:Compose 列表维护"停在最新"标志;置 true 时照旧
                    // handleMessagesSeen(ConversationListData.java:200-209 →
                    // BugleNotifications.markAllMessagesAsSeen + 取消副用户通知)。
                    onScrolledToNewestChanged = { scrolledToNewest ->
                        com.android.messaging.datamodel.DataModel.get()
                            .setConversationListScrolledToNewestConversation(scrolledToNewest)
                        if (scrolledToNewest) {
                            com.android.messaging.datamodel.BugleNotifications
                                .markAllMessagesAsSeen()
                        }
                    },
                )
            },
        )
    }
}

/**
 * Java 侧翻转桥(仅 [ConversationListActivity].onCreate 一处调用;src/ 豁免申报见票 U1):
 * @Composable lambda 无法在 Java 构造,由本桥把 Nav3 宿主装进 ComposeView。
 * 组合销毁策略用 DisposeOnViewTreeLifecycleDestroyed(View 离开窗口即释放组合,翻转换页
 * 不泄漏);ViewTreeLifecycleOwner 由 ComponentActivity 安装在 decor view 上,此处无需手装。
 */
fun ComposeView.bindAppNavHost(activity: ComponentActivity) {
    setViewCompositionStrategy(
        androidx.compose.ui.platform.ViewCompositionStrategy
            .DisposeOnViewTreeLifecycleDestroyed,
    )
    setContent { AppNavHost(activity) }
}

// touch
