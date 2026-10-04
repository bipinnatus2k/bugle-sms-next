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
import android.text.TextUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup.MarginLayoutParams
import android.widget.FrameLayout
import android.widget.TextView
import com.android.messaging.Factory
import com.android.messaging.R
import com.android.messaging.util.Assert
import java.util.Objects

class SnackBar private constructor(builder: Builder) {
    // fun interface:Java 消费期可用 SAM 构造(SnackBarManager 的轻量监听器)。
    fun interface SnackBarListener {
        fun onActionClick()
    }

    /** Defines an action to be performed when the user clicks on the action button on the snack bar */
    class Action private constructor(
        private val mActionRunnable: Runnable?,
        private val mActionLabel: String?,
    ) {
        val actionRunnable: Runnable?
            get() = mActionRunnable
        val actionLabel: String?
            get() = mActionLabel

        companion object {
            const val SNACK_BAR_UNDO = 0
            const val SNACK_BAR_RETRY = 1

            @JvmStatic
            fun createUndoAction(undoRunnable: Runnable?): Action {
                return createCustomAction(
                    undoRunnable, Factory.get().getApplicationContext()
                        .getString(R.string.snack_bar_undo)
                )
            }

            @JvmStatic
            fun createRetryAction(retryRunnable: Runnable?): Action {
                return createCustomAction(
                    retryRunnable, Factory.get().getApplicationContext()
                        .getString(R.string.snack_bar_retry)
                )
            }

            @JvmStatic
            fun createCustomAction(runnable: Runnable?, actionLabel: String?): Action {
                return Action(runnable, actionLabel)
            }
        }
    }

    /**
     * Defines the placement of the snack bar (e.g. anchored view, anchor gravity).
     */
    class Placement private constructor(private val mAnchorView: View,
                                       private val mAnchorAbove: Boolean) {
        val anchorView: View
            get() = mAnchorView
        val anchorAbove: Boolean
            get() = mAnchorAbove

        companion object {
            /** Anchor the snack bar above the given [anchorView]. */
            @JvmStatic
            fun above(anchorView: View): Placement {
                return Placement(anchorView, true)
            }

            /** Anchor the snack bar below the given [anchorView]. */
            @JvmStatic
            fun below(anchorView: View): Placement {
                return Placement(anchorView, false)
            }
        }

        init {
            Assert.notNull(mAnchorView)
        }
    }

    class Builder(
        snackBarManager: SnackBarManager,
        parentView: View,
    ) {
        internal val mContext: Context = parentView.context
        internal val mSnackBarManager: SnackBarManager = snackBarManager
        internal val mParentView: View = parentView
        internal var mSnackBarMessage: String? = null
        internal var mDuration = LONG_DURATION_IN_MS
        internal var mInteractions: List<SnackBarInteraction?> = NO_INTERACTIONS
        internal var mAction: Action? = null
        internal var mPlacement: Placement? = null

        init {
            Assert.notNull(snackBarManager)
            Assert.notNull(parentView)
        }

        fun setText(snackBarMessage: String?): Builder {
            Assert.isTrue(!TextUtils.isEmpty(snackBarMessage))
            mSnackBarMessage = snackBarMessage
            return this
        }

        fun setAction(action: Action?): Builder {
            mAction = action
            return this
        }

        /** Sets the duration to show this toast for in milliseconds. */
        fun setDuration(duration: Int): Builder {
            Assert.isTrue(0 < duration && duration < MAX_DURATION_IN_MS)
            mDuration = duration
            return this
        }

        /**
         * Sets the components that this toast's animation will interact with. These components may
         * be animated to make room for the toast.
         */
        fun withInteractions(interactions: List<SnackBarInteraction?>): Builder {
            mInteractions = interactions
            return this
        }

        /** Place the snack bar with the given placement requirement. */
        fun withPlacement(placement: Placement?): Builder {
            Assert.isNull(mPlacement)
            mPlacement = placement
            return this
        }

        fun build(): SnackBar {
            return SnackBar(this)
        }

        fun show() {
            mSnackBarManager.show(build())
        }

        companion object {
            private val NO_INTERACTIONS: List<SnackBarInteraction?> = ArrayList()
        }
    }

    private val mRootView: View
    private val mContext: Context
    private val mSnackBarView: View
    private val mText: String?
    private val mDuration: Int
    private val mInteractions: List<SnackBarInteraction?>
    private val mAction: Action?
    private val mPlacement: Placement?
    private val mActionTextView: TextView
    private val mMessageView: TextView
    private val mMessageWrapper: FrameLayout
    private val mParentView: View
    private var mListener: SnackBarListener? = null

    init {
        mContext = builder.mContext
        mRootView = LayoutInflater.from(mContext).inflate(
            R.layout.snack_bar, null /* WindowManager will show this in show() below */
        )
        mSnackBarView = mRootView.findViewById(R.id.snack_bar)
        mText = builder.mSnackBarMessage
        mDuration = builder.mDuration
        mAction = builder.mAction
        mPlacement = builder.mPlacement
        mParentView = builder.mParentView
        mInteractions = Objects.requireNonNullElseGet(builder.mInteractions) { ArrayList() }
        mActionTextView = mRootView.findViewById(R.id.snack_bar_action)
        mMessageView = mRootView.findViewById(R.id.snack_bar_message)
        mMessageWrapper = mRootView.findViewById(R.id.snack_bar_message_wrapper)
        setUpButton()
        setUpTextLines()
    }

    val context: Context
        get() = mContext
    val rootView: View
        get() = mRootView
    val parentView: View
        get() = mParentView
    val snackBarView: View
        get() = mSnackBarView
    val messageText: String?
        get() = mText
    val actionLabel: String?
        get() = mAction?.actionLabel
    val duration: Int
        get() = mDuration
    val placement: Placement?
        get() = mPlacement
    val interactions: List<SnackBarInteraction?>
        get() = mInteractions

    fun setEnabled(enabled: Boolean) {
        mActionTextView.isClickable = enabled
    }

    fun setListener(snackBarListener: SnackBarListener?) {
        mListener = snackBarListener
    }

    private fun setUpButton() {
        if (mAction == null || mAction.actionRunnable == null) {
            mActionTextView.visibility = View.GONE
            // In the XML layout we add left/right padding to the button to add space between
            // the message text and the button and on the right side we add padding to put space
            // between the button and the edge of the snack bar. This is so the button can use the
            // padding area as part of it's click target. Since we have no button, we need to put
            // some margin on the right side. While the left margin is already set on the wrapper,
            // we're setting it again to not have to make a special case for RTL.
            val lp = mMessageWrapper.layoutParams as MarginLayoutParams
            val leftRightMargin = mContext.resources.getDimensionPixelSize(
                R.dimen.snack_bar_left_right_margin
            )
            lp.leftMargin = leftRightMargin
            lp.rightMargin = leftRightMargin
            mMessageWrapper.layoutParams = lp
        } else {
            mActionTextView.visibility = View.VISIBLE
            mActionTextView.text = mAction.actionLabel
            mActionTextView.setOnClickListener { v: View? ->
                mAction.actionRunnable!!.run()
                mListener?.onActionClick()
            }
        }
    }

    private fun setUpTextLines() {
        if (mText == null) {
            mMessageView.visibility = View.GONE
        } else {
            mMessageView.visibility = View.VISIBLE
            mMessageView.text = mText
        }
    }

    companion object {
        const val LONG_DURATION_IN_MS = 5000
        const val SHORT_DURATION_IN_MS = 1000
        const val MAX_DURATION_IN_MS = 10000
    }
}
