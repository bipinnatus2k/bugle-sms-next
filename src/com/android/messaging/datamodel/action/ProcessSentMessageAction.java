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
 * Update message status to reflect success or failure
 * Can also update the message itself if a "final" message is now available from telephony db
 * <p>
 * Z2 STRANGLE FLIP (phase-4): this class is now an <b>idle shell</b>. MMS sends go through the
 * queue engine (SendQueueEngine MMS lane + MmsEngineChannels), which owns the SendConf parsing,
 * the telephony RESPONSE_STATUS/MESSAGE_ID write-back and the state progression that this action
 * used to perform (anchored at MmsUtils.updateSentMmsMessageStatus / processResult). The static
 * entries are kept because {@link com.android.messaging.receiver.SendStatusReceiver} still
 * references them — they degrade to warning no-ops so a stale (pre-flip) MMS_SENT PendingIntent
 * firing after an upgrade cannot fight the engine's state machine.
 */
public class ProcessSentMessageAction extends Action {
    private static final String TAG = LogUtil.BUGLE_DATAMODEL_TAG;

    // These are always set
    private static final String KEY_SMS = "is_sms";
    private static final String KEY_SENT_BY_PLATFORM = "sent_by_platform";

    // These are set when we're processing a message sent by the user. They are null for messages
    // sent automatically (e.g. a NotifyRespInd/AcknowledgeInd sent in response to a download).
    private static final String KEY_MESSAGE_ID = "message_id";
    private static final String KEY_MESSAGE_URI = "message_uri";
    private static final String KEY_UPDATED_MESSAGE_URI = "updated_message_uri";
    private static final String KEY_SUB_ID = "sub_id";

    // These are set for messages sent by the platform (L+)
    public static final String KEY_RESULT_CODE = "result_code";
    public static final String KEY_HTTP_STATUS_CODE = "http_status_code";
    private static final String KEY_CONTENT_URI = "content_uri";
    private static final String KEY_RESPONSE = "response";
    private static final String KEY_RESPONSE_IMPORTANT = "response_important";

    // These are set for messages we sent ourself (legacy), or which we fast-failed before sending.
    private static final String KEY_STATUS = "status";
    private static final String KEY_RAW_STATUS = "raw_status";

    // This is called when MMS lib API returns via PendingIntent
    public static void processMmsSent(final int resultCode, final Uri messageUri,
            final Bundle extras) {
        // Z2 STRANGLE FLIP: defensive no-op. The engine's MMS lane resolves the send receipt
        // itself (PlatformMmsTransport await + SendConf); this entry only fired for PendingIntents
        // built by the legacy MmsSender.sendMms path, which nothing uses anymore.
        LogUtil.w(TAG, "ProcessSentMessageAction: processMmsSent is a no-op; MMS sends are owned "
                + "by the queue engine's MMS lane");
    }

    public static void processMessageSentFastFailed(final String messageId,
            final Uri messageUri, final Uri updatedMessageUri, final int subId, final boolean isSms,
            final int status, final int rawStatus, final int resultCode) {
        // Z2 STRANGLE FLIP: defensive no-op (see processMmsSent). SendMessageAction no longer
        // fast-fails into this action; the engine settles fast-fail outcomes itself.
        LogUtil.w(TAG, "ProcessSentMessageAction: processMessageSentFastFailed is a no-op; "
                + "sends are owned by the queue engine");
    }

    private ProcessSentMessageAction() {
        // Callers must use one of the static methods above
    }

    /**
     * Z2 STRANGLE FLIP: defensive no-op — a resurrected pre-flip action must not fight the
     * engine's state machine.
     */
    @Override
    protected Object executeAction() {
        LogUtil.w(TAG, "ProcessSentMessageAction: executeAction is a no-op; sends are owned by "
                + "the queue engine");
        return null;
    }

    private ProcessSentMessageAction(final Parcel in) {
        super(in);
    }

    public static final Parcelable.Creator<ProcessSentMessageAction> CREATOR
            = new Parcelable.Creator<>() {
        @Override
        public ProcessSentMessageAction createFromParcel(final Parcel in) {
            return new ProcessSentMessageAction(in);
        }

        @Override
        public ProcessSentMessageAction[] newArray(final int size) {
            return new ProcessSentMessageAction[size];
        }
    };

    @Override
    public void writeToParcel(@NonNull final Parcel parcel, final int flags) {
        writeActionToParcel(parcel, flags);
    }
}
