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
package dev.bipinnatus.messaging.feature.conversation

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 消息时间格式化(S7a.5 P-B 起;1:1 复刻 legacy `com.android.messaging.util.Dates`,
 * feature 模块不得反向依赖 :app 故就地重写,格式串/分支逐行锚定 Dates.java):
 *
 *  - 详情时刻([messageDetailsTimeString])= 旧 `getMessageDetailsTimeString`
 *    (Dates.java:103-114):非缩略"超一年"档(Dates.java:218-239);
 *  - 气泡时刻(S7a.5 P-C 补)= 旧 `getMessageTimeString`(Dates.java:91-93)的
 *    now/分钟前/今天/本周/今年/超一年 六档链。
 *
 * 12/24 小时制按系统设置(Dates.java:119-124);美语走 SimpleDateFormat 显式格式串
 * (:187-188/206-207/222-223/230-231),其余 locale 走 DateUtils 分支,与旧一致。
 */
internal fun messageDetailsTimeString(context: Context, time: Long): String {
    val flags = if (DateFormat.is24HourFormat(context)) {
        DateUtils.FORMAT_24HOUR
    } else {
        DateUtils.FORMAT_12HOUR
    }
    val locale = context.resources.configuration.locales[0]
    if (locale == Locale.US) {
        val pattern = if ((flags and DateUtils.FORMAT_24HOUR) != 0) "M/d/yy, HH:mm" else "M/d/yy, h:mmaa"
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(time))
    }
    return DateUtils.formatDateTime(
        context,
        time,
        DateUtils.FORMAT_SHOW_DATE or
            DateUtils.FORMAT_SHOW_TIME or
            DateUtils.FORMAT_NUMERIC_DATE or
            DateUtils.FORMAT_SHOW_YEAR or
            flags,
    )
}
