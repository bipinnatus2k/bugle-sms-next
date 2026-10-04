/*
 * Copyright (C) 2013 The Android Open Source Project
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

package com.android.messaging.util.exif

/**
 * S7b L3.4: Java -> Kotlin 忠实搬移(orientation 八分支的 scale/rotation/invertDimensions
 * 组合逐行保留;default 分支返回全恒等 params 与 Java switch 无 default 同形)。
 */
class ExifInterface {
    /**
     * Constants for ExifInterface.TAG_ORIENTATION. They can be interpreted as
     * follows:
     * <ul>
     * <li>TOP_LEFT is the normal orientation.</li>
     * <li>TOP_RIGHT is a left-right mirror.</li>
     * <li>BOTTOM_LEFT is a 180 degree rotation.</li>
     * <li>BOTTOM_RIGHT is a top-bottom mirror.</li>
     * <li>LEFT_TOP is mirrored about the top-left<->bottom-right axis.</li>
     * <li>RIGHT_TOP is a 90 degree clockwise rotation.</li>
     * <li>LEFT_BOTTOM is mirrored about the top-right<->bottom-left axis.</li>
     * <li>RIGHT_BOTTOM is a 270 degree clockwise rotation.</li>
     * </ul>
     */
    interface Orientation {
        companion object {
            const val TOP_LEFT: Short = 1
            const val TOP_RIGHT: Short = 2
            const val BOTTOM_LEFT: Short = 3
            const val BOTTOM_RIGHT: Short = 4
            const val LEFT_TOP: Short = 5
            const val RIGHT_TOP: Short = 6
            const val LEFT_BOTTOM: Short = 7
            const val RIGHT_BOTTOM: Short = 8
        }
    }

    companion object {
        @JvmStatic
        fun getOrientationParams(orientation: Int): OrientationParams {
            val params = OrientationParams()
            when (orientation) {
                Orientation.TOP_RIGHT.toInt() -> params.scaleX = -1 // Flip horizontal
                Orientation.BOTTOM_RIGHT.toInt() -> params.scaleY = -1 // Flip vertical
                Orientation.BOTTOM_LEFT.toInt() -> params.rotation = 180 // Rotate 180
                Orientation.RIGHT_BOTTOM.toInt() -> { // Rotate 270
                    params.rotation = 270
                    params.invertDimensions = true
                }
                Orientation.RIGHT_TOP.toInt() -> { // Rotate 90
                    params.rotation = 90
                    params.invertDimensions = true
                }
                Orientation.LEFT_TOP.toInt() -> { // Transpose
                    params.rotation = 90
                    params.scaleX = -1
                    params.invertDimensions = true
                }
                Orientation.LEFT_BOTTOM.toInt() -> { // Transverse
                    params.rotation = 270
                    params.scaleX = -1
                    params.invertDimensions = true
                }
            }
            return params
        }
    }

    class OrientationParams {
        @JvmField var rotation = 0
        @JvmField var scaleX = 1
        @JvmField var scaleY = 1
        @JvmField var invertDimensions = false
    }
}
