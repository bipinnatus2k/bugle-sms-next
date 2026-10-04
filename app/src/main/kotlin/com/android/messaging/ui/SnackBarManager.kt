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
import android.graphics.Point
import android.graphics.Rect
import android.os.Handler
import android.text.TextUtils
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.View.MeasureSpec
import android.view.View.OnAttachStateChangeListener
import android.view.View.OnTouchListener
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams
import android.view.ViewPropertyAnimator
import android.view.ViewTreeObserver.OnGlobalLayoutListener
import android.view.WindowManager
import android.widget.PopupWindow
import androidx.annotation.NonNull
import com.android.messaging.Factory
import com.android.messaging.R
import com.android.messaging.ui.SnackBar.Placement
import com.android.messaging.ui.SnackBar.SnackBarListener
import com.android.messaging.util.AccessibilityUtil
import com.android.messaging.util.Assert
import com.android.messaging.util.LogUtil
import com.android.messaging.util.TextUtil
import com.android.messaging.util.UiUtils
import com.google.common.base.Joiner

class SnackBarManager private constructor() {
    private val mDismissRunnable = Runnable { dismiss() }

    private val mDismissOnTouchListener = OnTouchListener { view, event ->
        // Dismiss the [SnackBar] but don't consume the event.
        dismiss()
        false
    }

    private val mDismissOnUserTapListener = SnackBarListener { dismiss() }

    private val mAttachStateChangeListener: OnAttachStateChangeListener =
        object : OnAttachStateChangeListener {
            override fun onViewDetachedFromWindow(v: View) {
                // Dismiss the PopupWindow and clear SnackBarManager state.
                mHideHandler.removeCallbacks(mDismissRunnable)
                mPopupWindow!!.dismiss()

                mCurrentSnackBar = null
                mNextSnackBar = null
                mIsCurrentlyDismissing = false
            }

            override fun onViewAttachedToWindow(v: View) {}
        }

    private val mTranslationDurationMs: Int =
        Factory.get().getApplicationContext().resources.getInteger(
            R.integer.snackbar_translation_duration_ms
        )
    private val mHideHandler: Handler = Handler()

    private var mCurrentSnackBar: SnackBar? = null
    private var mLatestSnackBar: SnackBar? = null
    private var mNextSnackBar: SnackBar? = null
    private var mIsCurrentlyDismissing = false
    private var mPopupWindow: PopupWindow? = null

    val latestSnackBar: SnackBar?
        get() = mLatestSnackBar

    fun newBuilder(parentView: View): SnackBar.Builder {
        return SnackBar.Builder(this, parentView)
    }

    /**
     * The given snackBar is not guaranteed to be shown. If the previous snackBar is animating away,
     * and another snackBar is requested to show after this one, this snackBar will be skipped.
     */
    fun show(snackBar: SnackBar) {
        Assert.notNull(snackBar)

        if (mCurrentSnackBar != null) {
            LogUtil.d(LogUtil.BUGLE_TAG, "Showing snack bar, but currentSnackBar was not null.")

            // Dismiss the current snack bar. That will cause the next snack bar to be shown on
            // completion.
            mNextSnackBar = snackBar
            mLatestSnackBar = snackBar
            dismiss()
            return
        }

        mCurrentSnackBar = snackBar
        mLatestSnackBar = snackBar

        // We want to know when either button was tapped so we can dismiss.
        snackBar.setListener(mDismissOnUserTapListener)

        // Cancel previous dismisses & set dismiss for the delay time.
        mHideHandler.removeCallbacks(mDismissRunnable)
        mHideHandler.postDelayed(mDismissRunnable, snackBar.duration.toLong())

        snackBar.setEnabled(false)

        // For some reason, the addView function does not respect layoutParams.
        // We need to explicitly set it first here.
        val rootView = snackBar.rootView

        if (LogUtil.isLoggable(LogUtil.BUGLE_TAG, LogUtil.DEBUG)) {
            LogUtil.d(LogUtil.BUGLE_TAG, "Showing snack bar: $snackBar")
        }
        // Measure the snack bar root view so we know how much to translate by.
        measureSnackBar(snackBar)
        mPopupWindow = PopupWindow(snackBar.context)
        mPopupWindow!!.width = LayoutParams.MATCH_PARENT
        mPopupWindow!!.height = LayoutParams.WRAP_CONTENT
        mPopupWindow!!.setBackgroundDrawable(null)
        mPopupWindow!!.contentView = rootView
        val placement: Placement? = snackBar.placement
        if (placement == null) {
            mPopupWindow!!.showAtLocation(
                snackBar.parentView, Gravity.BOTTOM or Gravity.START,
                0, getScreenBottomOffset(snackBar)
            )
        } else {
            val anchorView: View = placement.anchorView

            // You'd expect PopupWindow.showAsDropDown to ensure the popup moves with the anchor
            // view, which it does for scrolling, but not layout changes, so we have to manually
            // update while the snackbar is showing
            val listener = OnGlobalLayoutListener {
                mPopupWindow!!.update(
                    anchorView, 0, getRelativeOffset(snackBar),
                    anchorView.width, LayoutParams.WRAP_CONTENT
                )
            }
            anchorView.viewTreeObserver.addOnGlobalLayoutListener(listener)
            mPopupWindow!!.setOnDismissListener {
                anchorView.viewTreeObserver.removeOnGlobalLayoutListener(listener)
            }
            mPopupWindow!!.showAsDropDown(anchorView, 0, getRelativeOffset(snackBar))
        }

        snackBar.parentView.addOnAttachStateChangeListener(mAttachStateChangeListener)

        // Animate the toast bar into view.
        placeSnackBarOffScreen(snackBar)
        animateSnackBarOnScreen(snackBar).withEndAction {
            mCurrentSnackBar!!.setEnabled(true)
            makeCurrentSnackBarDismissibleOnTouch()
            // Fire an accessibility event as needed
            var snackBarText = snackBar.messageText
            if (!TextUtils.isEmpty(snackBarText) &&
                TextUtils.getTrimmedLength(snackBarText) > 0
            ) {
                snackBarText = snackBarText!!.trim { it <= ' ' }
                val snackBarActionText = snackBar.actionLabel
                if (!TextUtil.isAllWhitespace(snackBarActionText)) {
                    snackBarText = Joiner.on(", ").join(snackBarText, snackBarActionText)
                }
                AccessibilityUtil.announceForAccessibilityCompat(
                    snackBar.snackBarView,
                    null /*accessibilityManager*/, snackBarText
                )
            }
        }

        // Animate any interaction views out of the way.
        animateInteractionsOnShow(snackBar)
    }

    /**
     * Dismisses the current toast that is showing. If there is a toast waiting to be shown, that
     * toast will be shown when the current one has been dismissed.
     */
    fun dismiss() {
        mHideHandler.removeCallbacks(mDismissRunnable)

        if (mCurrentSnackBar == null || mIsCurrentlyDismissing) {
            return
        }

        val snackBar: SnackBar = mCurrentSnackBar!!

        LogUtil.d(LogUtil.BUGLE_TAG, "Dismissing snack bar.")
        mIsCurrentlyDismissing = true

        snackBar.setEnabled(false)

        // Animate the toast bar down.
        val rootView = snackBar.rootView
        animateSnackBarOffScreen(snackBar).withEndAction {
            rootView.visibility = View.GONE
            try {
                mPopupWindow!!.dismiss()
            } catch (e: IllegalArgumentException) {
                // PopupWindow.dismiss() will fire an IllegalArgumentException if the activity
                // has already ended while we were animating
            }
            snackBar.parentView
                .removeOnAttachStateChangeListener(mAttachStateChangeListener)

            mCurrentSnackBar = null
            mIsCurrentlyDismissing = false

            // Show the next toast if one is waiting.
            if (mNextSnackBar != null) {
                val localNextSnackBar = mNextSnackBar
                mNextSnackBar = null
                show(localNextSnackBar!!)
            }
        }

        // Animate any interaction views back.
        animateInteractionsOnDismiss(snackBar)
    }

    private fun makeCurrentSnackBarDismissibleOnTouch() {
        // Set touching on the entire view, the [SnackBar] itself, as
        // well as the button's dismiss the toast.
        mCurrentSnackBar!!.rootView.setOnTouchListener(mDismissOnTouchListener)
        mCurrentSnackBar!!.snackBarView.setOnTouchListener(mDismissOnTouchListener)
    }

    private fun measureSnackBar(snackBar: SnackBar) {
        val rootView = snackBar.rootView
        val displaySize = Point()
        getWindowManager(snackBar.context).defaultDisplay.getSize(displaySize)
        val widthSpec = ViewGroup.getChildMeasureSpec(
            MeasureSpec.makeMeasureSpec(displaySize.x, MeasureSpec.EXACTLY),
            0, LayoutParams.MATCH_PARENT
        )
        val heightSpec = ViewGroup.getChildMeasureSpec(
            MeasureSpec.makeMeasureSpec(displaySize.y, MeasureSpec.EXACTLY),
            0, LayoutParams.WRAP_CONTENT
        )
        rootView.measure(widthSpec, heightSpec)
    }

    private fun placeSnackBarOffScreen(snackBar: SnackBar) {
        val rootView = snackBar.rootView
        val snackBarView = snackBar.snackBarView
        snackBarView.translationY = rootView.measuredHeight.toFloat()
    }

    private fun animateSnackBarOnScreen(snackBar: SnackBar): ViewPropertyAnimator {
        val snackBarView = snackBar.snackBarView
        return normalizeAnimator(snackBarView.animate()).translationX(0f).translationY(0f)
    }

    private fun animateSnackBarOffScreen(snackBar: SnackBar): ViewPropertyAnimator {
        val rootView = snackBar.rootView
        val snackBarView = snackBar.snackBarView
        return normalizeAnimator(snackBarView.animate()).translationY(rootView.height.toFloat())
    }

    private fun animateInteractionsOnShow(snackBar: SnackBar) {
        val interactions = snackBar.interactions
        for (interaction in interactions) {
            if (interaction != null) {
                val animator = interaction.animateOnSnackBarShow(snackBar)
                animator?.let { normalizeAnimator(it) }
            }
        }
    }

    private fun animateInteractionsOnDismiss(snackBar: SnackBar) {
        val interactions = snackBar.interactions
        for (interaction in interactions) {
            if (interaction != null) {
                val animator = interaction.animateOnSnackBarDismiss(snackBar)
                animator?.let { normalizeAnimator(it) }
            }
        }
    }

    private fun normalizeAnimator(animator: ViewPropertyAnimator): ViewPropertyAnimator {
        return animator
            .setInterpolator(UiUtils.DEFAULT_INTERPOLATOR)
            .setDuration(mTranslationDurationMs.toLong())
    }

    private fun getWindowManager(context: Context): WindowManager {
        return context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    /**
     * Get the offset from the bottom of the screen where the snack bar should be placed.
     */
    private fun getScreenBottomOffset(snackBar: SnackBar): Int {
        val windowManager = getWindowManager(snackBar.context)
        val displayMetrics = DisplayMetrics()
        windowManager.defaultDisplay.getRealMetrics(displayMetrics)

        val screenHeight = displayMetrics.heightPixels

        // In L, the navigation bar is included in the space for the popup window, so we have to
        // offset by the size of the navigation bar
        val displayRect = Rect()
        snackBar.parentView.rootView.getWindowVisibleDisplayFrame(displayRect)
        return screenHeight - displayRect.bottom
    }

    private fun getRelativeOffset(snackBar: SnackBar): Int {
        val placement = snackBar.placement
        Assert.notNull(placement)
        val anchorView: View = placement!!.anchorView
        return if (placement.anchorAbove) {
            -snackBar.rootView.measuredHeight - anchorView.height
        } else {
            // Use the default dropdown positioning
            0
        }
    }

    companion object {
        private var sInstance: SnackBarManager? = null

        @JvmStatic
        fun get(): SnackBarManager {
            if (sInstance == null) {
                synchronized(SnackBarManager::class.java) {
                    if (sInstance == null) {
                        sInstance = SnackBarManager()
                    }
                }
            }
            return sInstance!!
        }
    }
}
