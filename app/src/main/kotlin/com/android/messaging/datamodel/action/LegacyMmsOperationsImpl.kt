package com.android.messaging.datamodel.action

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony.Mms
import android.support.v7.mms.pdu.ContentType
import android.widget.Toast
import com.android.messaging.R
import com.android.messaging.mmslib.SqliteWrapper
import com.android.messaging.sms.MmsUtils
import com.android.messaging.util.AccessibilityUtil
import com.android.messaging.util.BugleStaticContext
import com.android.messaging.util.ImageUtils
import com.android.messaging.util.ImageUtils.ImageResizer
import com.android.messaging.util.LogUtil
import com.android.messaging.util.PhoneUtils
import com.android.messaging.util.ThreadUtil
import dev.bipinnatus.messaging.core.data.ConversationFocusState
import dev.bipinnatus.messaging.core.domain.MessagingNotifier
import dev.bipinnatus.messaging.core.domain.TelephonySmsGateway
import dev.bipinnatus.messaging.core.data.mms.FinalizedMmsPart
import dev.bipinnatus.messaging.core.data.mms.FinalizedMmsRecord
import dev.bipinnatus.messaging.core.data.mms.LegacyMmsOperations
import dev.bipinnatus.messaging.core.data.mms.MmsDownloadFailureParams
import dev.bipinnatus.messaging.core.data.mms.MmsDownloadFinalizeParams
import dev.bipinnatus.messaging.core.data.mms.MmsFailureUi
import dev.bipinnatus.messaging.core.data.mms.MmsPlaceholderOutcome
import dev.bipinnatus.messaging.core.data.mms.MmsReceiveFinalizer
import dev.bipinnatus.messaging.core.data.mms.PreparedImagePart
import dev.bipinnatus.messaging.core.data.receive.LegacySmsReceiveOperations
import java.io.IOException
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch

/**
 * legacy MMS 操作缝的 :app 适配器。**S12 收窄**:bugle_db 半边(占位行事务/失败收尾的
 * 落库腿/getOrCreateSelf)已下沉 `:core:data` 的 [MmsPlaceholderWriter],本类只剩 :app
 * 独占的非 DB 面——telephony 读取(loadMms + 投影)、媒体预处理(ImageResizer)、偏好读
 * (allowMmsAutoRetrieve)与 UI 收尾(toast/通知;通知状态机按票面"刻意不做"归 legacy)。
 * 方法体 = 旧静态方法链的原样搬移(行号逐条标注)。
 *
 * S13③:通知腿(BugleNotifications.update)随转发壳终结直呼注入的 [MessagingNotifier]
 * (UPDATE_ALL = 消息/失败两腿按原序,fire-and-forget 同旧 LegacyNotifierBridge 的
 * GlobalScope(IO) 形态);BugleActionToasts.onSendMessageOrManualDownloadActionCompleted
 * 体折叠进 [showSendMessageOrManualDownloadActionCompletedToast](唯一活外部调用 =
 * onDownloadSettledFailureUi;onMessageReceived 腿已由 LegacySmsReceiveOperationsImpl
 * .toastMessageReceived 替代);MessageData 常量迁本类 companion。
 */
@Singleton
class LegacyMmsOperationsImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    /** C4:最终落行的 :core:data 承接者(DataModule 提供同一 BugleDatabase/网关单例)。 */
    private val gateway: TelephonySmsGateway,
    private val finalizer: MmsReceiveFinalizer,
    /** 接收 toast 的共享实现(无障碍面;与 SMS 接收同一实现,单一事实源)。 */
    private val receiveUiOperations: LegacySmsReceiveOperations,
    /** S13③:现代通知器直呼面(旧 BugleNotifications.update 的等价入参面)。 */
    private val notifier: MessagingNotifier,
) : LegacyMmsOperations {

    companion object {
        private const val TAG = LogUtil.BUGLE_DATAMODEL_TAG

        /**
         * S13③:MessageData 退场后随折叠腿迁址的终态常量(值 = MessageData
         * .BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED = 106;唯一消费点 = 本类
         * onDownloadSettledFailureUi 的失败错误通知门,CLID:202 消费方随 CLID 同亡)。
         */
        private const val BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED = 106
    }

    // ------------------------------------------------------------------
    // 发送侧
    // ------------------------------------------------------------------

    override fun selfCanonicalNumber(subId: Int): String? =
        PhoneUtils.get(subId).getCanonicalForSelf(true /*allowOverride*/) // MmsUtils.java:2076

    /** 旧 MmsUtils.addPicturePart(MmsUtils.java:439-499)的原样搬移。 */
    override fun prepareImagePart(
        subId: Int,
        uri: Uri,
        contentType: String,
        width: Int,
        height: Int,
        widthLimit: Int,
        heightLimit: Int,
        maxPartSize: Int,
    ): PreparedImagePart? {
        // Swap the width and height limits to match the orientation of the image(:448-452)
        var wLimit = widthLimit
        var hLimit = heightLimit
        if ((height > width) != (heightLimit > widthLimit)) {
            val temp = wLimit
            wLimit = hLimit
            hLimit = temp
        }
        val orientation = ImageUtils.getOrientation(context, uri) // :454
        val imageSize = dataSizeOf(uri) // getDataLength :455/584-605
        if (imageSize <= 0) {
            LogUtil.e(TAG, "Can't get image", Exception())
            return null
        }
        // Check if we're already within the limits - in which case we don't need to resize(:472-480)
        return if (imageSize <= maxPartSize &&
            width <= wLimit &&
            height <= hLimit &&
            (orientation == androidx.exifinterface.media.ExifInterface.ORIENTATION_UNDEFINED ||
                orientation == androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL)
        ) {
            val data = try {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            } catch (e: Exception) {
                null
            } ?: return null
            PreparedImagePart(data, contentType)
        } else {
            val data = ImageResizer.getResizedImageData( // getResizedImageAsPart :482-483
                width, height, orientation, wLimit, hLimit, maxPartSize, uri, context, contentType,
            ) ?: return null
            // Any static images will be compressed into a jpeg(:656-659)
            val resizedType = if (ImageUtils.isGif(contentType, uri)) {
                ContentType.IMAGE_GIF
            } else {
                ContentType.IMAGE_JPEG
            }
            PreparedImagePart(data, resizedType)
        }
    }

    // ------------------------------------------------------------------
    // 接收侧(S12 收窄后:telephony 读取 + 偏好读 + UI 收尾)
    // ------------------------------------------------------------------

    override fun loadMmsRecord(notificationUri: String): FinalizedMmsRecord? {
        val mms = MmsUtils.loadMms(Uri.parse(notificationUri)) ?: return null
        return projectLoadedMms(mms)
    }

    override fun allowMmsAutoRetrieve(subId: Int): Boolean =
        MmsUtils.allowMmsAutoRetrieve(subId) // 旧 :93 的偏好/漫游判定(原样留 :app)

    override fun onPlaceholderManualSettled(outcome: MmsPlaceholderOutcome) {
        // 旧 :127(BugleActionToasts.onMessageReceived;C4 收窄的共享 toast 实现,载荷由
        // 落库半边给出)+ :141-142 的通知刷新。auto 分支调用方不触达本面。
        outcome.manualToast?.let { payload ->
            receiveUiOperations.toastMessageReceived(
                payload.conversationId,
                payload.senderDisplayName,
                payload.messageText,
            )
        }
        notifyAsync(outcome.row.conversationId, errorsToo = true)
    }

    /**
     * S13③:旧 BugleNotifications.update(silent, conversationId, coverage) 转发壳的直呼
     * 等价物——errorsToo = true 时 UPDATE_ALL(消息腿 + 失败腿按原序,BugleNotifications
     * .update :74-79 的 coverage 掩码语义);fire-and-forget 同旧 LegacyNotifierBridge 的
     * GlobalScope(Dispatchers.IO) 形态,Assert.isNotMainThread 线程纪律由此保持(主线程
     * 调用点不阻塞等待)。
     */
    private fun notifyAsync(conversationId: String?, errorsToo: Boolean) {
        GlobalScope.launch(Dispatchers.IO) {
            notifier.updateMessages(false /* silent */, conversationId)
            if (errorsToo) {
                notifier.updateErrors(false /* silent */)
            }
        }
    }

    override fun onDownloadSettledFailureUi(params: MmsDownloadFailureParams, ui: MmsFailureUi) {
        // toast 段(旧 :354-375):auto → 宣告 wap push 消息到达(载荷空 = 旧行缺失同跳过);
        // manual → 动作完成 toast。DB 半边(读载荷 + 元数据刷新)已由
        // MmsPlaceholderWriter.settleDownloadFailure 完成。
        if (params.autoDownload) {
            ui.autoToast?.let { payload ->
                receiveUiOperations.toastMessageReceived(
                    payload.conversationId,
                    payload.senderDisplayName,
                    payload.messageText,
                )
            }
        } else {
            showSendMessageOrManualDownloadActionCompletedToast( // :368-374
                params.conversationId, false /*success*/,
                MmsUtils.MMS_REQUEST_MANUAL_RETRY, false /*isSms*/, params.subId, false /*isSend*/,
            )
        }
        // 失败错误通知(旧 :383-385,UPDATE_ERRORS 单腿直呼)。
        if (params.bugleStatus == BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED) {
            GlobalScope.launch(Dispatchers.IO) {
                notifier.updateErrors(false /* silent */)
            }
        }
    }

    /**
     * S13③:旧 BugleActionToasts.onSendMessageOrManualDownloadActionCompleted
     * (BugleActionToasts.kt:57-106)的原样折叠——触摸探索门 + 失败/重试文案逐行搬移;
     * 数据模型读点改 [ConversationFocusState],上下文改 [BugleStaticContext]。
     */
    private fun showSendMessageOrManualDownloadActionCompletedToast(
        conversationId: String?,
        success: Boolean,
        status: Int,
        isSms: Boolean,
        subId: Int,
        isSend: Boolean,
    ) {
        // We only show notifications for two cases, i.e. when mobile data is off or when we are
        // in airplane mode, both of which fail fast with permanent failures.
        if (!success && status == MmsUtils.MMS_REQUEST_MANUAL_RETRY) {
            val phoneUtils = PhoneUtils.get(subId)
            if (phoneUtils.isAirplaneModeOn()) {
                if (isSend) {
                    showToast(R.string.send_message_failure_airplane_mode)
                } else {
                    showToast(R.string.download_message_failure_airplane_mode)
                }
                return
            } else if (!isSms && !phoneUtils.isMobileDataEnabled()) {
                if (isSend) {
                    showToast(R.string.send_message_failure_no_data)
                } else {
                    showToast(R.string.download_message_failure_no_data)
                }
                return
            }
        }

        if (AccessibilityUtil.isTouchExplorationEnabled(BugleStaticContext.get())) {
            val isFocusedConversation = ConversationFocusState.isFocusedConversation(conversationId)
            if (isFocusedConversation && success) {
                // Using View.announceForAccessibility may be preferable, but we do not have a
                // View, and so we use a toast instead.
                showToast(if (isSend) R.string.send_message_success
                    else R.string.download_message_success)
                return
            }

            // {@link MessageNotificationState#checkFailedMessages} does not post a notification for
            // failures in observable conversations. For accessibility, we provide an indication
            // here.
            val isObservableConversation = ConversationFocusState.isNewMessageObservable(
                conversationId)
            if (isObservableConversation && !success) {
                showToast(if (isSend) R.string.send_message_failure
                    else R.string.download_message_failure)
            }
        }
    }

    /** 旧 BugleActionToasts.showToast(Int)(BugleActionToasts.kt:126-131)的原样搬移。 */
    private fun showToast(messageResId: Int) {
        ThreadUtil.getMainThreadHandler().post {
            Toast.makeText(
                BugleStaticContext.get(),
                BugleStaticContext.get().getString(messageResId),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    /**
     * 旧 ProcessDownloadedMmsAction.processResult 的 mms != null 分支(:425-533)+ toast 段
     * (:354-375)原样搬移。S6/C4 起 bugle 落库半边(:443-511)在 [MmsReceiveFinalizer]
     * (载荷 = [FinalizedMmsRecord],由 loadMms 已加载字段机械投影);本类保留 telephony 侧
     * (删通知行 :427-429、loadMms :432、mms 行 READ 回写 :541-547)与通知/toast 面。
     */
    override fun finalizeDownloadedMms(params: MmsDownloadFinalizeParams): Boolean {
        val finalMmsUri = Uri.parse(params.finalMmsUri)
        val notificationUri = Uri.parse(params.notificationUri)

        // Delete the initial M-Notification.ind from telephony(:427-429)
        SqliteWrapper.delete(context, context.contentResolver, notificationUri, null, null)

        // Read the sent MMS from the telephony provider(:432)
        val mms = MmsUtils.loadMms(finalMmsUri) ?: return false

        // 落库半边(C4):参与者/会话/消息行/元数据刷新在 :core:data 的 Room 事务内;
        // 载荷映射 = 已加载字段的机械投影(主题已解码、时刻已 ×1000、尺寸已 processParts)。
        val outcome = finalizer.finalizeDownloaded(params, projectLoadedMms(mms))

        if (outcome.finalized) {
            // Update mms table with read status now we know the conversation id(:541-547)
            val values = ContentValues(1)
            values.put(Mms.READ, outcome.messageInFocusedConversation)
            SqliteWrapper.update(context, context.contentResolver, finalMmsUri, values, null, null)

            if (params.autoDownload) {
                // toast 段(旧 processBackgroundResponse :354-367 的 auto 分支;发送方显示名/
                // 正文由落库半边按刷新后参与者行与消息正文给出)。
                receiveUiOperations.toastMessageReceived(
                    outcome.conversationId ?: params.notificationConversationId ?: "",
                    outcome.senderDisplayName,
                    outcome.messageText,
                )
            }
        }
        // Show a notification(:550);provider 播发(:553-557)随 L2.2 删除——现代读者走 Room 失效桥。
        notifyAsync(outcome.conversationId, errorsToo = true)
        return outcome.finalized
    }

    /** loadMms 产物 → [FinalizedMmsRecord] 机械投影(C4 同款映射;S12 起两条读取腿共用)。 */
    private fun projectLoadedMms(mms: com.android.messaging.sms.DatabaseMessages.MmsMessage): FinalizedMmsRecord =
        FinalizedMmsRecord(
            mmsId = mms.getId(), // getId()(部件 mid/addr 查询键)
            uri = mms.getUri()!!, // getUri()(落 messages.sms_message_uri)
            threadId = mms.mThreadId,
            subId = mms.getSubId(), // getSubId()(行内 sub_id 的有效值映射,self 订阅)
            pduMessageType = mms.mMmsMessageType,
            subject = mms.mSubject,
            size = mms.getSize(), // getSize()(m_size 直用,否则主题字节 + 部件尺寸和)
            dateMillis = mms.mTimestampInMillis,
            sentMillis = mms.mSentTimestampInMillis,
            priority = mms.mPriority,
            contentLocation = mms.mContentLocation,
            transactionId = mms.mTransactionId,
            expiryMillis = mms.mExpiryInMillis,
            responseStatus = mms.mResponseStatus,
            retrieveStatus = mms.mRetrieveStatus,
            parts = mms.mParts.map { part ->
                FinalizedMmsPart(
                    contentType = part.mContentType,
                    text = part.mText,
                    dataUri = part.getDataUri().toString(),
                )
            },
        )

    /** 旧 MmsUtils.getDataLength(MmsUtils.java:584-605)的等价物(addPicturePart 的取长调用点)。 */
    private fun dataSizeOf(uri: Uri): Int {
        var stream: java.io.InputStream? = null
        return try {
            stream = context.contentResolver.openInputStream(uri)
            stream?.available() ?: 0
        } catch (e: java.io.FileNotFoundException) {
            LogUtil.e(TAG, "getDataLength couldn't open: $uri", e)
            0
        } catch (e: IOException) {
            LogUtil.e(TAG, "getDataLength couldn't stream: $uri", e)
            0
        } finally {
            try {
                stream?.close()
            } catch (e: IOException) {
                // no action
            }
        }
    }

}