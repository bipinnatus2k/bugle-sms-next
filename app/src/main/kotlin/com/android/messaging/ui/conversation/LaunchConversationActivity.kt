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

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.support.v7.mms.pdu.ContentType
import android.text.TextUtils
import com.android.messaging.Factory
import com.android.messaging.R
import com.android.messaging.datamodel.DataModel
import com.android.messaging.datamodel.binding.Binding
import com.android.messaging.datamodel.binding.BindingBase
import com.android.messaging.datamodel.data.LaunchConversationData
import com.android.messaging.ui.UIIntents
import com.android.messaging.util.LogUtil
import com.android.messaging.util.UiUtils
import com.android.messaging.util.UriUtil
import java.net.URL
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Launches ConversationActivity for sending a message to, or viewing messages from, a specific
 * recipient.
 * <p>
 * (This activity should be marked noHistory="true" in AndroidManifest.xml)
 *
 * S7b L3a:Java -> Kotlin 逐行搬移(manifest SENDTO/VIEW 入口类名 FQN 不变;绑定回调流
 * 经 LaunchConversationData/ConversationOpsDirect,监听器契约零改动)。
 */
class LaunchConversationActivity : Activity(),
        LaunchConversationData.LaunchConversationDataListener {
    val mBinding: Binding<LaunchConversationData> = BindingBase.createBinding(this)
    var mSmsBody: String? = null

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
                mBinding.bind(DataModel.get().createLaunchConversationData(this))
                mBinding.data.getOrCreateConversation(mBinding, recipients)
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

    override fun onGetOrCreateNewConversation(conversationId: String?) {
        val context = Factory.get().applicationContext
        UIIntents.get().launchConversationActivityWithParentStack(context, conversationId,
            mSmsBody)
    }

    override fun onGetOrCreateNewConversationFailed() {
        UiUtils.showToastAtBottom(R.string.conversation_creation_failure)
    }

    companion object {
        private const val MAX_RECIPIENT_LENGTH = 100
        internal const val SMS_BODY = "sms_body"
        internal const val ADDRESS = "address"
    }
}
