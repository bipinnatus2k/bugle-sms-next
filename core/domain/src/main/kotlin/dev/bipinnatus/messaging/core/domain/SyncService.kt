package dev.bipinnatus.messaging.core.domain

/**
 * 同步引擎(phase-2 X4):bugle 本地库与 Telephony Provider 之间消息同步的领域门面。
 * 实现位于 :core:data([RoomSyncService]);本接口保持零 Android 依赖。
 *
 * **备胎声明(phase-2 票面)**:本引擎**不接线运行**——绞杀期内 legacy
 * `SyncManager`(src/com/android/messaging/datamodel/SyncManager.java,下称 SyncManager.java)
 * 与 `SyncMessagesAction` 仍在岗;本接口只锁语义、交付测试,接线归 Phase 3 引擎票。
 *
 * **语义权威 = W1d 特征锁定报告**(migration-notes/phase1/w1d-report.md §2.3,下称 W1d)
 * 与被测旧码本尊。四个语义点逐条对应:
 *
 * | 语义点 | 本接口方法 | W1d 锁定的旧行为(行号 = SyncManager.java) |
 * |---|---|---|
 * | 单飞 | [shouldSync] / [complete] / [isSyncing] | shouldSync(169-199)置 in-progress 标记(196);期间增量与全量都被拒(184-190);complete()(252-260)释放;节流失败时**不**置单飞标记(先查退避 173-182 再查单飞 184) |
 * | 全量节流 | [delayUntilFullSync] | (206-220):LAST_FULL_SYNC_TIME 默认 -1 → 以 startTimestamp 为基线 → 延迟 0;有记录 → (last + 1h) - now(SMS_FULL_SYNC_BACKOFF_TIME_MILLIS_DEFAULT = 1h);只作用于 full |
 * | 批次窗口 | [startSyncBatch] / [isBatchDirty] / [onNewMessageInserted] | startSyncBatch(115-119)记 upperBound;onNewMessageInserted(149-161)只收 timestamp <= upperBound 的插入且 clamp 到 upperBound(152);isBatchDirty(126-142)= max >= 0 && max >= lower,消费即复位(138-139) |
 * | 脏窗口重扫 | [isBatchDirty] + [sync] | SyncMessagesAction.processBackgroundResponse(action/SyncMessagesAction.java:360-382):dirty → 丢弃本批扫描结果、同窗口重开批次 |
 *
 * 另锁两个辅助语义(W1d §2.3):orphan 判定([isSyncing] 带 upperBound 重载,234-237)与
 * first-sync 标志([hasFirstSyncCompleted] / [resetLastSyncTimestamps],242-247 / 318-323)。
 *
 * **与票面示例签名的差异(可微调范围,登记于 x4-report)**:
 *  - [shouldSync] / [delayUntilFullSync] / [hasFirstSyncCompleted] / [resetLastSyncTimestamps]
 *    为 **suspend**:节流基线与 first-sync 标志在新栈存于 DataStore(X3 的
 *    last_sync_time_millis / last_full_sync_time_millis 键),无同步读取路径;runBlocking 桥接
 *    会在协程上下文里引入死锁面,不予采用。旧码签名是同步的(BuglePrefs 同步读),
 *    行为语义(判什么、置什么)与旧逐行对齐,仅挂起性不同。
 *  - [sync] / [shouldSync] 的 `startTimestamp` 为非空 `Long`(票面示例为 `Long?`):
 *    旧码该参数恒为真实时刻(SyncMessagesAction.java:81/97/109 的 System.currentTimeMillis()
 *    派生),不存在空路径;"未同步过"的哨兵由 DataStore 键默认 -1 承担,不走参数空值。
 */
interface SyncService {

    /**
     * 执行一次同步并跑完整个批次循环(SyncMessagesAction.executeAction → doBackgroundWork →
     * processBackgroundResponse 的控制流移植,SMS 侧)。
     *
     * @param full true = 全量同步(镜像 SyncMessagesAction.fullSync,java:77-88:
     *   lowerBound 直接取 -1,不做入口 in-sync 检查);false = 增量(镜像 sync(startTimestamp),
     *   java:112-126:lowerBound 取 last_sync_time,入口检查发现窗口失同步且全量退避已过时
     *   **提升为全量**,java:153-176)。
     * @param startTimestamp 本次同步的起始时刻(旧恒为 now,见类 KDoc 签名差异说明);
     *   同步完成后作为 last_sync_time / 全量时 last_full_sync_time 持久化(java:448-452)。
     * @return [SyncResult];[SyncResult.started] = false 表示被节流/单飞拒绝,未做任何事
     *   (java:179 shouldSync 拒绝路径)。
     */
    suspend fun sync(full: Boolean, startTimestamp: Long): SyncResult

    /**
     * 同步允许性检查(旧 shouldSync,169-199):full 时先查全量节流(173-182,失败**不**
     * 置单飞标记),再查单飞(184-190);允许则记 in-progress = startTimestamp(196)。
     *
     * @return true = 调用方获得本次同步权,必须以 [complete] 释放(与旧契约一致)。
     */
    suspend fun shouldSync(full: Boolean, startTimestamp: Long): Boolean

    /**
     * 开启一个同步批次(旧 startSyncBatch,115-119):记录 upperBound 并清脏标记。
     *
     * @throws IllegalStateException 已有开启中的批次时(旧 116 为
     *   `Assert.isTrue(mCurrentUpperBoundTimestamp < 0)` → AssertionError;新实现按票面
     *   改用 IllegalStateException,触发条件相同,差异登记于 x4-report)。
     */
    fun startSyncBatch(upperBoundTimestamp: Long)

    /**
     * 本地新消息入库通知(旧 onNewMessageInserted,149-161):仅当存在开启中的批次且
     * `timestamp <= upperBound` 时记脏;**记脏值 clamp 到 upperBound**
     * (`max(upperBound, timestamp)`,旧 152)——与旧一致如实复刻,不修正(票面:
     * 该 clamp 使"窗口内任一插入 → isBatchDirty 对一切合理 lowerBound 恒真"成为锁定行为,
     * 修正与否是 Phase 3 引擎票的决策点)。
     */
    fun onNewMessageInserted(timestamp: Long)

    /**
     * 批次脏检查(旧 isBatchDirty,126-142):`max >= 0 && max >= lowerBound`;
     * **消费即复位**(138-139)——返回后批次即关闭,再次调用前必须重新 [startSyncBatch]。
     *
     * @throws IllegalStateException 无开启中的批次时(旧 127 AssertionError,同上改型)。
     */
    fun isBatchDirty(lowerBoundTimestamp: Long): Boolean

    /**
     * 标记同步完成、释放单飞(旧 complete,252-260)。旧实现对未在飞状态同样安全
     * (只清标记),新实现保持该幂等性。
     */
    fun complete()

    /**
     * 是否有同步在飞(旧 isSyncing 无参重载,225-227):in-progress 标记 >= 0。
     */
    fun isSyncing(): Boolean

    /**
     * orphan 判定(旧 isSyncing(upperBound),234-237):开启中批次的 upperBound 与给定值
     * 相等则为真;不等 = 该批次是(旧场景)上个进程遗留的孤儿批次,调用方(SyncMessagesAction
     * java:352-358)据此丢弃扫描结果。
     *
     * @throws IllegalStateException upperBoundTimestamp < 0 时(旧 235 AssertionError,同上改型)。
     */
    fun isSyncing(upperBoundTimestamp: Long): Boolean

    /**
     * 距允许全量同步的延迟毫秒(旧 delayUntilFullSync,206-220):0 = 可立即全量;
     * 基线 = last_full_sync_time < 0 时取 startTimestamp 本身,否则 last + 1h
     * (SMS_FULL_SYNC_BACKOFF_TIME_MILLIS_DEFAULT,BugleGservicesKeys.java:89)。
     */
    suspend fun delayUntilFullSync(startTimestamp: Long): Long

    /**
     * 首次同步是否已完成(旧 getHasFirstSyncCompleted,242-247):镜像 last_sync_time 键
     * 是否 != 默认 -1。
     */
    suspend fun hasFirstSyncCompleted(): Boolean

    /**
     * 双复位 last_sync_time / last_full_sync_time 为 -1(旧 resetLastSyncTimestamps,318-323;
     * 旧码为 static——清空应用全部同步水位,新实现同语义作用于 DataStore 两键)。
     */
    suspend fun resetLastSyncTimestamps()

    /**
     * 首次同步是否仍未完成的**实时观察**(S6 真机修复:旧 getHasFirstSyncCompleted 的
     * 活流形态,值 = last_sync_time 键是否仍为默认 -1)。消费方 = 会话列表空态的
     * "正在加载对话…"占位(legacy ConversationListFragment.updateEmptyListUi:351-368 的
     * 首同步分支——S6 前翻转时被"略"掉,首启大历史量下表现为无提示白屏,真机反馈补齐)。
     */
    fun observeInitialSyncPending(): kotlinx.coroutines.flow.Flow<Boolean>
}

/**
 * [SyncService.sync] 的结果(旧码无对应物——旧以 Action Bundle + 副作用回报;新引擎以
 * 值回报供调用方与测试观测,字段均可追溯到旧行为点):
 *
 * @property started        是否实际开始( false = 被节流或单飞拒绝,java:179 拒绝路径)。
 * @property promotedToFull 增量入口检查发现窗口失同步且全量退避已过、提升为全量
 *                          (SyncMessagesAction.java:158-165)。
 * @property orphaned       批次 upperBound 与开启时不符,扫描结果被丢弃
 *                          (java:352-358;新引擎内只能由外部抢占 startSyncBatch 触发,
 *                          语义差异见实现注释)。
 * @property failed         扫描/落库失败,按旧 SYNC_FAILED 路径终局
 *                          (java:361-371:双持久化节流水位后 complete)。除
 *                          SQLiteException 外,同刻重复远端 uri 等非取消异常也归入
 *                          本路径:扫描期的异常必须先关批次窗口,否则下一次 sync 会在
 *                          startSyncBatch 再次失败(进程常驻下的楔死)。
 * @property batches        实际扫描的批次总数(含脏重扫;旧每批 = 一次 doBackgroundWork)。
 * @property dirtyRescans   isBatchDirty == true 触发的同窗口重扫次数(java:372-382)。
 * @property smsAdded       实际落库的新增 SMS 行数(不含被脏重扫丢弃的扫描结果)。
 * @property mmsAdded       实际落库的新增 MMS 行数(S6/C2 扩展;旧 smsToAdd/mmsToAdd
 *                          双容器的 mms 侧)。
 * @property smsDeleted     实际删除的本地行数(同上;SMS+MMS 本地行合计——本地扫描过滤
 *                          `sms_message_uri NOT NULL` 天然含 MMS 行,C2 勘记 1)。
 */
data class SyncResult(
    val started: Boolean,
    val promotedToFull: Boolean = false,
    val orphaned: Boolean = false,
    val failed: Boolean = false,
    val batches: Int = 0,
    val dirtyRescans: Int = 0,
    val smsAdded: Int = 0,
    val mmsAdded: Int = 0,
    val smsDeleted: Int = 0,
)
