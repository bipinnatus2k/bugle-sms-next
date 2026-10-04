/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2025 The LineageOS Project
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

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.view.Gravity
import com.android.messaging.util.exif.ExifInterface

/**
 * A drawable that draws a bitmap in a flipped or rotated orientation without having to adjust the
 * bitmap
 */
class OrientedBitmapDrawable private constructor(
    orientation: Int, res: Resources?, bitmap: Bitmap?,
) : BitmapDrawable(res, bitmap) {
    private val mOrientationParams: ExifInterface.OrientationParams =
        ExifInterface.getOrientationParams(orientation)
    private val mDstRect: Rect = Rect()
    private var mCenterX = 0
    private var mCenterY = 0
    private var mApplyGravity = true

    override fun getIntrinsicWidth(): Int {
        if (mOrientationParams.invertDimensions) {
            return super.getIntrinsicHeight()
        }
        return super.getIntrinsicWidth()
    }

    override fun getIntrinsicHeight(): Int {
        if (mOrientationParams.invertDimensions) {
            return super.getIntrinsicWidth()
        }
        return super.getIntrinsicHeight()
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        mApplyGravity = true
    }

    override fun draw(canvas: Canvas) {
        if (mApplyGravity) {
            Gravity.apply(
                gravity, intrinsicWidth, intrinsicHeight, bounds,
                mDstRect
            )
            mCenterX = mDstRect.centerX()
            mCenterY = mDstRect.centerY()
            if (mOrientationParams.invertDimensions) {
                val matrix = Matrix()
                matrix.setRotate(mOrientationParams.rotation.toFloat(), mCenterX.toFloat(), mCenterY.toFloat())
                val rotatedRect = RectF(mDstRect)
                matrix.mapRect(rotatedRect)
                mDstRect.set(
                    rotatedRect.left.toInt(), rotatedRect.top.toInt(),
                    rotatedRect.right.toInt(), rotatedRect.bottom.toInt()
                )
            }

            mApplyGravity = false
        }
        canvas.save()
        canvas.scale(mOrientationParams.scaleX.toFloat(), mOrientationParams.scaleY.toFloat(), mCenterX.toFloat(), mCenterY.toFloat())
        canvas.rotate(mOrientationParams.rotation.toFloat(), mCenterX.toFloat(), mCenterY.toFloat())
        canvas.drawBitmap(bitmap, null, mDstRect, paint)
        canvas.restore()
    }

    companion object {
        @JvmStatic
        fun create(orientation: Int, res: Resources?, bitmap: Bitmap?): BitmapDrawable {
            return if (orientation <= ExifInterface.Orientation.TOP_LEFT) {
                // No need to adjust the bitmap, so just use a regular BitmapDrawable
                BitmapDrawable(res, bitmap)
            } else {
                // Create an oriented bitmap drawable
                OrientedBitmapDrawable(orientation, res, bitmap)
            }
        }
    }
}
