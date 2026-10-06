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
import com.android.messaging.datamodel.binding.BindableData
import com.android.messaging.datamodel.binding.BindingBase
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
 * S7b L3.3: Java -> Kotlin 忠实搬移。
 * S7b L3.4: binding 四件 Kotlin 化,isBound(bindingId) 的 bindingId 由平台类型
 * 显式化(String?)——!! 落在 Java 期 getBindingId() 为 null 时 equals 处必然 NPE
 * 的同位路径。
 */
class LaunchConversationData(listener: LaunchConversationDataListener?) : BindableData() {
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

    override fun unregisterListeners() {
        mListener = null
        mPending = false
    }

    fun getOrCreateConversation(binding: BindingBase<LaunchConversationData>,
        recipients: Array<String>) {
        val bindingId = binding.bindingId

        // Start a new conversation from the list of contacts.
        if (isBound(bindingId!!) && !mPending) {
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
                    // lambda 内 bindingId!! 不可达(bindingId 为 null 时上方首处 !! 已抛,
                    // 与 Java 期 equals NPE 同位);此处为类型系统显式化。
                    if (conversationId != null) {
                        if (isBound(bindingId!!) && mListener != null) {
                            mListener!!.onGetOrCreateNewConversation(conversationId)
                        }
                    } else if (isBound(bindingId!!) && mListener != null) {
                        mListener!!.onGetOrCreateNewConversationFailed()
                        LogUtil.e(LogUtil.BUGLE_TAG, "onGetOrCreateConversationFailed")
                    }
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
