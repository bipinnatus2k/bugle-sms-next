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
import android.database.Cursor
import android.net.Uri

import com.android.messaging.util.Assert

/**
 * Holds parameters and data (such as content URI) for performing queries on the content provider.
 * This class could then be used to perform a query using either a BoundCursorLoader or querying
 * on the content resolver directly.
 *
 * This class is used for cases where the way to load a cursor is not fixed. For example,
 * when using ContactUtil to query for phone numbers, the ContactPickerFragment wants to use
 * a CursorLoader to asynchronously load the data and tie in nicely with its data binding
 * paradigm, whereas ContactRecipientAdapter wants to synchronously perform the query on the
 * worker thread.
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移(FrequentContactsCursorQueryData 零调用方同批删)。
 */
class CursorQueryData(
    protected val mContext: Context?,
    protected val mUri: Uri?,
    protected val mProjection: Array<String>?,
    protected val mSelection: String?,
    protected val mSelectionArgs: Array<String>?,
    protected val mSortOrder: String?,
) {
    fun createBoundCursorLoader(bindingId: String?): BoundCursorLoader {
        // 原文直传可空 uri/context(androidx CursorLoader 平台类型);现取非空断言——
        // 空查询数据(getEmptyQueryData)从不经此构造 loader(在岗读者仅 performSynchronousQuery),
        // 若误用其失败点从"查询期 NPE"前移到本行,登记为不可达路径的显式化。
        return BoundCursorLoader(bindingId, mContext!!, mUri!!, mProjection, mSelection,
            mSelectionArgs, mSortOrder)
    }

    fun performSynchronousQuery(): Cursor? {
        Assert.isNotMainThread()
        return if (mUri == null) {
            // See {@link #getEmptyQueryData}
            null
        } else {
            mContext!!.contentResolver.query(mUri, mProjection, mSelection,
                mSelectionArgs, mSortOrder)
        }
    }

    companion object {
        /**
         * Representation of an invalid query. [performSynchronousQuery] will return
         * a null Cursor.
         */
        @JvmStatic
        fun getEmptyQueryData(): CursorQueryData {
            return CursorQueryData(null, null, null, null, null, null)
        }
    }
}
