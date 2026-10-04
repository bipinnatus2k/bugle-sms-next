/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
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

import android.app.Activity
import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.Animation
import android.view.animation.ScaleAnimation
import android.widget.Toast
import com.android.messaging.Factory
import com.android.messaging.R
import com.android.messaging.ui.SnackBar
import com.android.messaging.ui.SnackBar.Placement
import com.android.messaging.ui.SnackBarInteraction
import com.android.messaging.ui.SnackBarManager
import com.android.messaging.ui.UIIntents

/**
 * S7b L3.4: Java -> Kotlin 忠实搬移(reveal/hide 缩放动画的 onFinish 延后 post 语义、
 * 立即提交 visibility 的注释行为、权限检查重定向流逐行保留)。
 */
object UiUtils {
    /** Generic duration for revealing/hiding a view */
    val REVEAL_ANIMATION_DURATION: Int =
        getApplicationContext().resources.getInteger(
            R.integer.reveal_view_animation_duration
        )

    val DEFAULT_INTERPOLATOR: android.view.animation.Interpolator =
        CubicBezierInterpolator(0.4f, 0.0f, 0.2f, 1.0f)

    /** Show a simple toast at the bottom */
    @JvmStatic
    fun showToastAtBottom(messageId: Int) {
        showToastAtBottom(getApplicationContext().getString(messageId))
    }

    /** Show a simple toast at the bottom */
    @JvmStatic
    fun showToastAtBottom(message: String) {
        val toast = Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG)
        toast.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, 0)
        toast.show()
    }

    /** Show a simple toast at the default position */
    @JvmStatic
    fun showToast(messageId: Int) {
        val toast = Toast.makeText(
            getApplicationContext(),
            getApplicationContext().getString(messageId), Toast.LENGTH_LONG
        )
        toast.setGravity(Gravity.CENTER_HORIZONTAL, 0, 0)
        toast.show()
    }

    @JvmStatic
    fun showSnackBarWithCustomAction(
        context: Context,
        parentView: View,
        message: String,
        action: SnackBar.Action,
        interactions: List<SnackBarInteraction?>?,
        placement: Placement?
    ) {
        Assert.notNull(context)
        Assert.isTrue(!TextUtils.isEmpty(message))
        Assert.notNull(action)
        SnackBarManager.get()
            .newBuilder(parentView)
            .setText(message)
            .setAction(action)
            .withInteractions(interactions!!)
            .withPlacement(placement)
            .show()
    }

    private fun getApplicationContext(): Context {
        return Factory.get().applicationContext
    }

    /**
     * Reveals/Hides a view with a scale animation from view center.
     * @param view the view to animate
     * @param desiredVisibility desired visibility (e.g. View.GONE) for the animated view.
     * @param onFinishRunnable an optional runnable called at the end of the animation
     */
    @JvmStatic
    fun revealOrHideViewWithAnimation(
        view: View, desiredVisibility: Int,
        onFinishRunnable: Runnable?
    ) {
        val needAnimation = view.visibility != desiredVisibility
        if (needAnimation) {
            val fromScale = if (desiredVisibility == View.VISIBLE) 0F else 1F
            val toScale = if (desiredVisibility == View.VISIBLE) 1F else 0F
            val showHideAnimation = ScaleAnimation(
                fromScale, toScale, fromScale, toScale,
                ScaleAnimation.RELATIVE_TO_SELF, 0.5f,
                ScaleAnimation.RELATIVE_TO_SELF, 0.5f
            )
            showHideAnimation.duration = REVEAL_ANIMATION_DURATION.toLong()
            showHideAnimation.interpolator = DEFAULT_INTERPOLATOR
            showHideAnimation.setAnimationListener(object : Animation.AnimationListener {
                override fun onAnimationStart(animation: Animation) {
                }

                override fun onAnimationRepeat(animation: Animation) {
                }

                override fun onAnimationEnd(animation: Animation) {
                    if (onFinishRunnable != null) {
                        // Rather than running this immediately, we post it to happen next so that
                        // the animation will be completed so that the view can be detached from
                        // it's window.  Otherwise, we may leak memory.
                        ThreadUtil.getMainThreadHandler().post(onFinishRunnable)
                    }
                }
            })
            view.clearAnimation()
            view.startAnimation(showHideAnimation)
            // We are playing a view Animation; unlike view property animations, we can commit the
            // visibility immediately instead of waiting for animation end.
            view.visibility = desiredVisibility
        } else if (onFinishRunnable != null) {
            // Make sure onFinishRunnable is always executed.
            ThreadUtil.getMainThreadHandler().post(onFinishRunnable)
        }
    }

    @JvmStatic
    fun setStatusBarColor(activity: Activity, color: Int) {
        activity.window.statusBarColor = color
    }

    /**
     * Check if the activity needs to be redirected to permission check
     * @return true if [Activity.finish] was called because redirection was performed
     */
    @JvmStatic
    fun redirectToPermissionCheckIfNeeded(activity: Activity): Boolean {
        if (!OsUtil.hasRequiredPermissions()) {
            UIIntents.get().launchPermissionCheckActivity(activity)
        } else {
            // No redirect performed
            return false
        }

        // Redirect performed
        activity.finish()
        return true
    }
}
