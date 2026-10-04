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

import android.database.sqlite.SQLiteDatabase
import android.text.TextUtils

import com.android.messaging.Factory
import com.android.messaging.datamodel.data.LaunchConversationData
import com.android.messaging.datamodel.data.LaunchConversationData.LaunchConversationDataListener
import com.android.messaging.util.Assert.DoesNotRunOnMainThread

/**
 * S7b L3.3: Java -> Kotlin 忠实搬移。焦点会话/列表滚动两个全局态原样保留在本类
 * (票面"FocusState 单例"方案随 Factory 缝保留的裁决一并后置,消亡归 L4)。
 * L3.3 孤儿工厂面删除:createParticipantListItemData/createSubscriptonListData
 * (全仓零调用方,连同唯一被构造的 ParticipantListItemData/SubscriptionListData/
 * SelfParticipantsData/PersonItemData 同批删)。
 */
abstract class DataModel {
    private var mFocusedConversation: String? = null
    private var mConversationListScrolledToNewestConversation = false

    // S7b L3a: Action 框架六件(Action/ActionMonitor/ActionService/ActionServiceImpl/
    // BackgroundWorker/BackgroundWorkerService)删除——startActionService/scheduleAction/
    // getActionService/getBackgroundWorkerForActionService 缝随框架一并移除(最后 Action
    // UpdateMessagePartSizeAction 的两条写回路径均已死,见同批 media/MessagePartImageRequestDescriptor)。

    abstract fun createLaunchConversationData(
        listener: LaunchConversationDataListener?,
    ): LaunchConversationData

    @DoesNotRunOnMainThread
    abstract fun getDatabase(): DatabaseWrapper

    // Allow DataModel to coordinate with activity lifetime events.
    abstract fun onActivityResume()

    internal abstract fun onCreateTables(db: SQLiteDatabase)

    fun setFocusedConversation(conversationId: String?) {
        mFocusedConversation = conversationId
    }

    fun isFocusedConversation(conversationId: String?): Boolean {
        return !TextUtils.isEmpty(mFocusedConversation) &&
                TextUtils.equals(mFocusedConversation, conversationId)
    }

    fun setConversationListScrolledToNewestConversation(
        scrolledToNewestConversation: Boolean,
    ) {
        mConversationListScrolledToNewestConversation = scrolledToNewestConversation
    }

    fun isConversationListScrolledToNewestConversation(): Boolean {
        return mConversationListScrolledToNewestConversation
    }

    /**
     * If a new message is received in the specified conversation, will the user be able to
     * observe it in some UI within the app?
     * @param conversationId conversation with the new incoming message
     */
    fun isNewMessageObservable(conversationId: String?): Boolean {
        return isConversationListScrolledToNewestConversation() ||
                isFocusedConversation(conversationId)
    }

    abstract fun onApplicationCreated()

    companion object {
        @JvmStatic
        fun get(): DataModel = Factory.get().dataModel
    }
}
