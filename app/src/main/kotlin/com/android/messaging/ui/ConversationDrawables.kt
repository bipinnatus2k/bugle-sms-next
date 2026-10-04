/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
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

import android.content.Context
import android.content.res.TypedArray
import androidx.core.content.res.ResourcesCompat
import com.android.messaging.Factory
import com.android.messaging.R

/**
 * A singleton cache that holds tinted drawable resources for displaying messages, such as
 * message bubbles, audio attachments etc.
 *
 * S7b L3a: Java -> Kotlin。死面删除:getBubbleDrawable/getPlayButtonDrawable/
 * getPauseButtonDrawable/getAudioProgressDrawable/getAudioProgressBackgroundDrawable/
 * getFastScrollThumbDrawable/getFastScrollPreviewDrawable/getConversationThemeColor 整体删除
 * ——唯一消费者(旧 ConversationMessageView/ConversationListItemView 着色链)随 S7b L1 休眠
 * UI 删除,全仓引用扫描仅剩 BugleApplication 两处调用(get() + updateDrawables())。
 * 保留面 = onConfigurationChanged 的书写方向(RTL/LTR)切换重装载语义原样:
 * drawable/color 字段照旧全量重读,主题色与 contact_colors TypedArray 原样。
 */
class ConversationDrawables private constructor(private val mContext: Context) {
    // Cache the color filtered bubble drawables so that we don't need to create a
    // new one for each ConversationMessageView.
    private var mIncomingBubbleNoArrowDrawable: android.graphics.drawable.Drawable? = null
    private var mOutgoingBubbleNoArrowDrawable: android.graphics.drawable.Drawable? = null
    private var mAudioPlayButtonDrawable: android.graphics.drawable.Drawable? = null
    private var mAudioPauseButtonDrawable: android.graphics.drawable.Drawable? = null
    private var mIncomingAudioProgressBackgroundDrawable: android.graphics.drawable.Drawable? = null
    private var mOutgoingAudioProgressBackgroundDrawable: android.graphics.drawable.Drawable? = null
    private var mAudioProgressForegroundDrawable: android.graphics.drawable.Drawable? = null
    private var mFastScrollThumbDrawable: android.graphics.drawable.Drawable? = null
    private var mFastScrollThumbPressedDrawable: android.graphics.drawable.Drawable? = null
    private var mFastScrollPreviewDrawableLeft: android.graphics.drawable.Drawable? = null
    private var mFastScrollPreviewDrawableRight: android.graphics.drawable.Drawable? = null
    private var mOutgoingBubbleColor = 0
    private var mIncomingErrorBubbleColor = 0
    private var mIncomingAudioButtonColor = 0
    private var mSelectedBubbleColor = 0
    private var mThemeColor = 0
    private var mColors: TypedArray? = null

    init {
        // Pre-create all the drawables.
        updateDrawables()
    }

    fun updateDrawables() {
        val resources = mContext.resources
        val theme = mContext.theme

        mIncomingBubbleNoArrowDrawable = ResourcesCompat.getDrawable(
            resources, R.drawable.message_bubble_incoming_no_arrow, theme
        )
        mOutgoingBubbleNoArrowDrawable = ResourcesCompat.getDrawable(
            resources, R.drawable.message_bubble_outgoing_no_arrow, theme
        )
        mAudioPlayButtonDrawable = ResourcesCompat.getDrawable(
            resources, R.drawable.ic_play_light, theme
        )
        mAudioPauseButtonDrawable = ResourcesCompat.getDrawable(
            resources, R.drawable.ic_pause_light, theme
        )
        mIncomingAudioProgressBackgroundDrawable = ResourcesCompat.getDrawable(
            resources, R.drawable.audio_progress_bar_background_incoming, theme
        )
        mOutgoingAudioProgressBackgroundDrawable = ResourcesCompat.getDrawable(
            resources, R.drawable.audio_progress_bar_background_outgoing, theme
        )
        mAudioProgressForegroundDrawable = ResourcesCompat.getDrawable(
            resources, R.drawable.audio_progress_bar_progress, theme
        )
        mFastScrollThumbDrawable = ResourcesCompat.getDrawable(
            resources, R.drawable.fastscroll_thumb, theme
        )
        mFastScrollThumbPressedDrawable = ResourcesCompat.getDrawable(
            resources, R.drawable.fastscroll_thumb_pressed, theme
        )
        mFastScrollPreviewDrawableLeft = ResourcesCompat.getDrawable(
            resources, R.drawable.fastscroll_preview_left, theme
        )
        mFastScrollPreviewDrawableRight = ResourcesCompat.getDrawable(
            resources, R.drawable.fastscroll_preview_right, theme
        )
        mOutgoingBubbleColor = resources.getColor(R.color.message_bubble_color_outgoing, theme)
        mIncomingErrorBubbleColor =
            resources.getColor(R.color.message_error_bubble_color_incoming, theme)
        mIncomingAudioButtonColor =
            resources.getColor(R.color.message_audio_button_color_incoming, theme)
        mSelectedBubbleColor = resources.getColor(R.color.message_bubble_color_selected, theme)
        mThemeColor = resources.getColor(R.color.primary_color, theme)
        mColors = resources.obtainTypedArray(R.array.letter_tile_colors)
    }

    companion object {
        private var sInstance: ConversationDrawables? = null

        @JvmStatic
        fun get(): ConversationDrawables {
            if (sInstance == null) {
                sInstance = ConversationDrawables(Factory.get().applicationContext)
            }
            return sInstance!!
        }
    }
}
