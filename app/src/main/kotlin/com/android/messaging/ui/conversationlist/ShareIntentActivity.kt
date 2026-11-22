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
package com.android.messaging.ui.conversationlist

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.support.v7.mms.pdu.ContentType
import android.text.TextUtils
import androidx.collection.ArrayMap
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.IntentCompat
import com.android.messaging.ui.BaseBugleActivity
import com.android.messaging.ui.DraftAttachment
import com.android.messaging.ui.DraftMessage
import com.android.messaging.ui.UIIntents
import com.android.messaging.ui.bindShareIntentPicker
import com.android.messaging.ui.draftMessage
import com.android.messaging.ui.isSupportedMediaType
import com.android.messaging.util.Assert
import dagger.hilt.android.AndroidEntryPoint
import com.android.messaging.util.FileUtil
import com.android.messaging.util.LogUtil
import com.android.messaging.util.MediaMetadataRetrieverWrapper
import com.android.messaging.util.UriUtil
import java.io.BufferedReader
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStreamReader

/**
 * S14/T14.2:@AndroidEntryPoint 壳(manifest 不动)——Compose 绑定内的 hiltViewModel
 * 由此取得图的 ViewModelProvider。
 *
 * S13③:草稿载体 MessageData → [DraftMessage](UI_INTENT_EXTRA_DRAFT_DATA 键名不变);
 * createSharedMessage 的归一语义(空文本 → null)由 draftMessage 助手承载;两个
 * companion 助手改收 context 形参(调用方法均持 Activity context,companion 不持态)。
 */
@AndroidEntryPoint
class ShareIntentActivity : BaseBugleActivity() {
    /** 构建中的草稿(文本/主题先落,附件挂 [mDraftAttachments],setContentView 前合体)。 */
    private var mDraftMessage: DraftMessage? = null
    private val mDraftAttachments = mutableListOf<DraftAttachment>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val intent = intent
        if (Intent.ACTION_SEND == intent.action &&
            (!TextUtils.isEmpty(intent.getStringExtra("address")) ||
                !TextUtils.isEmpty(intent.getStringExtra(Intent.EXTRA_EMAIL)))
        ) {
            // This is really more like a SENDTO intent because a destination is supplied.
            // It's coming through the SEND intent because that's the intent that is used
            // when invoking the chooser with Intent.createChooser().
            val convIntent = UIIntents.get().getLaunchConversationActivityIntent(this)
            // Copy the important items from the original intent to the new intent.
            convIntent.putExtras(intent)
            convIntent.action = Intent.ACTION_SENDTO
            convIntent.setDataAndType(intent.data, intent.type)
            // We have to fire off the intent and finish before trying to show the fragment,
            // otherwise we get some flashing.
            startActivity(convIntent)
            finish()
            return
        }
        // S3b flip (ticket s3b-entry-flips): the ShareIntentFragment below is replaced by a
        // ComposeView picker; the draft-building logic (old onAttachFragment body) is preserved
        // verbatim, renamed buildDraftFromIntent, and now runs directly in onCreate.
        buildDraftFromIntent()
        mDraftMessage = mDraftMessage?.copy(attachments = mDraftAttachments.toList())
        val composeView = ComposeView(this)
        composeView.bindShareIntentPicker(this, mDraftMessage)
        setContentView(composeView)
    }

    /** S3b: 旧 onAttachFragment 的 draft 构建体,原样搬迁(仅去掉 fragment 上下文)。 */
    private fun buildDraftFromIntent() {
        val intent = intent
        val action = intent.action

        var sharedSubject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
        if (sharedSubject == null) {
            sharedSubject = intent.getStringExtra(Intent.EXTRA_TITLE)
        }

        if (Intent.ACTION_SEND == action) {
            val contentUri = IntentCompat.getParcelableExtra(intent,Intent.EXTRA_STREAM, Uri::class.java)
            if (UriUtil.isFileUri(contentUri)) {
                LogUtil.i(
                    LogUtil.BUGLE_TAG,
                    "Ignoring attachment from file URI which are no longer supported."
                )
                return
            }
            val contentType = extractContentType(this, contentUri, intent.type)
            if (LogUtil.isLoggable(LogUtil.BUGLE_TAG, LogUtil.DEBUG)) {
                LogUtil.d(
                    LogUtil.BUGLE_TAG, String.format(
                        "onAttachFragment: contentUri=%s, intent.getType()=%s, inferredType=%s",
                        contentUri, intent.type, contentType
                    )
                )
            }
            if (ContentType.TEXT_PLAIN == contentType) {
                var sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (sharedText == null) {
                    // Try to get text string from content uri.
                    sharedText = getTextStringFromContentUri(this, contentUri)
                }
                if (sharedText != null) {
                    mDraftMessage = draftMessage(sharedText, sharedSubject)
                } else {
                    mDraftMessage = null
                }
            } else if (isSupportedMediaType(contentType)) {
                if (contentUri != null) {
                    mDraftMessage = draftMessage(null, sharedSubject)
                    // isSupportedMediaType(null) == false(ContentType null-safe + list 不含 null),
                    // 旧 Java @NonNull 参数在岗前置守卫;Kotlin 用 !! 显式化同前置条件。
                    addSharedPartToDraft(contentType!!, contentUri)
                } else {
                    mDraftMessage = null
                }
            } else {
                // Unsupported content type.
                LogUtil.e(
                    LogUtil.BUGLE_TAG, "Unsupported shared content type for $contentUri" +
                        ": $contentType (${intent.type})"
                )
                mDraftMessage = null
            }
        } else if (Intent.ACTION_SEND_MULTIPLE == action) {
            val contentType = intent.type
            // Handle sharing multiple contents.
            val uris: ArrayList<Uri>? =
                IntentCompat.getParcelableArrayListExtra(intent,Intent.EXTRA_STREAM, Uri::class.java)
            if (!uris.isNullOrEmpty()) {
                val uriMap: ArrayMap<Uri, String> = ArrayMap()
                val strBuffer = StringBuffer()
                for (uri in uris) {
                    if (UriUtil.isFileUri(uri)) {
                        LogUtil.i(
                            LogUtil.BUGLE_TAG,
                            "Ignoring attachment from file URI which are no longer supported."
                        )
                        continue
                    }
                    val actualContentType = extractContentType(this, uri, contentType)
                    if (ContentType.TEXT_PLAIN == actualContentType) {
                        // Try to get text string from content uri.
                        val sharedText = getTextStringFromContentUri(this, uri)
                        if (sharedText != null) {
                            if (strBuffer.length > 0) {
                                strBuffer.append("\n")
                            }
                            strBuffer.append(sharedText)
                        }
                    } else if (isSupportedMediaType(actualContentType)) {
                        // isSupportedMediaType(null) == false(同 ACTION_SEND 分支注释)。
                        uriMap.put(uri, actualContentType!!)
                    } else {
                        // Unsupported content type.
                        LogUtil.e(
                            LogUtil.BUGLE_TAG, "Unsupported shared content type for $uri" +
                                ": $actualContentType"
                        )
                    }
                }

                if (strBuffer.isNotEmpty() || !uriMap.isEmpty()) {
                    mDraftMessage = draftMessage(strBuffer.toString(), sharedSubject)
                    for ((key, value) in uriMap) {
                        addSharedPartToDraft(value, key)
                    }
                }
            } else {
                // No EXTRA_STREAM.
                LogUtil.e(LogUtil.BUGLE_TAG, "No shared URI.")
                mDraftMessage = null
            }
        } else {
            // Unsupported action.
            Assert.fail("Unsupported action type for sharing: $action")
        }
    }

    private fun addSharedPartToDraft(contentType: String, uri: Uri) {
        if (FileUtil.isInPrivateDir(uri)) {
            Assert.fail("Cannot send private file $uri")
        } else {
            // S13③:PendingAttachmentData.createPendingAttachmentData 的 (contentType, uri)
            // 载荷对(旧 pending part 的 scratch 落盘发生在会话侧,载体只携源 uri——同旧)。
            mDraftAttachments.add(DraftAttachment(contentType, uri))
        }
    }

    companion object {
        // S13③:两助手改收 context 形参(调用方法均持 Activity context;旧体取的
        // 旧 Factory 上下文与其同对象)。
        private fun getTextStringFromContentUri(context: Context, contentUri: Uri?): String? {
            if (contentUri == null) {
                return null
            }
            val resolver = context.contentResolver
            var reader: BufferedReader? = null
            try {
                val `in` = resolver.openInputStream(contentUri)
                reader = BufferedReader(InputStreamReader(`in`))
                var line = reader.readLine()
                if (line == null) {
                    return null
                }
                val strBuffer = StringBuffer(line)
                while (reader.readLine().also { line = it } != null) {
                    strBuffer.append("\n").append(line)
                }
                return strBuffer.toString()
            } catch (e: FileNotFoundException) {
                LogUtil.w(LogUtil.BUGLE_TAG, "Can not find contentUri $contentUri")
            } catch (e: IOException) {
                LogUtil.w(LogUtil.BUGLE_TAG, "Can not read contentUri", e)
            } finally {
                try {
                    reader?.close()
                } catch (e: IOException) {
                    // Ignore
                }
            }
            return null
        }

        private fun extractContentType(
            context: Context,
            uri: Uri?,
            contentType: String?,
        ): String? {
            if (uri == null) {
                return contentType
            }
            // First try looking at file extension.  This is less reliable in some ways but it's
            // recommended by
            // https://developer.android.com/training/secure-file-sharing/retrieve-info.html
            // Some implementations of MediaMetadataRetriever get things horribly
            // wrong for common formats such as jpeg (reports as video/ffmpeg)
            val resolver = context.contentResolver
            val typeFromExtension = resolver.getType(uri)
            if (typeFromExtension != null) {
                return typeFromExtension
            }
            val retriever = MediaMetadataRetrieverWrapper()
            try {
                retriever.setDataSource(uri)
                val extractedType = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_MIMETYPE
                )
                if (extractedType != null) {
                    return extractedType
                }
            } catch (e: IOException) {
                LogUtil.i(LogUtil.BUGLE_TAG, "Could not determine type of $uri", e)
            } finally {
                retriever.release()
            }
            return contentType
        }
    }
}
