package dev.bipinnatus.messaging.feature.widgets

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.Message
import kotlinx.coroutines.flow.collectLatest

/**
 * 单会话小部件(S5,Glance;legacy WidgetConversationProvider 的现代替换面)。
 * 绑定会话 = 配置页(S3b 已翻转的 WidgetPickConversationActivity)写入的
 * DataStore 绑定(S7a/P6 起真相源;键 "widget_conversation_id_<appWidgetId>",
 * 由 PrefsMigrator 从 legacy "bugle_widgets" 一次性迁入)。
 */
class GlanceConversationWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val appWidgetId = (id as? androidx.glance.appwidget.AppWidgetId)?.appWidgetId
            ?: android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID
        // S7a/P6: 绑定真相源迁 DataStore(PrefsMigrator 迁入;WidgetPick 写点同步双写,
        // legacy "bugle_widgets" 文件仍由镜像保持至 S7b 删 WidgetConversationProvider)。
        val conversationId = conversationWidgetBindings(context).widgetConversationId(appWidgetId)
        val repository = conversationRepository(context)
        if (conversationId == null) {
            provideContent { UnboundContent() }
            return
        }
        repository.observeMessages(conversationId)
            .collectLatest { messages ->
                provideContent {
                    ConversationContent(conversationId, messages.take(5).asReversed())
                }
            }
    }
}

@Composable
private fun UnboundContent() {
    Column(
        modifier = GlanceModifier.fillMaxSize().background(Color.White).padding(8.dp),
    ) {
        Text(text = "Messaging", style = TextStyle(fontWeight = FontWeight.Bold))
        Text(text = "请打开小部件配置选择会话")
    }
}

@Composable
private fun ConversationContent(conversationId: String, messages: List<Message>) {
    Column(
        modifier = GlanceModifier.fillMaxSize().background(Color.White)
            .cornerRadius(12.dp).padding(8.dp)
            .clickable(actionRunCallback<OpenConversationAction>(
                parameters = actionParametersOf(
                    OpenConversationAction.KEY_CONVERSATION_ID to conversationId,
                ),
            )),
    ) {
        messages.forEach { message ->
            Row(modifier = GlanceModifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Text(
                    text = if (message.state.isOutgoing) "我: " else "",
                    style = TextStyle(fontWeight = FontWeight.Medium),
                )
                Text(text = message.text ?: "[多媒体消息]", maxLines = 2)
            }
        }
        if (messages.isEmpty()) {
            Text(text = "暂无消息")
        }
    }
}

/** 单会话小部件接收器(manifest 注册;configure = 旧 WidgetPickConversationActivity)。 */
class GlanceConversationWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GlanceConversationWidget()
}
