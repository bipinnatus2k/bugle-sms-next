package com.android.messaging.datamodel.action

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.Telephony.Mms
import android.support.v7.mms.pdu.ContentType
import android.text.TextUtils
import com.android.messaging.Factory
import dev.bipinnatus.messaging.core.data.di.SyncAccess
import com.android.messaging.datamodel.BugleDatabaseOperations
import com.android.messaging.datamodel.BugleNotifications
import com.android.messaging.datamodel.DataModel
import com.android.messaging.datamodel.MessagingContentProvider
import com.android.messaging.datamodel.data.MessageData
import com.android.messaging.datamodel.data.ParticipantData
import com.android.messaging.mmslib.SqliteWrapper
import com.android.messaging.sms.MmsUtils
import com.android.messaging.datamodel.BugleNotifications.UPDATE_ALL
import com.android.messaging.util.ImageUtils
import com.android.messaging.util.ImageUtils.ImageResizer
import com.android.messaging.util.LogUtil
import com.android.messaging.util.MediaMetadataRetrieverWrapper
import com.android.messaging.util.PhoneUtils
import dev.bipinnatus.messaging.core.data.mms.LegacyMmsOperations
import dev.bipinnatus.messaging.core.data.mms.MmsDownloadFailureParams
import dev.bipinnatus.messaging.core.data.mms.MmsDownloadFinalizeParams
import dev.bipinnatus.messaging.core.data.mms.MmsPlaceholderRow
import dev.bipinnatus.messaging.core.data.mms.PreparedImagePart
import java.io.IOException
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * legacy MMS 操作缝的 :app 适配器:方法体 = 旧静态方法链的**原样搬移**(行号逐条标注,
 * 语义零漂移;与 Y4 LegacySmsReceiveOperationsImpl 同款纪律)。
 */
@Singleton
class LegacyMmsOperationsImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : LegacyMmsOperations {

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
    // 接收侧(锚 = ReceiveMmsMessageAction.executeAction / ProcessDownloadedMmsAction)
    // ------------------------------------------------------------------

    override fun selfNormalizedDestination(subId: Int): String? {
        val db = DataModel.get().getDatabase()
        val self = BugleDatabaseOperations.getOrCreateSelf(db, subId) // 旧 :71(getOrCreateSelf 副作用保留)
        return self.getNormalizedDestination()
    }

    override fun onNewMessageInserted(timestampMillis: Long) {
        // S6/C3: moved to the Room sync service (was SyncManager).
        SyncAccess.onNewMessageInserted(context, timestampMillis) // 旧 :75-76
    }

    /** 旧 ReceiveMmsMessageAction.executeAction :82-148 的原样搬移(占位行事务)。 */
    override fun insertMmsPlaceholderInTransaction(
        notificationUri: String,
        subId: Int,
    ): MmsPlaceholderRow? {
        val db = DataModel.get().getDatabase()
        val uri = Uri.parse(notificationUri)

        val mms = MmsUtils.loadMms(uri) ?: return null
        val recipients = MmsUtils.getRecipientsByThread(mms.mThreadId) // :83
        var from = MmsUtils.getMmsSender(recipients, mms.getUri()) // :84
        if (from == null) {
            from = ParticipantData.getUnknownSenderDestination() // :85-88
        }
        val rawSender = ParticipantData.getFromRawPhoneBySimLocale(from, subId) // :89-90
        val blocked = BugleDatabaseOperations.isBlockedDestination(
            db, rawSender.getNormalizedDestination(),
        ) // :91-92
        val autoDownload = !blocked && MmsUtils.allowMmsAutoRetrieve(subId) // :93
        val conversationId = BugleDatabaseOperations.getOrCreateConversationFromThreadId(
            db, mms.mThreadId, blocked, subId,
        ) // :94-96

        val messageInFocusedConversation = DataModel.get().isFocusedConversation(conversationId) // :98-99
        val messageInObservableConversation = DataModel.get().isNewMessageObservable(conversationId) // :100-101

        mms.mRead = messageInFocusedConversation // :104
        mms.mSeen = messageInObservableConversation || blocked // :105

        var message: MessageData? = null
        db.beginTransaction()
        try {
            val participantId = BugleDatabaseOperations.getOrCreateParticipantInTransaction(db, rawSender) // :110-111
            val self = BugleDatabaseOperations.getOrCreateSelf(db, subId)
            val selfId = BugleDatabaseOperations.getOrCreateParticipantInTransaction(db, self) // :112-113

            message = MmsUtils.createMmsMessage( // :115-117
                mms, conversationId, participantId, selfId,
                if (autoDownload) {
                    MessageData.BUGLE_STATUS_INCOMING_RETRYING_AUTO_DOWNLOAD
                } else {
                    MessageData.BUGLE_STATUS_INCOMING_YET_TO_MANUAL_DOWNLOAD
                },
            )
            BugleDatabaseOperations.insertNewMessageInTransaction(db, message) // :119

            if (!autoDownload) {
                BugleDatabaseOperations.updateConversationMetadataInTransaction( // :122-124
                    db, conversationId, message.getMessageId(), message.getReceivedTimeStamp(),
                    blocked, true /* shouldAutoSwitchSelfId */,
                )
                val sender = ParticipantData.getFromId(db, participantId) // :125-126
                BugleActionToasts.onMessageReceived(conversationId, sender, message) // :127
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        if (!autoDownload) {
            MessagingContentProvider.notifyMessagesChanged(message!!.getConversationId()) // :137
            MessagingContentProvider.notifyPartsChanged() // :138
            BugleNotifications.update(false /*silent*/, conversationId, UPDATE_ALL) // :141-142
        }
        return MmsPlaceholderRow(
            messageId = message!!.getMessageId(),
            conversationId = conversationId,
            autoDownload = autoDownload,
        )
    }

    /** 旧 ProcessDownloadedMmsAction.processResult 的 mms != null 分支(:425-533)+ toast 段(:354-375)原样搬移。 */
    override fun finalizeDownloadedMms(params: MmsDownloadFinalizeParams): Boolean {
        val db = DataModel.get().getDatabase()
        val finalMmsUri = Uri.parse(params.finalMmsUri)
        val notificationUri = Uri.parse(params.notificationUri)

        // Delete the initial M-Notification.ind from telephony(:427-429)
        SqliteWrapper.delete(context, context.contentResolver, notificationUri, null, null)

        // Read the sent MMS from the telephony provider(:432)
        val mms = MmsUtils.loadMms(finalMmsUri) ?: return false

        var messageInFocusedConversation: Boolean
        var message: MessageData? = null
        var conversationId: String? = null
        db.beginTransaction()
        try {
            val self = ParticipantData.getSelfParticipant(mms.getSubId()) // :443-445
            val selfId = BugleDatabaseOperations.getOrCreateParticipantInTransaction(db, self)

            val recipients = MmsUtils.getRecipientsByThread(mms.mThreadId) // :447
            var from = MmsUtils.getMmsSender(recipients, mms.getUri()) // :448
            if (from == null) {
                from = ParticipantData.getUnknownSenderDestination() // :449-453
            }
            val sender = ParticipantData.getFromRawPhoneBySimLocale(from, params.subId) // :454-455
            val senderParticipantId = BugleDatabaseOperations.getOrCreateParticipantInTransaction(db, sender) // :456-457
            if (senderParticipantId != params.notificationParticipantId) {
                LogUtil.e(TAG, "Downloaded MMS message " + params.messageId +
                    " has different sender than notification") // :458-463
            }
            val blockedSender = BugleDatabaseOperations.isBlockedDestination(
                db, sender.getNormalizedDestination(),
            ) // :464-465
            conversationId = BugleDatabaseOperations.getOrCreateConversationFromThreadId(
                db, mms.mThreadId, blockedSender, params.subId,
            ) // :466-467

            messageInFocusedConversation = DataModel.get().isFocusedConversation(conversationId) // :469-472
            val messageInObservableConversation = DataModel.get().isNewMessageObservable(conversationId)

            mms.mRead = messageInFocusedConversation // :475
            mms.mSeen = messageInObservableConversation // :476

            message = MmsUtils.createMmsMessage( // :479-480
                mms, conversationId, senderParticipantId, selfId,
                MessageData.BUGLE_STATUS_INCOMING_COMPLETE,
            )
            message!!.updateSizesForImageParts() // :482
            SyncAccess.onNewMessageInserted(context, message.getReceivedTimeStamp()) // :484-485
            val current = BugleDatabaseOperations.readMessageData(db, params.messageId) // :486
            if (current == null) {
                BugleDatabaseOperations.insertNewMessageInTransaction(db, message) // :487-489
            } else {
                message.updateMessageId(params.messageId) // :492
                BugleDatabaseOperations.updateMessageInTransaction(db, message) // :494
            }

            if (!TextUtils.equals(params.notificationConversationId, conversationId)) { // :497-508
                if (!BugleDatabaseOperations.deleteConversationIfEmptyInTransaction(
                        db, params.notificationConversationId,
                    )
                ) {
                    BugleDatabaseOperations.maybeRefreshConversationMetadataInTransaction(
                        db, params.notificationConversationId, params.messageId,
                        true /*shouldAutoSwitchSelfId*/, blockedSender /*keepArchived*/,
                    )
                }
            }

            BugleDatabaseOperations.refreshConversationMetadataInTransaction( // :510-511
                db, conversationId, true /*shouldAutoSwitchSelfId*/, blockedSender /*keepArchived*/,
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        if (message != null) {
            // Update mms table with read status now we know the conversation id(:541-547)
            val values = ContentValues(1)
            values.put(Mms.READ, messageInFocusedConversation)
            SqliteWrapper.update(context, context.contentResolver, finalMmsUri, values, null, null)

            if (params.autoDownload) {
                // toast 段(旧 processBackgroundResponse :354-367 的 auto 分支)
                val sender = ParticipantData.getFromId(db, message.getParticipantId())
                BugleActionToasts.onMessageReceived(
                    message.getConversationId(), sender, message,
                )
            }
        }
        // Show a notification(:550)+ provider 播发(:553-557)
        BugleNotifications.update(false /*silent*/, conversationId, BugleNotifications.UPDATE_ALL)
        if (conversationId != null) {
            MessagingContentProvider.notifyMessagesChanged(conversationId)
        }
        params.notificationConversationId?.let {
            MessagingContentProvider.notifyMessagesChanged(it)
        }
        MessagingContentProvider.notifyPartsChanged()
        return message != null
    }

    /** 旧 processResult else 分支(:512-534)+ processBackgroundResponse 的收尾段(:354-385)原样搬移。 */
    override fun onDownloadSettledFailure(params: MmsDownloadFailureParams) {
        val db = DataModel.get().getDatabase()
        // toast 段(旧 :354-375):auto → 宣告 wap push 消息到达;manual → 动作完成 toast。
        if (params.autoDownload) {
            val toastMessage = BugleDatabaseOperations.readMessageData(db, params.messageId) // :357-360
            if (toastMessage != null) {
                val sender = ParticipantData.getFromId(db, toastMessage.getParticipantId())
                BugleActionToasts.onMessageReceived(
                    toastMessage.getConversationId(), sender, toastMessage,
                )
            }
        } else {
            BugleActionToasts.onSendMessageOrManualDownloadActionCompleted( // :368-374
                params.conversationId, false /*success*/,
                MmsUtils.MMS_REQUEST_MANUAL_RETRY, false /*isSms*/, params.subId, false /*isSend*/,
            )
        }
        // Just in case this was the latest message update the summary data(:530-533)
        if (params.conversationId != null) {
            BugleDatabaseOperations.refreshConversationMetadataInTransaction(
                db, params.conversationId, true /*shouldAutoSwitchSelfId*/, false /*keepArchived*/,
            )
            MessagingContentProvider.notifyMessagesChanged(params.conversationId)
        }
        if (params.bugleStatus == MessageData.BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED) {
            // 失败错误通知(旧 :383-385)
            BugleNotifications.update(false, BugleNotifications.UPDATE_ERRORS)
        }
    }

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

    companion object {
        private const val TAG = LogUtil.BUGLE_DATAMODEL_TAG
    }
}
