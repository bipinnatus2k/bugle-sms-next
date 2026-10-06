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
import dev.bipinnatus.messaging.core.designsystem.BugleTheme
import dev.bipinnatus.messaging.feature.conversationlist.ArchivedConversationListKey
import dev.bipinnatus.messaging.feature.conversationlist.ConversationListKey
import dev.bipinnatus.messaging.feature.conversationlist.conversationListEntries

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

        // P2:归档目的地可见性 → 宿主 ActionBar 标题切换(旧 ArchivedConversationListActivity
        // 的标题语义;不出栈即复位 app 名)。标题用 :feature:conversationlist 自持的
        // archived_list_title(与旧 archived_activity_title 同值——S7b 删 :legacy res 后
        // 由此串承接,S1 的"字符串归 feature 模块"纪律);Compose 顶栏不重复画
        // ——列表屏在非多选态本就无 TopAppBar,标题仍由宿主 decor 承载。读 backStack 尾元素
        // 是快照读,入栈/出栈都会重组复位。
        val topIsArchived = backStack.lastOrNull() is ArchivedConversationListKey
        (activity as? androidx.appcompat.app.AppCompatActivity)?.supportActionBar?.title =
            activity.getString(
                if (topIsArchived) {
                    dev.bipinnatus.messaging.feature.conversationlist.R.string.archived_list_title
                } else {
                    com.android.messaging.R.string.app_name
                },
            )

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
                            null /* activityOptions */, false /* withCustomTransition */)
                    },
                    onCreateConversation = {
                        UIIntents.get().launchCreateNewConversationActivity(activity, null)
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
                    // S10/T10.5:多选工具条的单选"加联系人"(旧 select_menu
                    // action_add_contact → UIIntents.launchAddContactActivity)。
                    onAddContact = { destination ->
                        UIIntents.get().launchAddContactActivity(activity, destination)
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
