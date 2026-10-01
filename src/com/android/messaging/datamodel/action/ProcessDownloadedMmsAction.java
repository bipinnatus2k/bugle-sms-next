/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024-2025 The LineageOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.messaging.datamodel.action;

import android.net.Uri;
import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;

import androidx.annotation.NonNull;

import com.android.messaging.util.LogUtil;

/**
 * Processes an MMS message after it has been downloaded.
 * NOTE: This action must queue a ProcessPendingMessagesAction when it is done (success or failure).
 * <p>
 * Z2 STRANGLE FLIP (phase-4): this class is now an <b>idle shell</b>; its logic was merged into
 * the queue engine's MMS download lane (MmsEngineChannels.downloadMms: RetrieveConf parse,
 * telephony persist + DATE/TRANSACTION_ID/EXPIRY write-back, NotifyResp(RETRIEVED)/AckInd,
 * legacy finalize; plus SendQueueEngine.dispatchDownload's window/retry/terminal judgment that
 * replaced processResult's status mapping). The static entries are kept because
 * {@link com.android.messaging.receiver.SendStatusReceiver} and
 * {@link DownloadMmsAction}'s legacy paths referenced them — they degrade to warning no-ops so a
 * stale (pre-flip) MMS_DOWNLOADED PendingIntent firing after an upgrade cannot fight the engine's
 * state machine.
 */
public class ProcessDownloadedMmsAction extends Action {
    private static final String TAG = LogUtil.BUGLE_DATAMODEL_TAG;

    // Always set when message downloaded
    private static final String KEY_DOWNLOADED_BY_PLATFORM = "downloaded_by_platform";
    private static final String KEY_MESSAGE_ID = "message_id";
    private static final String KEY_NOTIFICATION_URI = "notification_uri";
    private static final String KEY_CONVERSATION_ID = "conversation_id";
    private static final String KEY_PARTICIPANT_ID = "participant_id";
    private static final String KEY_STATUS_IF_FAILED = "status_if_failed";

    // Set when message downloaded by platform (L+)
    private static final String KEY_RESULT_CODE = "result_code";
    private static final String KEY_HTTP_STATUS_CODE = "http_status_code";
    private static final String KEY_CONTENT_URI = "content_uri";
    private static final String KEY_SUB_ID = "sub_id";
    private static final String KEY_SUB_PHONE_NUMBER = "sub_phone_number";
    private static final String KEY_TRANSACTION_ID = "transaction_id";
    private static final String KEY_CONTENT_LOCATION = "content_location";
    private static final String KEY_AUTO_DOWNLOAD = "auto_download";
    private static final String KEY_RECEIVED_TIMESTAMP = "received_timestamp";
    private static final String KEY_EXPIRY = "expiry";

    // Set when message downloaded by us (legacy)
    private static final String KEY_STATUS = "status";
    private static final String KEY_RAW_STATUS = "raw_status";
    private static final String KEY_MMS_URI = "mms_uri";

    // Used to send a deferred response in response to auto-download failure
    private static final String KEY_SEND_DEFERRED_RESP_STATUS = "send_deferred_resp_status";

    // Results passed from background worker to processCompletion
    private static final String BUNDLE_REQUEST_STATUS = "request_status";
    private static final String BUNDLE_RAW_TELEPHONY_STATUS = "raw_status";
    private static final String BUNDLE_MMS_URI = "mms_uri";

    // This is called when MMS lib API returns via PendingIntent
    public static void processMessageDownloaded(final int resultCode, final Bundle extras) {
        // Z2 STRANGLE FLIP: defensive no-op. The engine's download lane resolves the download
        // receipt itself (PlatformMmsTransport await + RetrieveConf); this entry only fired for
        // PendingIntents built by the legacy MmsSender.downloadMms path, which nothing uses
        // anymore.
        LogUtil.w(TAG, "ProcessDownloadedMmsAction: processMessageDownloaded is a no-op; MMS "
                + "downloads are owned by the queue engine's download lane");
    }

    // This is called for fast failing downloading (due to airplane mode or mobile data )
    public static void processMessageDownloadFastFailed(final String messageId,
            final Uri notificationUri, final String conversationId, final String participantId,
            final String contentLocation, final int subId, final String subPhoneNumber,
            final int statusIfFailed, final boolean autoDownload, final String transactionId,
            final int resultCode) {
        // Z2 STRANGLE FLIP: defensive no-op (see processMessageDownloaded). DownloadMmsAction no
        // longer fast-fails into this action; the engine settles failure outcomes itself.
        LogUtil.w(TAG, "ProcessDownloadedMmsAction: processMessageDownloadFastFailed is a no-op; "
                + "downloads are owned by the queue engine");
    }

    public static void processDownloadActionFailure(final String messageId, final int status,
            final int rawStatus, final String conversationId, final String participantId,
            final int statusIfFailed, final int subId, final String transactionId) {
        // Z2 STRANGLE FLIP: defensive no-op (see processMessageDownloaded).
        LogUtil.w(TAG, "ProcessDownloadedMmsAction: processDownloadActionFailure is a no-op; "
                + "downloads are owned by the queue engine");
    }

    public static void sendDeferredRespStatus(final String messageId, final String transactionId,
            final String contentLocation, final int subId) {
        // Z2 STRANGLE FLIP: defensive no-op (see processMessageDownloaded). The engine's download
        // lane sends the DEFERRED NotifyResp directly (MmsEngineChannels.sendDeferredNotifyResp).
        LogUtil.w(TAG, "ProcessDownloadedMmsAction: sendDeferredRespStatus is a no-op; the "
                + "deferred NotifyResp is owned by the queue engine");
    }

    private ProcessDownloadedMmsAction() {
        // Callers must use one of the static methods above
    }

    /**
     * Z2 STRANGLE FLIP: defensive no-op — a resurrected pre-flip action must not fight the
     * engine's state machine.
     */
    @Override
    protected Object executeAction() {
        LogUtil.w(TAG, "ProcessDownloadedMmsAction: executeAction is a no-op; downloads are "
                + "owned by the queue engine");
        return null;
    }

    private ProcessDownloadedMmsAction(final Parcel in) {
        super(in);
    }

    public static final Parcelable.Creator<ProcessDownloadedMmsAction> CREATOR
            = new Parcelable.Creator<>() {
        @Override
        public ProcessDownloadedMmsAction createFromParcel(final Parcel in) {
            return new ProcessDownloadedMmsAction(in);
        }

        @Override
        public ProcessDownloadedMmsAction[] newArray(final int size) {
            return new ProcessDownloadedMmsAction[size];
        }
    };

    @Override
    public void writeToParcel(@NonNull final Parcel parcel, final int flags) {
        writeActionToParcel(parcel, flags);
    }
}
