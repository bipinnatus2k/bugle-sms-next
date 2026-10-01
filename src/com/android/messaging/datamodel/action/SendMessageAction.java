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
 * Action used to send an outgoing message. It writes MMS messages to the telephony db
 * ({@link InsertNewMessageAction}) writes SMS messages to the telephony db). It also
 * initiates the actual sending. It will all be used for re-sending a failed message.
 * <p>
 * This class is public (not package-private) because the SMS/MMS (e.g. MmsUtils) classes need to
 * access the EXTRA_* fields for setting up the 'sent' pending intent.
 * <p>
 * Z2 STRANGLE FLIP (phase-4): this class is now an <b>idle shell</b>. Both the SMS (Y3) and the
 * MMS (Z2) queue entry points delegate to the send queue engine — the engine owns state
 * progression, the telephony mirror updates, PDU composition/persist, the platform/HTTP
 * transport, SendConf handling and retry/expiry (SendQueueEngine MMS lanes +
 * MmsEngineChannels). The class body is kept (Parcelable form + the EXTRA and KEY constants)
 * because {@link com.android.messaging.sms.MmsSender}, {@link com.android.messaging.sms.MmsUtils}
 * and {@link com.android.messaging.receiver.SendStatusReceiver} still reference them; the
 * background-work methods are defensive no-ops (nothing queues this action anymore, but a
 * pre-flip persisted action could still be resurrected from a parcel).
 */
public class SendMessageAction extends Action implements Parcelable {
    private static final String TAG = LogUtil.BUGLE_DATAMODEL_TAG;

    /**
     * Queue sending of existing message (can only be called during execute of action)
     *
     * <p>Y3 STRANGLE FLIP (phase-3, ADR-0002): for <b>SMS</b> this entry only checks the legacy
     * fast-fail guard and then <b>delegates</b> to {@link QueueEngineAccess#engine}.
     * <p>Z2 STRANGLE FLIP (phase-4): the <b>MMS</b> branch now delegates the same way — the
     * engine's MMS send lane owns the whole chain (compose with image budget scaling, telephony
     * mirror persist, transport send, SendConf parsing, state progression). No legacy background
     * work is queued for either protocol anymore.
     */
    static boolean queueForSendInBackground(final String messageId,
            final Action processingAction) {
        final DatabaseWrapper db = DataModel.get().getDatabase();
        final MessageData message = BugleDatabaseOperations.readMessage(db, messageId);
        // Check message can be resent (legacy fast-fail, was queueAction lines 105/178: return
        // false with zero side effects for status outside {YET_TO_SEND, AWAITING_RETRY}).
        if (message == null || !message.canSendMessage()) {
            return false;
        }
        // SMS (Y3) and MMS (Z2): status progression belongs to the engine (no queueAction state
        // writes, no telephony update here, no background work). Trigger by the bugle message
        // id; the engine routes the row to its subscription's serial drain queue (the MMS send
        // lane dispatches on the row protocol).
        QueueEngineAccess.engine(Factory.get().getApplicationContext())
                .enqueue(Long.parseLong(messageId));
        return true;
    }

    public static final boolean DEFAULT_DELIVERY_REPORT_MODE  = false;
    public static final int MAX_SMS_RETRY = 3;

    // Core parameters needed for all types of message
    private static final String KEY_MESSAGE_ID = "message_id";
    private static final String KEY_MESSAGE = "message";
    private static final String KEY_MESSAGE_URI = "message_uri";
    private static final String KEY_SUB_PHONE_NUMBER = "sub_phone_number";

    // For sms messages a few extra values are included in the bundle
    private static final String KEY_RECIPIENT = "recipient";
    private static final String KEY_RECIPIENTS = "recipients";
    private static final String KEY_SMS_SERVICE_CENTER = "sms_service_center";

    // Values we attach to the pending intent that's fired when the message is sent.
    // Only applicable when sending via the platform APIs on L+.
    public static final String KEY_SUB_ID = "sub_id";
    public static final String EXTRA_MESSAGE_ID = "message_id";
    public static final String EXTRA_UPDATED_MESSAGE_URI = "updated_message_uri";
    public static final String EXTRA_CONTENT_URI = "content_uri";
    public static final String EXTRA_RESPONSE_IMPORTANT = "response_important";

    /**
     * Constructor used for retrying sending in the background (only message id available)
     */
    private SendMessageAction() {
        super();
    }

    /**
     * Never called
     */
    @Override
    protected Object executeAction() {
        Assert.fail("SendMessageAction must be queued rather than started");
        return null;
    }

    /**
     * Z2 STRANGLE FLIP: defensive no-op. Nothing queues this action as background work anymore
     * (SMS since Y3, MMS since Z2 — both delegate to the queue engine via
     * {@link #queueForSendInBackground}); if a pre-flip persisted action is resurrected, do
     * nothing — the engine owns the row's terminal state.
     */
    @Override
    protected Bundle doBackgroundWork() {
        final String messageId = actionParameters.getString(KEY_MESSAGE_ID);
        LogUtil.w(TAG, "SendMessageAction: background send is a no-op; message " + messageId
                + " is owned by the send queue engine");
        return null;
    }

    @Override
    protected Object processBackgroundResponse(final Bundle response) {
        // Nothing to do here; the engine owns post-send processing.
        return null;
    }

    /**
     * Z2 STRANGLE FLIP: defensive no-op (see {@link #doBackgroundWork}).
     */
    @Override
    protected Object processBackgroundFailure() {
        final String messageId = actionParameters.getString(KEY_MESSAGE_ID);
        LogUtil.w(TAG, "SendMessageAction: background failure is a no-op; message " + messageId
                + " is owned by the send queue engine");
        return null;
    }

    private SendMessageAction(final Parcel in) {
        super(in);
    }

    public static final Parcelable.Creator<SendMessageAction> CREATOR = new Parcelable.Creator<>() {
        @Override
        public SendMessageAction createFromParcel(final Parcel in) {
            return new SendMessageAction(in);
        }

        @Override
        public SendMessageAction[] newArray(final int size) {
            return new SendMessageAction[size];
        }
    };

    @Override
    public void writeToParcel(@NonNull final Parcel parcel, final int flags) {
        writeActionToParcel(parcel, flags);
    }
}
