/*
 * Copyright (C) 2026 The Android Open Source Project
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

import com.android.messaging.CharacterizationTestApplication;
import com.android.messaging.datamodel.data.MessageData;
import com.android.messaging.datamodel.data.ParticipantData;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowContentResolver;

import static org.junit.Assert.assertEquals;

/**
 * W1d characterization of the crash-recovery fixup: FixupMessageStatusOnStartupAction run
 * directly against a bugle_db seeded with rows stuck in active send/download states.
 *
 * <p>Locked behavior (docs/tickets/phase-1.md): what a crash-interrupted SENDING / DOWNLOADING
 * message actually ends up as at the next startup.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, application = CharacterizationTestApplication.class)
public class FixupMessageStatusOnStartupCharacterizationTest
        extends PendingQueueSyncTestBase {

    /** The action's constructor is private; the parcel path is the public API (Action.java:288-292). */
    private static FixupMessageStatusOnStartupAction newFixupAction() {
        final Parcel parcel = Parcel.obtain();
        parcel.writeString("w1d:fixup-message-status");
        parcel.writeBundle(new Bundle());
        parcel.setDataPosition(0);
        final FixupMessageStatusOnStartupAction action =
                FixupMessageStatusOnStartupAction.CREATOR.createFromParcel(parcel);
        parcel.recycle();
        return action;
    }

    /** Messages stuck mid-send (SENDING and RESENDING) both land on OUTGOING_FAILED. */
    @Test
    public void stuckSendingMessagesAreFailedOnStartup() throws Exception {
        final long now = System.currentTimeMillis();
        final String self = selfIdFor(ParticipantData.DEFAULT_SELF_SUB_ID);
        seedConversation(1);
        final long sending = seedMessage(1, self,
                MessageData.BUGLE_STATUS_OUTGOING_SENDING, now, now);
        final long resending = seedMessage(1, self,
                MessageData.BUGLE_STATUS_OUTGOING_RESENDING, now, now);
        // Controls: neither YET_TO_SEND nor AWAITING_RETRY may be touched.
        final long yetToSend = seedMessage(1, self,
                MessageData.BUGLE_STATUS_OUTGOING_YET_TO_SEND, now, now);
        final long awaitingRetry = seedMessage(1, self,
                MessageData.BUGLE_STATUS_OUTGOING_AWAITING_RETRY, now, now);

        // The update WHERE clause targets exactly status IN (SENDING, RESENDING) and writes
        // BUGLE_STATUS_OUTGOING_FAILED (FixupMessageStatusOnStartupAction.java:73-81).
        rule.runOffMainThread(newFixupAction()::executeAction);

        assertEquals(MessageData.BUGLE_STATUS_OUTGOING_FAILED, statusOf(sending));
        assertEquals(MessageData.BUGLE_STATUS_OUTGOING_FAILED, statusOf(resending));
        assertEquals("YET_TO_SEND is not an active state; untouched",
                MessageData.BUGLE_STATUS_OUTGOING_YET_TO_SEND, statusOf(yetToSend));
        assertEquals("AWAITING_RETRY survives startup fixup",
                MessageData.BUGLE_STATUS_OUTGOING_AWAITING_RETRY, statusOf(awaitingRetry));
    }

    /** Messages stuck mid-download land on INCOMING_DOWNLOAD_FAILED, not on any retry state. */
    @Test
    public void stuckDownloadingMessagesAreMarkedDownloadFailedOnStartup() throws Exception {
        final long now = System.currentTimeMillis();
        final String self = selfIdFor(ParticipantData.DEFAULT_SELF_SUB_ID);
        seedConversation(1);
        final long autoDownloading = seedMessage(1, self,
                MessageData.BUGLE_STATUS_INCOMING_AUTO_DOWNLOADING, now, now);
        final long manualDownloading = seedMessage(1, self,
                MessageData.BUGLE_STATUS_INCOMING_MANUAL_DOWNLOADING, now, now);
        final long completeIncoming = seedMessage(1, self,
                MessageData.BUGLE_STATUS_INCOMING_COMPLETE, now, now);

        // status IN (AUTO_DOWNLOADING, MANUAL_DOWNLOADING) -> INCOMING_DOWNLOAD_FAILED
        // (FixupMessageStatusOnStartupAction.java:63-71).
        rule.runOffMainThread(newFixupAction()::executeAction);

        assertEquals(MessageData.BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED,
                statusOf(autoDownloading));
        assertEquals(MessageData.BUGLE_STATUS_INCOMING_DOWNLOAD_FAILED,
                statusOf(manualDownloading));
        assertEquals("completed incoming messages are untouched",
                MessageData.BUGLE_STATUS_INCOMING_COMPLETE, statusOf(completeIncoming));
    }

    /** The fixup deliberately performs NO content notifications (line 91 comment). */
    @Test
    public void fixupSendsNoContentNotifications() throws Exception {
        final long now = System.currentTimeMillis();
        final String self = selfIdFor(ParticipantData.DEFAULT_SELF_SUB_ID);
        seedConversation(1);
        seedMessage(1, self, MessageData.BUGLE_STATUS_OUTGOING_SENDING, now, now);

        final ShadowContentResolver shadowResolver = Shadows.shadowOf(
                rule.getApplicationContext().getContentResolver());
        final int notificationsBefore = shadowResolver.getNotifiedUris().size();

        rule.runOffMainThread(newFixupAction()::executeAction);

        assertEquals("no contentObserver notifications are sent by the fixup"
                        + " (FixupMessageStatusOnStartupAction.java:91)",
                notificationsBefore, shadowResolver.getNotifiedUris().size());
    }
}
