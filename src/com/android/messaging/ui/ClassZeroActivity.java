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
package com.android.messaging.ui;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.provider.Telephony.Sms;
import android.telephony.SmsManager;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.android.messaging.R;
import com.android.messaging.datamodel.BugleNotifications;
import com.android.messaging.datamodel.action.ReceiveSmsMessageAction;
import com.android.messaging.util.Assert;
import com.android.messaging.util.LogUtil;

import java.util.ArrayList;

/**
 * Display a class-zero SMS message to the user. Wait for the user to dismiss
 * it.
 *
 * S3b flip (ticket s3b-entry-flips): the AlertDialog is replaced by a
 * ComposeView hosting ClassZeroScreen (app/src/main/kotlin); the queue/timer/
 * save logic below is preserved verbatim. AppCompatActivity (not plain
 * Activity) so ComposeView gets the view-tree lifecycle owners; the
 * BugleTheme.DialogActivity manifest theme governs the dialog window.
 */
public class ClassZeroActivity extends AppCompatActivity {
    private static final boolean VERBOSE = false;
    private static final String TAG = "display_00";
    private static final int ON_AUTO_SAVE = 1;

    /** Default timer to dismiss the dialog. */
    private static final long DEFAULT_TIMER = 5 * 60 * 1000;

    /** To remember the exact time when the timer should fire. */
    private static final String TIMER_FIRE = "timer_fire";

    private ContentValues mMessageValues = null;

    /** Is the message read. */
    private boolean mRead = false;

    /** The timer to dismiss the dialog automatically. */
    private long mTimerSet = 0;

    private ArrayList<ContentValues> mMessageQueue = null;

    /** 当前展示的消息正文(null = 无可展示;S3b 取代旧 mDialog 的显示状态)。 */
    private final androidx.compose.runtime.MutableState<String> mDialogMessage =
            com.android.messaging.ui.ClassZeroAccessKt.newClassZeroDialogMessageState();

    private final Handler mHandler = new Handler(Looper.getMainLooper()) {
        @Override
        public void handleMessage(final Message msg) {
            // Do not handle an invalid message.
            if (msg.what == ON_AUTO_SAVE) {
                mRead = false;
                mDialogMessage.setValue(null);
                saveMessage();
                processNextMessage();
            }
        }
    };

    private boolean queueMsgFromIntent(final Intent msgIntent) {
        final ContentValues messageValues =
                msgIntent.getParcelableExtra(UIIntents.UI_INTENT_EXTRA_MESSAGE_VALUES,
                        ContentValues.class);
        // that takes the format argument is a hidden API right now.
        final String message = messageValues.getAsString(Sms.BODY);
        if (message == null || message.isEmpty()) {
            if (mMessageQueue.size() == 0) {
                finish();
            }
            return false;
        }
        mMessageQueue.add(messageValues);
        // Show a notification to let the user know a new message has arrived
        BugleNotifications.playClassZeroNotification();
        return true;
    }

    private void processNextMessage() {
        if (mMessageQueue.size() > 0) {
            mMessageQueue.remove(0);
        }
        if (mMessageQueue.size() == 0) {
            finish();
        } else {
            displayZeroMessage(mMessageQueue.get(0));
        }
    }

    private void saveMessage() {
        mMessageValues.put(Sms.Inbox.READ, mRead ? Integer.valueOf(1) : Integer.valueOf(0));
        final ReceiveSmsMessageAction action = new ReceiveSmsMessageAction(mMessageValues);
        action.start();
    }

    /** 取消(旧 mCancelListener):丢弃本条,展示下一条。 */
    private void onCancel() {
        mDialogMessage.setValue(null);
        processNextMessage();
    }

    /** 保存(旧 mSaveListener):标记已读后入库,再展示下一条。 */
    private void onSave() {
        mRead = true;
        saveMessage();
        mDialogMessage.setValue(null);
        processNextMessage();
    }

    @Override
    protected void onCreate(final Bundle icicle) {
        super.onCreate(icicle);

        if (mMessageQueue == null) {
            mMessageQueue = new ArrayList<>();
        }
        final androidx.compose.ui.platform.ComposeView composeView =
                new androidx.compose.ui.platform.ComposeView(this);
        com.android.messaging.ui.ClassZeroAccessKt.bindClassZeroScreen(
                composeView, this, mDialogMessage, this::onSave, this::onCancel);
        setContentView(composeView);

        if (!queueMsgFromIntent(getIntent())) {
            return;
        }
        Assert.isTrue(mMessageQueue.size() == 1);
        if (mMessageQueue.size() == 1) {
            displayZeroMessage(mMessageQueue.get(0));
        }

        if (icicle != null) {
            mTimerSet = icicle.getLong(TIMER_FIRE, mTimerSet);
        }
    }

    private void displayZeroMessage(final ContentValues messageValues) {
        /* This'll be used by the save action */
        mMessageValues = messageValues;
        final String message = messageValues.getAsString(Sms.BODY);
        mDialogMessage.setValue(message);
        final long now = SystemClock.uptimeMillis();
        mTimerSet = now + DEFAULT_TIMER;
    }

    @Override
    protected void onNewIntent(final Intent msgIntent) {
        // Running with another visible message, queue this one
        queueMsgFromIntent(msgIntent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        final long now = SystemClock.uptimeMillis();
        if (mTimerSet <= now) {
            // Save the message if the timer already expired.
            mHandler.sendEmptyMessage(ON_AUTO_SAVE);
        } else {
            mHandler.sendEmptyMessageAtTime(ON_AUTO_SAVE, mTimerSet);
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull final Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putLong(TIMER_FIRE, mTimerSet);
    }

    @Override
    protected void onStop() {
        super.onStop();
        mHandler.removeMessages(ON_AUTO_SAVE);
    }
}
