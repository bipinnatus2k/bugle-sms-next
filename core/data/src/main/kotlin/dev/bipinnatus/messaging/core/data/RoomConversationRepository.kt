package dev.bipinnatus.messaging.core.data

import dev.bipinnatus.messaging.core.data.dao.ConversationDao
import dev.bipinnatus.messaging.core.data.mapping.toConversation
import dev.bipinnatus.messaging.core.data.mapping.toDraft
import dev.bipinnatus.messaging.core.data.mapping.toMessage
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.Conversation
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.Draft
import dev.bipinnatus.messaging.core.domain.Message
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * [ConversationRepository] 的 Room 实现(phase-2 X3)。
 *
 * 数据源 = X1 的 BugleDatabase(DAO 见 [ConversationDao],语义行号集中在 DAO KDoc);
 * Flow 冷流由 Room InvalidationTracker 驱动,写路径(旧 Action / 后续 X4 Sync)对表
 * 的任何提交都会重放查询,取代旧 MessagingContentProvider.notify* → ContentObserver
 * → BoundCursorLoader 的通知链。
 *
 * 排序/过滤契约在 DAO SQL 里完成(列表 sort_timestamp DESC + 空会话过滤 + 归档过滤;
 * 消息流 received_timestamp DESC 新→旧 + 剔除草稿),本类只做映射与不可入域行的剔除
 * (toMessage/toConversation 返回 null 的行直接跳过,不猜测、不降级——X1 约定)。
 */
class RoomConversationRepository(private val database: BugleDatabase) : ConversationRepository {

    private val dao: ConversationDao = database.conversationDao()

    override fun observeConversations(archiveMode: ArchiveMode): Flow<List<Conversation>> =
        dao
            .observeConversationListRows(archiveStatus = if (archiveMode == ArchiveMode.ARCHIVED) 1 else 0)
            .map { rows -> rows.mapNotNull { it.toConversation() } }

    override fun observeMessages(conversationId: String): Flow<List<Message>> {
        // 领域 id 由旧行 id 派生(String 化的整型);不可解析的 id 无对应行,发空列表。
        val rowId = conversationId.toLongOrNull() ?: return flowOf(emptyList())
        return dao
            .observeMessageRows(rowId)
            .map { rows -> rows.mapNotNull { it.toMessage() } }
    }

    override fun observeDraft(conversationId: String): Flow<Draft?> {
        val rowId = conversationId.toLongOrNull() ?: return flowOf(null)
        return dao
            .observeDraftPartRows(rowId)
            .map { rows -> rows.toDraft(conversationId) }
    }
}
