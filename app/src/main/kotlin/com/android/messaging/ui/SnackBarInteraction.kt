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

import android.view.View
import android.view.ViewPropertyAnimator
import com.google.common.base.Preconditions

/**
 * An interface that defines how a component can be animated with an [SnackBar].
 */
interface SnackBarInteraction {
    /**
     * Returns the animator that will be run in reaction to the given SnackBar being shown.
     *
     * Implementations may return null here if it determines that the given SnackBar does not need
     * to animate this component.
     */
    fun animateOnSnackBarShow(snackBar: SnackBar?): ViewPropertyAnimator?

    /**
     * Returns the animator that will be run in reaction to the given SnackBar being dismissed.
     *
     * Implementations may return null here if it determines that the given SnackBar does not need
     * to animate this component.
     */
    fun animateOnSnackBarDismiss(snackBar: SnackBar?): ViewPropertyAnimator?

    /**
     * A basic implementation of [SnackBarInteraction] that assumes that the
     * [SnackBar] is always shown with Gravity.BOTTOM and that the provided View will
     * always need to be translated up to make room for the SnackBar.
     */
    class BasicSnackBarInteraction(view: View?) : SnackBarInteraction {
        private val mView: View

        init {
            mView = Preconditions.checkNotNull(view)!!
        }

        override fun animateOnSnackBarShow(snackBar: SnackBar?): ViewPropertyAnimator {
            val rootView = snackBar!!.rootView
            return mView.animate().translationY(-rootView.measuredHeight.toFloat())
        }

        override fun animateOnSnackBarDismiss(snackBar: SnackBar?): ViewPropertyAnimator {
            return mView.animate().translationY(0f)
        }
    }
}
