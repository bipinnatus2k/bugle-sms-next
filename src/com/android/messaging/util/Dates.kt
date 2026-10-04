/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024-2025 The LineageOS Project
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

import android.content.Context
import android.text.format.DateUtils
import com.android.messaging.Factory
import com.android.messaging.R
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale

/**
 * Collection of date utilities.
 *
 * S7b L3.4: Java -> Kotlin 忠实搬移(b/5657035 的 NPE 规避 try/catch、US locale
 * 特例的显式 format24/format12 串、plurals 数量链与时间分档顺序逐行保留)。
 */
object Dates {
    const val SECOND_IN_MILLIS = 1000L
    const val MINUTE_IN_MILLIS = SECOND_IN_MILLIS * 60
    const val HOUR_IN_MILLIS = MINUTE_IN_MILLIS * 60
    const val DAY_IN_MILLIS = HOUR_IN_MILLIS * 24
    const val WEEK_IN_MILLIS = DAY_IN_MILLIS * 7

    // Flags to specify whether or not to use 12 or 24 hour mode.
    // Callers of methods in this class should never have to specify these; this is really
    // intended only for unit tests.
    const val FORCE_12_HOUR = DateUtils.FORMAT_12HOUR
    const val FORCE_24_HOUR = DateUtils.FORMAT_24HOUR

    private fun getContext(): Context {
        return Factory.get().applicationContext
    }

    /**
     * Get the relative time as a string
     *
     * @param time The time
     *
     * @return The relative time
     */
    @JvmStatic
    fun getRelativeTimeSpanString(time: Long): CharSequence {
        val now = System.currentTimeMillis()
        if (now - time < DateUtils.MINUTE_IN_MILLIS) {
            // Also fixes bug where posts appear in the future
            return getContext().resources.getText(R.string.posted_just_now)
        }

        // Workaround for b/5657035. The platform method {@link DateUtils#getRelativeTimeSpan()}
        // passes a null context to other platform methods. However, on some devices, this
        // context is dereferenced when it shouldn't be and an NPE is thrown. We catch that
        // here and use a slightly less precise time.
        return try {
            DateUtils.getRelativeTimeSpanString(
                time, now, DateUtils.MINUTE_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_RELATIVE
            ).toString()
        } catch (npe: NullPointerException) {
            getShortRelativeTimeSpanString(time)
        }
    }

    @JvmStatic
    fun getConversationTimeString(time: Long): CharSequence {
        return getTimeString(time, true /*abbreviated*/, false /*minPeriodToday*/)
    }

    @JvmStatic
    fun getMessageTimeString(time: Long): CharSequence {
        return getTimeString(time, false /*abbreviated*/, false /*minPeriodToday*/)
    }

    @JvmStatic
    fun getWidgetTimeString(time: Long, abbreviated: Boolean): CharSequence {
        return getTimeString(time, abbreviated, true /*minPeriodToday*/)
    }

    @JvmStatic
    fun getFastScrollPreviewTimeString(time: Long): CharSequence {
        return getTimeString(time, true /* abbreviated */, true /* minPeriodToday */)
    }

    @JvmStatic
    fun getMessageDetailsTimeString(time: Long): CharSequence {
        val context = getContext()
        val flags: Int
        if (android.text.format.DateFormat.is24HourFormat(context)) {
            flags = FORCE_24_HOUR
        } else {
            flags = FORCE_12_HOUR
        }
        return getOlderThanAYearTimestamp(
            time,
            context.resources.configuration.locales[0],
            false /*abbreviated*/, flags
        )
    }

    private fun getTimeString(
        time: Long, abbreviated: Boolean,
        minPeriodToday: Boolean
    ): CharSequence {
        val context = getContext()
        val flags: Int
        if (android.text.format.DateFormat.is24HourFormat(context)) {
            flags = FORCE_24_HOUR
        } else {
            flags = FORCE_12_HOUR
        }
        return getTimestamp(
            time, System.currentTimeMillis(), abbreviated,
            context.resources.configuration.locales[0], flags,
            minPeriodToday
        )
    }

    @JvmStatic
    fun getTimestamp(
        time: Long, now: Long,
        abbreviated: Boolean, locale: Locale, flags: Int,
        minPeriodToday: Boolean
    ): CharSequence {
        val timeDiff = now - time

        if (!minPeriodToday && timeDiff < DateUtils.MINUTE_IN_MILLIS) {
            return getLessThanAMinuteOldTimeString(abbreviated)
        } else if (!minPeriodToday && timeDiff < DateUtils.HOUR_IN_MILLIS) {
            return getLessThanAnHourOldTimeString(timeDiff, flags)
        } else if (getNumberOfDaysPassed(time, now) == 0L) {
            return getTodayTimeStamp(time, flags)
        } else if (timeDiff < DateUtils.WEEK_IN_MILLIS) {
            return getThisWeekTimestamp(time, locale, abbreviated, flags)
        } else if (timeDiff < DateUtils.YEAR_IN_MILLIS) {
            return getThisYearTimestamp(time, locale, abbreviated, flags)
        } else {
            return getOlderThanAYearTimestamp(time, locale, abbreviated, flags)
        }
    }

    private fun getLessThanAMinuteOldTimeString(
        abbreviated: Boolean
    ): CharSequence {
        return getContext().resources.getText(
            if (abbreviated) R.string.posted_just_now else R.string.posted_now
        )
    }

    private fun getLessThanAnHourOldTimeString(
        timeDiff: Long,
        flags: Int
    ): CharSequence {
        val count = timeDiff / MINUTE_IN_MILLIS
        val format = getContext().resources.getQuantityString(
            R.plurals.num_minutes_ago, count.toInt()
        )
        return String.format(format, count)
    }

    private fun getTodayTimeStamp(time: Long, flags: Int): CharSequence {
        return DateUtils.formatDateTime(
            getContext(), time,
            DateUtils.FORMAT_SHOW_TIME or flags
        )
    }

    private fun getExplicitFormattedTime(
        time: Long, flags: Int,
        format24: String, format12: String
    ): CharSequence {
        val formatter: SimpleDateFormat
        if (flags and FORCE_24_HOUR == FORCE_24_HOUR) {
            formatter = SimpleDateFormat(format24, Locale.getDefault())
        } else {
            formatter = SimpleDateFormat(format12, Locale.getDefault())
        }
        return formatter.format(Date(time))
    }

    private fun getThisWeekTimestamp(
        time: Long,
        locale: Locale, abbreviated: Boolean, flags: Int
    ): CharSequence {
        val context = getContext()
        if (abbreviated) {
            return DateUtils.formatDateTime(
                context, time,
                DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY or flags
            )
        } else {
            if (locale == Locale.US) {
                return getExplicitFormattedTime(time, flags, "EEE HH:mm", "EEE h:mmaa")
            } else {
                return DateUtils.formatDateTime(
                    context, time,
                    DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_TIME or
                        DateUtils.FORMAT_ABBREV_WEEKDAY or
                        flags
                )
            }
        }
    }

    private fun getThisYearTimestamp(
        time: Long, locale: Locale,
        abbreviated: Boolean, flags: Int
    ): CharSequence {
        val context = getContext()
        if (abbreviated) {
            return DateUtils.formatDateTime(
                context, time,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or
                    DateUtils.FORMAT_NO_YEAR or flags
            )
        } else {
            if (locale == Locale.US) {
                return getExplicitFormattedTime(time, flags, "MMM d, HH:mm", "MMM d, h:mmaa")
            } else {
                return DateUtils.formatDateTime(
                    context, time,
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or
                        DateUtils.FORMAT_ABBREV_MONTH or
                        DateUtils.FORMAT_NO_YEAR or
                        flags
                )
            }
        }
    }

    private fun getOlderThanAYearTimestamp(
        time: Long,
        locale: Locale, abbreviated: Boolean, flags: Int
    ): CharSequence {
        val context = getContext()
        if (abbreviated) {
            if (locale == Locale.US) {
                return getExplicitFormattedTime(time, flags, "M/d/yy", "M/d/yy")
            } else {
                return DateUtils.formatDateTime(
                    context, time,
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or
                        DateUtils.FORMAT_NUMERIC_DATE
                )
            }
        } else {
            if (locale == Locale.US) {
                return getExplicitFormattedTime(time, flags, "M/d/yy, HH:mm", "M/d/yy, h:mmaa")
            } else {
                return DateUtils.formatDateTime(
                    context, time,
                    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or
                        DateUtils.FORMAT_NUMERIC_DATE or DateUtils.FORMAT_SHOW_YEAR or
                        flags
                )
            }
        }
    }

    @JvmStatic
    fun getShortRelativeTimeSpanString(time: Long): CharSequence {
        val now = System.currentTimeMillis()
        val duration = Math.abs(now - time)

        val resId: Int
        val count: Long

        val context = getContext()

        if (duration < HOUR_IN_MILLIS) {
            count = duration / MINUTE_IN_MILLIS
            resId = R.plurals.num_minutes_ago
        } else if (duration < DAY_IN_MILLIS) {
            count = duration / HOUR_IN_MILLIS
            resId = R.plurals.num_hours_ago
        } else if (duration < WEEK_IN_MILLIS) {
            count = getNumberOfDaysPassed(time, now)
            resId = R.plurals.num_days_ago
        } else {
            // Although we won't be showing a time, there is a bug on some devices that use
            // the passed in context. On these devices, passing in a {@code null} context
            // here will generate an NPE. See b/5657035.
            return DateUtils.formatDateRange(
                context, time, time,
                DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_ABBREV_RELATIVE
            )
        }

        val format = context.resources.getQuantityString(resId, count.toInt())
        return String.format(format, count)
    }

    private fun getNumberOfDaysPassed(date1: Long, date2: Long): Long {
        val dateTime1 = LocalDateTime.ofInstant(
            Instant.ofEpochMilli(date1),
            ZoneId.systemDefault()
        )
        val dateTime2 = LocalDateTime.ofInstant(
            Instant.ofEpochMilli(date2),
            ZoneId.systemDefault()
        )
        return Math.abs(ChronoUnit.DAYS.between(dateTime2, dateTime1))
    }
}
