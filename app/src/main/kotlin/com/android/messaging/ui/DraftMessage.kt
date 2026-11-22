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
package com.android.messaging.ui

import android.net.Uri
import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/**
 * S13③:分享/转发/选人链的草稿载体(MessageData/MessagePartData/PendingAttachmentData
 * 三件 data 退场后的唯一 intent 载体;UI_INTENT_EXTRA_DRAFT_DATA extra 键名不变,app
 * 内部契约)。形状 = 三件旧载体在本链的实际消费面投影:
 *
 *  - 文本 + 主题:createSharedMessage/createDraftSmsMessage 的归一语义(空文本 = 不建
 *    文本部件 → 本类型 text = null;主题原样,可空);
 *  - 附件部件:PendingAttachmentData.createPendingAttachmentData(contentType, uri) 的
 *    (类型, 源 uri) 对(转发链的 scratch 落盘语义留在宿主侧,载体只携源 uri)。
 *
 * 落位说明:票据映射本写 ":core:domain 新增 @Parcelize DraftMessage"——:core:domain 是
 * kotlin("jvm") 纯 JVM 模块(零 Android,连 android.net.Uri 都禁,见 TelephonySmsGateway
 * KDoc 的 domain 红线),@Parcelize/android.os.Parcelable 不可用,故载体落 :app(全部
 * 消费方 UIIntents/ShareIntent/Forward/ConversationIntents/ConversationPickerAccess 均
 * 在 :app,:feature 侧零引用);其余按映射执行。
 */
@Parcelize
data class DraftMessage(
    /** 文本部件(空串归一为 null,同旧 createSharedMessage 的 !TextUtils.isEmpty 门)。 */
    val text: String? = null,
    /** 主题(可空,同旧 mMmsSubject 载荷)。 */
    val subject: String? = null,
    /** 附件部件((contentType, sourceUri) 对,同旧 PendingAttachmentData 载荷)。 */
    val attachments: List<DraftAttachment> = emptyList(),
) : Parcelable

/** 附件部件的载荷对(旧 PendingAttachmentData 的 contentType + 源 uri)。 */
@Parcelize
data class DraftAttachment(
    val contentType: String,
    val uri: Uri,
) : Parcelable

/**
 * S13③:媒体类型在岗门(旧 MessagePartData.isSupportedMediaType + ACCEPTABLE_GALLERY_MEDIA_TYPES
 * 的原样迁址——MessagePartData 退场后,唯一消费方 = ShareIntentActivity 的分享链前置守卫;
 * 类型清单逐字节保留)。
 */
@JvmField
val ACCEPTABLE_GALLERY_MEDIA_TYPES = arrayOf(
    // Acceptable image types
    android.support.v7.mms.pdu.ContentType.IMAGE_JPEG,
    android.support.v7.mms.pdu.ContentType.IMAGE_JPG,
    android.support.v7.mms.pdu.ContentType.IMAGE_PNG,
    android.support.v7.mms.pdu.ContentType.IMAGE_GIF,
    android.support.v7.mms.pdu.ContentType.IMAGE_WBMP,
    android.support.v7.mms.pdu.ContentType.IMAGE_X_MS_BMP,
    // Acceptable video types
    android.support.v7.mms.pdu.ContentType.VIDEO_3GP,
    android.support.v7.mms.pdu.ContentType.VIDEO_3GPP,
    android.support.v7.mms.pdu.ContentType.VIDEO_3G2,
    android.support.v7.mms.pdu.ContentType.VIDEO_H263,
    android.support.v7.mms.pdu.ContentType.VIDEO_M4V,
    android.support.v7.mms.pdu.ContentType.VIDEO_MP4,
    android.support.v7.mms.pdu.ContentType.VIDEO_MPEG,
    android.support.v7.mms.pdu.ContentType.VIDEO_MPEG4,
    android.support.v7.mms.pdu.ContentType.VIDEO_WEBM,
    // Acceptable audio types
    android.support.v7.mms.pdu.ContentType.AUDIO_MP3,
    android.support.v7.mms.pdu.ContentType.AUDIO_MP4,
    android.support.v7.mms.pdu.ContentType.AUDIO_MIDI,
    android.support.v7.mms.pdu.ContentType.AUDIO_MID,
    android.support.v7.mms.pdu.ContentType.AUDIO_AMR,
    android.support.v7.mms.pdu.ContentType.AUDIO_X_WAV,
    android.support.v7.mms.pdu.ContentType.AUDIO_AAC,
    android.support.v7.mms.pdu.ContentType.AUDIO_X_MIDI,
    android.support.v7.mms.pdu.ContentType.AUDIO_X_MID,
    android.support.v7.mms.pdu.ContentType.AUDIO_X_MP3,
)

/** S13③:旧 MessagePartData.isSupportedMediaType(MessagePartData.kt:525-529)原样迁址。 */
fun isSupportedMediaType(contentType: String?): Boolean =
    android.support.v7.mms.pdu.ContentType.isVCardType(contentType) ||
        listOf(*ACCEPTABLE_GALLERY_MEDIA_TYPES).contains(contentType)

/**
 * S13③:DraftMessage parcel 往返测试(TDD 锁定,见 testPlan)与构造归一助手的单测
 * 落 :app 测试源集(DraftMessageParcelTest)。
 */
internal fun draftMessage(text: String?, subject: String?): DraftMessage =
    DraftMessage(
        text = text?.takeIf { it.isNotEmpty() },
        subject = subject,
    )
