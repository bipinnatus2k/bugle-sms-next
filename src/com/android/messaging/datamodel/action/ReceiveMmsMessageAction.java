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

import android.content.Context;
import android.os.Parcel;
import android.os.Parcelable;

import androidx.annotation.NonNull;

import com.android.messaging.Factory;
import com.android.messaging.datamodel.data.ParticipantData;
import com.android.messaging.util.LogUtil;

import dev.bipinnatus.messaging.core.data.di.ReceiveMmsAccess;

/**
 * Action used to "receive" an incoming message
 * <p>
 * Z2 STRANGLE FLIP (phase-4): the orchestration (NotificationInd parse, transId→contentLocation
 * append, wap-push dedup, placeholder persist to telephony + bugle placeholder row, auto/manual
 * download decision and the DEFERRED NotifyResp for the manual path) is owned by
 * {@code ReceiveMmsUseCase} (entered via {@link ReceiveMmsAccess}; :app-bound legacy seam owns
 * the bugle transaction semantics, mirroring the Y4 SMS receive swap). An auto-download row
 * (RETRYING_AUTO_DOWNLOAD) is drained by the queue engine's MMS download lane via the
 * {@code scheduleProcessPendingMessagesAction} call below (the old
 * findNextMessageToDownload chain's counterpart). The trailing schedule line is kept verbatim
 * from the legacy flow.
 */
public class ReceiveMmsMessageAction extends Action implements Parcelable {
    private static final String TAG = LogUtil.BUGLE_DATAMODEL_TAG;

    private static final String KEY_SUB_ID = "sub_id";
    private static final String KEY_PUSH_DATA = "push_data";

    /**
     * Create a message received from a particular number in a particular conversation
     */
    public ReceiveMmsMessageAction(final int subId, final byte[] pushData) {
        actionParameters.putInt(KEY_SUB_ID, subId);
        actionParameters.putByteArray(KEY_PUSH_DATA, pushData);
    }

    @Override
    protected Object executeAction() {
        final Context context = Factory.get().getApplicationContext();
        final int subId = actionParameters.getInt(KEY_SUB_ID, ParticipantData.DEFAULT_SELF_SUB_ID);
        final byte[] pushData = actionParameters.getByteArray(KEY_PUSH_DATA);

        // Z2 STRANGLE FLIP: parse/orchestrate/placeholder/auto-decision/deferred-NotifyResp are
        // owned by the receive use case. Invalid/duplicate/not-persisted outcomes are logged
        // inside the use case and result in no placeholder row (legacy behavior for the same
        // branches); the schedule below is a no-op then (no download candidates).
        ReceiveMmsAccess.receiveMms(context, subId, pushData);

        // Kept verbatim from the legacy flow: drives the download selection. For an auto-download
        // placeholder (status RETRYING_AUTO_DOWNLOAD) this reaches the engine's download lane
        // (ProcessPendingMessagesAction.queueActions -> enqueueDownload); `this` remains the
        // MMS background-work carrier.
        ProcessPendingMessagesAction.scheduleProcessPendingMessagesAction(false, this);

        return null;
    }

    private ReceiveMmsMessageAction(final Parcel in) {
        super(in);
    }

    public static final Parcelable.Creator<ReceiveMmsMessageAction> CREATOR
            = new Parcelable.Creator<>() {
        @Override
        public ReceiveMmsMessageAction createFromParcel(final Parcel in) {
            return new ReceiveMmsMessageAction(in);
        }

        @Override
        public ReceiveMmsMessageAction[] newArray(final int size) {
            return new ReceiveMmsMessageAction[size];
        }
    };

    @Override
    public void writeToParcel(@NonNull final Parcel parcel, final int flags) {
        writeActionToParcel(parcel, flags);
    }
}
