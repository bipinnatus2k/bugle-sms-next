package dev.bipinnatus.messaging.feature.widgets

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import kotlinx.coroutines.flow.collectLatest

/**
 * 会话列表小部件(S5,Glance;legacy BugleWidgetProvider 的现代替换面)。
 * 数据 = [dev.bipinnatus.messaging.core.domain.ConversationRepository
 * .observeConversationListItems] 的 Room Flow——legacy/现代任何写库经失效桥
 * 重放,widget 实时刷新(等价旧 notifyConversationListChanged 广播链)。
 * 行点击经 [OpenConversationAction](ComponentName 字符串,模块不依赖 :app)。
 */
class GlanceConversationListWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val repository = conversationRepository(context)
        repository.observeConversationListItems(ArchiveMode.ACTIVE)
            .collectLatest { rows ->
                provideContent { ListContent(rows.filter { it.timestamp > 0 }.take(5)) }
            }
    }
}

@Composable
private fun ListContent(rows: List<ConversationListItem>) {
    Column(
        modifier = GlanceModifier.fillMaxSize().background(Color.White).padding(8.dp),
    ) {
        Text(
            text = "Messaging",
            style = TextStyle(fontWeight = FontWeight.Bold),
            modifier = GlanceModifier.fillMaxWidth().padding(bottom = 4.dp),
        )
        if (rows.isEmpty()) {
            Text(text = "暂无会话")
        } else {
            rows.forEach { row ->
                Row(
                    modifier = GlanceModifier.fillMaxWidth().padding(vertical = 4.dp)
                        .clickable(androidx.glance.appwidget.action.actionRunCallback<
                            OpenConversationAction>(
                            parameters = actionParametersOf(
                                OpenConversationAction.KEY_CONVERSATION_ID to row.id,
                            ),
                        )),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = GlanceModifier.defaultWeight()) {
                        Text(
                            text = row.name
                                ?: row.otherParticipantNormalizedDestination.orEmpty(),
                            style = TextStyle(fontWeight = FontWeight.Medium),
                            maxLines = 1,
                        )
                        row.displaySnippet?.let {
                            Text(text = it, maxLines = 1)
                        }
                    }
                }
            }
        }
        Spacer(modifier = GlanceModifier.height(4.dp))
    }
}

/** 打开指定会话(显式 ComponentName,extra 与 UIIntents.UI_INTENT_EXTRA_CONVERSATION_ID 一致)。 */
class OpenConversationAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val conversationId = parameters[KEY_CONVERSATION_ID] ?: return
        val intent = Intent().apply {
            component = ComponentName(
                context,
                "com.android.messaging.ui.conversation.ConversationActivity",
            )
            putExtra("conversation_id", conversationId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    companion object {
        val KEY_CONVERSATION_ID = ActionParameters.Key<String>("conversation_id")
    }
}

/** 列表小部件接收器(manifest 注册;宿主调度入口)。 */
class GlanceConversationListWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GlanceConversationListWidget()
}
