package dev.bipinnatus.messaging.feature.widgets

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import kotlinx.coroutines.flow.collectLatest
import androidx.core.net.toUri

/**
 * 会话列表小部件(S5,Glance;legacy BugleWidgetProvider 的现代替换面,对齐其
 * ListView 语义:可滚动、头像 + 名字 + 摘要)。
 * 数据 = [dev.bipinnatus.messaging.core.domain.ConversationRepository
 * .observeConversationListItems] 的 Room Flow——legacy/现代任何写库经失效桥
 * 重放,widget 实时刷新。头像在协程侧解码为 Bitmap(Glance ImageProvider 无
 * Uri 重载;photo thumbnail 本就是小图),失败回退首字母色块。
 */
class GlanceConversationListWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val repository = conversationRepository(context)
        repository.observeConversationListItems(ArchiveMode.ACTIVE)
            .collectLatest { all ->
                val rows = all.asSequence().filter { it.timestamp > 0 }
                    .take(WIDGET_MAX_ROWS)
                    .map { row ->
                        WidgetRow(
                            id = row.id,
                            name = row.name
                                ?: row.otherParticipantNormalizedDestination.orEmpty(),
                            snippet = row.displaySnippet,
                            avatar = loadAvatar(context, row.icon),
                        )
                    }
                    .toList()
                provideContent { ListContent(rows) }
            }
    }
}

@Composable
private fun ListContent(rows: List<WidgetRow>) {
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
            // 对齐旧 RemoteViews ListView:可滚动,不因高度截断。
            LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
                items(rows) { row -> ConversationRow(row) }
            }
        }
    }
}

@Composable
private fun ConversationRow(row: WidgetRow) {
    Row(
        modifier = GlanceModifier.fillMaxWidth().padding(vertical = 4.dp)
            .clickable(
                actionRunCallback<OpenConversationAction>(
                    parameters = actionParametersOf(
                        OpenConversationAction.KEY_CONVERSATION_ID to row.id,
                    ),
                ),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WidgetAvatar(name = row.name, avatar = row.avatar)
        Column(modifier = GlanceModifier.defaultWeight().padding(start = 8.dp)) {
            Text(
                text = row.name,
                style = TextStyle(fontWeight = FontWeight.Medium),
                maxLines = 1,
            )
            row.snippet?.let { Text(text = it, maxLines = 1) }
        }
    }
}

/** 头像:联系人照片;无图/失败回退首字母色块(Glance 渲染面自有实现,不共用 Compose 头像组件)。 */
@Composable
private fun WidgetAvatar(name: String?, avatar: Bitmap?) {
    if (avatar != null) {
        Image(
            provider = ImageProvider(avatar),
            contentDescription = null,
            modifier = GlanceModifier.size(36.dp),
        )
    } else {
        Box(
            modifier = GlanceModifier.size(36.dp)
                .cornerRadius(18.dp)
                .background(Color(0xFFD7E3F9)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = name?.trim()?.take(1)?.uppercase().orEmpty(),
                style = TextStyle(fontWeight = FontWeight.Bold),
            )
        }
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

/** widget 行载体(头像已解码;Glance ImageProvider 无 Uri 重载)。 */
private data class WidgetRow(
    val id: String,
    val name: String,
    val snippet: String?,
    val avatar: Bitmap?,
)

/** 联系人缩略图解码;失败 = null(首字母兜底)。 */
private fun loadAvatar(context: Context, photoUri: String?): Bitmap? {
    if (photoUri == null) return null
    return try {
        context.contentResolver.openInputStream(photoUri.toUri())?.use {
            BitmapFactory.decodeStream(it)
        }
    } catch (_: Exception) {
        null
    }
}

private const val WIDGET_MAX_ROWS = 30
