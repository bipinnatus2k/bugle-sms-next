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
package com.android.messaging.datamodel.data

import android.net.Uri
import android.os.Parcel
import android.os.Parcelable
import android.support.v7.mms.pdu.ContentType

import com.android.messaging.util.Assert

/**
 * Represents a "pending" message part that acts as a placeholder for the actual attachment being
 * loaded. It handles the task to load and persist the attachment from a Uri to local scratch
 * folder. This item is not persisted to the database.
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移。
 */
class PendingAttachmentData : MessagePartData {
    /** The current state of the pending attachment. Refer to the STATE_* states above */
    private var mCurrentState = 0

    /**
     * Create a new instance of PendingAttachmentData with an output Uri.
     * @param sourceUri the source Uri of the attachment. The Uri maybe temporary or remote,
     * so we need to persist it to local storage.
     */
    protected constructor(caption: String?, contentType: String?,
        sourceUri: Uri, width: Int, height: Int,
        onlySingleAttachment: Boolean) : super(caption, contentType, sourceUri, width, height,
        onlySingleAttachment) {
        mCurrentState = STATE_PENDING
    }

    fun getCurrentState(): Int {
        return mCurrentState
    }

    protected constructor(`in`: Parcel) : super(`in`) {
        mCurrentState = `in`.readInt()
    }

    override fun writeToParcel(out: Parcel, flags: Int) {
        super.writeToParcel(out, flags)
        out.writeInt(mCurrentState)
    }

    companion object {
        /** The pending state. This is the initial state where we haven't started loading yet */
        const val STATE_PENDING = 0

        /** The state for when we are currently loading the attachment to the scratch space */
        const val STATE_LOADING = 1

        /** The attachment has been successfully loaded and no longer pending */
        const val STATE_LOADED = 2

        /** The attachment failed to load */
        const val STATE_FAILED = 3

        /**
         * Creates a pending attachment data that is able to load from the given source uri and
         * persist the media resource locally in the scratch folder.
         */
        @JvmStatic
        fun createPendingAttachmentData(contentType: String?,
            sourceUri: Uri): PendingAttachmentData {
            return createPendingAttachmentData(null, contentType, sourceUri, UNSPECIFIED_SIZE,
                UNSPECIFIED_SIZE)
        }

        @JvmStatic
        fun createPendingAttachmentData(caption: String?,
            contentType: String?, sourceUri: Uri, width: Int,
            height: Int): PendingAttachmentData {
            Assert.isTrue(ContentType.isMediaType(contentType))
            return PendingAttachmentData(caption, contentType, sourceUri, width, height,
                false /*onlySingleAttachment*/)
        }

        @JvmStatic
        fun createPendingAttachmentData(caption: String?,
            contentType: String?, sourceUri: Uri, width: Int,
            height: Int, onlySingleAttachment: Boolean): PendingAttachmentData {
            Assert.isTrue(ContentType.isMediaType(contentType))
            return PendingAttachmentData(caption, contentType, sourceUri, width, height,
                onlySingleAttachment)
        }

        @JvmField
        val CREATOR: Parcelable.Creator<PendingAttachmentData> =
            object : Parcelable.Creator<PendingAttachmentData> {
                override fun createFromParcel(`in`: Parcel): PendingAttachmentData {
                    return PendingAttachmentData(`in`)
                }

                override fun newArray(size: Int): Array<PendingAttachmentData?> {
                    return arrayOfNulls(size)
                }
            }
    }
}
