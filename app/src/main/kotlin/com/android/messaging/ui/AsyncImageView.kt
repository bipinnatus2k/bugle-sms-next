/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024-2025 The LineageOS Project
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
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.util.AttributeSet
import android.view.View.MeasureSpec
import androidx.appcompat.widget.AppCompatImageView
import com.android.messaging.R
import com.android.messaging.datamodel.binding.Binding
import com.android.messaging.datamodel.binding.BindingBase
import com.android.messaging.datamodel.media.BindableMediaRequest
import com.android.messaging.datamodel.media.GifImageResource
import com.android.messaging.datamodel.media.ImageRequest
import com.android.messaging.datamodel.media.ImageRequestDescriptor
import com.android.messaging.datamodel.media.ImageResource
import com.android.messaging.datamodel.media.MediaRequest
import com.android.messaging.datamodel.media.MediaResourceManager
import com.android.messaging.datamodel.media.MediaResourceManager.MediaResourceLoadListener
import com.android.messaging.util.Assert
import com.android.messaging.util.LogUtil
import com.android.messaging.util.ThreadUtil
import com.android.messaging.util.UiUtils
import java.util.HashSet

/**
 * An ImageView used to asynchronously request an image from MediaResourceManager and render it.
 */
open class AsyncImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : AppCompatImageView(context, attrs), MediaResourceLoadListener<ImageResource> {
    // AsyncImageView has a 1-1 binding relationship with an ImageRequest instance that requests
    // the image from the MediaResourceManager. Since the request is done asynchronously, we
    // want to make sure the image view is always bound to the latest image request that it
    // issues, so that when the image is loaded, the ImageRequest (which extends BindableData)
    // will be able to figure out whether the binding is still valid and whether the loaded image
    // should be delivered to the AsyncImageView via onMediaResourceLoaded() callback.
    val mImageRequestBinding: Binding<BindableMediaRequest<ImageResource>> =
        BindingBase.createBinding(this)

    /** True if we want the image to fade in when it loads */
    private val mFadeIn: Boolean

    /** True if we want the image to reveal (scale) when it loads. When set to true, this
     * will take precedence over [mFadeIn] */
    private val mReveal: Boolean

    // The corner radius for drawing rounded corners around bitmap. The default value is zero
    // (no rounded corners)
    private val mCornerRadius: Int
    private val mRoundedCornerClipPath: Path = Path()
    private var mClipPathWidth = 0
    private var mClipPathHeight = 0

    // A placeholder drawable that takes the spot of the image when it's loading. The default
    // setting is null (no placeholder).
    private val mPlaceholderDrawable: Drawable?
    protected var mImageResource: ImageResource? = null
    private var mDelayLoader: AsyncImageViewDelayLoader? = null
    private var mDetachedRequestDescriptor: ImageRequestDescriptor? = null

    private val mDisposeRunnable: Runnable = object : Runnable {
        override fun run() {
            if (mImageRequestBinding.isBound()) {
                mDetachedRequestDescriptor =
                    mImageRequestBinding.data.descriptor as ImageRequestDescriptor?
            }
            unbindView()
            releaseImageResource()
        }
    }

    init {
        val attr = context.obtainStyledAttributes(attrs, R.styleable.AsyncImageView, 0, 0)
        mFadeIn = attr.getBoolean(R.styleable.AsyncImageView_fadeIn, true)
        mReveal = attr.getBoolean(R.styleable.AsyncImageView_reveal, false)
        mPlaceholderDrawable = attr.getDrawable(R.styleable.AsyncImageView_placeholderDrawable)
        mCornerRadius = attr.getDimensionPixelSize(R.styleable.AsyncImageView_cornerRadius, 0)
        attr.recycle()
    }

    /**
     * The main entrypoint for AsyncImageView to load image resource given an ImageRequestDescriptor
     * @param descriptor the request descriptor, or null if no image should be displayed
     */
    fun setImageResourceId(descriptor: ImageRequestDescriptor?) {
        val requestKey = descriptor?.key
        if (mImageRequestBinding.isBound()) {
            if (TextUtils.equals(mImageRequestBinding.data.key, requestKey)) {
                // Don't re-request the bitmap if the new request is for the same resource.
                return
            }
            unbindView()
        } else {
            mDetachedRequestDescriptor = null
        }
        setImage(null)
        resetTransientViewStates()
        if (!TextUtils.isEmpty(requestKey)) {
            maybeSetupPlaceholderDrawable(descriptor)
            val imageRequest: BindableMediaRequest<ImageResource> =
                descriptor!!.buildAsyncMediaRequest(context, this)
            requestImage(imageRequest)
        }
    }

    /**
     * Sets a delay loader that centrally manages image request delay loading logic.
     */
    fun setDelayLoader(delayLoader: AsyncImageViewDelayLoader?) {
        Assert.isTrue(mDelayLoader == null)
        mDelayLoader = delayLoader
    }

    /**
     * Called by the delay loader when we can resume image loading.
     */
    fun resumeLoading() {
        Assert.notNull(mDelayLoader)
        Assert.isTrue(mImageRequestBinding.isBound())
        MediaResourceManager.get().requestMediaResourceAsync(mImageRequestBinding.data)
    }

    /**
     * Setup the placeholder drawable if:
     * 1. There's an image to be loaded AND
     * 2. We are given a placeholder drawable AND
     * 3. The descriptor provided us with source width and height.
     */
    private fun maybeSetupPlaceholderDrawable(descriptor: ImageRequestDescriptor?) {
        if (!TextUtils.isEmpty(descriptor!!.key) && mPlaceholderDrawable != null) {
            if (descriptor.sourceWidth != ImageRequest.UNSPECIFIED_SIZE &&
                descriptor.sourceHeight != ImageRequest.UNSPECIFIED_SIZE
            ) {
                // Set a transparent inset drawable to the foreground so it will mimick the final
                // size of the image, and use the background to show the actual placeholder
                // drawable.
                setImageDrawable(
                    PlaceholderInsetDrawable.fromDrawable(
                        ColorDrawable(Color.TRANSPARENT),
                        descriptor.sourceWidth, descriptor.sourceHeight
                    )
                )
            }
            setBackground(mPlaceholderDrawable)
        }
    }

    protected fun setImage(resource: ImageResource?) {
        setImage(resource, false /* isCached */)
    }

    protected fun setImage(resource: ImageResource?, isCached: Boolean) {
        // Switch reference to the new ImageResource. Make sure we release the current
        // resource and addRef() on the new resource so that the underlying bitmaps don't
        // get leaked or get recycled by the bitmap cache.
        releaseImageResource()
        // Ensure that any pending dispose runnables get removed.
        ThreadUtil.getMainThreadHandler().removeCallbacks(mDisposeRunnable)
        // The drawable may require work to get if its a static object so try to only make this call
        // once.
        val drawable: Drawable? = resource?.getDrawable(resources)
        if (drawable != null) {
            mImageResource = resource
            mImageResource!!.addRef()
            setImageDrawable(drawable)
            if (drawable is AnimatedImageDrawable) {
                drawable.start()
            }

            if (visibility == VISIBLE) {
                if (mReveal) {
                    visibility = INVISIBLE
                    UiUtils.revealOrHideViewWithAnimation(this, VISIBLE, null)
                } else if (mFadeIn && !isCached) {
                    // Hide initially to avoid flash.
                    alpha = 0F
                    animate().alpha(1F).start()
                }
            }

            if (mImageResource is GifImageResource) {
                LogUtil.v(TAG, "setImage size unknown -- it's a GIF")
            } else {
                LogUtil.v(
                    TAG, "setImage size: " + mImageResource!!.mediaSize +
                        " width: " + mImageResource!!.bitmap.width +
                        " heigh: " + mImageResource!!.bitmap.height
                )
            }
        }
        invalidate()
    }

    private fun requestImage(request: BindableMediaRequest<ImageResource>) {
        mImageRequestBinding.bind(request)
        if (mDelayLoader == null || !mDelayLoader!!.isDelayLoadingImage) {
            MediaResourceManager.get().requestMediaResourceAsync(request)
        } else {
            mDelayLoader!!.registerView(this)
        }
    }

    override fun onMediaResourceLoaded(request: MediaRequest<ImageResource>,
                                       resource: ImageResource?, isCached: Boolean) {
        if (mImageResource !== resource) {
            setImage(resource, isCached)
        }
    }

    override fun onMediaResourceLoadError(
        request: MediaRequest<ImageResource>, exception: Exception?,
    ) {
        // Media load failed, unbind and reset bitmap to default.
        unbindView()
        setImage(null)
    }

    private fun releaseImageResource() {
        val drawable = drawable
        if (drawable is AnimatedImageDrawable) {
            drawable.stop()
        }
        if (mImageResource != null) {
            mImageResource!!.release()
            mImageResource = null
        }
        setImageDrawable(null)
        background = null
    }

    /**
     * Resets transient view states (eg. alpha, animations) before rebinding/reusing the view.
     */
    private fun resetTransientViewStates() {
        clearAnimation()
        alpha = 1F
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // If it was recently removed, then cancel disposing, we're still using it.
        ThreadUtil.getMainThreadHandler().removeCallbacks(mDisposeRunnable)

        // When the image view gets detached and immediately re-attached, any fade-in animation
        // will be terminated, leaving the view in a semi-transparent state. Make sure we restore
        // alpha when the view is re-attached.
        if (mFadeIn) {
            alpha = 1F
        }

        // Check whether we are in a simple reuse scenario: detached from window, and reattached
        // later without rebinding. This may be done by containers such as the RecyclerView to
        // reuse the views. In this case, we would like to rebind the original image request.
        if (!mImageRequestBinding.isBound() && mDetachedRequestDescriptor != null) {
            setImageResourceId(mDetachedRequestDescriptor)
        }
        mDetachedRequestDescriptor = null
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // Dispose the bitmap, but if an AysncImageView is removed from the window, then quickly
        // re-added, we shouldn't dispose, so wait a short time before disposing
        ThreadUtil.getMainThreadHandler().postDelayed(mDisposeRunnable, DISPOSE_IMAGE_DELAY.toLong())
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)

        // The base implementation does not honor the minimum sizes. We try to to honor it here.

        val measuredWidth = measuredWidth
        val measuredHeight = measuredHeight
        if (measuredWidth >= minimumWidth || measuredHeight >= minimumHeight) {
            // We are ok if either of the minimum sizes is honored. Note that satisfying both the
            // sizes may not be possible, depending on the aspect ratio of the image and whether
            // a maximum size has been specified. This implementation only tries to handle the case
            // where both the minimum sizes are not being satisfied.
            return
        }

        if (!adjustViewBounds) {
            // The base implementation is reasonable in this case. If the view bounds cannot be
            // changed, it is not possible to satisfy the minimum sizes anyway.
            return
        }

        val widthSpecMode = MeasureSpec.getMode(widthMeasureSpec)
        val heightSpecMode = MeasureSpec.getMode(heightMeasureSpec)
        if (widthSpecMode == MeasureSpec.EXACTLY && heightSpecMode == MeasureSpec.EXACTLY) {
            // The base implementation is reasonable in this case.
            return
        }

        var width = measuredWidth
        var height = measuredHeight
        // Get the minimum sizes that will honor other constraints as well.
        val minimumWidth = resolveSize(minimumWidth, maxWidth, widthMeasureSpec)
        val minimumHeight = resolveSize(minimumHeight, maxHeight, heightMeasureSpec)
        val aspectRatio = measuredWidth / measuredHeight.toFloat()
        if (aspectRatio == 0f) {
            // If the image is (close to) infinitely high, there is not much we can do.
            return
        }

        if (width < minimumWidth) {
            height = resolveSize((minimumWidth / aspectRatio).toInt(), maxHeight, heightMeasureSpec)
            width = (height * aspectRatio).toInt()
        }

        if (height < minimumHeight) {
            width = resolveSize((minimumHeight * aspectRatio).toInt(), maxWidth, widthMeasureSpec)
            height = (width / aspectRatio).toInt()
        }

        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        if (mCornerRadius > 0) {
            val currentWidth = width
            val currentHeight = height
            if (mClipPathWidth != currentWidth || mClipPathHeight != currentHeight) {
                val rect = RectF(0f, 0f, currentWidth.toFloat(), currentHeight.toFloat())
                mRoundedCornerClipPath.reset()
                mRoundedCornerClipPath.addRoundRect(
                    rect, mCornerRadius.toFloat(), mCornerRadius.toFloat(),
                    Path.Direction.CW
                )
                mClipPathWidth = currentWidth
                mClipPathHeight = currentHeight
            }

            val saveCount = canvas.saveCount
            canvas.save()
            canvas.clipPath(mRoundedCornerClipPath)
            super.onDraw(canvas)
            canvas.restoreToCount(saveCount)
        } else {
            super.onDraw(canvas)
        }
    }

    private fun unbindView() {
        if (mImageRequestBinding.isBound()) {
            mImageRequestBinding.unbind()
            mDelayLoader?.unregisterView(this)
        }
    }

    /**
     * As a performance optimization, the consumer of the AsyncImageView may opt to delay loading
     * the image when it's busy doing other things (such as when a list view is scrolling). In
     * order to do this, the consumer can create a new AsyncImageViewDelayLoader instance to be
     * shared among all relevant AsyncImageViews (through setDelayLoader() method), and call
     * onStartDelayLoading() and onStopDelayLoading() to start and stop delay loading, respectively.
     */
    class AsyncImageViewDelayLoader {
        private var mShouldDelayLoad = false
        private val mAttachedViews: HashSet<AsyncImageView> = HashSet()

        fun registerView(view: AsyncImageView) {
            mAttachedViews.add(view)
        }

        fun unregisterView(view: AsyncImageView) {
            mAttachedViews.remove(view)
        }

        val isDelayLoadingImage: Boolean
            get() = mShouldDelayLoad

        /**
         * Called by the consumer of this view to delay loading images
         */
        fun onDelayLoading() {
            // Don't need to explicitly tell the AsyncImageView to stop loading since
            // ImageRequests are not cancellable.
            mShouldDelayLoad = true
        }

        /**
         * Called by the consumer of this view to resume loading images
         */
        fun onResumeLoading() {
            if (mShouldDelayLoad) {
                mShouldDelayLoad = false

                // Notify all attached views to resume loading.
                for (view in mAttachedViews) {
                    view.resumeLoading()
                }
                mAttachedViews.clear()
            }
        }
    }

    companion object {
        private const val TAG = LogUtil.BUGLE_DATAMODEL_TAG

        // 100ms delay before disposing the image in case the AsyncImageView is re-added to the UI
        private const val DISPOSE_IMAGE_DELAY = 100

        private fun resolveSize(desiredSize: Int, maxSize: Int, measureSpec: Int): Int {
            val specMode = MeasureSpec.getMode(measureSpec)
            val specSize = MeasureSpec.getSize(measureSpec)
            return when (specMode) {
                MeasureSpec.UNSPECIFIED -> Math.min(desiredSize, maxSize)
                MeasureSpec.AT_MOST -> Math.min(Math.min(desiredSize, specSize), maxSize)
                else -> {
                    Assert.fail("Unreachable")
                    specSize
                }
            }
        }
    }
}
