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
package com.android.messaging.util

import java.util.HashSet

/**
 * Utility class to make it easy to store multiple conversation id strings in a single string
 * with delimiters.
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(split 的 "\|" 正则分隔/join 三分支 null 语义原样;
 * createSet 对 null 输入返回 null 与 Java 同形)。
 */
class ConversationIdSet : HashSet<String> {
    constructor() : super()

    constructor(asList: Collection<String>) : super(asList)

    fun first(): String? {
        return if (size > 0) {
            iterator().next()
        } else {
            null
        }
    }

    fun getDelimitedString(): String? {
        return OsUtil.joinFromSetWithDelimiter(this, JOIN_DELIMITER)
    }

    companion object {
        private const val JOIN_DELIMITER = "|"
        private const val SPLIT_DELIMITER = "\\|"

        @JvmStatic
        fun createSet(conversationIdSetString: String?): ConversationIdSet? {
            var set: ConversationIdSet? = null
            if (conversationIdSetString != null) {
                // Java String.split 为正则语义;Kotlin split(String...) 为字面量语义,
                // 以 Regex 承载同形(\| 管道转义/尾空串去除均一致)。
                set = ConversationIdSet(conversationIdSetString.split(Regex(SPLIT_DELIMITER)))
            }
            return set
        }

        @JvmStatic
        fun join(conversationIdSet1: String?, conversationIdSet2: String?): String? {
            var joined: String? = null
            if (conversationIdSet1 == null) {
                joined = conversationIdSet2
            } else if (conversationIdSet2 != null) {
                joined = conversationIdSet1 + JOIN_DELIMITER + conversationIdSet2
            }
            return joined
        }
    }
}
