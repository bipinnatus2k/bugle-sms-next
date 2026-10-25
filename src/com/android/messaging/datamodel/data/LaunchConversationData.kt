/*
 * Copyright (C) 2015 The Android Open Source Project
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

package com.android.messaging.datamodel.data

import com.android.messaging.Factory
import com.android.messaging.util.LogUtil
import com.android.messaging.util.ThreadUtil
import dagger.hilt.EntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import kotlinx.coroutines.runBlocking
import java.util.concurrent.Executors

/**
 * S7b L2.3b:原先经 GetOrCreateConversationAction(ActionMonitor 回调);Action 类删除后,
 * 改经 ConversationOpsDirect 直连体。S9/T3.1:直连体删除,会话创建走 :core
 * [ConversationRepository](Room 事务直写;执行器翻转 + 主线程 post 的时序形态保留——
 * 旧 ActionService 工作线程 + monitor 主线程回调同形)。对外方法形状与监听器契约零改动
 * (LaunchConversationActivity 未触碰)。
 *
 * S13 ①:binding 壳拆除——原 BindableData/BindingBase 的 bindingId 身份校验在唯一宿主
 * LaunchConversationActivity(nohistory,onCreate 即 finish)上恒真;以 mPending 防重入 +
 * 监听器判空替代。数据源仍是 :core 仓库缝,时序形态(专用 IO 线程阻塞 + 主线程 post)零改动。
 */
class LaunchConversationData(listener: LaunchConversationDataListener?) {
    interface LaunchConversationDataListener {
        fun onGetOrCreateNewConversation(conversationId: String?)
        fun onGetOrCreateNewConversationFailed()
    }

    /** S9/T3.1:domain 仓库缝(GlanceWidgets/:app 各 Access 同款 EntryPoint 纪律)。 */
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface LaunchConversationEntryPoint {
        fun conversationRepository(): ConversationRepository
    }

    private var mListener: LaunchConversationDataListener?
    private var mPending = false

    init {
        mListener = listener
    }

    /** 旧 BindableData.unregisterListeners 的保留位:binding 机器的调用路径已随壳拆除,
     *  当前无调用方;留作监听器显式切断的缝(宿主如改为可重建再接线)。 */
    fun unregisterListeners() {
        mListener = null
        mPending = false
    }

    fun getOrCreateConversation(recipients: Array<String>) {
        if (mPending) {
            return
        }
        mPending = true
        ioExecutor.execute {
            // runBlocking:旧 ConversationOpsDirect 的专用工作线程本就是阻塞形态
            // (getOrCreateConversationByRecipients 同步核心),主线程不参与等待。
            val conversationId = try {
                runBlocking {
                    conversationRepository().getOrCreateConversation(recipients.toList())
                }
            } catch (t: Throwable) {
                LogUtil.e(LogUtil.BUGLE_TAG, "getOrCreateConversation failed", t)
                null
            }
            ThreadUtil.getMainThreadHandler().post {
                // 旧 isBound(bindingId) 身份校验的替代:监听器判空(unregisterListeners
                // 显式切断);防错窗回调语义由宿主生命周期(nohistory 单发页)承接。
                val listener = mListener ?: return@post
                if (conversationId != null) {
                    listener.onGetOrCreateNewConversation(conversationId)
                } else {
                    listener.onGetOrCreateNewConversationFailed()
                    LogUtil.e(LogUtil.BUGLE_TAG, "onGetOrCreateConversationFailed")
                }
            }
        }
    }

    private fun conversationRepository(): ConversationRepository =
        EntryPointAccessors.fromApplication(
            Factory.get().applicationContext, LaunchConversationEntryPoint::class.java,
        ).conversationRepository()

    companion object {
        private val ioExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "launch-conversation-data")
        }
    }
}
