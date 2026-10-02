package dev.bipinnatus.messaging.core.data

import android.database.sqlite.SQLiteException
import androidx.room.withTransaction
import dev.bipinnatus.messaging.core.data.dao.SyncDao
import dev.bipinnatus.messaging.core.data.dao.SyncMessageRow
import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import dev.bipinnatus.messaging.core.data.entity.MessageEntity
import dev.bipinnatus.messaging.core.data.entity.PartEntity
import dev.bipinnatus.messaging.core.data.sync.SyncConversationOrchestrator
import dev.bipinnatus.messaging.core.data.sync.SyncMmsText
import dev.bipinnatus.messaging.core.data.sync.SyncParticipant
import dev.bipinnatus.messaging.core.domain.MessageState
import dev.bipinnatus.messaging.core.domain.Protocol
import dev.bipinnatus.messaging.core.domain.SyncResult
import dev.bipinnatus.messaging.core.domain.SyncService
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.time.Clock
import kotlin.coroutines.CoroutineContext

/**
 * [SyncService] 的 Room 实现(phase-2 X4 + S6/C2)。控制流/状态机 = SyncMessagesAction 的
 * 三段移植(下称 Action.java,源 src/com/android/messaging/datamodel/action/
 * SyncMessagesAction.java):
 *  1. [sync] 入口:lowerBound 取 last_sync_time(Action.java:118-121);增量窗口失同步且
 *     全量退避已过则提升为全量(:153-176);shouldSync 门(:179)后 startSyncBatch(:180);
 *  2. 批次扫描:SyncCursorPair 的双流(SMS+MMS)按时间戳降序合并比对(S6/C2 起含 MMS,
 *     见 [scanBatch]);
 *  3. 批次裁决:processBackgroundResponse 移植——orphan 丢弃(:352-358)→ 脏重扫
 *     (:360-382)→ 落库(:396-412)→ 批次推进 lastTimestamp+1(:427-444)→ 终局
 *     双持久化 + recents/olders 复查(:446-486)。
 *
 * 状态三件套(批次窗口 upperBound / 脏标记 max / in-progress)与旧 SyncManager 字段一一
 * 对应(SyncManager.java:70/75/80),锁与判异策略:
 *  - 单飞:票面指定 kotlinx Mutex,[shouldSync] 以 **tryLock** 取令牌(取不到 = 拒绝,
 *    与旧"在飞即拒"同型);令牌状态同时镜像在 [syncInProgressTimestamp] 上
 *    (旧 mSyncInProgressTimestamp),两者只在 [stateLock] 监视器内一起变更。
 *  - 批次窗口字段全部在 [stateLock] 内变更——旧五个状态机方法均为 synchronized 方法
 *    (SyncManager.java:115/126/149/225/234)。
 *  - 违规判异:旧用 eng 式 Assert 抛 AssertionError(SyncManager.java:116/127/235);
 *    新实现按票面改抛 IllegalStateException(触发条件逐一相同),差异登记于 x4-report。
 *
 * **S6/C2:applyBatch 完整移植**(票据勘记 3):storeSms/storeMms 全编排 =
 * SyncMessageBatch(SyncMessageBatch.java,下称 Batch.java)+ 其依赖的
 * BugleDatabaseOperations 编排(经 [SyncConversationOrchestrator]):正文/地址兜底
 * (Batch.java:127-137)、会话 get-or-create(threadId→recipients→participants)、
 * self/sender 参与者 get-or-create、bugleStatusForSms/ForMms、消息全列(含 MMS 专有列)、
 * parts 落库(SMS 一条 text part;MMS 按 createMmsMessagePart 的 text/media 语义过滤
 * SMIL,无部件补 empty part,MmsUtils.java:1531-1533)、删除分批 128
 * (Batch.java:344-364)、updateConversations(删空会话→否则 refresh 元数据:
 * snippet/preview/sort/latest_message_id + auto-switch + keepArchived = blocked ||
 * cache.isArchived,Batch.java:323-335)。编排器(含 ThreadInfoCache 等价物)按票面
 **每次 sync run 新建**([orchestratorFactory])。
 */
class RoomSyncService(
    private val gateway: TelephonySmsGateway,
    private val database: BugleDatabase,
    private val dataStore: MessagingDataStore,
    private val clock: Clock,
    private val ioDispatcher: CoroutineContext = Dispatchers.IO,
    /**
     * 编排器工厂(每次 sync run 一个;票面勘记 3)。缺省 = 无 SIM 国别源的降级装配
     * (规范化走系统 locale 回退,差异见 [SyncConversationOrchestrator] KDoc);
     * 生产接线(DataModule)注入带 SubscriptionManager 源的工厂。
     */
    private val orchestratorFactory: (TelephonySmsGateway) -> SyncConversationOrchestrator =
        { gw -> SyncConversationOrchestrator(database, gw) },
) : SyncService {

    private val syncDao: SyncDao = database.syncDao()

    /** 单飞令牌(票面指定 Mutex;tryLock 语义见类 KDoc)。 */
    private val singleFlight = Mutex()

    /** 状态机监视器锁(旧 synchronized 方法群)。 */
    private val stateLock = Any()

    /** 旧 mCurrentUpperBoundTimestamp(SyncManager.java:75)。 */
    private var currentUpperBoundTimestamp: Long = -1L

    /** 旧 mMaxRecentChangeTimestamp(SyncManager.java:80)。 */
    private var maxRecentChangeTimestamp: Long = -1L

    /** 旧 mSyncInProgressTimestamp(SyncManager.java:70);与 singleFlight 同步变更。 */
    private var syncInProgressTimestamp: Long = -1L

    // ---------------------------------------------------------------------------
    // 状态机(旧 SyncManager.java 方法一一对应)
    // ---------------------------------------------------------------------------

    override fun startSyncBatch(upperBoundTimestamp: Long): Unit = synchronized(stateLock) {
        // 旧 116:Assert.isTrue(mCurrentUpperBoundTimestamp < 0)。
        check(currentUpperBoundTimestamp < 0) {
            "Sync batch already started; upper bound = $currentUpperBoundTimestamp"
        }
        currentUpperBoundTimestamp = upperBoundTimestamp
        maxRecentChangeTimestamp = -1L
    }

    override fun onNewMessageInserted(timestamp: Long): Unit = synchronized(stateLock) {
        // 旧 149-161:仅窗口内插入记脏;clamp 到 upperBound 与旧一致(旧 152 Math.max,
        // 已知缺陷等价复刻——票面:修正与否归 Phase 3 引擎票)。
        if (currentUpperBoundTimestamp >= 0 && timestamp <= currentUpperBoundTimestamp) {
            maxRecentChangeTimestamp = maxOf(currentUpperBoundTimestamp, timestamp)
        }
    }

    override fun isBatchDirty(lowerBoundTimestamp: Long): Boolean = synchronized(stateLock) {
        // 旧 127:Assert.isTrue(mCurrentUpperBoundTimestamp >= 0)。
        check(currentUpperBoundTimestamp >= 0) { "No sync batch in progress" }
        val max = maxRecentChangeTimestamp
        // 旧 130:dirty = (max >= 0 && max >= lowerBoundTimestamp)。
        val dirty = max >= 0 && max >= lowerBoundTimestamp
        // 旧 138-139:消费即复位。
        currentUpperBoundTimestamp = -1L
        maxRecentChangeTimestamp = -1L
        dirty
    }

    override suspend fun shouldSync(full: Boolean, startTimestamp: Long): Boolean {
        // 旧 173-182:全量节流先行;被节流不置单飞标记(W1d 锁定断言)。
        if (full && delayUntilFullSync(startTimestamp) > 0) {
            return false
        }
        synchronized(stateLock) {
            // 旧 184-190:在飞即拒(增量与全量同拒)。
            if (syncInProgressTimestamp >= 0) return false
            // 票面:单飞用 Mutex;tryLock 失败 = 拒绝(不排队)。
            if (!singleFlight.tryLock()) return false
            // 旧 196:mSyncInProgressTimestamp = startTimestamp。
            syncInProgressTimestamp = startTimestamp
            return true
        }
    }

    override fun complete(): Unit = synchronized(stateLock) {
        // 旧 252-260:清 in-progress;对未在飞同样安全(幂等)。Mutex 只在确曾持有时释放。
        if (syncInProgressTimestamp >= 0) {
            syncInProgressTimestamp = -1L
            singleFlight.unlock()
        }
    }

    override fun isSyncing(): Boolean = synchronized(stateLock) {
        // 旧 225-227。
        syncInProgressTimestamp >= 0
    }

    override fun isSyncing(upperBoundTimestamp: Long): Boolean = synchronized(stateLock) {
        // 旧 235:Assert.isTrue(upperBoundTimestamp >= 0)。
        check(upperBoundTimestamp >= 0) { "upperBoundTimestamp must be non-negative" }
        // 旧 236:按 upperBound 相等比对(orphan 判定)。
        upperBoundTimestamp == currentUpperBoundTimestamp
    }

    override suspend fun delayUntilFullSync(startTimestamp: Long): Long {
        // 旧 209:lastFullSyncTime = LAST_FULL_SYNC_TIME(默认 -1)。
        val lastFullSyncTime = dataStore.getLastFullSyncTimestamp()
        // 旧 212-215:基线 = 未记录时取 startTimestamp 本身,否则 last + 1h。
        val noFullSyncBefore =
            if (lastFullSyncTime < 0) startTimestamp else lastFullSyncTime + FULL_SYNC_BACKOFF_MILLIS
        val delay = noFullSyncBefore - startTimestamp
        return if (delay > 0) delay else 0L
    }

    override suspend fun hasFirstSyncCompleted(): Boolean {
        // 旧 242-247:LAST_SYNC_TIME != 默认(-1)。
        return dataStore.getLastSyncTimestamp() != LAST_SYNC_TIME_DEFAULT
    }

    override suspend fun resetLastSyncTimestamps() {
        // 旧 318-323:双复位 -1。
        dataStore.setLastSyncTimestamp(LAST_SYNC_TIME_DEFAULT)
        dataStore.setLastFullSyncTimestamp(LAST_SYNC_TIME_DEFAULT)
    }

    // ---------------------------------------------------------------------------
    // 引擎循环(SyncMessagesAction 控制流移植)
    // ---------------------------------------------------------------------------

    override suspend fun sync(full: Boolean, startTimestamp: Long): SyncResult =
        withContext(ioDispatcher) {
            // ---- 入口(Action.java:112-126 sync(startTimestamp) / :77-88 fullSync)----
            // full 镜像 fullSync():lowerBound 直接 -1,不做入口检查;
            // 增量镜像 sync():lowerBound = LAST_SYNC(Action.java:118-121)。
            val lowerBound = if (full) -1L else dataStore.getLastSyncTimestamp()
            var promotedToFull = false
            if (!full && lowerBound >= 0) {
                // Action.java:153-176:窗口之下(-1..lower)失同步 → 全量退避已过则提升。
                if (!isWindowSynchronized(-1L, lowerBound) && delayUntilFullSync(startTimestamp) == 0L) {
                    promotedToFull = true
                }
            }

            // ---- 门(Action.java:179-182)----
            if (!shouldSync(promotedToFull || lowerBound < 0, startTimestamp)) {
                return@withContext SyncResult(started = false)
            }
            // complete() 幂等(runBatchLoop 的正常/orphan 终局已各自调用),finally 兜底保证
            // 取消(CancellationException)或未捕获异常时单飞令牌必然释放——否则同步被永久楔死。
            // 编排器(含 ThreadInfoCache 等价物)按票面每次 run 新建(勘记 3)。
            val orchestrator = orchestratorFactory(gateway)
            try {
                // upperBound = startTimestamp(Action.java:85/123 构造参数 → :180 startSyncBatch)。
                startSyncBatch(startTimestamp)

                runBatchLoop(
                    lowerBound = if (promotedToFull) -1L else lowerBound,
                    startTimestamp = startTimestamp,
                    promotedToFull = promotedToFull,
                    orchestrator = orchestrator,
                )
            } finally {
                complete()
            }
        }

    /**
     * 批次循环(Action.java executeAction → doBackgroundWork → processBackgroundResponse 的
     * 归并形态;每轮 = 一批):扫描([scanBatch])→ MMS 部件/发件人补齐
     * ([hydrateMmsAdds],Action.java:219-247)→ orphan 检查(:352-358)→ 脏重扫
     * (:372-382,丢弃扫描结果、同窗口重开)→ 落库(:396-412)→ 推进 lastTimestamp+1
     * (:427-444)→ 终局双持久化 + recents/olders 复查(:446-486)。
     */
    private suspend fun runBatchLoop(
        lowerBound: Long,
        startTimestamp: Long,
        promotedToFull: Boolean,
        orchestrator: SyncConversationOrchestrator,
    ): SyncResult {
        var currentLowerBound = lowerBound
        // 初始批次更新上限照旧传 0(Action.java:86/124),扫描前经 GServices 上/下限收敛
        // (Action.java:201-202);脏重扫沿用当前值(:377-379),推进批用 nextBatchSize 自适应
        // (:435-440)。
        var maxUpdateParam = 0
        var upperBound = startTimestamp
        var batches = 0
        var dirtyRescans = 0
        var smsAdded = 0
        var mmsAdded = 0
        var smsDeleted = 0

        try {
            while (true) {
                // ---- 批次扫描(Action.java doBackgroundWork :188-253)----
                // orphan 预检(:227):upperBound 不符的批次按旧进程遗留整体跳过。
                if (!isSyncing(upperBound)) {
                    complete() // 见类 KDoc:新引擎同进程内 orphan = 外部抢占,必须释放令牌
                    return SyncResult(
                        started = true,
                        orphaned = true,
                        batches = batches,
                        dirtyRescans = dirtyRescans,
                        smsAdded = smsAdded,
                        mmsAdded = mmsAdded,
                        smsDeleted = smsDeleted,
                    )
                }
                val scan = scanBatch(currentLowerBound, upperBound, maxUpdateParam, orchestrator)
                batches++
                // :219-247 doBackgroundWork 的部件/发件人批量补齐(事务外,与旧同位)。
                hydrateMmsAdds(scan.adds, orchestrator)

                // ---- 批次裁决(Action.java processBackgroundResponse :343-493)----
                if (!isSyncing(upperBound)) {
                    // :352-358 orphan → 丢弃扫描结果。
                    complete()
                    return SyncResult(
                        started = true,
                        orphaned = true,
                        batches = batches,
                        dirtyRescans = dirtyRescans,
                        smsAdded = smsAdded,
                        mmsAdded = mmsAdded,
                        smsDeleted = smsDeleted,
                    )
                }

                // :360 先脏检查(消费批次窗口)。
                val dirty = isBatchDirty(scan.lastTimestamp)
                if (dirty) {
                    // :372-382 脏批:丢弃本批扫描结果,同窗口重开批次。
                    dirtyRescans++
                    startSyncBatch(upperBound)
                    continue
                }

                // :396-412 落库(单事务;更新数 = 增 + 删,供 nextBatchSize)。
                val txnMillis = if (scan.adds.isNotEmpty() || scan.deletes.isNotEmpty()) {
                    val t0 = clock.millis()
                    applyBatch(scan, orchestrator)
                    clock.millis() - t0
                } else {
                    0L
                }
                smsAdded += scan.adds.count { it is RemoteAdd.SmsAdd }
                mmsAdded += scan.adds.count { it is RemoteAdd.MmsAdd }
                smsDeleted += scan.deletes.size
                val messagesUpdated = scan.adds.size + scan.deletes.size

                // :427-444 批次推进:窗口内仍有更老消息 → 下一批 upperBound = lastTimestamp + 1
                // ("Include final millisecond of last sync in next sync",:433-434)。
                if (scan.lastTimestamp >= 0 && scan.lastTimestamp >= currentLowerBound) {
                    val newUpperBound = scan.lastTimestamp + 1
                    maxUpdateParam = nextBatchSize(messagesUpdated, txnMillis)
                    startSyncBatch(newUpperBound)
                    upperBound = newUpperBound
                    continue
                }

                // ---- 终局(:446-486)----
                // :448 同步完成水位 = startTimestamp。
                dataStore.setLastSyncTimestamp(startTimestamp)
                if (currentLowerBound < 0) {
                    // :449-452 全量(或提升为全量)完成 → 全量节流水位。
                    dataStore.setLastFullSyncTimestamp(startTimestamp)
                }

                // :454-469 recents 复查:扫描窗口之上到"现在"是否有新变化(注入时钟在此进入)。
                val now = clock.millis()
                if (!isWindowSynchronized(startTimestamp, now)) {
                    startSyncBatch(now)
                    currentLowerBound = startTimestamp
                    upperBound = now
                    continue
                }
                // :470-479 olders 复查:增量(或部分窗口)之下失同步 → 追加全量批。
                if (currentLowerBound >= 0 && !isWindowSynchronized(-1L, startTimestamp)) {
                    startSyncBatch(startTimestamp)
                    currentLowerBound = -1L
                    upperBound = startTimestamp
                    continue
                }

                // :484 全部同步完成。
                complete()
                return SyncResult(
                    started = true,
                    promotedToFull = promotedToFull,
                    batches = batches,
                    dirtyRescans = dirtyRescans,
                    smsAdded = smsAdded,
                    mmsAdded = mmsAdded,
                    smsDeleted = smsDeleted,
                )
            }
        } catch (_: SQLiteException) {
            // 旧 syncCursorPair 对 SQLiteException → SYNC_FAILED(Action.java:310-313)
            // → 失败路径(:361-371):双持久化节流水位(压失败重试率)后 complete。
            // 【与旧行为的登记差异】旧失败路径不复位批次窗口(mCurrentUpperBound 保持
            // 开启),下一次 startSyncBatch 直接 AssertionError、同步楔死到进程重启;
            // 新引擎同进程常驻,此处关闭窗口使后续同步可用(见 x4-report §差异)。
            closeBatchWindow()
            dataStore.setLastSyncTimestamp(startTimestamp)
            dataStore.setLastFullSyncTimestamp(startTimestamp)
            complete()
            return SyncResult(
                started = true,
                promotedToFull = promotedToFull,
                failed = true,
                batches = batches,
                dirtyRescans = dirtyRescans,
                smsAdded = smsAdded,
                mmsAdded = mmsAdded,
                smsDeleted = smsDeleted,
            )
        }
    }

    // ---------------------------------------------------------------------------
    // 批次扫描(SyncCursorPair 全量移植:SMS+MMS 双流归并)
    // ---------------------------------------------------------------------------

    /**
     * 扫描批的远端"待加"项(旧以 ArrayList<SmsMessage> + LongSparseArray<MmsMessage>
     * 双容器承载;新栈以密封类归一——归并流按时间戳降序交错两种记录)。
     */
    private sealed interface RemoteAdd {
        /** 扫描/归并与批次推进的时间基准(旧 getTimestampInMillis)。 */
        val timestampMillis: Long

        /** 判等锚(旧 DatabaseMessage.equals 仅比 uri,DatabaseMessages.java:66-81)。 */
        val uri: String

        /** 会话编排键(旧 mThreadId;saveMessageToAdd :613-628 的收件人预取输入)。 */
        val threadId: Long

        /** SMS(旧 SmsMessage;Batch.java:126-192 的落库输入)。 */
        data class SmsAdd(val record: TelephonySmsGateway.TelephonySmsRecord) : RemoteAdd {
            override val timestampMillis: Long get() = record.dateMillis
            override val uri: String get() = record.uri
            override val threadId: Long get() = record.threadId
        }

        /**
         * MMS(旧 MmsMessage;Batch.java:223-278 的落库输入)。[parts]/[sender] 由
         * [hydrateMmsAdds] 在扫描后补齐(旧 loadMmsParts/setMmsSenders,
         * Action.java:219-247/566-585)。
         */
        data class MmsAdd(
            val record: TelephonySmsGateway.MmsRecord,
            var parts: List<TelephonySmsGateway.MmsPartRecord> = emptyList(),
            var sender: String? = null,
        ) : RemoteAdd {
            override val timestampMillis: Long get() = record.dateMillis
            override val uri: String get() = record.uri
            override val threadId: Long get() = record.threadId
        }
    }

    /**
     * 一批扫描结果(旧以 ArrayList/Bundle 在 Action 与 SyncCursorPair 间传递)。
     *
     * @property adds          远端独有(待落库;SMS+MMS 归并序)。
     * @property deletes       本地独有/重复(待删除)。
     * @property lastTimestamp 本批见过的最小时间戳(SYNC_STARTING 起步取 min;
     *                         双侧扫尽 = [SYNC_COMPLETE] = -1)。
     */
    private data class BatchScan(
        val adds: List<RemoteAdd>,
        val deletes: List<SyncMessageRow>,
        val lastTimestamp: Long,
    )

    /**
     * SyncCursorPair.scan(SyncCursorPair.java:150-275)的全量移植(SMS+MMS 归并):
     * 两侧按时间戳降序(远端 date / 本地 received_timestamp)合并比对:
     *  - 本地时间戳更大(或远端已尽)→ 本地独有,删(旧 :174-185);
     *  - 远端更大(或本地已尽)→ 远端独有,增(旧 :186-197);
     *  - 同时间戳 → 聚成组按 uri 判等(旧 DatabaseMessage.equals 仅比 uri,
     *    DatabaseMessages.java:66-81):组内本地重复行删(旧 :252-254)、本地独有删
     *    (旧 :261-265)、远端独有增(旧 :266-270);旧的单对快速路径(:212-229)是
     *    组大小为 1 的特例,组化实现覆盖同语义(等值组内 uri 相同 → 双侧都不动)。
     *
     * 远端两流 = gateway.querySmsInWindow + queryMmsInWindow(各自 date DESC),按
     * RemoteCursorsIterator.next(SyncCursorPair.java:485-505)的 `>=` 规则归并:
     * 同时间戳 SMS 优先。
     *
     * **C2 勘记 1(X4 数据丢失隐患修复)**:本地侧过滤 `sms_message_uri NOT NULL`
     * 本就同时命中 SMS 与 MMS 本地行(MMS 也存 content://mms/N 到该列),X4 远端只查
     * SMS 会把全部本地 MMS 行判"本地独有"误删——MMS 归并流即修复。
     *
     * 扫描/更新双上限与旧同源:scan 上限 4000(BugleGservicesKeys.java:73-74,
     * = SIZE_MAX * 4);update 上限 = clamp(参数, 80, 1000)(BugleGservicesKeys.java:70-71 +
     * Action.java:201-202)。上限只在循环顶检查,同时间戳组内不设限——与旧一致。
     */
    private suspend fun scanBatch(
        lowerBound: Long,
        upperBound: Long,
        maxUpdateParam: Int,
        orchestrator: SyncConversationOrchestrator,
    ): BatchScan {
        val maxMessagesToUpdate = SMS_SYNC_BATCH_SIZE_MIN
            .coerceAtLeast(minOf(maxUpdateParam, SMS_SYNC_BATCH_SIZE_MAX))

        // 远端:SMS 流 + MMS 流(类型过滤 + 窗口 + date DESC,SyncCursorPair.java:92-103);
        // 本地:Room DAO(投影 + received_timestamp DESC)。窗口哨兵(<= 0 = 无界)由
        // gateway 实现与 [toDaoWindow] 同规则(MMS 秒级换算在网关内,SyncCursorPair.java:
        // 101-102)。
        val remoteSms = gateway.querySmsInWindow(lowerBound, upperBound)
        val remoteMms = gateway.queryMmsInWindow(lowerBound, upperBound)
        val remote = mergeRemoteByDateDesc(remoteSms, remoteMms)
        val local = syncDao.querySyncRows(toDaoWindow(lowerBound), toDaoWindow(upperBound))

        val adds = ArrayList<RemoteAdd>()
        val deletes = ArrayList<SyncMessageRow>()
        var lastTimestamp = SYNC_STARTING
        var localIndex = 0
        var remoteIndex = 0
        var scanned = 0
        var cappedByLimit = false

        while (localIndex < local.size || remoteIndex < remote.size) {
            // 旧 168-169:双上限在循环顶检查。
            if (scanned >= SMS_SYNC_BATCH_MAX_MESSAGES_TO_SCAN ||
                adds.size + deletes.size >= maxMessagesToUpdate
            ) {
                cappedByLimit = true
                break
            }
            val localRow = local.getOrNull(localIndex)
            val remoteRow = remote.getOrNull(remoteIndex)
            when {
                remoteRow == null ||
                    (localRow != null && localRow.receivedTimestamp > remoteRow.timestampMillis) -> {
                    // 本地独有 → 删(旧 174-185)。
                    deletes.add(localRow!!)
                    lastTimestamp = minOf(lastTimestamp, localRow.receivedTimestamp)
                    localIndex++
                    scanned++
                }

                localRow == null || localRow.receivedTimestamp < remoteRow.timestampMillis -> {
                    // 远端独有 → 增(旧 186-197)。
                    adds.add(remoteRow)
                    // 旧 saveMessageToAdd(:613-628)在此预取线程收件人(事务外缓存)。
                    orchestrator.getThreadRecipients(remoteRow.threadId)
                    lastTimestamp = minOf(lastTimestamp, remoteRow.timestampMillis)
                    remoteIndex++
                    scanned++
                }

                else -> {
                    // 同时间戳组(旧 198-272)。
                    val matchedTimestamp = localRow.receivedTimestamp
                    lastTimestamp = minOf(lastTimestamp, matchedTimestamp)
                    val localGroup = ArrayList<SyncMessageRow>()
                    while (localIndex < local.size &&
                        local[localIndex].receivedTimestamp == matchedTimestamp
                    ) {
                        localGroup.add(local[localIndex])
                        localIndex++
                    }
                    val remoteGroup = ArrayList<RemoteAdd>()
                    while (remoteIndex < remote.size &&
                        remote[remoteIndex].timestampMillis == matchedTimestamp
                    ) {
                        remoteGroup.add(remote[remoteIndex])
                        remoteIndex++
                    }
                    scanned += localGroup.size + remoteGroup.size

                    val remoteUris = HashSet(remoteGroup.map { it.uri })
                    val seenLocalUris = HashSet<String>()
                    for (row in localGroup) {
                        // 本地组内重复 uri → 删重复行(旧 252-254);本地独有 → 删(旧 261-265)。
                        if (!seenLocalUris.add(row.smsMessageUri) || row.smsMessageUri !in remoteUris) {
                            deletes.add(row)
                        }
                    }
                    // 远端组内判重(旧 240 对远端重复按 Assert 直接炸;新实现同条件抛
                    // IllegalStateException,判异改型同前)+ 远端独有 → 增(旧 266-270)。
                    val seenRemoteUris = HashSet<String>()
                    for (record in remoteGroup) {
                        check(seenRemoteUris.add(record.uri)) {
                            "Duplicate remote message uri in matched group: ${record.uri}"
                        }
                        if (record.uri !in seenLocalUris) {
                            adds.add(record)
                        }
                    }
                }
            }
        }

        // 旧 170-173:双侧扫尽(循环自然退出)→ SYNC_COMPLETE;被上限打断则保留真实 min
        // (旧 while 条件先于 both-null 分支,语义一致)。
        if (!cappedByLimit && localIndex >= local.size && remoteIndex >= remote.size) {
            lastTimestamp = SYNC_COMPLETE
        }
        return BatchScan(adds, deletes, lastTimestamp)
    }

    /**
     * 远端 SMS/MMS 双流归并(RemoteCursorsIterator.next,SyncCursorPair.java:485-505):
     * 双流各按 date DESC;两流都有头时 `sms >= mms` 取 SMS(同刻 SMS 优先,与旧一致),
     * 单流剩余直通。
     */
    private fun mergeRemoteByDateDesc(
        sms: List<TelephonySmsGateway.TelephonySmsRecord>,
        mms: List<TelephonySmsGateway.MmsRecord>,
    ): List<RemoteAdd> {
        val out = ArrayList<RemoteAdd>(sms.size + mms.size)
        var i = 0
        var j = 0
        while (i < sms.size || j < mms.size) {
            when {
                i < sms.size && j < mms.size ->
                    if (sms[i].dateMillis >= mms[j].dateMillis) {
                        out.add(RemoteAdd.SmsAdd(sms[i++]))
                    } else {
                        out.add(RemoteAdd.MmsAdd(mms[j++]))
                    }

                i < sms.size -> out.add(RemoteAdd.SmsAdd(sms[i++]))
                else -> out.add(RemoteAdd.MmsAdd(mms[j++]))
            }
        }
        return out
    }

    // ---------------------------------------------------------------------------
    // 落库(Action.java:396-412 SyncMessageBatch.updateLocalDatabase 完整移植)
    // ---------------------------------------------------------------------------

    /**
     * 落库(旧 SyncMessageBatch.updateLocalDatabase,Batch.java:79-113):单事务内
     * ① 全部 SMS(Batch.java:84-87)、② 全部 MMS(:88-91)、③ 删除消息的会话记账
     * (:92-95)、④ 分批删除(:97-98)、⑤ updateConversations(:107)。删除按 128/组分批
     * (旧 batchDelete,:344-364;MmsUtils.MAX_IDS_PER_QUERY = 128)。
     */
    private suspend fun applyBatch(
        scan: BatchScan,
        orchestrator: SyncConversationOrchestrator,
    ): Unit = withContext(ioDispatcher) {
        val conversationsToUpdate = HashSet<Long>() // 旧 mConversationsToUpdate(:57)。
        database.withTransaction {
            // ① 旧 :84-87 storeSms。
            for (add in scan.adds) {
                when (add) {
                    is RemoteAdd.SmsAdd -> storeSms(add.record, orchestrator)
                        ?.let { conversationsToUpdate.add(it) }

                    is RemoteAdd.MmsAdd -> storeMms(add, orchestrator)
                        ?.let { conversationsToUpdate.add(it) }
                }
            }
            // ③ 旧 :92-95:删除消息的会话记账(删除后需刷新会话元数据/清理空会话)。
            for (message in scan.deletes) {
                message.conversationId?.let { conversationsToUpdate.add(it) }
            }
            // ④ 旧 :97-98 batchDelete(分批 128)。
            for (chunk in scan.deletes.chunked(DELETE_BATCH_SIZE)) {
                syncDao.deleteMessagesByIds(chunk.map { it.id })
            }
            // ⑤ 旧 :107 updateConversations(:323-335):删空会话,否则刷新元数据
            // (auto-switch 恒开,keepArchived = cache.isArchived)。
            for (conversationId in conversationsToUpdate) {
                if (orchestrator.deleteConversationIfEmptyInTransaction(conversationId)) {
                    continue
                }
                orchestrator.maybeRefreshConversationMetadataInTransaction(
                    conversationId,
                    shouldAutoSwitchSelfId = true,
                    keepArchived = orchestrator.isArchived(conversationId),
                )
            }
        }
    }

    /**
     * MMS 部件/发件人批量补齐(Action.java doBackgroundWork :219-247 的 loadMmsParts +
     * setMmsSenders;事务外执行,与旧同位):
     *  - 部件:gateway.queryMmsParts 一次批量取回,按 mid 归组(:518-561);
     *  - 发件人:仅入向需要(:572-582)。1:1 线程 → 收件人即发件人(MmsUtils.getMmsSender
     *    :1463-1465 短路);群发 → addr 表查询(:590-602 → [TelephonySmsGateway.
     *    queryMmsSenderAddress]);两路皆空 → unknown sender(:577-581)。
     */
    private suspend fun hydrateMmsAdds(
        adds: List<RemoteAdd>,
        orchestrator: SyncConversationOrchestrator,
    ) {
        val mmsAdds = adds.filterIsInstance<RemoteAdd.MmsAdd>()
        if (mmsAdds.isEmpty()) return
        // 部件批量取回 + 归组(loadMmsParts,Action.java:518-561)。
        val partsByMid = gateway.queryMmsParts(mmsAdds.map { it.record.id })
            .groupBy { it.messageId }
        for (add in mmsAdds) {
            add.parts = partsByMid[add.record.id].orEmpty()
            if (add.record.type == TelephonySmsGateway.MESSAGE_BOX_INBOX) {
                // 仅入向找发件人(setMmsSenders,Action.java:572-582)。
                val recipients = orchestrator.getThreadRecipients(add.record.threadId)
                add.sender = if (recipients.size == 1) {
                    recipients[0]
                } else {
                    gateway.queryMmsSenderAddress(add.record.id)
                } ?: SyncParticipant.UNKNOWN_SENDER_DESTINATION
            }
        }
    }

    /**
     * 旧 SyncMessageBatch.storeSms(Batch.java:126-192):正文兜底(:127-131)、地址兜底
     * (:133-137)→ 会话 get-or-create(:147-148)→ self/sender 参与者(:155-162)→
     * bugleStatusForSms(:164)→ 消息全列 + 一条 text part(MessageData.createSmsMessage
     * 的列语义 + insertNewMessageInTransaction)。
     *
     * @return 会话 id(旧 mConversationsToUpdate 记账;建会话失败 = null 早退,:149-154)。
     */
    private suspend fun storeSms(
        record: TelephonySmsGateway.TelephonySmsRecord,
        orchestrator: SyncConversationOrchestrator,
    ): Long? {
        var body = record.body
        if (body == null) {
            // 旧 :127-131:无正文的 SMS 补空串。
            body = ""
        }
        var address = record.address
        if (address.isNullOrEmpty()) {
            // 旧 :133-137:无地址 → unknown sender。
            address = SyncParticipant.UNKNOWN_SENDER_DESTINATION
        }

        // 旧 :140:出向判定。
        val isOutgoing = record.type != MESSAGE_TYPE_INBOX

        // 旧 :147-148(经 ThreadInfoCache;customization 恒无,见编排器 KDoc)。
        val conversationId = orchestrator.getOrCreateConversation(
            threadId = record.threadId,
            refSubId = record.subId,
            archived = false,
        ) ?: return null

        // 旧 :155-162:self 必建;出向 sender = self,入向 = raw phone 构造。
        val selfId = orchestrator.getOrCreateParticipant(
            SyncParticipant.selfParticipant(record.subId),
        )
        val participantId = if (isOutgoing) {
            selfId
        } else {
            orchestrator.getOrCreateParticipant(
                orchestrator.newOtherParticipant(address, record.subId),
            )
        }

        val bugleStatus = bugleStatusForSms(isOutgoing, record.type, record.status)

        // 旧 :166-176 createSmsMessage 的列语义:protocol=SMS、status=bugleStatus、
        // sent = date_sent(缺 0)、received = date、seen/read、uri、一条 text part。
        val message = MessageEntity(
            conversationId = conversationId,
            senderParticipantId = participantId,
            selfParticipantId = selfId,
            sentTimestamp = record.dateSentMillis ?: 0L,
            receivedTimestamp = record.dateMillis,
            protocol = Protocol.SMS.toLegacyValue(),
            status = bugleStatus,
            seen = if (record.seen) 1 else 0,
            read = if (record.read) 1 else 0,
            smsMessageUri = record.uri,
            // 旧 MessageData 字段缺省 + getInsertStatement 恒绑定 0 的列(MessageData.java:
            // 445-476):SMS 专有 MMS 列全 0/NULL。
            smsPriority = 0,
            smsMessageSize = 0L,
            mmsExpiry = 0L,
            rawTelephonyStatus = 0,
            retryStartTimestamp = 0L,
        )
        val messageId = syncDao.insertSyncMessage(message)
        insertTextPart(messageId, conversationId, body)
        return conversationId
    }

    /**
     * 旧 SyncMessageBatch.storeMms(Batch.java:223-278):出向/通知判定(:229-231)→
     * 会话/参与者(:238-251)→ bugleStatusForMms(:253)→ createMmsMessage 的列语义
     * (MmsUtils.java:1508-1536:subject 解码、MMS 专有列、rawStatus、部件 text/media
     * 过滤、无部件补 empty part)。
     *
     * @return 会话 id(建会话失败 = null 早退,:240-244)。
     */
    private suspend fun storeMms(
        add: RemoteAdd.MmsAdd,
        orchestrator: SyncConversationOrchestrator,
    ): Long? {
        val record = add.record
        // 旧 :229-231。
        val isOutgoing = record.type != TelephonySmsGateway.MESSAGE_BOX_INBOX
        val isNotification = record.mType == TelephonySmsGateway.MMS_MESSAGE_TYPE_NOTIFICATION_IND

        // 旧 :238-239。
        val conversationId = orchestrator.getOrCreateConversation(
            threadId = record.threadId,
            refSubId = record.subId,
            archived = false,
        ) ?: return null

        // 旧 :245-251:入向 sender = add.sender(扫描后已按 unknown sender 兜底,
        // Action.java:577-581);出向 sender = self。
        val selfId = orchestrator.getOrCreateParticipant(
            SyncParticipant.selfParticipant(record.subId),
        )
        val participantId = if (isOutgoing) {
            selfId
        } else {
            orchestrator.getOrCreateParticipant(
                orchestrator.newOtherParticipant(
                    add.sender ?: SyncParticipant.UNKNOWN_SENDER_DESTINATION, record.subId,
                ),
            )
        }

        // 旧 :253(MmsUtils.bugleStatusForMms,MmsUtils.java:1486-1506)。
        val bugleStatus = bugleStatusForMms(isOutgoing, isNotification, record.type)

        // 旧 MmsUtils.createMmsMessage:1508-1521 的列语义:
        //  - rawStatus = bugleStatus < FIRST_INCOMING ? retrieveStatus : responseStatus
        //    (MmsUtils.java:1514-1515——与 MessageData.getRawTelephonyStatus 的 KDoc 相反的
        //    旧实现原样,1:1 复刻并登记);
        //  - subject 按 MmsMessage.load :336-345 解码(ISO_8859_1 存储 → sub_cs 还原);
        //  - retry_start 仅在自动下载/重发两态写(同步链不产生,:361-366 → 0)。
        val mmsSubject = record.subject?.takeIf { it.isNotEmpty() }?.let {
            SyncMmsText.decodeSubject(it, record.subjectCharset)
        }
        val rawStatus =
            if (bugleStatus < MessageState.INCOMING_LEGACY_BASE) record.retrieveStatus
            else record.responseStatus
        val size = mmsMessageSize(record, add.parts, mmsSubject)

        val message = MessageEntity(
            conversationId = conversationId,
            senderParticipantId = participantId,
            selfParticipantId = selfId,
            sentTimestamp = record.sentMillis,
            receivedTimestamp = record.dateMillis,
            // 旧 :354:通知 → PROTOCOL_MMS_PUSH_NOTIFICATION(2),否则 PROTOCOL_MMS(1)。
            protocol = if (isNotification) {
                Protocol.MMS_PUSH_NOTIFICATION.toLegacyValue()
            } else {
                Protocol.MMS.toLegacyValue()
            },
            status = bugleStatus,
            seen = if (record.seen) 1 else 0,
            read = if (record.read) 1 else 0,
            smsMessageUri = record.uri,
            smsPriority = record.priority,
            smsMessageSize = size,
            mmsSubject = mmsSubject,
            mmsTransactionId = record.transactionId,
            mmsContentLocation = record.contentLocation,
            // 旧 :358:exp 秒 × 1000。
            mmsExpiry = record.expirySeconds * 1000L,
            rawTelephonyStatus = rawStatus,
            retryStartTimestamp = 0L,
        )
        val messageId = syncDao.insertSyncMessage(message)

        // 旧 :1523-1533:部件 text/media 过滤;无部件补 empty part。
        val partRows = mmsPartRows(messageId, conversationId, add.parts)
        if (partRows.isEmpty()) {
            partRows.add(emptyTextPart(messageId, conversationId))
        }
        for (part in partRows) {
            syncDao.insertSyncPart(part)
        }
        return conversationId
    }

    /**
     * 旧 MmsUtils.createMmsMessagePart(MmsUtils.java:1538-1556)+ DatabaseMessages.MmsPart
     * 的类型判定(:741-752):文本类(text/plain、text/html、application/vnd.wap.xhtml+xml)
     * → text part(content_type 恒 text/plain,MessagePartData.createTextMessagePart
     * MessagePartData.java:127-130;文本按 chset 解码 + 2000 字上限,
     * BugleGservicesKeys.MMS_TEXT_LIMIT_DEFAULT);媒体类(image/video/audio/vCard 前缀/
     * 精确判定)→ media part(contentType/uri 原样,宽高未指定 -1);其余 → 跳过
     * (返回空表的组成部份)。
     */
    private fun mmsPartRows(
        messageId: Long,
        conversationId: Long,
        parts: List<TelephonySmsGateway.MmsPartRecord>,
    ): ArrayList<PartEntity> {
        val rows = ArrayList<PartEntity>()
        for (part in parts) {
            val contentType = part.contentType ?: continue
            when {
                isMmsTextPartType(contentType) -> {
                    // 嵌入文本按 chset 解码(DatabaseMessages.MmsPart.loadText :612-652);
                    // 2000 字截断(MmsUtils.java:1541-1548)。
                    var text = part.text?.let { SyncMmsText.decodeSubject(it, part.charset) } ?: ""
                    if (text.length > MMS_TEXT_LIMIT) {
                        text = text.substring(0, MMS_TEXT_LIMIT)
                    }
                    rows.add(
                        PartEntity(
                            messageId = messageId,
                            text = text,
                            contentType = "text/plain",
                            uri = null,
                            width = UNSPECIFIED_SIZE,
                            height = UNSPECIFIED_SIZE,
                            conversationId = conversationId,
                        ),
                    )
                }

                isMmsMediaPartType(contentType) -> {
                    rows.add(
                        PartEntity(
                            messageId = messageId,
                            text = null,
                            contentType = contentType,
                            uri = part.dataUri,
                            width = UNSPECIFIED_SIZE,
                            height = UNSPECIFIED_SIZE,
                            conversationId = conversationId,
                        ),
                    )
                }
            }
        }
        return rows
    }

    /** 旧 MessagePartData.createEmptyMessagePart(MessagePartData.java:199-201):空文本 part。 */
    private fun emptyTextPart(messageId: Long, conversationId: Long): PartEntity =
        PartEntity(
            messageId = messageId,
            text = "",
            contentType = "text/plain",
            uri = null,
            width = UNSPECIFIED_SIZE,
            height = UNSPECIFIED_SIZE,
            conversationId = conversationId,
        )

    /** 旧 insertNewMessagePartInTransaction 的 text part 形态(SMS 一条 text/plain 部件)。 */
    private suspend fun insertTextPart(messageId: Long, conversationId: Long, text: String) {
        syncDao.insertSyncPart(
            PartEntity(
                messageId = messageId,
                text = text,
                contentType = "text/plain",
                uri = null,
                width = UNSPECIFIED_SIZE,
                height = UNSPECIFIED_SIZE,
                conversationId = conversationId,
            ),
        )
    }

    /**
     * 旧 MmsMessage.getSize()(DatabaseMessages.java:388-414 processParts):m_size 有值
     * 直用;否则 = 主题字节数(解码后,平台默认字符集)+ 部件尺寸和。部件尺寸:嵌入文本
     * 部件 = 原始列值按 chset 编码的字节长(loadText :648-651);媒体部件在同步路径不加载
     * (loadMedia=false,mSize 留 0,Action.java:546-550 注释同源);文件型文本部件旧码开流
     * 读文件——新栈不做(0,差异登记 C2 报告)。
     */
    private fun mmsMessageSize(
        record: TelephonySmsGateway.MmsRecord,
        parts: List<TelephonySmsGateway.MmsPartRecord>,
        decodedSubject: String?,
    ): Long {
        if (record.messageSize > 0) return record.messageSize
        var size = decodedSubject?.toByteArray()?.size?.toLong() ?: 0L
        for (part in parts) {
            val contentType = part.contentType
            val rawText = part.text
            if (contentType != null && isMmsEmbeddedTextType(contentType) && rawText != null) {
                size += SyncMmsText.bytes(rawText, part.charset).size
            }
        }
        return size
    }

    // ---------------------------------------------------------------------------
    // bugle 状态映射(SyncMessageBatch.bugleStatusForSms + MmsUtils.bugleStatusForMms)
    // ---------------------------------------------------------------------------

    /**
     * 旧 SyncMessageBatch.bugleStatusForSms(Batch.java:194-218):出向 FAILED/OUTBOX/
     * QUEUED/(SENT 且 status >= 64)→ OUTGOING_FAILED;status == 0 → OUTGOING_DELIVERED;
     * 其余出向 → OUTGOING_COMPLETE;入向恒 INCOMING_COMPLETE。
     */
    private fun bugleStatusForSms(isOutgoing: Boolean, type: Int, status: Int): Int {
        if (isOutgoing) {
            return if (type == MESSAGE_TYPE_FAILED ||
                type == MESSAGE_TYPE_OUTBOX ||
                type == MESSAGE_TYPE_QUEUED ||
                (type == MESSAGE_TYPE_SENT && status >= STATUS_FAILED)
            ) {
                MessageState.OUTGOING_FAILED.toLegacyValue()
            } else if (status == STATUS_COMPLETE) {
                MessageState.OUTGOING_DELIVERED.toLegacyValue()
            } else {
                MessageState.OUTGOING_COMPLETE.toLegacyValue()
            }
        }
        return MessageState.INCOMING_COMPLETE.toLegacyValue()
    }

    /**
     * 旧 MmsUtils.bugleStatusForMms(MmsUtils.java:1486-1506):出向 OUTBOX/FAILED →
     * OUTGOING_FAILED,否则 OUTGOING_COMPLETE;入向通知 → INCOMING_YET_TO_MANUAL_DOWNLOAD;
     * 其余入向 → INCOMING_COMPLETE。
     */
    private fun bugleStatusForMms(isOutgoing: Boolean, isNotification: Boolean, messageBox: Int): Int {
        if (isOutgoing) {
            return if (messageBox == TelephonySmsGateway.MESSAGE_BOX_OUTBOX ||
                messageBox == TelephonySmsGateway.MESSAGE_BOX_FAILED
            ) {
                MessageState.OUTGOING_FAILED.toLegacyValue()
            } else {
                MessageState.OUTGOING_COMPLETE.toLegacyValue()
            }
        }
        return if (isNotification) {
            MessageState.INCOMING_YET_TO_MANUAL_DOWNLOAD.toLegacyValue()
        } else {
            MessageState.INCOMING_COMPLETE.toLegacyValue()
        }
    }

    // ---------------------------------------------------------------------------
    // MMS 部件类型判定(DatabaseMessages.MmsPart :724-752 + ContentType 前缀/精确判定)
    // ---------------------------------------------------------------------------

    /** 旧 MmsPart.isText(:741-745)= ContentType.isTextType 三值(ContentType.java:92-96)。 */
    private fun isMmsTextPartType(contentType: String): Boolean =
        contentType == "text/plain" ||
            contentType == "text/html" ||
            contentType == "application/vnd.wap.xhtml+xml"

    /** 旧 MmsPart.isEmbeddedTextType(:724-728):文本列即真实文本的类型集。 */
    private fun isMmsEmbeddedTextType(contentType: String): Boolean =
        contentType == "text/plain" ||
            contentType == "application/smil" ||
            contentType == "text/html"

    /**
     * 旧 MmsPart.isMedia(:747-752)= image/video/audio 前缀 + vCard 精确
     * (ContentType.java:105-121)。
     */
    private fun isMmsMediaPartType(contentType: String): Boolean =
        contentType.startsWith("image/") ||
            contentType.startsWith("video/") ||
            contentType.startsWith("audio/") ||
            contentType.equals("text/vCard", ignoreCase = true)

    /**
     * 失败终局专用:关闭批次窗口(正常路径由 [isBatchDirty] 消费即复位,无需此调用;
     * orphan 路径不能调——窗口已属于外部抢占者,复位会踩掉对方状态)。
     */
    private fun closeBatchWindow(): Unit = synchronized(stateLock) {
        currentUpperBoundTimestamp = -1L
        maxRecentChangeTimestamp = -1L
    }

    /**
     * 计数比对(SyncCursorPair.isSynchronized,SyncCursorPair.java:642-706):本地
     * `sms_message_uri NOTNULL` + 窗口计数 vs 远端 **SMS+MMS 计数之和**(:660-678,
     * remoteCount = smsCount + mmsCount——C2 勘记 1 的另一半:计数侧也要含 MMS),
     * 相等 = 已同步。容错照旧(:690-694):任一侧查询失败视为已同步,防无限重试;
     * 仅额外放行协程取消(旧无协程,cancellation 语义为新栈必需)。
     */
    private suspend fun isWindowSynchronized(fromMillis: Long, toMillis: Long): Boolean = try {
        val localCount = syncDao.countSyncRows(toDaoWindow(fromMillis), toDaoWindow(toMillis))
        val remoteCount = gateway.countSmsInWindow(fromMillis, toMillis) +
            gateway.countMmsInWindow(fromMillis, toMillis)
        localCount == remoteCount
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        true
    }

    /**
     * 旧 getTimeConstrainedQuery 的窗口哨兵(SyncCursorPair.java:584-589):仅 **> 0**
     * 生成过滤;0 与负数(含全量哨兵 -1)同视为无界,DAO 侧以 null 表达。
     */
    private fun toDaoWindow(bound: Long): Long? = bound.takeIf { it > 0 }

    /**
     * 下一批更新上限(Action.java nextBatchSize,:501-513):按上批落库条数与事务耗时
     * 折算时间限额内的目标条数;无耗时(未落库)返回 0(下批经 clamp 回到下限 80,
     * 与旧一致)。
     */
    private fun nextBatchSize(messagesUpdated: Int, txnTimeMillis: Long): Int {
        if (txnTimeMillis <= 0) return 0
        return (messagesUpdated.toDouble() / txnTimeMillis.toDouble() * SMS_SYNC_BATCH_TIME_LIMIT_MILLIS)
            .toInt()
    }

    private companion object {
        /** 旧 SYNC_COMPLETE(SyncCursorPair.java:58):双侧扫尽。 */
        const val SYNC_COMPLETE: Long = -1L

        /** 旧 SYNC_STARTING(SyncCursorPair.java:59):最小时间戳哨兵起步值。 */
        val SYNC_STARTING: Long = Long.MAX_VALUE

        /** last_sync_time 默认 -1(BuglePrefsKeys.java:41,X3 DataStore 同默认)。 */
        const val LAST_SYNC_TIME_DEFAULT: Long = -1L

        /** 全量退避 1h(BugleGservicesKeys.SMS_FULL_SYNC_BACKOFF_TIME_MILLIS_DEFAULT,:89)。 */
        const val FULL_SYNC_BACKOFF_MILLIS: Long = 60L * 60L * 1000L

        /** 批次更新上限下限/上限(BugleGservicesKeys.java:70-71)。 */
        const val SMS_SYNC_BATCH_SIZE_MIN: Int = 80
        const val SMS_SYNC_BATCH_SIZE_MAX: Int = 1000

        /** 批次扫描上限(BugleGservicesKeys.java:73-74,= SIZE_MAX * 4)。 */
        const val SMS_SYNC_BATCH_MAX_MESSAGES_TO_SCAN: Int = SMS_SYNC_BATCH_SIZE_MAX * 4

        /** 批次落库时间限额(BugleGservicesKeys.java:72),nextBatchSize 折算基准。 */
        const val SMS_SYNC_BATCH_TIME_LIMIT_MILLIS: Long = 400L

        /** 删除分批大小(MmsUtils.MAX_IDS_PER_QUERY,MmsUtils.java:1163)。 */
        const val DELETE_BATCH_SIZE: Int = 128

        /** telephony TYPE/STATUS 契约值(bugleStatusForSms 判定,SyncMessageBatch.java:194-218)。 */
        const val MESSAGE_TYPE_INBOX: Int = 1
        const val MESSAGE_TYPE_SENT: Int = 2
        const val MESSAGE_TYPE_OUTBOX: Int = 4
        const val MESSAGE_TYPE_FAILED: Int = 5
        const val MESSAGE_TYPE_QUEUED: Int = 6
        const val STATUS_COMPLETE: Int = 0
        const val STATUS_FAILED: Int = 64

        /** parts 宽/高未指定哨兵(MessagingContentProvider.UNSPECIFIED_SIZE = -1)。 */
        const val UNSPECIFIED_SIZE: Int = -1

        /** MMS 文本部件上限(BugleGservicesKeys.MMS_TEXT_LIMIT_DEFAULT,BugleGservicesKeys.java:104)。 */
        const val MMS_TEXT_LIMIT: Int = 2000
    }
}
