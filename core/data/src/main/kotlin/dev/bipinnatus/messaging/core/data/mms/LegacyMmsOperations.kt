package dev.bipinnatus.messaging.core.data.mms

import android.net.Uri

/**
 * legacy(:app)MMS 操作缝(Z2;Y4 `LegacySmsReceiveOperations` 的同款架构决策)。
 *
 * **S12 收窄**:本缝的 bugle_db 半边(占位行事务/失败收尾的落库腿/getOrCreateSelf)已
 * 下沉 `:core:data` 的 [MmsPlaceholderWriter](接口 KDoc 原承诺"DB 写路径统一时撤除 DB
 * 面"的兑现),本接口只剩 :app 独占的非 DB 面——telephony 读取(loadMms)、媒体预处理
 * (ImageResizer)、偏好读(allowMmsAutoRetrieve)与 UI 收尾(toast/通知,资源与
 * BugleNotifications 在 :app)。发送侧两面不动。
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
    // 接收侧(ReceiveMmsUseCase 编排 + MmsPlaceholderWriter 落库;S12 收窄后残余面)
    // ------------------------------------------------------------------

    /**
     * telephony 行读取(loadMms,MmsUtils.java:441-498;PDU/mmslib 资产在 :app)并投影为
     * [FinalizedMmsRecord](load 段已完成主题解码与秒→毫秒换算、媒体部件已带修正类型)。
     * null = 行读取失败(旧 loadMms 返 null → ReceiveMmsMessageAction :82 的跳过分支)。
     */
    fun loadMmsRecord(notificationUri: String): FinalizedMmsRecord?

    /**
     * 自动下载决策的偏好面(旧 MmsUtils.allowMmsAutoRetrieve :1586-1603 原样留在 :app:
     * auto_retrieve 偏好 + 漫游态;偏好镜像由 S7a/P6 的 DataStoreSettingsRepository 维持)。
     */
    fun allowMmsAutoRetrieve(subId: Int): Boolean

    /**
     * 下载成功的最终落行壳(旧 ProcessDownloadedMmsAction.processResult 的 mms != null
     * 分支):telephony 侧职责(删通知行/loadMms 读取/mms 行 READ 回写)与 UI 面(toast/
     * 通知)留在 :app;bugle 落库半边经 [MmsReceiveFinalizer](S6/C4 起)。false = 落库
     * 失败(占位行被删等),调用方按失败终态兜底。
     */
    fun finalizeDownloadedMms(params: MmsDownloadFinalizeParams): Boolean

    /**
     * manual 占位落库后的 UI 收尾(旧 ReceiveMmsMessageAction :141-147;载荷由落库半边
     * 给出):接收 toast(BugleActionToasts.onMessageReceived 同文案,C4 收窄的共享实现)
     * + BugleNotifications.update(false, conversationId, UPDATE_ALL)。auto 分支不调用。
     */
    fun onPlaceholderManualSettled(outcome: MmsPlaceholderOutcome)

    /**
     * 下载失败收尾的 UI 面(旧 ProcessDownloadedMmsAction processBackgroundResponse
     * :354-375 + :383-385;DB 半边已由 [MmsPlaceholderWriter.settleDownloadFailure] 完成
     * ——toast 载荷/刷新在其内):auto → 接收 toast(载荷空 = 旧行缺失同跳过)/ manual →
     * 动作完成 toast;失败错误通知(仅 DOWNLOAD_FAILED(106))。
     */
    fun onDownloadSettledFailureUi(params: MmsDownloadFailureParams, ui: MmsFailureUi)
}

/** [LegacyMmsOperations.prepareImagePart] 的产物(数据字节 + 可能被缩放改写的 contentType)。 */
class PreparedImagePart(val data: ByteArray, val contentType: String)

/**
 * 接收 toast 的过桥载荷(旧 BugleActionToasts.onMessageReceived 的输入三面:
 * conversationId / 发件人显示名(preferFullName = false)/ 消息文本)。
 */
class MmsReceiveToastPayload(
    val conversationId: String,
    val senderDisplayName: String?,
    val messageText: String,
)

/**
 * [MmsPlaceholderWriter.insertPlaceholder] 的产物(调用方处置面)。
 *
 * @property row         占位行回执(messageId/conversationId/autoDownload;messageId 为
 *                       enqueueDownload 的路由键)。
 * @property manualToast manual 分支的接收 toast 载荷(非 null 当且仅当 !autoDownload);
 *                       auto = null(:app 收尾面按 outcome.row.autoDownload 分流)。
 */
class MmsPlaceholderOutcome(
    val row: MmsPlaceholderRow,
    val manualToast: MmsReceiveToastPayload?,
)

/**
 * [MmsPlaceholderWriter.settleDownloadFailure] 的产物(:app UI 收尾面输入)。
 *
 * @property autoToast auto 分支的接收 toast 载荷(null = 占位行缺失,旧码同样跳过 toast)。
 */
class MmsFailureUi(
    val autoToast: MmsReceiveToastPayload?,
)

/**
 * 占位行回执(编排所需的回传面;S12 前由 :app 适配器产出,现由落库半边产出)。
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
 * [LegacyMmsOperations] 旧 DB 面(FinalizeDownloadedMms)的参数(纯数据;与旧 processResult
 * 的局部变量一一对应)。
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
 * 下载失败收尾的参数(纯数据)。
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
