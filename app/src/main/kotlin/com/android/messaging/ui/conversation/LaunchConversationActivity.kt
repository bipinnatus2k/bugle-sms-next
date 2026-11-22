/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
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
package com.android.messaging.ui.conversation

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.support.v7.mms.pdu.ContentType
import android.text.TextUtils
import androidx.activity.ComponentActivity
import com.android.messaging.R
import com.android.messaging.ui.UIIntents
import com.android.messaging.util.LogUtil
import com.android.messaging.util.ThreadUtil
import com.android.messaging.util.UiUtils
import com.android.messaging.util.UriUtil
import dagger.hilt.android.AndroidEntryPoint
import dev.bipinnatus.messaging.core.domain.ConversationRepository
import java.net.URL
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import javax.inject.Inject
import kotlinx.coroutines.runBlocking

/**
 * Launches ConversationActivity for sending a message to, or viewing messages from, a specific
 * recipient.
 * <p>
 * (This activity should be marked nohistory="true" in AndroidManifest.xml)
 *
 * S7b L3a:Java -> Kotlin 逐行搬移(manifest SENDTO/VIEW 入口类名 FQN 不变)。
 *
 * S13①:binding 壳拆除(见 LaunchConversationData 历史);S13③:数据源缝消亡——
 * DataModel 的 createLaunchConversationData 工厂 + LaunchConversationData(EntryPoint 取
 * ConversationRepository)整体内联:Activity 改 @AndroidEntryPoint 构造注入
 * [ConversationRepository],get-or-create 流(LaunchConversationData.kt:68-96 的
 * mPending 防重入 + 专用 IO 执行器 + runBlocking + 主线程 post 回调)原样搬入,监听器
 * 判空防错窗语义由宿主生命周期(nohistory 单发页)承接。**SENDTO 真机冒烟为此路径
 * 硬门**(① 窗冒烟同路径复测)。
 */
@AndroidEntryPoint
// S13③ 落位注:基类 Activity → ComponentActivity——@AndroidEntryPoint 的宿主
// 契约(Hilt 仅支持 androidx.activity.ComponentActivity 子类,禁 android.app.Activity);
// 本页 nohistory、无 UI(setContentView 从未调用),基类超集无行为面。
class LaunchConversationActivity : ComponentActivity() {
    @Inject
    lateinit var conversationRepository: ConversationRepository

    var mSmsBody: String? = null

    /** 旧 LaunchConversationData.mPending 防重入(LaunchConversationData.kt:55/:69-72)。 */
    private var mPending = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (UiUtils.redirectToPermissionCheckIfNeeded(this)) {
            return
        }

        val intent = intent
        val action = intent.action
        if (Intent.ACTION_SENDTO == action || Intent.ACTION_VIEW == action) {
            var recipients: Array<String>? = null
            val commaSeparatedRecipients =
                UriUtil.parseRecipientsFromSmsMmsUri(intent.data)
            if (commaSeparatedRecipients != null) {
                recipients = commaSeparatedRecipients.split(",").toTypedArray()
            }
            val haveAddress = !TextUtils.isEmpty(intent.getStringExtra(ADDRESS))
            val haveEmail = !TextUtils.isEmpty(intent.getStringExtra(Intent.EXTRA_EMAIL))
            if (recipients == null && (haveAddress || haveEmail)) {
                if (haveAddress) {
                    recipients = arrayOf(intent.getStringExtra(ADDRESS)!!)
                } else {
                    recipients = arrayOf(intent.getStringExtra(Intent.EXTRA_EMAIL)!!)
                }
            }
            if (recipients != null) {
                recipients = trimInvalidRecipients(recipients)
            }
            mSmsBody = intent.getStringExtra(SMS_BODY)
            if (TextUtils.isEmpty(mSmsBody)) {
                // Used by intents sent from the web YouTube (and perhaps others).
                mSmsBody = getBody(intent.data)
                if (TextUtils.isEmpty(mSmsBody)) {
                    // If that fails, try yet another method apps use to share text
                    if (ContentType.TEXT_PLAIN == intent.type) {
                        mSmsBody = intent.getStringExtra(Intent.EXTRA_TEXT)
                    }
                }
            }
            if (recipients != null) {
                // S13 ①:binding 壳拆除——onCreate 就地创建数据对象并点火;S13③:数据源
                // 缝消亡,get-or-create 流内联(本页 nohistory、即刻 finish,回调经主线程
                // post 回来;回调期 Activity 已 finish 但监听器引用仍活——与旧
                // LaunchConversationData 持监听器同形)。
                getOrCreateConversationAsync(recipients)
            } else {
                // No recipients were specified in the intent.
                // Start a new conversation with contact picker. The new conversation will be
                // primed with the (optional) message in mSmsBody.
                onGetOrCreateNewConversation(null)
            }
        } else {
            LogUtil.w(LogUtil.BUGLE_TAG, "Unsupported conversation intent action : $action")
        }
        // As of M, activities without a visible window must finish before onResume completes.
        finish()
    }

    /**
     * S13③:旧 LaunchConversationData.getOrCreateConversation(LaunchConversationData.kt:68-96)
     * 的原样内联——mPending 防重入、专用 IO 单发执行器、runBlocking(旧 ConversationOpsDirect
     * 专用工作线程本就是阻塞形态,主线程不参与等待)、失败日志与主线程 post 回调逐行对应。
     */
    private fun getOrCreateConversationAsync(recipients: Array<String>) {
        if (mPending) {
            return
        }
        mPending = true
        ioExecutor.execute {
            val conversationId = try {
                runBlocking {
                    conversationRepository.getOrCreateConversation(recipients.toList())
                }
            } catch (t: Throwable) {
                LogUtil.e(LogUtil.BUGLE_TAG, "getOrCreateConversation failed", t)
                null
            }
            ThreadUtil.getMainThreadHandler().post {
                if (conversationId != null) {
                    onGetOrCreateNewConversation(conversationId)
                } else {
                    onGetOrCreateNewConversationFailed()
                    LogUtil.e(LogUtil.BUGLE_TAG, "onGetOrCreateConversationFailed")
                }
            }
        }
    }

    private fun trimInvalidRecipients(recipients: Array<String>): Array<String>? {
        val trimmedRecipients = ArrayList<String>()
        for (recipient in recipients) {
            if (recipient.length < MAX_RECIPIENT_LENGTH) {
                trimmedRecipients.add(recipient)
            }
        }
        return if (trimmedRecipients.isNotEmpty()) {
            trimmedRecipients.toTypedArray()
        } else {
            null
        }
    }

    private fun getBody(uri: Uri?): String? {
        if (uri == null) {
            return null
        }
        var urlStr = uri.schemeSpecificPart ?: return null
        if (!urlStr.contains("?")) {
            return null
        }
        urlStr = urlStr.substring(urlStr.indexOf('?') + 1)
        val params = urlStr.split("&".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()
        for (p in params) {
            if (p.startsWith("body=")) {

                return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    URLDecoder.decode(p.substring(5), StandardCharsets.UTF_8)
                } else {
                    URLDecoder.decode(p.substring(5), "UTF-8")
                }
            }
        }
        return null
    }

    /** 旧 LaunchConversationDataListener.onGetOrCreateNewConversation 的原样收编。 */
    private fun onGetOrCreateNewConversation(conversationId: String?) {
        // S13③:Factory 上下文 → Activity 自身 applicationContext(同对象)。
        UIIntents.get().launchConversationActivityWithParentStack(applicationContext, conversationId,
            mSmsBody)
    }

    /** 旧 LaunchConversationDataListener.onGetOrCreateNewConversationFailed 的原样收编。 */
    private fun onGetOrCreateNewConversationFailed() {
        UiUtils.showToastAtBottom(R.string.conversation_creation_failure)
    }

    companion object {
        /** 旧 LaunchConversationData.ioExecutor(专用 IO 单发,LaunchConversationData.kt:104-106)。 */
        private val ioExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "launch-conversation-data")
        }

        private const val MAX_RECIPIENT_LENGTH = 100
        internal const val SMS_BODY = "sms_body"
        internal const val ADDRESS = "address"
    }
}
