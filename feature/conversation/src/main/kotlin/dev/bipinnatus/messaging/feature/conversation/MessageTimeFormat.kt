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

/** 距今天数(旧 Dates.getNumberOfDaysPassed,Dates.java:271-277:系统时区
 *  LocalDateTime 的 ChronoUnit.DAYS 绝对值)。 */
internal fun numberOfDaysPassed(time: Long, now: Long): Int {
    val zone = java.time.ZoneId.systemDefault()
    val a = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(time), zone)
    val b = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), zone)
    return Math.abs(java.time.temporal.ChronoUnit.DAYS.between(b, a)).toInt()
}

private fun twelveHourFlags(context: Context): Int =
    if (DateFormat.is24HourFormat(context)) DateUtils.FORMAT_24HOUR else DateUtils.FORMAT_12HOUR

private fun explicitFormat(time: Long, format24: String, format12: String, flags: Int): String {
    val pattern = if ((flags and DateUtils.FORMAT_24HOUR) != 0) format24 else format12
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(time))
}

/**
 * 气泡时间行(S7a.5 P-C;旧 `Dates.getMessageTimeString` 非缩略链 1:1,
 * Dates.java:130-148/150-239):<1 分钟"刚刚"、<1 小时"N 分钟"(复数资源)、
 * 今天仅时刻、本周加星期、今年加月日、超一年加年份;美语走显式格式串,其余 locale
 * 走 DateUtils 分支。**入向/出向都取 received_timestamp**(旧
 * getFormattedReceivedTimeStamp 是唯一时间行取数,ConversationMessageData.java:449-451;
 * 出向行的 received_timestamp 即本机发出时刻)。
 */
internal fun messageTimeString(context: Context, time: Long, now: Long): String {
    val res = context.resources
    val flags = twelveHourFlags(context)
    val locale = context.resources.configuration.locales[0]
    val timeDiff = now - time
    return when {
        timeDiff < DateUtils.MINUTE_IN_MILLIS ->
            res.getString(R.string.message_time_now)
        timeDiff < DateUtils.HOUR_IN_MILLIS -> {
            val count = (timeDiff / DateUtils.MINUTE_IN_MILLIS).toInt()
            val format = res.getQuantityString(R.plurals.message_time_minutes_ago, count)
            String.format(format, count)
        }
        numberOfDaysPassed(time, now) == 0 ->
            DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_TIME or flags)
        timeDiff < DateUtils.WEEK_IN_MILLIS ->
            if (locale == Locale.US) {
                explicitFormat(time, "EEE HH:mm", "EEE h:mmaa", flags)
            } else {
                DateUtils.formatDateTime(
                    context,
                    time,
                    DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_TIME or
                        DateUtils.FORMAT_ABBREV_WEEKDAY or flags,
                )
            }
        timeDiff < DateUtils.YEAR_IN_MILLIS ->
            if (locale == Locale.US) {
                explicitFormat(time, "MMM d, HH:mm", "MMM d, h:mmaa", flags)
            } else {
                DateUtils.formatDateTime(
                    context,
                    time,
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or
                        DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR or flags,
                )
            }
        else ->
            if (locale == Locale.US) {
                explicitFormat(time, "M/d/yy, HH:mm", "M/d/yy, h:mmaa", flags)
            } else {
                DateUtils.formatDateTime(
                    context,
                    time,
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or
                        DateUtils.FORMAT_NUMERIC_DATE or DateUtils.FORMAT_SHOW_YEAR or flags,
                )
            }
    }
}

/**
 * 居中日期分隔行文案(S7a.5 P-D;票据规格"今天/昨天/M月d日"——legacy 无日期分隔行,
 * 用户 TODO 驱动的新增,今日/昨日取资源串,更早按地区短日期无年份)。
 */
internal fun dateSeparatorLabel(context: Context, time: Long, now: Long): String {
    return when (numberOfDaysPassed(time, now)) {
        0 -> context.getString(R.string.conversation_date_today)
        1 -> context.getString(R.string.conversation_date_yesterday)
        else -> DateUtils.formatDateTime(
            context,
            time,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR or DateUtils.FORMAT_ABBREV_MONTH,
        )
    }
}
