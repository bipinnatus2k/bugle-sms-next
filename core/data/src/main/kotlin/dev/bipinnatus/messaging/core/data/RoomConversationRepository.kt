package dev.bipinnatus.messaging.core.data

import android.util.Log
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.flatMap
import androidx.room.withTransaction
import dev.bipinnatus.messaging.core.data.dao.ConversationDao
import dev.bipinnatus.messaging.core.data.dao.MessageRowWithParts
import dev.bipinnatus.messaging.core.data.di.ConversationFocusWrites
import dev.bipinnatus.messaging.core.data.di.DestinationBlockedToasts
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
import dev.bipinnatus.messaging.core.domain.Message
import dev.bipinnatus.messaging.core.domain.MessagingNotifier
import dev.bipinnatus.messaging.core.domain.MessageStreamOrder
import dev.bipinnatus.messaging.core.domain.MessageWindow
import dev.bipinnatus.messaging.core.domain.MessageWindowRequest
import dev.bipinnatus.messaging.core.domain.ConversationWindowRepository
import dev.bipinnatus.messaging.core.domain.Participant
import dev.bipinnatus.messaging.core.domain.SelfSubscription
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import dev.bipinnatus.messaging.core.data.subscription.ActiveSubscriptionsSource
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * [ConversationRepository] 的 Room 实现(X3 读 + S12 列表写族直写)。
 *
 * **读路径**:数据源 = X1 的 BugleDatabase(DAO 见 [ConversationDao],语义行号集中在 DAO
 * KDoc);Flow 冷流由 Room InvalidationTracker 驱动,写路径(编排器直写)对表的任何提交
 * 都会重放查询,取代旧 MessagingContentProvider.notify* → ContentObserver
 * → BoundCursorLoader 的通知链。排序/过滤契约在 DAO SQL 里完成(列表 sort_timestamp DESC +
 * 空会话过滤 + 归档过滤;消息流 received_timestamp DESC 新→旧 + 剔除草稿),本类只做映射
 * 与不可入域行的剔除(toMessage / toConversation / toConversationListItem / toDraft
 * 返回 null 的行直接跳过,不猜测、不降级——X1 约定)。
 *
 * **写路径(S12,ADR-0001 绞杀收官面)**:列表写族(归档/删除/已读/聚焦/拉黑)经
 * [SyncConversationOrchestrator] 的 Room 直写 + [TelephonySmsGateway] 的 telephony 副
 * 作用 + [MessagingNotifier] 的通知面——旧 `LegacyConversationOperations` 委托缝
 * (:app LegacyConversationModule → BugleDatabaseOperations 原始 SQL)整体退役,与旧 UI
 * 完全同形态:AbstractConversationListActivity 在主线程直接调 `DeleteConversationAction
 * .deleteConversation` 等入队入口(:132-157),实际事务在工作线程跑;本类以
 * withContext(Dispatchers.IO) 保持同一调度域。列表刷新不靠本类——写侧表提交天然触发
 * 上方 Flow 重放。
 */

/** 真机测量桩 tag(临时:markConversationRead 各腿计时,量完连桩移除)。 */
private const val PERF_TAG = "ConvEntryPerf"

class RoomConversationRepository(
    private val database: BugleDatabase,
    private val activeSubscriptions: ActiveSubscriptionsSource,
    /** 写路径编排器(S9/T3.1 会话创建 + S12 会话列表写族;单例,写机械同体)。 */
    private val ops: SyncConversationOrchestrator,
    private val gateway: TelephonySmsGateway,
    private val notifier: MessagingNotifier,
    /** 聚焦写入与拉黑 toast(:app UI 写腿;S12 增量,S14/T14.5 拆缝后各归其位)。 */
    private val focusWrites: ConversationFocusWrites,
    private val destinationBlockedToasts: DestinationBlockedToasts,
) : ConversationRepository, ConversationWindowRepository {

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
        val rowId = conversationId.toLongOrNull() ?: return flowOf(PagingData.empty())        // S10/T10.2:同 observeMessages 的行集/契约,分页窗口化交给 room-paging;
        // 附件/文本经 @Relation 页内装配(DAO KDoc),flatMap 空丢不可入域行(同 T10.1)。
        // 快滚条适配(fastscroll + paging):enablePlaceholders=true 让 LazyPagingItems
        // 的行数 = 全量行数(Room 的 COUNT 填充 itemsBefore/After),滚动条 thumb 的
        // 分母不再随分页加载进度增长(旧配置 thumb 逐页重算漂移);jumpThreshold 配合
        // Room PagingSource 的 getRefreshKey——快滚条拖拽落点远超已装载窗口时,环绕
        // 落点重开代际加载,而非从当前窗口逐页逼近。
        return Pager<Int, MessageRowWithParts>(
            config = PagingConfig(
                pageSize = 60,
                // 真机反馈(2026-10-27):默认 initialLoadSize = 3×pageSize = 180 行,
                // 占位符元数据随首载才到,"加载中"窗口 = 首载时长——首载瘦身为单页,
                // 先出画面,余量靠 preload 链式补齐(jumpThreshold 快滚语义不变)。
                initialLoadSize = 60,
                enablePlaceholders = true,
                jumpThreshold = 5 * 60,
            ),
            pagingSourceFactory = {
                // 真机测量桩(临时,量完移除):首载计时包装——区分"load() 根本没被调度"
                // (begin 迟到)与"load 的 SQL 慢"(begin 早、end 迟),定位进场 8s 停摆。
                Log.i(PERF_TAG, "pager.source.created rowId=$rowId")
                ConvEntryPerfPagingSource(dao.pagingMessageRows(rowId)) { label ->
                    Log.i(PERF_TAG, label)
                }
            },
        ).flow.map { data ->
            data.flatMap { row ->
                row.toMessage()?.let { listOf(it) } ?: emptyList()
            }
        }
    }

    /**
     * 会话页移植 14 票:窗口读实现(语义锚 = 上游 `ConversationsRepository
     * .getConversationMessages(conversationId, windows)`):
     * - `requests` 的每次发射触发一次窗口重查,后到请求取消前一个未完成查询
     *   (`flatMapLatest`);
     * - 行集/过滤/断序与分页流同源(DAO 查询复用同一谓词与 `(received_timestamp, _id)`);
     * - `hasOlder/hasNewer` 用多取一行证明,多余行在此丢弃;
     * - 返回行恒为旧→新;窗口未覆盖最新时 `latestMessage` 给出当前最新一条。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeMessagesWindow(
        conversationId: String,
        requests: Flow<MessageWindowRequest>,
    ): Flow<MessageWindow> {
        val rowId = conversationId.toLongOrNull()
            ?: return requests.map { request ->
                MessageWindow(request = request, messages = emptyList(), hasOlder = false)
            }

        return requests.flatMapLatest { request ->
            when (request) {
                is MessageWindowRequest.Newest -> observeNewestWindow(rowId, request)
                is MessageWindowRequest.Around -> observeAroundWindow(rowId, request)
            }
        }
    }

    private fun observeNewestWindow(
        rowId: Long,
        request: MessageWindowRequest.Newest,
    ): Flow<MessageWindow> {
        return dao.observeNewestMessageRows(rowId, request.size + 1).map { rows ->
            val hasOlder = rows.size > request.size
            val kept = if (hasOlder) rows.dropLast(1) else rows

            MessageWindow(
                request = request,
                messages = kept.asReversed().mapNotNull { it.toMessage() },
                hasOlder = hasOlder,
            )
        }
    }

    private fun observeAroundWindow(
        rowId: Long,
        request: MessageWindowRequest.Around,
    ): Flow<MessageWindow> {
        val positionRowId = request.position.messageId.toLongOrNull()
            ?: return flowOf(
                MessageWindow(request = request, messages = emptyList(), hasOlder = false),
            )
        val timestamp = request.position.receivedTimestamp

        return combine(
            dao.observeMessageRowsUpTo(rowId, timestamp, positionRowId, request.olderSize + 1),
            dao.observeMessageRowsNewerThan(rowId, timestamp, positionRowId, request.newerSize + 1),
            dao.observeNewestMessageRows(rowId, 1),
        ) { olderRows, newerRows, newestRows ->
            val hasOlder = olderRows.size > request.olderSize
            val older = if (hasOlder) olderRows.dropLast(1) else olderRows
            val hasNewer = newerRows.size > request.newerSize
            val newer = if (hasNewer) newerRows.dropLast(1) else newerRows

            MessageWindow(
                request = request,
                messages = older.asReversed().mapNotNull { it.toMessage() } +
                    newer.mapNotNull { it.toMessage() },
                hasOlder = hasOlder,
                hasNewer = hasNewer,
                latestMessage = if (hasNewer) newestRows.firstOrNull()?.toMessage() else null,
            )
        }
    }

    override suspend fun readMessageStreamOrder(
        conversationId: String,
    ): List<MessageStreamOrder> {
        // 领域 id 由旧行 id 派生(String 化的整型);不可解析的 id 无对应行,发空序。
        val rowId = conversationId.toLongOrNull() ?: return emptyList()
        return dao.readMessageStreamOrderRows(rowId).map { row ->
            MessageStreamOrder(
                messageId = row.messageId.toString(),
                receivedTimestamp = row.receivedTimestamp ?: 0L,
            )
        }
    }

    override fun observeDraft(conversationId: String): Flow<Draft?> {
        val rowId = conversationId.toLongOrNull() ?: return flowOf(null)
        return dao
            .observeDraftPartRows(rowId)
            .map { rows -> rows.toDraft(conversationId) }
    }

    // S12 修复:归档写必须包在 Room 事务内。编排器是 `openHelper.writableDatabase`
    // 的裸 `execSQL`(SyncConversationOrchestrator KDoc :23 的纪律:"全部方法要求运行在
    // Room 事务内");而 Room 2.8 的 `InvalidationTracker.refreshVersionsAsync()` 只在
    // `RoomDatabase.internalEndTransaction()` 里调用——裸 execSQL 不经过 begin/end 事务,
    // 观察者不会被通知,会话列表 Flow/PagingSource 不会失效重放(实测:裸写后列表查询无
    // 第二次发射)。包 `withTransaction` 后,提交即触发失效→`pagedItems` 重发→行移除。
    override suspend fun archiveConversation(conversationId: String) {
        val rowId = conversationId.toLongOrNull() ?: return
        withContext(Dispatchers.IO) {
            database.withTransaction { ops.archiveConversation(rowId, archived = true) }
        }
    }

    override suspend fun unarchiveConversation(conversationId: String) {
        val rowId = conversationId.toLongOrNull() ?: return
        withContext(Dispatchers.IO) {
            database.withTransaction { ops.archiveConversation(rowId, archived = false) }
        }
    }

    override suspend fun deleteConversations(conversations: List<ConversationDeletion>) {
        // 旧多选删除就是逐会话入队(AbstractConversationListActivity.java:132-140 的
        // for 循环);顺序照旧,不并行、不合并。
        conversations.forEach { deletion -> deleteConversation(deletion) }
    }

    /**
     * 单会话删除(S12:旧 LegacyConversationOperationsImpl.deleteConversation =
     * DeleteConversationAction.doBackgroundWork :58-160 收口,顺序零漂移):本地删
     * ([SyncConversationOrchestrator.deleteConversation] 事务,含 cutoff/草稿语义)→
     * 静默通知刷新 → telephony 删线程(无效 thread id 走逐消息删兜底)→ 删会话通知渠道。
     * 小部件播发腿已随 L2.2 widget 四件套删除。
     */
    private suspend fun deleteConversation(deletion: ConversationDeletion) =
        withContext(Dispatchers.IO) {
            val conversationId = deletion.conversationId
            // 不可解析的 id 无对应行:本地删必 false,与旧码同走"早退"腿(telephony/
            // 渠道腿都不执行);空 id 的旧 LogUtil 噪音不搬(T3.2 同理由)。
            val rowId = conversationId.toLongOrNull() ?: return@withContext

            val threadId = ops.threadIdForConversation(rowId)

            if (!ops.deleteConversation(rowId, deletion.cutoffTimestampMillis)) {
                return@withContext
            }
            notifier.updateMessages(silent = true)

            if (threadId >= 0) {
                gateway.deleteTelephonyThread(threadId, deletion.cutoffTimestampMillis)
            } else {
                // 会话未关联有效 telephony 线程(Uncommon,如 Unknown Sender 会话):
                // 逐消息删兜底(旧 deleteConversationMessagesFromTelephony :130-160)。
                // **零漂移怪状**:旧兜底本就在本地删成功之后执行——此刻消息行已删,
                // 读取恒空表,该腿实际 no-op(原 DeleteConversationAction 同序);腿形状
                // 原样保留,修复属行为变更另票。
                ops.conversationTelephonyMessageUris(rowId).forEach { uri ->
                    gateway.deleteTelephonyMessage(uri)
                }
            }

            notifier.deleteConversationChannel(conversationId)
        }

    override suspend fun markConversationRead(conversationId: String) {
        withContext(Dispatchers.IO) {
            // 旧 MarkAsReadAction.executeAction :52-91 顺序(DB/telephony 两腿零漂移);
            // 通知腿为登记差异④:旧 BugleNotifications.update(false, UPDATE_ALL) →
            // notifier.refreshAfterMarkRead(S4 现代等价面 = 单会话 cancel + 静默重建)。
            // telephony 已读回写 → 本地 READ/SEEN 置 1 → 通知刷新(清已失效通知)。
            Log.i(PERF_TAG, "markRead.begin") // 真机测量桩(临时,量完移除)
            val rowId = conversationId.toLongOrNull() ?: run {
                Log.i(PERF_TAG, "markRead.skip-unresolvable-id")
                return@withContext
            }
            val threadId = ops.threadIdForConversation(rowId)
            if (threadId != -1L) {
                gateway.markThreadRead(threadId, Long.MAX_VALUE)
            }
            Log.i(PERF_TAG, "markRead.telephony.done threadId=$threadId")
            // 见 archiveConversation 注:裸 execSQL 不触发失效,包事务才会重放列表
            // (read 投影来自 conversation_list_view 的 messages JOIN)。
            database.withTransaction {
                // 事务块首行 = 事务已到手:begin→txAcquired 的间隔是排队等事务调度/写锁,
                // txAcquired→done 才是 UPDATE 本身(2026-10-28 WAL 后仍 8.4s,拆分用)。
                Log.i(PERF_TAG, "markRead.txAcquired")
                ops.markConversationMessagesRead(rowId)
                Log.i(PERF_TAG, "markRead.execSQL.done")
            }
            Log.i(PERF_TAG, "markRead.roomTx.done") // 此 UPDATE 即分页失效源
            notifier.refreshAfterMarkRead(conversationId)
            Log.i(PERF_TAG, "markRead.end")
        }
    }

    /**
     * 全部消息置已见(S13②:旧 BugleNotifications.markAllMessagesAsSeen =
     * markMessagesSeenInDatabase(null),BugleNotifications.kt:840-865 忠实移植,裁定
     * (a)):SEEN-only 全局 UPDATE(seen!=1 谓词),**read 列不动**——与
     * [markConversationRead] 的 read+seen 双置显式区分(防 conflation:read 锚下列表
     * 进入不清通知,S11/T11.5)。写事务包裹(见 archiveConversation 注:失效腿);
     * 尾腿通知刷新(旧 :863)= notifier.refreshAfterMarkAllSeen(静默重建保 read=0 行)。
     * 不触 telephony 网关(旧 SEEN 写无 telephony 腿)。
     */
    override suspend fun markAllMessagesSeen() {
        withContext(Dispatchers.IO) {
            database.withTransaction { ops.markAllMessagesSeen() }
            notifier.refreshAfterMarkAllSeen()
        }
    }

    /**
     * 单会话置已见(S13②:旧 markMessagesAsSeen(conversationId) 形态,同
     * BugleNotifications.kt:840-865;机械与 [markAllMessagesSeen] 同体)。id 不可解析 =
     * 无对应行,旧 UPDATE 谓词命中 0 行同效,刷新腿一并跳过(同 markConversationRead
     * 的早退序)。
     */
    override suspend fun markConversationMessagesSeen(conversationId: String) {
        withContext(Dispatchers.IO) {
            val rowId = conversationId.toLongOrNull() ?: return@withContext
            database.withTransaction { ops.markConversationMessagesSeen(rowId) }
            notifier.refreshAfterMarkAllSeen()
        }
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
        // .getOrCreateConversationFromRecipients] 的 Room 事务直写。IO 调度域保持
        // (旧 ActionService 工作线程语义)。threadId 建失败抛 IllegalStateException
        // (与旧 monitor 失败回调对齐)。
        withContext(Dispatchers.IO) {
            ops.getOrCreateConversationFromRecipients(recipients)?.toString()
                ?: throw IllegalStateException("getOrCreateConversation failed")
        }

    override suspend fun setConversationFocus(conversationId: String) {
        // S12:DataModel 内存抑制态(非 DB),经聚焦写缝委托(旧 DataModel:56-58)。
        focusWrites.setFocusedConversation(conversationId)
    }

    override suspend fun unsetConversationFocus() {
        focusWrites.setFocusedConversation(null)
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
    ) = withContext(Dispatchers.IO) {
        // 旧 UpdateDestinationBlockedAction.executeAction :107-125 零漂移:participants
        // 全行置位 → 会话联动归档/取消归档(archive 直写同形状);toast 主线程 post
        // (经 UiReads 缝,文案在 :app)。写机械同 archiveConversation:必须包 Room 事务
        // 才会触发 Flow/PagingSource 失效重放。
        database.withTransaction {
            ops.setDestinationBlocked(destination, blocked)
            val rowId = when (conversationId) {
                null -> ops.conversationFromOtherParticipantDestination(destination)
                else -> conversationId.toLongOrNull()
            }
            rowId?.let { ops.archiveConversation(it, blocked) }
        }
        destinationBlockedToasts.showDestinationBlockedToast(blocked)
    }
}

/**
 * 真机测量桩(临时,量完移除):消息分页源的计时包装——load() 起止打点,
 * 跳跃语义(jumpingSupported)从 Room 源透传,保证 jumpThreshold 快滚不变。
 */
private class ConvEntryPerfPagingSource(
    private val delegate: PagingSource<Int, MessageRowWithParts>,
    private val log: (String) -> Unit,
) : PagingSource<Int, MessageRowWithParts>() {
    override val jumpingSupported: Boolean
        get() = delegate.jumpingSupported

    init {
        // Pager 只在本包装器上注册 InvalidatedCallback;delegate(Room 源)失效时若不
        // 转发,代际永不前进——新消息落库后会话页不刷新,退出重进才可见。
        delegate.registerInvalidatedCallback { invalidate() }
    }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, MessageRowWithParts> {
        log("pager.load.begin ${params::class.simpleName} key=${params.key}")
        val result = delegate.load(params)
        log("pager.load.end ${params::class.simpleName} page=${(result as? LoadResult.Page)?.data?.size}")
        return result
    }

    override fun getRefreshKey(state: PagingState<Int, MessageRowWithParts>): Int? =
        delegate.getRefreshKey(state)
}
