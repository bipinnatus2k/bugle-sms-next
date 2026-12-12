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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.ComposeView
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.android.messaging.ui.conversationlist.ConversationListActivity
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.feature.conversationlist.ArchivedConversationListKey
import dev.bipinnatus.messaging.feature.conversationlist.ConversationListKey
import dev.bipinnatus.messaging.feature.conversationlist.conversationListEntries
import dev.bipinnatus.messaging.feature.search.MessageSearchKey
import dev.bipinnatus.messaging.feature.search.messageSearchEntries
import dev.bipinnatus.messaging.feature.spambox.SpamboxKey
import dev.bipinnatus.messaging.feature.spambox.spamboxEntries
import kotlinx.coroutines.runBlocking
import java.util.concurrent.Executors

/**
 * P2:legacy 菜单 → Nav3 归档目的地的入栈桥。归档入口自本票起不再开 Activity
 * (ArchivedConversationListActivity 已删),而 ConversationListActivity 的 ActionBar
 * 溢出菜单仍是活入口(其 onCreateOptionsMenu 照旧 inflate)——Java 侧够不到组合内的
 * 返回栈,由组合期挂上来的回调承接(S3b 的 Java→Kotlin 桥同款纪律)。
 */
object AppNavDestination {
    @Volatile
    internal var pushArchived: (() -> Unit)? = null
}

/** Java 侧入栈桥(ConversationListActivity.onActionBarArchived 一处调用)。 */
fun openArchivedDestination() {
    AppNavDestination.pushArchived?.invoke()
}

/**
 * S13②:列表"滚到最新"的 SEEN-only 收口缝(旧 BugleNotifications.markAllMessagesAsSeen
 * 直连体的替换)。EntryPoint 直取 [ConversationRepository](NotifierAccess 同款纪律)——
 * markAllMessagesSeen() = 全局 SEEN-only 写(read 列不动)+ notifier.refreshAfterMarkAllSeen
 * 静默刷新,见 RoomConversationRepository.markAllMessagesSeen(旧
 * BugleNotifications.markMessagesSeenInDatabase(:840-865)的忠实移植)。旧单发执行器
 * 承载(非主线程写、fire-and-forget,旧 :842 同纪律);testOverride 供 :app Robolectric
 * 冒烟(:app 测试无 Hilt,NotifierAccess 图供给不可用)。
 */
internal object ScrolledToNewestSeen {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface SeenEntryPoint {
        fun conversationRepository(): ConversationRepository
    }

    @Volatile
    internal var testOverride: ConversationRepository? = null

    private val executor = Executors.newSingleThreadExecutor {
        Thread(it, "conversation-list-seen")
    }

    fun markAllMessagesSeen(activity: ComponentActivity) {
        executor.execute {
            val repository = testOverride ?: EntryPointAccessors.fromApplication(
                activity.applicationContext, SeenEntryPoint::class.java,
            ).conversationRepository()
            runBlocking { repository.markAllMessagesSeen() }
        }
    }
}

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

        // Java 菜单桥的组合期挂载(见 AppNavDestination 注释);重复入栈守卫避免
        // 菜单连按压出同名目的地。
        DisposableEffect(Unit) {
            AppNavDestination.pushArchived = {
                if (backStack.lastOrNull() !is ArchivedConversationListKey) {
                    backStack.add(ArchivedConversationListKey)
                }
            }
            onDispose { AppNavDestination.pushArchived = null }
        }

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
                            null /* activityOptions */, false /* withCustomTransition */
                        )
                    },
                    onCreateConversation = {
                        UIIntents.get().launchCreateNewConversationActivity(activity, null)
                    },
                    onBack = {
                        if (backStack.last() is ArchivedConversationListKey) {
                            backStack.removeAt(backStack.lastIndex)
                        } else {
                            activity.finish()
                        }
                    },
                    onOpenSettings = {
                        UIIntents.get().launchSettingsActivity(activity)
                    },
                    // P2:归档入口改 Nav3 入栈(旧 UIIntents.launchArchivedConversationsActivity
                    // 已随 ArchivedConversationListActivity 删除)。
                    onOpenArchived = {
                        if (backStack.lastOrNull() !is ArchivedConversationListKey) {
                            backStack.add(ArchivedConversationListKey)
                        }
                    },
                    onOpenBlocked = {
                        UIIntents.get().launchBlockedParticipantsActivity(activity)
                    },
                    // U7(message_search):顶栏搜索 → Nav3 入栈(搜索屏是浏览型目的地,
                    // ADR-0004;重复入栈守卫同归档目的地)。
                    onOpenSearch = {
                        if (backStack.lastOrNull() !is MessageSearchKey) {
                            backStack.add(MessageSearchKey)
                        }
                    },
                    // u9 T4:溢出菜单「垃圾箱」→ Nav3 入栈(浏览型目的地,同搜索/
                    // 归档守卫形态)。
                    onOpenSpambox = {
                        if (backStack.lastOrNull() !is SpamboxKey) {
                            backStack.add(SpamboxKey)
                        }
                    },
                    // S10/T10.5:多选工具条的单选"加联系人"(旧 select_menu
                    // action_add_contact → UIIntents.launchAddContactActivity)。
                    onAddContact = { destination ->
                        UIIntents.get().launchAddContactActivity(activity, destination)
                    },
                    // S4 对齐修复:Compose 列表维护"停在最新"标志;置 true 时照旧
                    // handleMessagesSeen(ConversationListData.java:200-209 → 全局 SEEN 写 +
                    // 通知刷新)。
                    // S13②:markAllMessagesAsSeen 改经 ConversationRepository 的 SEEN-only
                    // 直写 + refreshAfterMarkAllSeen(旧 BugleNotifications.markAllMessagesAsSeen
                    // 直连体随 legacy 读库/构建链在 ② 删除,溯源锚见 ScrolledToNewestSeen)。
                    onScrolledToNewestChanged = { scrolledToNewest ->
                        // S13③:DataModel 焦点态直取改 ConversationFocusState
                        // (写先于 SEEN 触发的现序保留)。
                        dev.bipinnatus.messaging.core.data.ConversationFocusState
                            .setConversationListScrolledToNewestConversation(scrolledToNewest)
                        if (scrolledToNewest) {
                            ScrolledToNewestSeen.markAllMessagesSeen(activity)
                        }
                    },
                )
                // U7(message_search):搜索目的地(messageSearchEntries 与列表目的地同
                // entryProvider 聚合;打开命中会话携锚消息 id(U7-b)走
                // launchConversationActivityFocusMessage 的专用落点,系统返回仍回到搜索结果)。
                messageSearchEntries(
                    onOpenResult = { conversationId, messageId ->
                        UIIntents.get().launchConversationActivityFocusMessage(
                            activity, conversationId, messageId,
                        )
                    },
                    // 搜索屏非根目的地:返回 = 出栈(根判定在 conversationListEntries 的接线)。
                    onBack = { backStack.removeLastOrNull() },
                    // 方向 B:空态底部「搜索设置」→ 通用设置页的搜索分组(同一 SettingsActivity 栈面)。
                    onOpenSearchSettings = {
                        UIIntents.get().launchApplicationSettingsActivity(activity, false)
                    },
                )
                // u9 T4:垃圾箱目的地(spamboxEntries 同聚合;非根目的地,返回 = 出栈)。
                spamboxEntries(
                    onBack = { backStack.removeLastOrNull() },
                )
            },
        )
    }
}
