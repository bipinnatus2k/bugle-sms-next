package dev.bipinnatus.messaging.core.data

import android.database.sqlite.SQLiteException
import androidx.room.withTransaction
import dev.bipinnatus.messaging.core.data.dao.SyncDao
import dev.bipinnatus.messaging.core.data.dao.SyncMessageRow
import dev.bipinnatus.messaging.core.data.datastore.MessagingDataStore
import dev.bipinnatus.messaging.core.data.entity.MessageEntity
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
 * [SyncService] 的 Room 实现(phase-2 X4,备胎——**不接线运行**,绞杀期 legacy
 * SyncManager/SyncMessagesAction 在岗;接线归 Phase 3 引擎票)。
 *
 * 控制流 = SyncMessagesAction 的三段移植(SMS 侧;下称 Action.java,源
 * src/com/android/messaging/datamodel/action/SyncMessagesAction.java):
 *  1. [sync] 入口:lowerBound 取 last_sync_time(Action.java:118-121);增量窗口失同步且
 *     全量退避已过则提升为全量(:153-176);shouldSync 门(:179)后 startSyncBatch(:180);
 *  2. 批次扫描:SyncCursorPair 的双流按时间戳降序合并比对(SMS 侧移植,见 [scanBatch]);
 *  3. 批次裁决:processBackgroundResponse 移植——orphan 丢弃(:352-358)→ 脏重扫
 *     (:360-382)→ 落库(:396-412)→ 批次推进 lastTimestamp+1(:427-444)→ 终局
 *     双持久化 + recents/olders 复查(:446-486)。
 *
 * 状态三件套(批次窗口 upperBound / 脏标记 max / in-progress)与旧 SyncManager 字段一一
 * 对应(SyncManager.java:70/75/80),锁与判异策略:
 *  - 单飞:票面指定 kotlinx Mutex,[shouldSync] 以 **tryLock** 取令牌(取不到 = 拒绝,
 *    与旧"在飞即拒"同型;改用挂起 lock 排队会变成 W1d 未锁定的"等待"语义);令牌状态同时
 *    镜像在 [syncInProgressTimestamp] 上(旧 mSyncInProgressTimestamp),两者只在
 *    [stateLock] 监视器内一起变更。
 *  - 批次窗口字段全部在 [stateLock] 内变更——旧五个状态机方法均为 synchronized 方法
 *    (SyncManager.java:115/126/149/225/234),监视器锁即其对应物。
 *  - 违规判异:旧用 eng 式 Assert 抛 AssertionError(SyncManager.java:116/127/235);
 *    新实现按票面改抛 IllegalStateException(触发条件逐一相同),原因::core:* 模块
 *    不依赖 legacy util 的 Assert 体系,Kotlin 惯用 check();差异登记于 x4-report。
 *
 * **占位登记(Phase 3 引擎票接管点)**:新增 SMS 的落库为**最小 messages 行**
 * ([toPlaceholderEntity]):sms_message_uri / received_timestamp / sent_timestamp /
 * message_status / message_protocol / seen / read 齐备,但 conversation_id 与参与者列为
 * null——旧 storeSms(SyncMessageBatch.java:126-192)先经 ThreadInfoCache.getOrCreateConversation
 * 做会话/参与者编排(telephony 收件人解析 + 规范化号码匹配 + 会话元数据刷新),该管线
 * 不在 X4 票面;null-conversation 行仅供计数收敛(旧 isSynchronized 按
 * `sms_message_uri NOTNULL` 计数比对,SyncCursorPair.java:642-706)与批次推进验证,
 * UI 不可见(列表视图按 sort_timestamp > 0 隐藏空会话,且行不入任何会话)。
 * Phase 3 接线时以完整编排替换 [applyBatch]。
 */
class RoomSyncService(
    private val gateway: TelephonySmsGateway,
    private val database: BugleDatabase,
    private val dataStore: MessagingDataStore,
    private val clock: Clock,
    private val ioDispatcher: CoroutineContext = Dispatchers.IO,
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
                // Action.java:153-176:窗口之下(-1..lowerBound)失同步 → 全量退避已过则提升。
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
            try {
                // upperBound = startTimestamp(Action.java:85/123 构造参数 → :180 startSyncBatch)。
                startSyncBatch(startTimestamp)

                runBatchLoop(
                    lowerBound = if (promotedToFull) -1L else lowerBound,
                    startTimestamp = startTimestamp,
                    promotedToFull = promotedToFull,
                )
            } finally {
                complete()
            }
        }

    /**
     * 批次循环(Action.java executeAction → doBackgroundWork → processBackgroundResponse 的
     * 归并形态;每轮 = 一批):扫描([scanBatch])→ orphan 检查(:352-358)→ 脏重扫
     * (:372-382,丢弃扫描结果、同窗口重开)→ 落库(:396-412)→ 推进 lastTimestamp+1
     * (:427-444)→ 终局双持久化 + recents/olders 复查(:446-486)。
     */
    private suspend fun runBatchLoop(
        lowerBound: Long,
        startTimestamp: Long,
        promotedToFull: Boolean,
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
                        smsDeleted = smsDeleted,
                    )
                }
                val scan = scanBatch(currentLowerBound, upperBound, maxUpdateParam)
                batches++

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
                    applyBatch(scan)
                    clock.millis() - t0
                } else {
                    0L
                }
                smsAdded += scan.adds.size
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
                smsDeleted = smsDeleted,
            )
        }
    }

    // ---------------------------------------------------------------------------
    // 批次扫描(SyncCursorPair SMS 侧移植)
    // ---------------------------------------------------------------------------

    /**
     * 一批扫描结果(旧以 ArrayList/Bundle 在 Action 与 SyncCursorPair 间传递)。
     *
     * @property adds          远端独有(待落库)。
     * @property deletes       本地独有/重复(待删除)。
     * @property lastTimestamp 本批见过的最小时间戳(SYNC_STARTING 起步取 min;
     *                         双侧扫尽 = [SYNC_COMPLETE] = -1)。
     */
    private data class BatchScan(
        val adds: List<TelephonySmsGateway.TelephonySmsRecord>,
        val deletes: List<SyncMessageRow>,
        val lastTimestamp: Long,
    )

    /**
     * SyncCursorPair.scan(SyncCursorPair.java:150-275)的 SMS 侧移植:两侧按时间戳降序
     * (远端 date / 本地 received_timestamp)合并比对:
     *  - 本地时间戳更大(或远端已尽)→ 本地独有,删(旧 :174-185);
     *  - 远端更大(或本地已尽)→ 远端独有,增(旧 :186-197);
     *  - 同时间戳 → 聚成组按 uri 判等(旧 DatabaseMessage.equals 仅比 uri,
     *    DatabaseMessages.java:66-81):组内本地重复行删(旧 :252-254)、本地独有删
     *    (旧 :261-265)、远端独有增(旧 :266-270);旧的单对快速路径(:212-229)是
     *    组大小为 1 的特例,组化实现覆盖同语义(等值组内 uri 相同 → 双侧都不动)。
     *
     * 扫描/更新双上限与旧同源:scan 上限 4000(BugleGservicesKeys.java:73-74,
     * = SIZE_MAX * 4);update 上限 = clamp(参数, 80, 1000)(BugleGservicesKeys.java:70-71 +
     * Action.java:201-202)。上限只在循环顶检查,同时间戳组内不设限——与旧一致。
     */
    private suspend fun scanBatch(lowerBound: Long, upperBound: Long, maxUpdateParam: Int): BatchScan {
        val maxMessagesToUpdate = SMS_SYNC_BATCH_SIZE_MIN
            .coerceAtLeast(minOf(maxUpdateParam, SMS_SYNC_BATCH_SIZE_MAX))

        // 远端:gateway 读(类型过滤 + 窗口 + date DESC);本地:Room DAO(投影 +
        // received_timestamp DESC)。窗口哨兵(<= 0 = 无界)由 gateway 实现与 [toDaoWindow] 同规则。
        val remote = gateway.querySmsInWindow(lowerBound, upperBound)
        val local = syncDao.querySyncRows(toDaoWindow(lowerBound), toDaoWindow(upperBound))

        val adds = ArrayList<TelephonySmsGateway.TelephonySmsRecord>()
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
                    (localRow != null && localRow.receivedTimestamp > remoteRow.dateMillis) -> {
                    // 本地独有 → 删(旧 174-185)。
                    deletes.add(localRow!!)
                    lastTimestamp = minOf(lastTimestamp, localRow.receivedTimestamp)
                    localIndex++
                    scanned++
                }

                localRow == null || localRow.receivedTimestamp < remoteRow.dateMillis -> {
                    // 远端独有 → 增(旧 186-197)。
                    adds.add(remoteRow)
                    lastTimestamp = minOf(lastTimestamp, remoteRow.dateMillis)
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
                    val remoteGroup = ArrayList<TelephonySmsGateway.TelephonySmsRecord>()
                    while (remoteIndex < remote.size && remote[remoteIndex].dateMillis == matchedTimestamp) {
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
                            "Duplicate remote SMS uri in matched group: ${record.uri}"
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
     * 落库(Action.java:396-412 SyncMessageBatch.updateLocalDatabase 的 X4 子集):
     * 单事务内先增后删(旧顺序 :84-98);删除按 128/组分批(旧 batchDelete,
     * SyncMessageBatch.java:344-364;MmsUtils.MAX_IDS_PER_QUERY = 128,MmsUtils.java:1163)。
     */
    private suspend fun applyBatch(scan: BatchScan): Unit = withContext(ioDispatcher) {
        database.withTransaction {
            for (record in scan.adds) {
                syncDao.insertSyncMessage(toPlaceholderEntity(record))
            }
            for (chunk in scan.deletes.chunked(DELETE_BATCH_SIZE)) {
                syncDao.deleteMessagesByIds(chunk.map { it.id })
            }
        }
    }

    /**
     * 远端记录 → 最小 messages 行(占位,见类 KDoc);状态映射 =
     * SyncMessageBatch.bugleStatusForSms(SyncMessageBatch.java:194-218)移植。
     */
    private fun toPlaceholderEntity(record: TelephonySmsGateway.TelephonySmsRecord): MessageEntity {
        val isOutgoing = record.type != MESSAGE_TYPE_INBOX
        val state = if (isOutgoing) {
            if (record.type == MESSAGE_TYPE_FAILED ||
                record.type == MESSAGE_TYPE_OUTBOX ||
                record.type == MESSAGE_TYPE_QUEUED ||
                (record.type == MESSAGE_TYPE_SENT && record.status >= STATUS_FAILED)
            ) {
                MessageState.OUTGOING_FAILED
            } else if (record.status == STATUS_COMPLETE) {
                MessageState.OUTGOING_DELIVERED
            } else {
                MessageState.OUTGOING_COMPLETE
            }
        } else {
            MessageState.INCOMING_COMPLETE
        }
        return MessageEntity(
            // 占位:会话/参与者编排不在 X4(类 KDoc);FK 列可空,schema 合法。
            conversationId = null,
            senderParticipantId = null,
            selfParticipantId = null,
            sentTimestamp = record.dateSentMillis ?: 0L,
            receivedTimestamp = record.dateMillis,
            protocol = Protocol.SMS.toLegacyValue(),
            status = state.toLegacyValue(),
            seen = if (record.seen) 1 else 0,
            read = if (record.read) 1 else 0,
            smsMessageUri = record.uri,
        )
    }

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
     * `sms_message_uri NOTNULL` + 窗口计数 vs 远端(类型过滤 + 窗口)计数,相等 = 已同步。
     * 容错照旧(:690-694):任一侧查询失败视为已同步,防无限重试;仅额外放行协程取消
     * (旧无协程,cancellation 语义为新栈必需)。
     */
    private suspend fun isWindowSynchronized(fromMillis: Long, toMillis: Long): Boolean = try {
        val localCount = syncDao.countSyncRows(toDaoWindow(fromMillis), toDaoWindow(toMillis))
        val remoteCount = gateway.countSmsInWindow(fromMillis, toMillis)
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
    }
}
