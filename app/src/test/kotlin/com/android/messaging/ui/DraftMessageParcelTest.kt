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
import android.os.Parcel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * S13③:DraftMessage parcel 往返小测试(testPlan 锁定项;UI_INTENT_EXTRA_DRAFT_DATA
 * 载体换型的基础不变量)。
 *
 * @Config 注记(仓内惯例):显式 application = CharacterizationTestApplication——不钉时
 * Robolectric 起真 BugleApplication,bootstrap 线程在无 Hilt 沙箱快速失败,uncaught 异常
 * 经主线程 handler 毒化同 sandbox 的下一个测试类(2026-10-30 全模块实测)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = com.android.messaging.CharacterizationTestApplication::class)
class DraftMessageParcelTest {

    @Test
    fun parcelRoundTrip_keepsTextSubjectAttachments() {
        val draft = DraftMessage(
            text = "hello share",
            subject = "subj",
            attachments = listOf(
                DraftAttachment("image/jpeg", Uri.parse("content://media/external/images/1")),
                DraftAttachment("text/x-vcard", Uri.parse("content://scratch/vcard/2")),
            ),
        )
        val parcel = Parcel.obtain()
        val bytes: ByteArray
        try {
            parcel.writeParcelable(draft, 0)
            bytes = parcel.marshall()
        } finally {
            parcel.recycle()
        }
        val read = Parcel.obtain()
        val restored: DraftMessage?
        try {
            read.unmarshall(bytes, 0, bytes.size)
            read.setDataPosition(0)
            restored = read.readParcelable(DraftMessage::class.java.classLoader)
        } finally {
            read.recycle()
        }
        assertEquals(draft, restored)
    }

    @Test
    fun draftMessageHelper_normalizesEmptyTextToNull() {
        // 旧 createSharedMessage 的 !TextUtils.isEmpty 门:空文本 = 不建文本部件 → text=null。
        assertNull(draftMessage("", "subj").text)
        assertNull(draftMessage(null, null).text)
        assertEquals("body", draftMessage("body", null).text)
        assertEquals("subj", draftMessage("body", "subj").subject)
    }

    @Test
    fun parcelRoundTrip_nullFieldsSurvive() {
        val draft = DraftMessage(text = null, subject = null, attachments = emptyList())
        val parcel = Parcel.obtain()
        val bytes: ByteArray
        try {
            parcel.writeParcelable(draft, 0)
            bytes = parcel.marshall()
        } finally {
            parcel.recycle()
        }
        val read = Parcel.obtain()
        val restored: DraftMessage?
        try {
            read.unmarshall(bytes, 0, bytes.size)
            read.setDataPosition(0)
            restored = read.readParcelable(DraftMessage::class.java.classLoader)
        } finally {
            read.recycle()
        }
        assertEquals(draft, restored)
    }
}
