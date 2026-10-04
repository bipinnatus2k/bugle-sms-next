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

import android.content.ContentValues;
import android.os.Parcel;
import android.os.Parcelable;

import androidx.annotation.NonNull;

import com.android.messaging.Factory;

import dev.bipinnatus.messaging.core.data.di.ReceiveSmsAccess;
import dev.bipinnatus.messaging.core.data.receive.ReceiveSmsUseCaseResult;

/**
 * Action used to "receive" an incoming message
 */
public class ReceiveSmsMessageAction extends Action implements Parcelable {
    private static final String KEY_MESSAGE_VALUES = "message_values";
    private static final String KEY_SUB_ID = "sub_id";

    /**
     * Create a message received from a particular number in a particular conversation
     */
    public ReceiveSmsMessageAction(final ContentValues messageValues) {
        actionParameters.putParcelable(KEY_MESSAGE_VALUES, messageValues);
    }

    @Override
    protected Object executeAction() {
        final ContentValues messageValues = actionParameters.getParcelable(KEY_MESSAGE_VALUES,
                ContentValues.class);

        // Y4 STRANGLE FLIP (phase-3, ADR-0001/ADR-0002): the whole SMS insert branch that used
        // to live here (telephony inbox insert, bugle transaction with the three participant
        // rows / conversation upsert / INCOMING_COMPLETE message + parts, the auto-switch
        // selfId semantics with its ParticipantRefresh coupling, the unconditional
        // conversation_self_id_change broadcast, BugleNotifications + provider notifies) is
        // delegated to ReceiveSmsUseCase (:core:data) through the same EntryPoint seam the send
        // chain uses (QueueEngineAccess). The use case reuses the legacy
        // BugleDatabaseOperations.*InTransaction series verbatim (transitional delegation;
        // Phase 5 migrates the DB write path). CLASS_0 handling never reaches this action
        // (SmsReceiver.deliverSmsMessages routes it to ClassZeroActivity) and MMS receive is
        // Phase 4 scope - neither is touched here.
        final ReceiveSmsUseCaseResult result =
                ReceiveSmsAccess.receiveSms(Factory.get().getApplicationContext(), messageValues);

        // The legacy pending-processing schedule stays on THIS action instance: it is the
        // executing carrier action for background work (SendMessageAction.queueAction attaches
        // requestBackgroundWork to the carrier, ReceiveSmsMessageAction.java:166-167 of the old
        // body), so a freshly constructed action would drop an MMS send. `inserted` is true
        // exactly when the old primary-user branch ran (secondary user skipped the schedule).
        if (result.getInserted()) {
            actionParameters.putInt(KEY_SUB_ID, result.getSubId());
            ProcessPendingMessagesAction.scheduleProcessPendingMessagesAction(
                    result.getSubId());
        }

        // The old body returned the inserted MessageData; no caller consumes the result
        // (fire-and-forget from SmsReceiver.deliverSmsMessages / ClassZeroActivity.saveMessage).
        return null;
    }

    private ReceiveSmsMessageAction(final Parcel in) {
        super(in);
    }

    public static final Parcelable.Creator<ReceiveSmsMessageAction> CREATOR
            = new Parcelable.Creator<>() {
        @Override
        public ReceiveSmsMessageAction createFromParcel(final Parcel in) {
            return new ReceiveSmsMessageAction(in);
        }

        @Override
        public ReceiveSmsMessageAction[] newArray(final int size) {
            return new ReceiveSmsMessageAction[size];
        }
    };

    @Override
    public void writeToParcel(@NonNull final Parcel parcel, final int flags) {
        writeActionToParcel(parcel, flags);
    }
}
