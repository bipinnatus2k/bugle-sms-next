package dev.bipinnatus.messaging.core.data

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.flatMap
import dev.bipinnatus.messaging.core.data.dao.ConversationDao
import dev.bipinnatus.messaging.core.data.mapping.toConversation
import dev.bipinnatus.messaging.core.data.mapping.toConversationListItem
import dev.bipinnatus.messaging.core.data.mapping.toDraft
import dev.bipinnatus.messaging.core.data.mapping.toMessage
import dev.bipinnatus.messaging.core.data.mapping.toParticipant
import dev.bipinnatus.messaging.core.domain.ArchiveMode
import dev.bipinnatus.messaging.core.domain.Conversation
import dev.bipinnatus.messaging.core.domain.ConversationDeletion
import dev.bipinnatus.messaging.core.domain.ConversationListItem
import dev.bipinnatus.messaging.core.domain.ConversationOptions
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import dev.bipinnatus.messaging.core.domain.Draft
import dev.bipinnatus.messaging.core.domain.LegacyConversationOperations
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.Participant
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import dev.bipinnatus.messaging.core.data.subscription.ActiveSubscriptionsSource
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * [ConversationRepository] 的 Room 实现(X3 读 + phase-5 U1 列表写委托)。
 *
 * **读路径**:数据源 = X1 的 BugleDatabase(DAO 见 [ConversationDao],语义行号集中在 DAO
 * KDoc);Flow 冷流由 Room InvalidationTracker 驱动,写路径(旧 Action / 后续 X4 Sync)对
 * 表的任何提交都会重放查询,取代旧 MessagingContentProvider.notify* → ContentObserver
 * → BoundCursorLoader 的通知链。排序/过滤契约在 DAO SQL 里完成(列表 sort_timestamp DESC +
 * 空会话过滤 + 归档过滤;消息流 received_timestamp DESC 新→旧 + 剔除草稿),本类只做映射
 * 与不可入域行的剔除(toMessage / toConversation / toConversationListItem / toDraft
 * 返回 null 的行直接跳过,不猜测、不降级——X1 约定)。
 *
 * **写路径(U1)**:四个列表操作**原样入队旧 Action**——委托 [LegacyConversationOperations]
 * (:core:domain 缝,:app 的 `LegacyConversationModule` 绑定实现,逐行调旧 Action 公开静态
 * 入口,行号锚在那边)。与旧 UI 完全同形态:AbstractConversationListActivity 在主线程直接
 * 调 `DeleteConversationAction.deleteConversation` 等入队入口(:132-157),实际事务在
 * ActionService 工作线程跑;本类保持同一异步语义,suspend 只为 Phase 7 换 Room 直写时
 * 调用面不变。列表刷新不靠本类——旧 action 的表提交天然触发上方 Flow 重放。
 */
class RoomConversationRepository(
    private val database: BugleDatabase,
    private val legacy: LegacyConversationOperations,
    private val activeSubscriptions: ActiveSubscriptionsSource,
    /**
     * S9/T3.1:发送链会话创建的编排器(写机械与 sync/接收链同一移植体;单例——发送链
     * 旧无 ThreadInfoCache 缓存,单例缓存与库一致,仅性能面)。
     */
    private val conversationCreator: SyncConversationOrchestrator,
) : ConversationRepository {

    private val dao: ConversationDao = database.conversationDao()

    override fun observeConversations(archiveMode: ArchiveMode): Flow<List<Conversation>> =
        dao
            .observeConversationListRows(archiveStatus = if (archiveMode == ArchiveMode.ARCHIVED) 1 else 0)
            .map { rows -> rows.mapNotNull { it.toConversation() } }

    override fun observeConversationListItems(archiveMode: ArchiveMode): Flow<List<ConversationListItem>> =
        dao
            .observeConversationListRows(archiveStatus = if (archiveMode == ArchiveMode.ARCHIVED) 1 else 0)
            .map { rows -> rows.mapNotNull { it.toConversationListItem() } }

    /**
     * S10/T10.1:列表分页读面。数据源与 [observeConversationListItems] 同一视图查询
     * (SQL 见 [ConversationDao.pagingConversationListRows]);页窗口 = room-paging 的
     * LIMIT/OFFSET。占位符关闭(列表 UI 按 itemKey 直接键控,无跳转需求);pageSize 60
     * 为列表行的粗页(行模型轻,首屏 initialLoadSize=3×60 覆盖满屏仍有余)。
     */
    override fun observeConversationListItemsPaged(
        archiveMode: ArchiveMode,
    ): Flow<PagingData<ConversationListItem>> =
        Pager(
            config = PagingConfig(pageSize = 60, enablePlaceholders = false),
            pagingSourceFactory = {
                dao.pagingConversationListRows(
                    archiveStatus = if (archiveMode == ArchiveMode.ARCHIVED) 1 else 0,
                )
            },
        ).flow.map { data ->
            // PagingData 元素非空(T : Any),mapNotNull 扩展不存在——flatMapConcat
            // 空丢弃行,与 List 版 mapNotNull 的 X1 剔除约定同语义。
            data.flatMap { row ->
                row.toConversationListItem()?.let { listOf(it) } ?: emptyList()
            }
        }

    override fun observeMessages(conversationId: String): Flow<List<Message>> {
        // 领域 id 由旧行 id 派生(String 化的整型);不可解析的 id 无对应行,发空列表。
        val rowId = conversationId.toLongOrNull() ?: return flowOf(emptyList())
        // S3a:消息行 + 非文本部件行双流合并,附件在仓库层按 message_id 归组进
        // [Message.attachments](任一流变化都会重放,Room 失效驱动两表同一会话)。
        return kotlinx.coroutines.flow.combine(
            dao.observeMessageRows(rowId),
            dao.observeAttachmentPartRows(rowId),
        ) { rows, attachmentRows ->
            val byMessage = attachmentRows.groupBy { it.messageId }
            rows.mapNotNull { row ->
                row.toMessage()?.copy(
                    attachments = (byMessage[row.message.id] ?: emptyList()).map {
                        dev.bipinnatus.messaging.core.domain.MessageAttachment(
                            uri = it.contentUri,
                            contentType = it.contentType,
                        )
                    },
                )
            }
        }
    }

    override fun observeMessagesPaged(conversationId: String): Flow<PagingData<Message>> {
        // 领域 id 由旧行 id 派生(String 化的整型);不可解析的 id 无对应行,发空流。
        val rowId = conversationId.toLongOrNull() ?: return flowOf(PagingData.empty())
        // S10/T10.2:同 observeMessages 的行集/契约,分页窗口化交给 room-paging;
        // 附件/文本经 @Relation 页内装配(DAO KDoc),flatMap 空丢不可入域行(同 T10.1)。
        return Pager(
            config = PagingConfig(pageSize = 60, enablePlaceholders = false),
            pagingSourceFactory = { dao.pagingMessageRows(rowId) },
        ).flow.map { data ->
            data.flatMap { row ->
                row.toMessage()?.let { listOf(it) } ?: emptyList()
            }
        }
    }

    override fun observeDraft(conversationId: String): Flow<Draft?> {
        val rowId = conversationId.toLongOrNull() ?: return flowOf(null)
        return dao
            .observeDraftPartRows(rowId)
            .map { rows -> rows.toDraft(conversationId) }
    }

    override suspend fun archiveConversation(conversationId: String) {
        legacy.archiveConversation(conversationId)
    }

    override suspend fun unarchiveConversation(conversationId: String) {
        legacy.unarchiveConversation(conversationId)
    }

    override suspend fun deleteConversations(conversations: List<ConversationDeletion>) {
        // 旧多选删除就是逐会话入队(AbstractConversationListActivity.java:132-140 的
        // for 循环);顺序照旧,不并行、不合并。
        conversations.forEach { deletion ->
            legacy.deleteConversation(deletion.conversationId, deletion.cutoffTimestampMillis)
        }
    }

    override suspend fun markConversationRead(conversationId: String) {
        legacy.markConversationRead(conversationId)
    }

    override fun observeConversationTitle(conversationId: String): Flow<String?> =
        dao.observeTitleParticipants(conversationId).map { rows ->
            val names = rows.mapNotNull {
                it.fullName ?: it.displayDestination ?: it.normalizedDestination
            }
            when (names.size) {
                0 -> null
                1 -> names.single()
                else -> names.joinToString(", ")
            }
        }

    override fun observeActiveSelfSubscriptions(): Flow<List<SelfSubscription>> =
        dao.observeSelfParticipantRows().map { rows ->
            // 旧 isActiveSubscription 语义:sub_id ∈ 系统活动订阅集合(见 DAO KDoc 的
            // B1 修复说明——数据源是全局 self,不按会话过滤)。
            val active = activeSubscriptions.activeSubIds()
            rows.filter { it.subId in active }
                .map { SelfSubscription(it.subId, it.subscriptionName) }
        }

    override suspend fun getOrCreateConversation(recipients: List<String>): String =
        // S9/T3.1:写侧收口——会话创建经 [SyncConversationOrchestrator
        // .getOrCreateConversationFromRecipients] 的 Room 事务直写,不再委托 legacy。
        // IO 调度域保持(旧 ActionService 工作线程语义;LegacyConversationOperationsImpl
        // 原有的 IO 协程腿同形)。threadId 建失败抛 IllegalStateException(与旧 monitor
        // 失败回调对齐,LegacyConversationModule 同款)。
        withContext(Dispatchers.IO) {
            conversationCreator.getOrCreateConversationFromRecipients(recipients)?.toString()
                ?: throw IllegalStateException("getOrCreateConversation failed")
        }

    override suspend fun setConversationFocus(conversationId: String) {
        legacy.setConversationFocus(conversationId)
    }

    override suspend fun unsetConversationFocus() {
        legacy.unsetConversationFocus()
    }

    override fun observeConversationParticipants(conversationId: String): Flow<List<Participant>> =
        dao
            .observeConversationParticipantRows(conversationId)
            .map { rows -> rows.mapNotNull { it.toParticipant() } }

    override fun observeConversationSelfParticipants(conversationId: String): Flow<List<Participant>> =
        dao
            .observeConversationSelfParticipantRows(conversationId)
            .map { rows -> rows.mapNotNull { it.toParticipant() } }

    override fun observeBlockedParticipants(): Flow<List<Participant>> =
        dao
            .observeBlockedParticipantRows()
            .map { rows -> rows.mapNotNull { it.toParticipant() } }

    override fun observeConversationOptions(conversationId: String): Flow<ConversationOptions?> =
        dao.observeConversationOptionsRow(conversationId).map { row ->
            // 行 id 不可解析(理论上不可达:域 id 由行 id 派生)或行缺失 → null,
            // 不猜值(X1 约定;UI 以"未装载"呈现)。
            val rowId = row?.id ?: return@map null
            ConversationOptions(
                conversationId = rowId.toString(),
                archived = row.archiveStatus == 1,
                sortTimestamp = row.sortTimestamp ?: 0L,
            )
        }

    override suspend fun setDestinationBlocked(
        destination: String,
        blocked: Boolean,
        conversationId: String?,
    ) = legacy.setDestinationBlocked(destination, blocked, conversationId)
}
