package dev.bipinnatus.messaging.core.data.mms

import android.net.Uri

/**
 * legacy(:app)MMS 操作缝(Z2;Y4 `LegacySmsReceiveOperations` 的同款架构决策)。
 *
 * 约束:`:core:data` 编译上不可见 `com.android.messaging.*`(:app 旧栈),而 MMS 的
 * bugle 侧写路径(参与者/会话/消息行事务、loadMms、通知、toast)与媒体预处理
 * (ImageResizer/MediaMetadataRetriever)只存在于 legacy 代码。故按 Y4 的
 * "用例持编排权、legacy 持事务语义"分界:本接口只承载纯数据载荷,`:app` 侧 Kotlin
 * 适配器(`LegacyMmsModule`)逐行调用旧静态方法(行号逐条标注)。过渡态:Phase 5
 * DB 写路径统一时随用例的等价实现一起撤除(与 Y4 缝同命运)。
 */
interface LegacyMmsOperations {

    // ------------------------------------------------------------------
    // 发送侧(SendMmsChannel 的组装段)
    // ------------------------------------------------------------------

    /**
     * self 的本机号码(旧 createSendReq 的 `PhoneUtils.get(subId).getCanonicalForSelf(true)`,
     * MmsUtils.java:2076;AckInd 的取值点 MmsSender.java:115)。
     */
    fun selfCanonicalNumber(subId: Int): String?

    /**
     * 图片部件的预算缩放(旧 addPicturePart,MmsUtils.java:439-499 的整体搬移):
     * 尺寸/字节预算内 → 原样读字节;超出 → ImageResizer 缩放(压缩为 jpeg,gif 保真),
     * 返回 (data, 可能被改写的 contentType)。null = 缩放失败(旧抛 OutOfMemoryError →
     * createMmsSendReq catch → 组包失败语义)。
     */
    fun prepareImagePart(
        subId: Int,
        uri: Uri,
        contentType: String,
        width: Int,
        height: Int,
        widthLimit: Int,
        heightLimit: Int,
        maxPartSize: Int,
    ): PreparedImagePart?

    // ------------------------------------------------------------------
    // 接收侧(ReceiveMmsUseCase;锚 = ReceiveMmsMessageAction.executeAction)
    // ------------------------------------------------------------------

    /**
     * self 参与者的归一化号码(旧 :71 `BugleDatabaseOperations.getOrCreateSelf(db, subId)
     * .getNormalizedDestination()`)。**保留 getOrCreateSelf 的建行副作用**(接收链的
     * self 参与者保证)。
     */
    fun selfNormalizedDestination(subId: Int): String?

    /** SyncManager.onNewMessageInserted(旧 :74-76;下载 finalize 段 :285-286 同源)。 */
    fun onNewMessageInserted(timestampMillis: Long)

    /**
     * bugle 侧占位行事务(旧 ReceiveMmsMessageAction.java:82-148 的**原样语句搬移**,
     * 由 :app 适配器执行):recipients/from/rawSender/blocked/autoDownload(allowMmsAutoRetrieve)
     * 判定 → getOrCreateConversationFromThreadId → 参与者两行 → createMmsMessage
     * (auto → RETRYING_AUTO_DOWNLOAD=104 / manual → YET_TO_MANUAL_DOWNLOAD=101)→
     * insertNewMessageInTransaction;manual 分支另含 updateConversationMetadata + toast +
     * provider 播发 + BugleNotifications(旧 :121-147)。
     *
     * @param notificationUri telephony 通知行地址(persist 产物;适配器内 loadMms 取
     *   threadId/字段落行)。
     * @return 占位行结果;null = 事务失败(调用方按"跳过处理"处置,旧码同)。
     */
    fun insertMmsPlaceholderInTransaction(notificationUri: String, subId: Int): MmsPlaceholderRow?

    /**
     * 下载成功的最终落行(旧 ProcessDownloadedMmsAction.processResult 的 mms != null
     * 分支,:425-533 的原样搬移:删通知行 → loadMms → 参与者/会话 → createMmsMessage
     * (INCOMING_COMPLETE=100)→ 覆写占位行(updateMessageInTransaction)→ 会话元数据
     * 刷新 → telephony READ 回写(:541-547)→ 通知/toast)。@return 占位行是否被成功
     * 覆写(false = 行被删等异常,调用方按失败终态兜底)。
     */
    fun finalizeDownloadedMms(params: MmsDownloadFinalizeParams): Boolean

    /**
     * 下载失败的收尾(旧 processResult else 分支 :512-534 + processBackgroundResponse
     * 的 toast/错误通知段 :354-385):会话元数据刷新 + auto→onMessageReceived toast /
     * manual→onSendMessageOrManualDownloadActionCompleted + 失败错误通知
     * (BugleNotifications UPDATE_ERRORS)。
     */
    fun onDownloadSettledFailure(params: MmsDownloadFailureParams)
}

/** [LegacyMmsOperations.prepareImagePart] 的产物(数据字节 + 可能被缩放改写的 contentType)。 */
class PreparedImagePart(val data: ByteArray, val contentType: String)

/**
 * [LegacyMmsOperations.insertMmsPlaceholderInTransaction] 的产物(编排所需的回传面)。
 *
 * @property messageId      占位行 bugle message id(十进制串;enqueueDownload 的路由键)。
 * @property conversationId 所属会话 id(通知/toast 用)。
 * @property autoDownload   自动/手动下载决策(旧 :93 blocked && allowMmsAutoRetrieve)。
 */
class MmsPlaceholderRow(
    val messageId: String,
    val conversationId: String,
    val autoDownload: Boolean,
)

/**
 * [LegacyMmsOperations.finalizeDownloadedMms] 的参数(纯数据;与旧 processResult 的
 * 局部变量一一对应)。
 *
 * @property messageId                    占位行 id(覆写目标)。
 * @property finalMmsUri                  persist(RetrieveConf)产出的 telephony 行地址
 *                                        (loadMms 的读取源)。
 * @property notificationUri              通知行地址(成功后删除,:427-429)。
 * @property notificationConversationId   通知占位时的会话 id(会话迁移判定 :497-508)。
 * @property notificationParticipantId    通知占位时的发件人参与者 id(:458-463 一致性日志)。
 * @property subId                        订阅。
 * @property autoDownload                 auto/manual(toast 分支,processBackgroundResponse :354-375)。
 * @property retrieveStatus               RetrieveConf 的 retrieve-status(bugle raw_status)。
 * @property requestStatus                MMS_REQUEST_*(0/1/2/3)语义的请求状态(日志/toast)。
 */
class MmsDownloadFinalizeParams(
    val messageId: String,
    val finalMmsUri: String,
    val notificationUri: String,
    val notificationConversationId: String?,
    val notificationParticipantId: String?,
    val subId: Int,
    val autoDownload: Boolean,
    val retrieveStatus: Int,
    val requestStatus: Int,
)

/**
 * [LegacyMmsOperations.onDownloadSettledFailure] 的参数(纯数据)。
 *
 * @property messageId        占位行 id。
 * @property conversationId   通知占位时的会话 id(会话刷新/toast 兜底)。
 * @property bugleStatus      引擎裁决的终态(106=DOWNLOAD_FAILED / 107=EXPIRED_OR_NOT_AVAILABLE)
 *                            或回退态(104/102)。
 * @property rawStatus        retrieve-status 或平台 http status。
 * @property autoDownload     toast 分支(旧 :354-375)。
 * @property subId            订阅。
 */
class MmsDownloadFailureParams(
    val messageId: String,
    val conversationId: String?,
    val bugleStatus: Int,
    val rawStatus: Int,
    val autoDownload: Boolean,
    val subId: Int,
)
