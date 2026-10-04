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

package com.android.messaging.datamodel

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.telephony.SubscriptionManager

import com.android.messaging.util.Assert
import com.android.messaging.util.Assert.DoesNotRunOnMainThread
import com.android.messaging.util.LogUtil
import com.android.messaging.util.PhoneUtils

import dev.bipinnatus.messaging.core.data.di.ParticipantRefreshAccess
import dev.bipinnatus.messaging.core.data.di.SyncAccess

import com.android.messaging.sms.MmsConfig
import com.android.messaging.datamodel.data.LaunchConversationData
import com.android.messaging.datamodel.data.LaunchConversationData.LaunchConversationDataListener

/**
 * S7b L3.3: Java -> Kotlin 忠实搬移。
 * L3.3 孤儿面删除:sConnectivityUtilInstanceCacheN/getConnectivityUtil/
 * createConnectivityUtilForEachActiveSubscription——全仓零读取方,ConnectivityUtil 构造
 * 无副作用(仅包装 TelephonyManager/Handler),唯一读者是自己的死缓存;util/ConnectivityUtil
 * 随之失去最后引用方,同批删(登记)。
 */
class DataModelImpl(context: Context) : DataModel() {
    private val mContext: Context
    private val mDatabaseHelper: DatabaseHelper

    init {
        // S7b L3a: mActionService/mDataModelWorker 装配随 Action 框架六件删除。
        mDatabaseHelper = DatabaseHelper.getInstance(context)
        mContext = context
    }

    override fun createLaunchConversationData(
        listener: LaunchConversationDataListener?,
    ): LaunchConversationData {
        return LaunchConversationData(listener)
    }

    override fun getDatabase(): DatabaseWrapper {
        // We prevent the main UI thread from accessing the database since we have to allow
        // public access to this class to enable sub-packages to access data.
        Assert.isNotMainThread()
        return mDatabaseHelper.getDatabase()
    }

    internal override fun onCreateTables(db: SQLiteDatabase) {
        LogUtil.w(LogUtil.BUGLE_TAG, "Rebuilt databases: reseting related state")
        // Clear other things that implicitly reference the DB
        // S6/C3: watermark reset moved to the Room sync service (was SyncManager).
        SyncAccess.resetLastSyncTimestamps(mContext)
    }

    override fun onActivityResume() {
        // Perform an incremental sync and register for changes if necessary
        // S6/C3: observer registration + catch-up sync moved to the Room sync service
        // (was SyncManager.updateSyncObserver).
        SyncAccess.updateSyncObserver(mContext)

        // Trigger a participant refresh if needed, we should only need to refresh if there is
        // contact change while the activity was paused.
        // S6/C5: flipped to the modern stack (was ParticipantRefresh.refreshParticipantsIfNeeded()).
        ParticipantRefreshAccess.refreshParticipantsIfNeeded(mContext)
    }

    override fun onApplicationCreated() {
        // Y4 (phase-3): the startup fixup dispatch (FixupMessageStatusOnStartupAction
        // .fixupMessageStatus(), formerly here) is replaced by the queue engine's
        // healOnStartup() - it runs in QueueEngineAccess.wireQueueInfrastructureAtStartup
        // (BugleApplication's bootstrap thread) in the order: bridge handover -> WM poke
        // hook armed FIRST -> healOnStartup -> pokePendingSubIds, so crash debris is settled
        // before any drain and no trigger (WM or in-process) can be lost in between.
        // Per-subId retry budget applies there
        // (ADR-0002 defect-fix b: heal lands AWAITING_RETRY instead of a blanket FAILED).
        // S7b L2.3d: the trailing ProcessPendingMessagesAction.processFirstPendingMessage()
        // startup drain is also gone - it was subsumed by the bootstrap's uniform drain
        // (pokePendingSubIds + pokePendingDownloadSubIds in
        // wireQueueInfrastructureAtStartup, which runs BEFORE this method in
        // BugleApplication.onCreate's bootstrap order).
        // S6/C3: startup catch-up sync moved to the Room sync service
        // (was SyncManager.immediateSync).
        SyncAccess.immediateSync(mContext)

        // Start listening for subscription change events for refreshing any data associated
        // with subscriptions.
        PhoneUtils.getDefault().registerOnSubscriptionsChangedListener(
            object : SubscriptionManager.OnSubscriptionsChangedListener() {
                override fun onSubscriptionsChanged() {
                    // TODO: This dynamically changes the mms config that app is
                    // currently using. It may cause inconsistency in some cases. We need to
                    // check the usage of mms config and handle the dynamic change
                    // gracefully
                    MmsConfig.loadAsync()
                    // S6/C5: flipped to the modern stack (was
                    // ParticipantRefresh.refreshSelfParticipants()).
                    ParticipantRefreshAccess.refreshSelfParticipants(mContext)
                }
            })
    }
}
