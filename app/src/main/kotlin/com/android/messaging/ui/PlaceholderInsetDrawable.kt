/*
 * Copyright (C) 2015 The Android Open Source Project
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

import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable

/**
 * A "placeholder" drawable that has the same sizing properties as the real UI element it
 * replaces.
 *
 * This is an InsetDrawable that takes a placeholder drawable (an animation list, or simply
 * a color drawable) and place it in the center of the inset drawable that's sized to the
 * requested source width and height of the image that it replaces. Unlike the base
 * InsetDrawable, this implementation returns the true width and height of the real image
 * that it's placeholding, instead of the intrinsic size of the contained drawable, so that
 * when used in an ImageView, it may be positioned/scaled/cropped the same way the real
 * image is.
 */
class PlaceholderInsetDrawable private constructor(
    drawable: Drawable?, insetLeft: Int, insetTop: Int, insetRight: Int, insetBottom: Int,
    private val mSourceWidth: Int, private val mSourceHeight: Int,
) : InsetDrawable(drawable, insetLeft, insetTop, insetRight, insetBottom) {
    override fun getIntrinsicWidth(): Int {
        return mSourceWidth
    }

    override fun getIntrinsicHeight(): Int {
        return mSourceHeight
    }

    companion object {
        /**
         * Given a source drawable, wraps it around in this placeholder drawable by placing the
         * drawable at the center of the container if possible (or fill the container if the
         * drawable doesn't have intrinsic size such as color drawable).
         */
        @JvmStatic
        fun fromDrawable(drawable: Drawable, sourceWidth: Int, sourceHeight: Int): PlaceholderInsetDrawable {
            val drawableWidth = drawable.intrinsicWidth
            val drawableHeight = drawable.intrinsicHeight
            val insetHorizontal = if (drawableWidth < 0 || drawableWidth > sourceWidth) 0
            else (sourceWidth - drawableWidth) / 2
            val insetVertical = if (drawableHeight < 0 || drawableHeight > sourceHeight) 0
            else (sourceHeight - drawableHeight) / 2
            return PlaceholderInsetDrawable(
                drawable, insetHorizontal, insetVertical,
                insetHorizontal, insetVertical, sourceWidth, sourceHeight
            )
        }
    }
}
