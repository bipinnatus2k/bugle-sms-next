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

import android.database.Cursor

import androidx.collection.SimpleArrayMap

import com.android.messaging.util.Assert

import java.util.ArrayList
import java.util.NoSuchElementException

/**
 * A class that contains the list of all participants potentially involved in a conversation.
 * Includes both the participant records for each participant referenced in conversation
 * participants table (i.e. "other" phone numbers) plus all participants representing self
 * (i.e. one per sim recorded in the subscription manager db).
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移。
 */
class ConversationParticipantsData : Iterable<ParticipantData> {
    // A map from a participant id to a participant
    private val mConversationParticipantsMap: SimpleArrayMap<String, ParticipantData>
    private var mParticipantCountExcludingSelf = 0

    init {
        mConversationParticipantsMap = SimpleArrayMap()
    }

    fun bind(cursor: Cursor?) {
        mConversationParticipantsMap.clear()
        mParticipantCountExcludingSelf = 0
        if (cursor != null) {
            while (cursor.moveToNext()) {
                val newParticipant = ParticipantData.getFromCursor(cursor)
                if (!newParticipant.isSelf()) {
                    mParticipantCountExcludingSelf++
                }
                // _ID 主键列不可为 null(原 Java 允许 null 键路径不可达,显式化)
                mConversationParticipantsMap.put(newParticipant.getId()!!, newParticipant)
            }
        }
    }

    internal fun getParticipantListExcludingSelf(): ArrayList<ParticipantData> {
        val retList = ArrayList<ParticipantData>(mConversationParticipantsMap.size())
        for (i in 0 until mConversationParticipantsMap.size()) {
            val participant = mConversationParticipantsMap.valueAt(i)
            if (!participant.isSelf()) {
                retList.add(participant)
            }
        }
        return retList
    }

    /**
     * For a 1:1 conversation return the other (not self) participant
     */
    fun getOtherParticipant(): ParticipantData? {
        if (mParticipantCountExcludingSelf == 1) {
            for (i in 0 until mConversationParticipantsMap.size()) {
                val participant = mConversationParticipantsMap.valueAt(i)
                if (!participant.isSelf()) {
                    return participant
                }
            }
            Assert.fail("Could not find other participant")
        }
        return null
    }

    fun getNumberOfParticipantsExcludingSelf(): Int {
        return mParticipantCountExcludingSelf
    }

    fun isLoaded(): Boolean {
        return !mConversationParticipantsMap.isEmpty()
    }

    override fun iterator(): Iterator<ParticipantData> {
        return object : Iterator<ParticipantData> {
            private var mCurrentIndex = -1

            override fun hasNext(): Boolean {
                return mCurrentIndex < mConversationParticipantsMap.size() - 1
            }

            override fun next(): ParticipantData {
                mCurrentIndex++
                if (mCurrentIndex >= mConversationParticipantsMap.size()) {
                    throw NoSuchElementException()
                }
                return mConversationParticipantsMap.valueAt(mCurrentIndex)
            }

            // kotlin.collections.Iterator 无 remove 成员;保留方法体以维持 Java 侧
            // java.util.Iterator 静态形状(运行时行为不变)。
            fun remove() {
                throw UnsupportedOperationException()
            }
        }
    }
}
