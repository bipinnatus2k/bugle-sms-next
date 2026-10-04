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
import android.content.res.Resources
import android.text.TextUtils
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import com.android.messaging.Factory
import com.android.messaging.R

/**
 * S7b L3.4: Java -> Kotlin 忠实搬移(数字朗读 switch 十一分支逐字保留;RTL 判定原样)。
 */
object AccessibilityUtil {
    @JvmStatic
    fun isTouchExplorationEnabled(context: Context): Boolean {
        val accessibilityManager =
            context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        return accessibilityManager.isTouchExplorationEnabled
    }

    @JvmStatic
    fun announceForAccessibilityCompat(
        view: View, accessibilityManager: AccessibilityManager?,
        textResourceId: Int
    ) {
        val text = Factory.get().applicationContext.resources.getString(
            textResourceId
        )
        announceForAccessibilityCompat(view, accessibilityManager, text)
    }

    @JvmStatic
    fun announceForAccessibilityCompat(
        view: View, accessibilityManagerParam: AccessibilityManager?,
        text: CharSequence
    ) {
        val context = view.context.applicationContext
        var accessibilityManager = accessibilityManagerParam
        if (accessibilityManager == null) {
            accessibilityManager =
                context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        }

        if (!accessibilityManager.isEnabled) {
            return
        }

        // Jelly Bean added support for speaking text verbatim
        val eventType = AccessibilityEvent.TYPE_ANNOUNCEMENT

        // Construct an accessibility event with the minimum recommended
        // attributes. An event without a class name or package may be dropped.
        val event = AccessibilityEvent.obtain(eventType)
        event.text.add(text)
        event.isEnabled = view.isEnabled
        event.className = view.javaClass.name
        event.packageName = context.packageName
        event.setSource(view)

        // Sends the event directly through the accessibility manager. If we only supported SDK 14+
        // we could have done:
        // getParent().requestSendAccessibilityEvent(this, event);
        accessibilityManager.sendAccessibilityEvent(event)
    }

    /**
     * Check to see if the current layout is Right-to-Left. This check is only supported for
     * API 17+.
     * For earlier versions, this method will just return false.
     * @return boolean Boolean indicating whether the currently locale is RTL.
     */
    @JvmStatic
    fun isLayoutRtl(view: View): Boolean {
        return View.LAYOUT_DIRECTION_RTL == view.layoutDirection
    }

    @JvmStatic
    fun getVocalizedPhoneNumber(res: Resources, phoneNumber: String): String {
        if (TextUtils.isEmpty(phoneNumber)) {
            return ""
        }
        val vocalizedPhoneNumber = StringBuilder()
        for (c in phoneNumber.toCharArray()) {
            getVocalizedNumber(res, c, vocalizedPhoneNumber)
        }
        return vocalizedPhoneNumber.toString()
    }

    @JvmStatic
    fun getVocalizedNumber(res: Resources, c: Char, builder: StringBuilder) {
        when (c) {
            '0' -> {
                builder.append(res.getString(R.string.content_description_for_number_zero))
                builder.append(" ")
                return
            }
            '1' -> {
                builder.append(res.getString(R.string.content_description_for_number_one))
                builder.append(" ")
                return
            }
            '2' -> {
                builder.append(res.getString(R.string.content_description_for_number_two))
                builder.append(" ")
                return
            }
            '3' -> {
                builder.append(res.getString(R.string.content_description_for_number_three))
                builder.append(" ")
                return
            }
            '4' -> {
                builder.append(res.getString(R.string.content_description_for_number_four))
                builder.append(" ")
                return
            }
            '5' -> {
                builder.append(res.getString(R.string.content_description_for_number_five))
                builder.append(" ")
                return
            }
            '6' -> {
                builder.append(res.getString(R.string.content_description_for_number_six))
                builder.append(" ")
                return
            }
            '7' -> {
                builder.append(res.getString(R.string.content_description_for_number_seven))
                builder.append(" ")
                return
            }
            '8' -> {
                builder.append(res.getString(R.string.content_description_for_number_eight))
                builder.append(" ")
                return
            }
            '9' -> {
                builder.append(res.getString(R.string.content_description_for_number_nine))
                builder.append(" ")
                return
            }
            else -> {
                builder.append(c)
                return
            }
        }
    }
}
