/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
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

import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;

import androidx.annotation.NonNull;

import com.android.messaging.Factory;
import com.android.messaging.datamodel.BugleDatabaseOperations;
import com.android.messaging.datamodel.DataModel;
import com.android.messaging.datamodel.DatabaseWrapper;
import com.android.messaging.datamodel.data.MessageData;
import com.android.messaging.util.Assert;
import com.android.messaging.util.LogUtil;

import dev.bipinnatus.messaging.core.data.di.QueueEngineAccess;

/**
 * Downloads an MMS message.
 * <p>
 * This class is public (not package-private) because the SMS/MMS (e.g. MmsUtils) classes need to
 * access the EXTRA_* fields for setting up the 'downloaded' pending intent.
 * <p>
 * Z2 STRANGLE FLIP (phase-4): this class is now an <b>idle shell</b>. The download of an MMS
 * notification is owned by the queue engine's dedicated MMS download lane (SendQueueEngine
 * enqueueDownload: download window judgment, downloading-state transitions, transport download,
 * RetrieveConf parse/persist, NotifyResp/Ack, retry backoff with a NETWORK_CONNECTED constrained
 * WorkManager trigger). The class body is kept (Parcelable form + the EXTRA_* constants) because
 * {@link com.android.messaging.sms.MmsUtils} still references them; the background-work methods
 * are defensive no-ops (nothing queues this action anymore).
 */
public class DownloadMmsAction extends Action implements Parcelable {
    private static final String TAG = LogUtil.BUGLE_DATAMODEL_TAG;

    /**
     * Queue download of an mms notification message (can only be called during execute of action)
     *
     * <p>Z2 STRANGLE FLIP: delegates to the engine's MMS download lane. The engine re-reads the
     * row (window/expiry/content location) and judges everything itself, so only the legacy
     * fast-fail guard ({@code canDownloadMessage}) runs here. Kept for signature compatibility;
     * the production dispatch path (ProcessPendingMessagesAction.queueActions) calls
     * {@code QueueEngineAccess.engine(...).enqueueDownload(...)} directly.
     */
    static boolean queueMmsForDownloadInBackground(final String messageId,
            final Action processingAction) {
        final DatabaseWrapper db = DataModel.get().getDatabase();
        final MessageData message = BugleDatabaseOperations.readMessage(db, messageId);
        // Legacy fast-fail: zero side effects for rows outside the download-candidate states.
        if (message == null || !message.canDownloadMessage()) {
            return false;
        }
        QueueEngineAccess.engine(Factory.get().getApplicationContext())
                .enqueueDownload(Long.parseLong(messageId));
        return true;
    }

    private static final String KEY_MESSAGE_ID = "message_id";
    private static final String KEY_CONVERSATION_ID = "conversation_id";
    private static final String KEY_PARTICIPANT_ID = "participant_id";
    private static final String KEY_CONTENT_LOCATION = "content_location";
    private static final String KEY_TRANSACTION_ID = "transaction_id";
    private static final String KEY_NOTIFICATION_URI = "notification_uri";
    private static final String KEY_SUB_ID = "sub_id";
    private static final String KEY_SUB_PHONE_NUMBER = "sub_phone_number";
    private static final String KEY_AUTO_DOWNLOAD = "auto_download";
    private static final String KEY_FAILURE_STATUS = "failure_status";
    private static final String KEY_EXPIRY = "expiry";

    // Values we attach to the pending intent that's fired when the message is downloaded.
    // Only applicable when downloading via the platform APIs on L+.
    public static final String EXTRA_MESSAGE_ID = "message_id";
    public static final String EXTRA_CONTENT_URI = "content_uri";
    public static final String EXTRA_NOTIFICATION_URI = "notification_uri";
    public static final String EXTRA_SUB_ID = "sub_id";
    public static final String EXTRA_SUB_PHONE_NUMBER = "sub_phone_number";
    public static final String EXTRA_TRANSACTION_ID = "transaction_id";
    public static final String EXTRA_CONTENT_LOCATION = "content_location";
    public static final String EXTRA_AUTO_DOWNLOAD = "auto_download";
    public static final String EXTRA_RECEIVED_TIMESTAMP = "received_timestamp";
    public static final String EXTRA_CONVERSATION_ID = "conversation_id";
    public static final String EXTRA_PARTICIPANT_ID = "participant_id";
    public static final String EXTRA_STATUS_IF_FAILED = "status_if_failed";
    public static final String EXTRA_EXPIRY = "expiry";

    private DownloadMmsAction() {
        super();
    }

    @Override
    protected Object executeAction() {
        Assert.fail("DownloadMmsAction must be queued rather than started");
        return null;
    }

    /**
     * Z2 STRANGLE FLIP: defensive no-op. Nothing queues this action as background work anymore;
     * if a pre-flip persisted action is resurrected, do nothing — the engine's download lane owns
     * the row's state.
     */
    @Override
    protected Bundle doBackgroundWork() {
        final String messageId = actionParameters.getString(KEY_MESSAGE_ID);
        LogUtil.w(TAG, "DownloadMmsAction: background download is a no-op; message " + messageId
                + " is owned by the queue engine's MMS download lane");
        return null;
    }

    @Override
    protected Object processBackgroundResponse(final Bundle response) {
        // Nothing to do here; the engine owns post-download processing.
        return null;
    }

    /**
     * Z2 STRANGLE FLIP: defensive no-op (see {@link #doBackgroundWork}).
     */
    @Override
    protected Object processBackgroundFailure() {
        final String messageId = actionParameters.getString(KEY_MESSAGE_ID);
        LogUtil.w(TAG, "DownloadMmsAction: background failure is a no-op; message " + messageId
                + " is owned by the queue engine's MMS download lane");
        return null;
    }

    private DownloadMmsAction(final Parcel in) {
        super(in);
    }

    public static final Parcelable.Creator<DownloadMmsAction> CREATOR = new Parcelable.Creator<>() {
        @Override
        public DownloadMmsAction createFromParcel(final Parcel in) {
            return new DownloadMmsAction(in);
        }

        @Override
        public DownloadMmsAction[] newArray(final int size) {
            return new DownloadMmsAction[size];
        }
    };

    @Override
    public void writeToParcel(@NonNull final Parcel parcel, final int flags) {
        writeActionToParcel(parcel, flags);
    }
}
