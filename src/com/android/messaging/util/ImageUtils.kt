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

import android.app.ActivityManager
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader.TileMode
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.MediaStore
import android.support.v7.mms.pdu.ContentType
import android.text.TextUtils
import com.android.messaging.Factory
import com.android.messaging.datamodel.MediaScratchFileProvider
import com.android.messaging.datamodel.media.ImageRequest
import com.android.messaging.util.Assert.DoesNotRunOnMainThread
import com.android.messaging.util.exif.ExifInterface.OrientationParams
import com.google.common.io.Files
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.Arrays
import java.util.Locale

/**
 * S7b L3.4: Java -> Kotlin 忠实搬移(ImageResizer 六次尝试重压缩链的质量/缩放/子采样
 * 参数更新分支、OOM 回收、EXIF 方向矩阵、GIF 转码分流逐行保留;浮点运算序与
 * (int)/(long) 截断同位;QUALITY_SCALE_DOWN_RATIO 保持 Java 的 0.85f→double 拓宽
 * 精度;位图引用比较 ===;get() 双检锁单例缝原样)。
 */
class ImageUtils private constructor() {
    fun calculateInSampleSize(
        options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int
    ): Int {
        // Raw height and width of image
        val height = options.outHeight
        val width = options.outWidth
        var inSampleSize = 1

        val checkHeight = reqHeight != ImageRequest.UNSPECIFIED_SIZE
        val checkWidth = reqWidth != ImageRequest.UNSPECIFIED_SIZE
        if ((checkHeight && height > reqHeight) ||
            (checkWidth && width > reqWidth)
        ) {
            val halfHeight = height / 2
            val halfWidth = width / 2

            // Calculate the largest inSampleSize value that is a power of 2 and keeps both
            // height and width larger than the requested height and width.
            while ((!checkHeight || (halfHeight / inSampleSize) > reqHeight) &&
                (!checkWidth || (halfWidth / inSampleSize) > reqWidth)
            ) {
                inSampleSize *= 2
            }
        }

        return inSampleSize
    }

    class ImageResizer(
        width: Int, height: Int, orientation: Int,
        widthLimit: Int, heightLimit: Int, byteLimit: Int, uri: Uri,
        context: Context, contentType: String
    ) {
        // Current sample size for subsampling image during initial decode
        private var mSampleSize = 0

        // Current bitmap holding initial decoded source image
        private var mDecoded: Bitmap? = null

        // If scaling is needed this holds the scaled bitmap (else should equal mDecoded)
        private var mScaled: Bitmap? = null

        // Current JPEG compression quality to use when compressing image
        private var mQuality = 0

        // Current factor to scale down decoded image before compressing
        private var mScaleFactor = 0f

        // Flag keeping track of whether cache memory has been reclaimed
        private var mHasReclaimedMemory = false

        // Initial size of the image (typically provided but can be UNSPECIFIED_SIZE)
        private var mWidth: Int = width
        private var mHeight: Int = height

        // Orientation params of image as read from EXIF data
        private val mOrientationParams: OrientationParams =
            com.android.messaging.util.exif.ExifInterface.getOrientationParams(orientation)

        // Matrix to undo orientation and scale at the same time
        private val mMatrix = Matrix()

        // Size limit as provided by MMS library
        private val mWidthLimit: Int = widthLimit
        private val mHeightLimit: Int = heightLimit
        private val mByteLimit: Int = byteLimit

        //  Uri from which to read source image
        private val mUri: Uri = uri

        // Application context
        private val mContext: Context = context

        // Cached value of bitmap factory options
        private val mOptions: BitmapFactory.Options = BitmapFactory.Options()

        private val mContentType: String = contentType
        private val mMemoryClass: Int

        init {
            mQuality = IMAGE_COMPRESSION_QUALITY
            mScaleFactor = 1.0f
            mHasReclaimedMemory = false
            mOptions.inScaled = false
            mOptions.inDensity = 0
            mOptions.inTargetDensity = 0
            mOptions.inSampleSize = 1
            mOptions.inJustDecodeBounds = false
            mOptions.inMutable = false
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            mMemoryClass = Math.max(16, am.memoryClass)
        }

        /**
         * Try to compress the image
         *
         * @return encoded image meeting size requirements else null
         */
        private fun resize(): ByteArray? {
            return if (ImageUtils.isGif(mContentType, mUri)) resizeGifImage() else resizeStaticImage()
        }

        private fun resizeGifImage(): ByteArray? {
            var bytesToReturn: ByteArray? = null
            val inputFilePath: String
            if (MediaScratchFileProvider.isMediaScratchSpaceUri(mUri)) {
                inputFilePath = MediaScratchFileProvider.getFileFromUri(mUri)!!.absolutePath
            } else {
                if (!UriUtil.isFileUri(mUri)) {
                    Assert.fail("Expected a GIF file uri, but actual uri = " + mUri.toString())
                }
                inputFilePath = mUri.path!!
            }

            if (GifTranscoder.canBeTranscoded(mWidth, mHeight)) {
                // Needed to perform the transcoding so that the gif can continue to play in the
                // conversation while the sending is taking place
                val tmpUri = MediaScratchFileProvider.buildMediaScratchSpaceUri("gif")
                val outputFile = MediaScratchFileProvider.getFileFromUri(tmpUri)
                val outputFilePath = outputFile!!.absolutePath

                val success = GifTranscoder.transcode(mContext, inputFilePath, outputFilePath)
                if (success) {
                    try {
                        bytesToReturn = Files.toByteArray(outputFile)
                    } catch (e: IOException) {
                        LogUtil.e(
                            TAG, "Could not create FileInputStream with path of " +
                                outputFilePath, e
                        )
                    }
                }

                // Need to clean up the new file created to compress the gif
                mContext.contentResolver.delete(tmpUri, null, null)
            } else {
                // We don't want to transcode the gif because its image dimensions would be too
                // small so just return the bytes of the original gif
                try {
                    bytesToReturn = Files.toByteArray(File(inputFilePath))
                } catch (e: IOException) {
                    LogUtil.e(
                        TAG, "Could not create FileInputStream with path of $inputFilePath", e
                    )
                }
            }

            return bytesToReturn
        }

        private fun resizeStaticImage(): ByteArray? {
            if (!ensureImageSizeSet()) {
                // Cannot read image size
                return null
            }
            // Find incoming image size
            if (!canBeCompressed()) {
                return null
            }

            //  Decode image - if out of memory - reclaim memory and retry
            try {
                for (attempts in 0 until NUMBER_OF_RESIZE_ATTEMPTS) {
                    val encoded = recodeImage(attempts)

                    // Only return data within the limit
                    if (encoded != null && encoded.size <= mByteLimit) {
                        return encoded
                    } else {
                        val currentSize = if (encoded == null) 0 else encoded.size
                        updateRecodeParameters(currentSize)
                    }
                }
            } catch (e: FileNotFoundException) {
                LogUtil.e(TAG, "File disappeared during resizing")
            } finally {
                // Release all bitmaps
                if (mScaled != null && mScaled !== mDecoded) {
                    mScaled!!.recycle()
                }
                if (mDecoded != null) {
                    mDecoded!!.recycle()
                }
            }
            return null
        }

        /**
         * Ensure that the width and height of the source image are known
         * @return flag indicating whether size is known
         */
        private fun ensureImageSizeSet(): Boolean {
            if (mWidth == ImageRequest.UNSPECIFIED_SIZE ||
                mHeight == ImageRequest.UNSPECIFIED_SIZE
            ) {
                // First get the image data (compressed)
                val cr = mContext.contentResolver
                var inputStream: InputStream? = null
                // Find incoming image size
                try {
                    mOptions.inJustDecodeBounds = true
                    inputStream = cr.openInputStream(mUri)
                    BitmapFactory.decodeStream(inputStream, null, mOptions)

                    mWidth = mOptions.outWidth
                    mHeight = mOptions.outHeight
                    mOptions.inJustDecodeBounds = false

                    return true
                } catch (e: FileNotFoundException) {
                    LogUtil.e(TAG, "Could not open file corresponding to uri $mUri", e)
                } catch (e: NullPointerException) {
                    LogUtil.e(TAG, "NPE trying to open the uri $mUri", e)
                } finally {
                    if (inputStream != null) {
                        try {
                            inputStream.close()
                        } catch (e: IOException) {
                            // Nothing to do
                        }
                    }
                }

                return false
            }
            return true
        }

        /**
         * Choose an initial subsamplesize that ensures the decoded image is no more than
         * MAX_TARGET_SCALE_FACTOR bigger than largest supported image and that it is likely to
         * compress to smaller than the target size (assuming compression down to 1 bit per pixel).
         * @return whether the image can be down subsampled
         */
        private fun canBeCompressed(): Boolean {
            var imageHeight = mHeight
            var imageWidth = mWidth

            // Assume can use half working memory to decode the initial image (4 bytes per pixel)
            val workingMemoryPixelLimit = mMemoryClass * 1024 * 1024 / 8
            // Target 1 bits per pixel in final compressed image
            val finalSizePixelLimit = mByteLimit * 8
            // When choosing to halve the resolution - only do so the image will still be too big
            // after scaling by MAX_TARGET_SCALE_FACTOR
            val heightLimitWithSlop = (mHeightLimit * MAX_TARGET_SCALE_FACTOR).toInt()
            val widthLimitWithSlop = (mWidthLimit * MAX_TARGET_SCALE_FACTOR).toInt()
            val pixelLimitWithSlop = (finalSizePixelLimit *
                MAX_TARGET_SCALE_FACTOR * MAX_TARGET_SCALE_FACTOR).toInt()
            val pixelLimit = Math.min(pixelLimitWithSlop, workingMemoryPixelLimit)

            var sampleSize = 1
            var fits = (imageHeight < heightLimitWithSlop &&
                imageWidth < widthLimitWithSlop &&
                imageHeight * imageWidth < pixelLimit)

            // Compare sizes to compute sub-sampling needed
            while (!fits) {
                sampleSize = sampleSize * 2
                // Note that recodeImage may try using mSampleSize * 2. Hence we use the factor of 4
                if (sampleSize >= Integer.MAX_VALUE / 4) {
                    LogUtil.w(
                        LogUtil.BUGLE_IMAGE_TAG, String.format(
                            Locale.getDefault(),
                            "Cannot resize image: widthLimit=%d heightLimit=%d byteLimit=%d " +
                                "imageWidth=%d imageHeight=%d", mWidthLimit, mHeightLimit,
                            mByteLimit, mWidth, mHeight
                        )
                    )
                    Assert.fail("Image cannot be resized") // http://b/18926934
                    return false
                }
                LogUtil.v(
                    LogUtil.BUGLE_IMAGE_TAG,
                    "computeInitialSampleSize: Increasing sampleSize to $sampleSize" +
                        " as h=$imageHeight vs $heightLimitWithSlop" +
                        " w=$imageWidth vs $widthLimitWithSlop" +
                        " p=${imageHeight * imageWidth} vs $pixelLimit"
                )
                imageHeight = mHeight / sampleSize
                imageWidth = mWidth / sampleSize
                fits = (imageHeight < heightLimitWithSlop &&
                    imageWidth < widthLimitWithSlop &&
                    imageHeight * imageWidth < pixelLimit)
            }

            LogUtil.v(
                LogUtil.BUGLE_IMAGE_TAG,
                "computeInitialSampleSize: Initial sampleSize $sampleSize" +
                    " for h=$imageHeight vs $heightLimitWithSlop" +
                    " w=$imageWidth vs $widthLimitWithSlop" +
                    " p=${imageHeight * imageWidth} vs $pixelLimit"
            )

            mSampleSize = sampleSize
            return true
        }

        /**
         * Recode the image from initial Uri to encoded JPEG
         * @param attempt Attempt number
         * @return encoded image
         */
        @Throws(FileNotFoundException::class)
        private fun recodeImage(attempt: Int): ByteArray? {
            var encoded: ByteArray? = null
            try {
                val cr = mContext.contentResolver
                LogUtil.v(
                    LogUtil.BUGLE_IMAGE_TAG, "getResizedImageData: attempt=$attempt" +
                        " limit (w=$mWidthLimit h=$mHeightLimit) quality=" +
                        mQuality + " scale=$mScaleFactor sampleSize=$mSampleSize"
                )
                if (mScaled == null) {
                    if (mDecoded == null) {
                        mOptions.inSampleSize = mSampleSize
                        try {
                            cr.openInputStream(mUri).use { inputStream ->
                                mDecoded = BitmapFactory.decodeStream(inputStream, null, mOptions)
                            }
                        } catch (e: IOException) {
                            // Ignore
                        }
                        if (mDecoded == null) {
                            LogUtil.v(
                                LogUtil.BUGLE_IMAGE_TAG,
                                "getResizedImageData: got empty decoded bitmap"
                            )
                            return null
                        }
                    }
                    LogUtil.v(
                        LogUtil.BUGLE_IMAGE_TAG, "getResizedImageData: decoded w,h=" +
                            mDecoded!!.width + "," + mDecoded!!.height
                    )
                    // Make sure to scale the decoded image if dimension is not within limit
                    val decodedWidth = mDecoded!!.width
                    val decodedHeight = mDecoded!!.height
                    if (decodedWidth > mWidthLimit || decodedHeight > mHeightLimit) {
                        val minScaleFactor = Math.max(
                            if (mWidthLimit == 0) 1.0f
                            else decodedWidth.toFloat() / mWidthLimit.toFloat(),
                            if (mHeightLimit == 0) 1.0f
                            else decodedHeight.toFloat() / mHeightLimit.toFloat()
                        )
                        if (mScaleFactor < minScaleFactor) {
                            mScaleFactor = minScaleFactor
                        }
                    }
                    if (mScaleFactor > 1.0f || mOrientationParams.rotation != 0) {
                        mMatrix.reset()
                        mMatrix.postRotate(mOrientationParams.rotation.toFloat())
                        mMatrix.postScale(
                            mOrientationParams.scaleX / mScaleFactor,
                            mOrientationParams.scaleY / mScaleFactor
                        )
                        mScaled = Bitmap.createBitmap(
                            mDecoded!!, 0, 0, decodedWidth, decodedHeight,
                            mMatrix, false /* filter */
                        )
                        if (mScaled == null) {
                            LogUtil.v(
                                LogUtil.BUGLE_IMAGE_TAG,
                                "getResizedImageData: got empty scaled bitmap"
                            )
                            return null
                        }
                        LogUtil.v(
                            LogUtil.BUGLE_IMAGE_TAG, "getResizedImageData: scaled w,h=" +
                                mScaled!!.width + "," + mScaled!!.height
                        )
                    } else {
                        mScaled = mDecoded
                    }
                }
                // Now encode it at current quality
                encoded = ImageUtils.bitmapToBytes(mScaled!!, mQuality)
                if (encoded != null) {
                    LogUtil.v(
                        LogUtil.BUGLE_IMAGE_TAG,
                        "getResizedImageData: Encoded down to " + encoded.size + "@" +
                            mScaled!!.width + "/" + mScaled!!.height + "~" +
                            mQuality
                    )
                }
            } catch (e: OutOfMemoryError) {
                LogUtil.w(
                    LogUtil.BUGLE_IMAGE_TAG,
                    "getResizedImageData - image too big (OutOfMemoryError), will try " +
                        " with smaller scale factor"
                )
                // fall through and keep trying with more compression
            }
            return encoded
        }

        /**
         * When image recode fails this method updates compression parameters for the next attempt
         * @param currentSize encoded image size (will be 0 if OOM)
         */
        private fun updateRecodeParameters(currentSize: Int) {
            // Only return data within the limit
            if (currentSize > 0 &&
                mQuality > MINIMUM_IMAGE_COMPRESSION_QUALITY
            ) {
                // First if everything succeeded but failed to hit target size
                // Try quality proportioned to sqrt of size over size limit
                mQuality = Math.max(
                    MINIMUM_IMAGE_COMPRESSION_QUALITY,
                    Math.min(
                        (mQuality * Math.sqrt((1.0 * mByteLimit) / currentSize)).toInt(),
                        (mQuality * QUALITY_SCALE_DOWN_RATIO).toInt()
                    )
                )
                LogUtil.v(LogUtil.BUGLE_IMAGE_TAG, "getResizedImageData: Retrying at quality $mQuality")
            } else if (currentSize > 0 &&
                mScaleFactor < 2.0f * MIN_SCALE_DOWN_RATIO * MIN_SCALE_DOWN_RATIO
            ) {
                // JPEG compression failed to hit target size - need smaller image
                // First try scaling by a little (< factor of 2) just so long resulting scale down
                // ratio is still significantly bigger than next subsampling step
                // i.e. mScaleFactor/MIN_SCALE_DOWN_RATIO (new scaling factor) <
                //       2.0 / MIN_SCALE_DOWN_RATIO (arbitrary limit)
                mQuality = IMAGE_COMPRESSION_QUALITY
                mScaleFactor = mScaleFactor / MIN_SCALE_DOWN_RATIO
                LogUtil.v(LogUtil.BUGLE_IMAGE_TAG, "getResizedImageData: Retrying at scale $mScaleFactor")
                // Release scaled bitmap to trigger rescaling
                if (mScaled != null && mScaled !== mDecoded) {
                    mScaled!!.recycle()
                }
                mScaled = null
            } else if (currentSize <= 0 && !mHasReclaimedMemory) {
                // Then before we subsample try cleaning up our cached memory
                Factory.get().reclaimMemory()
                mHasReclaimedMemory = true
                LogUtil.v(LogUtil.BUGLE_IMAGE_TAG, "getResizedImageData: Retrying after reclaiming memory ")
            } else {
                // Last resort - subsample image by another factor of 2 and try again
                mSampleSize = mSampleSize * 2
                mQuality = IMAGE_COMPRESSION_QUALITY
                mScaleFactor = 1.0f
                LogUtil.v(
                    LogUtil.BUGLE_IMAGE_TAG, "getResizedImageData: Retrying at sampleSize " +
                        mSampleSize
                )
                // Release all bitmaps to trigger subsampling
                if (mScaled != null && mScaled !== mDecoded) {
                    mScaled!!.recycle()
                }
                mScaled = null
                if (mDecoded != null) {
                    mDecoded!!.recycle()
                    mDecoded = null
                }
            }
        }

        companion object {
            /**
             * The quality parameter which is used to compress JPEG images.
             */
            private const val IMAGE_COMPRESSION_QUALITY = 95

            /**
             * The minimum quality parameter which is used to compress JPEG images.
             */
            private const val MINIMUM_IMAGE_COMPRESSION_QUALITY = 50

            /**
             * Minimum factor to reduce quality value
             * (Java 期为 0.85f 拓宽至 double 的字段,精度同位)
             */
            private val QUALITY_SCALE_DOWN_RATIO = 0.85f.toDouble()

            /**
             * Maximum passes through the resize loop before failing permanently
             */
            private const val NUMBER_OF_RESIZE_ATTEMPTS = 6

            /**
             * Amount to scale down the picture when it doesn't fit
             */
            private const val MIN_SCALE_DOWN_RATIO = 0.75f

            /**
             * When computing sampleSize target scaling of no more than this ratio
             */
            private const val MAX_TARGET_SCALE_FACTOR = 1.5f

            /**
             * Return resized (compressed) image (else null)
             *
             * @param width The width of the image (if known)
             * @param height The height of the image (if known)
             * @param orientation The orientation of the image as an ExifInterface constant
             * @param widthLimit The width limit, in pixels
             * @param heightLimit The height limit, in pixels
             * @param byteLimit The binary size limit, in bytes
             * @param uri Uri to the image data
             * @param context Needed to open the image
             * @param contentType of image
             * @return encoded image meeting size requirements else null
             */
            @JvmStatic
            fun getResizedImageData(
                width: Int, height: Int,
                orientation: Int, widthLimit: Int, heightLimit: Int,
                byteLimit: Int, uri: Uri, context: Context,
                contentType: String
            ): ByteArray? {
                val resizer = ImageResizer(
                    width, height, orientation,
                    widthLimit, heightLimit, byteLimit, uri, context, contentType
                )
                return resizer.resize()
            }
        }
    }

    companion object {
        private val TAG = LogUtil.BUGLE_TAG
        private const val MAX_OOM_COUNT = 1
        private val GIF87_HEADER = "GIF87a".toByteArray(StandardCharsets.US_ASCII)
        private val GIF89_HEADER = "GIF89a".toByteArray(StandardCharsets.US_ASCII)

        // Used for drawBitmapWithCircleOnCanvas.
        // Default color is transparent for both circle background and stroke.
        const val DEFAULT_CIRCLE_BACKGROUND_COLOR = 0
        const val DEFAULT_CIRCLE_STROKE_COLOR = 0

        @Volatile
        private var sInstance: ImageUtils? = null

        @JvmStatic
        fun get(): ImageUtils {
            if (sInstance == null) {
                synchronized(ImageUtils::class.java) {
                    if (sInstance == null) {
                        sInstance = ImageUtils()
                    }
                }
            }
            return sInstance!!
        }

        @JvmStatic
        fun set(imageUtils: ImageUtils) {
            sInstance = imageUtils
        }

        /**
         * Transforms a bitmap into a byte array.
         *
         * @param quality Value between 0 and 100 that the compressor uses to discern what quality the
         * resulting bytes should be
         * @param bitmap Bitmap to convert into bytes
         * @return byte array of bitmap
         */
        @JvmStatic
        @Throws(OutOfMemoryError::class)
        fun bitmapToBytes(bitmap: Bitmap, quality: Int): ByteArray {
            var done = false
            var oomCount = 0
            var imageBytes: ByteArray? = null
            while (!done) {
                try {
                    val os = ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.JPEG, quality, os)
                    imageBytes = os.toByteArray()
                    done = true
                } catch (e: OutOfMemoryError) {
                    LogUtil.w(TAG, "OutOfMemory converting bitmap to bytes.")
                    oomCount++
                    if (oomCount <= MAX_OOM_COUNT) {
                        Factory.get().reclaimMemory()
                    } else {
                        LogUtil.w(TAG, "Failed to convert bitmap to bytes. Out of Memory.")
                    }
                    throw e
                }
            }
            return imageBytes!!
        }

        /**
         * Given the source bitmap and a canvas, draws the bitmap through a circular
         * mask. Only draws a circle with diameter equal to the destination width.
         *
         * @param bitmap The source bitmap to draw.
         * @param canvas The canvas to draw it on.
         * @param source The source bound of the bitmap.
         * @param dest The destination bound on the canvas.
         * @param bitmapPaint Optional Paint object for the bitmap
         * @param fillBackground when set, fill the circle with backgroundColor
         * @param strokeColor draw a border outside the circle with strokeColor
         */
        @JvmStatic
        fun drawBitmapWithCircleOnCanvas(
            bitmap: Bitmap, canvas: Canvas,
            source: RectF, dest: RectF, bitmapPaintParam: Paint?,
            fillBackground: Boolean, backgroundColor: Int, strokeColor: Int
        ) {
            // Draw bitmap through shader first.
            val shader = BitmapShader(bitmap, TileMode.CLAMP, TileMode.CLAMP)
            val matrix = Matrix()

            // Fit bitmap to bounds.
            matrix.setRectToRect(source, dest, Matrix.ScaleToFit.CENTER)

            shader.setLocalMatrix(matrix)

            var bitmapPaint = bitmapPaintParam
            if (bitmapPaint == null) {
                bitmapPaint = Paint()
            }

            bitmapPaint.isAntiAlias = true
            if (fillBackground) {
                bitmapPaint.color = backgroundColor
                canvas.drawCircle(dest.centerX(), dest.centerX(), dest.width() / 2f, bitmapPaint)
            }

            bitmapPaint.shader = shader
            canvas.drawCircle(dest.centerX(), dest.centerX(), dest.width() / 2f, bitmapPaint)
            bitmapPaint.shader = null

            if (strokeColor != 0) {
                val stroke = Paint()
                stroke.isAntiAlias = true
                stroke.color = strokeColor
                stroke.style = Paint.Style.STROKE
                val strokeWidth = 6f
                stroke.strokeWidth = strokeWidth
                canvas.drawCircle(
                    dest.centerX(),
                    dest.centerX(),
                    dest.width() / 2f - stroke.strokeWidth / 2f,
                    stroke
                )
            }
        }

        private val MEDIA_CONTENT_PROJECTION = arrayOf(
            MediaStore.MediaColumns.MIME_TYPE
        )

        private const val INDEX_CONTENT_TYPE = 0

        @DoesNotRunOnMainThread
        @JvmStatic
        fun getContentType(cr: ContentResolver, uri: Uri): String? {
            // Figure out the content type of media.
            var contentType: String? = null
            if (UriUtil.isMediaStoreUri(uri)) {
                cr.query(uri, MEDIA_CONTENT_PROJECTION, null, null, null).use { cursor ->
                    if (cursor != null && cursor.moveToFirst()) {
                        contentType = cursor.getString(INDEX_CONTENT_TYPE)
                    }
                }
            }
            if (contentType == null) {
                // Last ditch effort to get the content type. Look at the file extension.
                contentType = ContentType.getContentTypeFromExtension(
                    uri.toString(),
                    ContentType.IMAGE_UNSPECIFIED
                )
            }
            return contentType
        }

        /**
         * @param context Android context
         * @param uri Uri to the image data
         * @return The exif orientation value for the image in the specified uri
         */
        @JvmStatic
        fun getOrientation(context: Context, uri: Uri): Int {
            try {
                return getOrientation(context.contentResolver.openInputStream(uri))
            } catch (e: FileNotFoundException) {
                LogUtil.e(TAG, "getOrientation couldn't open: $uri", e)
            }
            return androidx.exifinterface.media.ExifInterface.ORIENTATION_UNDEFINED
        }

        /**
         * @param inputStream The stream to the image file.  Closed on completion
         * @return The exif orientation value for the image in the specified stream
         */
        @JvmStatic
        fun getOrientation(inputStream: InputStream?): Int {
            var orientation = androidx.exifinterface.media.ExifInterface.ORIENTATION_UNDEFINED
            if (inputStream != null) {
                try {
                    val exifInterface = androidx.exifinterface.media.ExifInterface(inputStream)
                    val orientationValue = exifInterface.getAttributeInt(
                        androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, -1
                    )
                    if (orientationValue != -1) {
                        orientation = orientationValue
                    }
                } catch (e: IOException) {
                    // If the image if GIF, PNG, or missing exif header, just use the defaults
                } finally {
                    try {
                        inputStream.close()
                    } catch (e: IOException) {
                        LogUtil.e(TAG, "getOrientation error closing input stream", e)
                    }
                }
            }
            return orientation
        }

        /**
         * Returns whether the resource is a GIF image.
         */
        @JvmStatic
        fun isGif(contentType: String?, contentUri: Uri): Boolean {
            if (TextUtils.equals(contentType, ContentType.IMAGE_GIF)) {
                return true
            }
            if (ContentType.isImageType(contentType)) {
                try {
                    val contentResolver = Factory.get().applicationContext
                        .contentResolver
                    val inputStream = contentResolver.openInputStream(contentUri)
                    return isGif(inputStream)
                } catch (e: Exception) {
                    LogUtil.w(TAG, "Could not open GIF input stream", e)
                }
            }
            // Assume anything with a non-image content type is not a GIF
            return false
        }

        /**
         * @param inputStream The stream to the image file. Closed on completion
         * @return Whether the image stream represents a GIF
         */
        @JvmStatic
        fun isGif(inputStream: InputStream?): Boolean {
            if (inputStream != null) {
                try {
                    inputStream.use { stream ->
                        val gifHeaderBytes = ByteArray(6)
                        val value = stream.read(gifHeaderBytes, 0, 6)
                        if (value == 6) {
                            return Arrays.equals(gifHeaderBytes, GIF87_HEADER) ||
                                Arrays.equals(gifHeaderBytes, GIF89_HEADER)
                        }
                    }
                } catch (e: IOException) {
                    return false
                }
            }
            return false
        }

        /**
         * Scales and center-crops a bitmap to the size passed in and returns the new bitmap.
         *
         * @param source Bitmap to scale and center-crop
         * @param newWidth destination width
         * @param newHeight destination height
         * @return Bitmap scaled and center-cropped bitmap
         */
        @JvmStatic
        fun scaleCenterCrop(source: Bitmap, newWidth: Int, newHeight: Int): Bitmap {
            val sourceWidth = source.width
            val sourceHeight = source.height

            // Compute the scaling factors to fit the new height and width, respectively.
            // To cover the final image, the final scaling will be the bigger
            // of these two.
            val xScale = newWidth.toFloat() / sourceWidth
            val yScale = newHeight.toFloat() / sourceHeight
            val scale = Math.max(xScale, yScale)

            // Now get the size of the source bitmap when scaled
            val scaledWidth = scale * sourceWidth
            val scaledHeight = scale * sourceHeight

            // Let's find out the upper left coordinates if the scaled bitmap
            // should be centered in the new size give by the parameters
            val left = (newWidth - scaledWidth) / 2
            val top = (newHeight - scaledHeight) / 2

            // The target rectangle for the new, scaled version of the source bitmap will now
            // be
            val targetRect = RectF(left, top, left + scaledWidth, top + scaledHeight)

            // Finally, we create a new bitmap of the specified size and draw our new,
            // scaled bitmap onto it.
            val dest = Bitmap.createBitmap(newWidth, newHeight, source.config!!)
            val canvas = Canvas(dest)
            canvas.drawBitmap(source, null, targetRect, null)

            return dest
        }

        /**
         *  The drawable can be a Nine-Patch. If we directly use the same drawable instance for each
         *  drawable of different sizes, then the drawable sizes would interfere with each other. The
         *  solution here is to create a new drawable instance for every time with the SAME
         *  ConstantState (i.e. sharing the same common state such as the bitmap, so that we don't have
         *  to recreate the bitmap resource), and apply the different properties on top (nine-patch
         *  size and color tint).
         *
         *  TODO: we are creating new drawable instances here, but there are optimizations that
         *  can be made. For example, message bubbles shouldn't need the mutate() call and the
         *  play/pause buttons shouldn't need to create new drawable from the constant state.
         */
        @JvmStatic
        fun getTintedDrawable(context: Context, drawable: Drawable, color: Int): Drawable {
            // For some reason occassionally drawables on JB has a null constant state
            val constantStateDrawable = drawable.constantState
            val retDrawable = if (constantStateDrawable != null)
                constantStateDrawable.newDrawable(context.resources).mutate()
            else
                drawable
            retDrawable.setColorFilter(color, PorterDuff.Mode.SRC_ATOP)
            return retDrawable
        }

        /**
         * Decodes image resource header and returns the image size.
         */
        @JvmStatic
        fun decodeImageBounds(context: Context, imageUri: Uri): Rect {
            val cr = context.contentResolver
            try {
                val inputStream = cr.openInputStream(imageUri)
                if (inputStream != null) {
                    try {
                        val options = BitmapFactory.Options()
                        options.inJustDecodeBounds = true
                        BitmapFactory.decodeStream(inputStream, null, options)
                        return Rect(0, 0, options.outWidth, options.outHeight)
                    } finally {
                        try {
                            inputStream.close()
                        } catch (e: IOException) {
                            // Do nothing.
                        }
                    }
                }
            } catch (e: FileNotFoundException) {
                LogUtil.e(TAG, "Couldn't open input stream for uri = $imageUri")
            }
            return Rect(0, 0, ImageRequest.UNSPECIFIED_SIZE, ImageRequest.UNSPECIFIED_SIZE)
        }
    }
}
