/*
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
package com.android.messaging.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.VectorDrawable
import android.net.Uri
import android.text.TextUtils
import androidx.core.content.res.ResourcesCompat
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.android.messaging.R
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import androidx.core.graphics.createBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.abs

/**
 * S7b:旧 datamodel.media 解码管线(26 文件)删除后,通知面(BugleNotifications)的
 * 同步位图装载收拢于此——fetch/decode/降采样由 Coil 承载,字母瓦片/默认头像回退渲染
 * 1:1 移植自被删 AvatarRequest.renderLetterTile / renderDefaultAvatar / getBackgroundColor。
 *
 * 线程契约同位:旧 MediaResourceManager.requestMediaResourceSync 入口断言非主线程并
 * 阻塞调用线程直至解码完成;阻塞门面 loadXxxBlocking 以 runBlocking 承载(通知构建
 * 本就运行于后台执行器),suspend 核心统一调度到 Dispatchers.Default。Coil 的
 * execute 自带 fetch/decode 调度、后台线程安全,无需 Main。任何装载失败一律记日志
 * 返 null(旧 requestMediaResourceSync 的 catch→null 语义),通知构建不因坏附件崩溃。
 *
 * Coil 请求纪律:.allowHardware(false) 双必需——通知位图需跨进程序列化,且圆裁后处理
 * 走软件 Canvas(硬件位图不可绘制到软件 canvas);.size(...) 降采样到界内即止,通知
 * 图标不要求与旧 inSampleSize 逐像素同位。返回位图归调用者所有,旧 refcount
 * (getBitmap→createBitmap 拷贝/release)的舞步不再需要。
 */
object NotificationImages {
    private const val SCALING_FACTOR = 1.33f

    /**
     * 通知头像装载(旧 AvatarRequestDescriptor(uri,w,h[,cropToCircle]) + AvatarRequest
     * 决策树同位):本地资源 uri → Coil 解码;失败 → getFallbackUri ?: DEFAULT_BACKGROUND_
     * AVATAR 回退;非本地 uri(合成字母瓦片 uri)直接渲染不解码。cropToCircle 时经
     * ImageUtils.drawBitmapWithCircleOnCanvas 圆裁(bg=0/stroke=0 → 纯圆裁,与旧
     * postProcessOnBitmapResourceLoaded 的 fillBackground=(bg!=0) 逐参同位)。
     */
    suspend fun loadAvatar(
        context: Context,
        avatarUri: Uri,
        width: Int,
        height: Int,
        cropToCircle: Boolean,
    ): Bitmap = withContext(Dispatchers.Default) {
        val isLocalResourceUri = UriUtil.isLocalResourceUri(avatarUri) ||
            AvatarUriUtil.TYPE_LOCAL_RESOURCE_URI == AvatarUriUtil.getAvatarType(avatarUri)
        var bitmap: Bitmap? = null
        if (isLocalResourceUri) {
            // 旧 AvatarRequest.getInputStreamForResource:包装 uri 经 getPrimaryUri 取真实资源。
            val targetUri = if (UriUtil.isLocalResourceUri(avatarUri)) {
                avatarUri
            } else {
                AvatarUriUtil.getPrimaryUri(avatarUri) ?: avatarUri
            }
            bitmap = decodeBitmap(context, targetUri, width, height)
            if (bitmap == null) {
                LogUtil.w(
                    LogUtil.BUGLE_IMAGE_TAG,
                    "NotificationImages: failed to load local avatar resource, " +
                        "switching to fallback rendering"
                )
            }
        }

        if (bitmap == null) {
            var generatedUri = avatarUri
            if (isLocalResourceUri) {
                // 本地资源失败,退到回退 uri;未提供则用默认背景头像(旧分支逐行同位)。
                generatedUri = AvatarUriUtil.getFallbackUri(avatarUri)
                    ?: AvatarUriUtil.DEFAULT_BACKGROUND_AVATAR
            }
            bitmap = if (AvatarUriUtil.TYPE_LETTER_TILE_URI ==
                AvatarUriUtil.getAvatarType(generatedUri)
            ) {
                renderLetterTile(
                    context,
                    AvatarUriUtil.getName(generatedUri),
                    width,
                    height,
                    AvatarUriUtil.getIdentifier(generatedUri),
                )
            } else {
                renderDefaultAvatar(
                    context,
                    width,
                    height,
                    AvatarUriUtil.getIdentifier(generatedUri),
                )
            }
        }

        if (cropToCircle) circleCrop(bitmap, width, height) else bitmap
    }

    /**
     * 联系人 display_photo 装载(旧 requestContactDisplayPhoto 同位:纯解码,无回退,
     * uri 为 null 或失败一律返 null,由调用方决定是否降级)。
     */
    suspend fun loadContactDisplayPhoto(
        context: Context,
        photoUri: Uri?,
        width: Int,
        height: Int,
    ): Bitmap? = withContext(Dispatchers.Default) {
        if (photoUri == null) null else decodeBitmap(context, photoUri, width, height)
    }

    /**
     * 附件大图装载(旧 UriImageRequestDescriptor 降采样至 wear 尺寸 / VideoThumbnailRequest
     * 全帧 同位分流):图片走 Coil;.size 降采样;视频走 MediaMetadataRetriever 全帧
     * (旧描述符 desiredSize=UNSPECIFIED,不降采样)。
     */
    suspend fun loadAttachment(
        context: Context,
        attachmentUri: Uri,
        isVideo: Boolean,
        width: Int,
        height: Int,
    ): Bitmap? = withContext(Dispatchers.Default) {
        if (isVideo) {
            var bitmap: Bitmap? = null
            val retriever = MediaMetadataRetrieverWrapper()
            try {
                retriever.setDataSource(attachmentUri)
                bitmap = retriever.getFrameAtTime()
            } catch (e: Exception) {
                LogUtil.e(TAG, "Failed to load video thumbnail for " + attachmentUri, e)
            } finally {
                retriever.release()
            }
            bitmap
        } else {
            decodeBitmap(context, attachmentUri, width, height)
        }
    }

    // ---- 阻塞门面(旧 requestMediaResourceSync 同位:断言非主线程,阻塞至装载完成) ----

    @JvmStatic
    fun loadAvatarBlocking(
        context: Context,
        avatarUri: Uri,
        width: Int,
        height: Int,
        cropToCircle: Boolean,
    ): Bitmap? {
        Assert.isNotMainThread()
        return runBlocking { loadAvatar(context, avatarUri, width, height, cropToCircle) }
    }

    @JvmStatic
    fun loadContactDisplayPhotoBlocking(
        context: Context,
        photoUri: Uri?,
        width: Int,
        height: Int,
    ): Bitmap? {
        Assert.isNotMainThread()
        return runBlocking { loadContactDisplayPhoto(context, photoUri, width, height) }
    }

    @JvmStatic
    fun loadAttachmentBlocking(
        context: Context,
        attachmentUri: Uri,
        isVideo: Boolean,
        width: Int,
        height: Int,
    ): Bitmap? {
        Assert.isNotMainThread()
        return runBlocking { loadAttachment(context, attachmentUri, isVideo, width, height) }
    }

    // ---- 内部 ----

    /**
     * Coil 同步解码:失败(ErrorResult/异常)一律返 null。allowHardware(false) 与
     * software 解码保证产物可入通知与后续软件 Canvas 后处理。
     */
    private suspend fun decodeBitmap(
        context: Context,
        uri: Uri,
        width: Int,
        height: Int,
    ): Bitmap? {
        return try {
            val request = ImageRequest.Builder(context)
                .data(uri)
                .size(width, height)
                .allowHardware(false)
                .build()
            val result = SingletonImageLoader.get(context).execute(request)
            if (result is SuccessResult) result.image.toBitmap() else null
        } catch (e: Exception) {
            if (e is CancellationException) {
                currentCoroutineContext().ensureActive()
            }
            LogUtil.e(TAG, "Failed to decode image for $uri", e)
            null
        }
    }

    /**
     * 旧 ImageRequest.postProcessOnBitmapResourceLoaded 同位:目标位图取期望尺寸,
     * 源位图经 shader fit-to-circle 绘入;bg/stroke 均为 0(通知路径默认值)→
     * fillBackground=false、无描边,纯圆裁。
     */
    private fun circleCrop(source: Bitmap, width: Int, height: Int): Bitmap {
        val target = createBitmap(width, height)
        val dest = RectF(0f, 0f, width.toFloat(), height.toFloat())
        val src = RectF(0f, 0f, source.width.toFloat(), source.height.toFloat())
        ImageUtils.drawBitmapWithCircleOnCanvas(source, Canvas(target), src, dest, null, false, 0, 0)
        return target
    }

    /**
     * 字母瓦片(旧 AvatarRequest.renderLetterTile 逐行同位,含 (width/2) 的 int 截断)。
     * name 为 null 时旧 Java 代码在 substring 处必然 NPE,Kotlin 以 !! 显式化同一路径。
     */
    private fun renderLetterTile(
        context: Context,
        name: String?,
        width: Int,
        height: Int,
        identifier: String?,
    ): Bitmap {
        // toUpperCase(locale) 的 Kotlin 直接替代是 uppercase(locale)(同 locale 规则;
        // 无参 uppercase() 是 invariant locale,语义不同)——保持 Java 期默认 locale 同位。
        val firstCharString = name!!.substring(0, 1).uppercase(Locale.getDefault())
        val halfWidth = (width / 2).toFloat()
        val halfHeight = (height / 2).toFloat()
        val minOfWidthAndHeight = width.coerceAtMost(height)
        val bitmap = createTileBitmap(context, width, height, identifier)
        val resources = context.resources
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        paint.color = resources.getColor(R.color.letter_tile_font_color)
        val letterToTileRatio = resources.getFraction(R.dimen.letter_to_tile_ratio, 1, 1)
        paint.textSize = letterToTileRatio * minOfWidthAndHeight

        val textBound = Rect()
        paint.getTextBounds(firstCharString, 0, 1, textBound)

        val canvas = Canvas(bitmap)
        val xOffset = halfWidth - textBound.centerX()
        val yOffset = halfHeight - textBound.centerY()
        canvas.drawText(firstCharString, xOffset, yOffset, paint)
        return bitmap
    }

    /**
     * 默认背景头像(旧 AvatarRequest.renderDefaultAvatar 逐行同位:ic_person_light ×
     * 1.33f 居中;非 VectorDrawable 时旧 Java 强转必然 CCE,as 保持同一路径)。
     */
    private fun renderDefaultAvatar(
        context: Context,
        width: Int,
        height: Int,
        identifier: String?,
    ): Bitmap {
        val bitmap = createTileBitmap(context, width, height, identifier)
        val canvas = Canvas(bitmap)
        val defaultPerson = ResourcesCompat.getDrawable(
            context.resources, R.drawable.ic_person_light, context.theme,
        ) as VectorDrawable
        val dstWidth = (defaultPerson.intrinsicWidth * SCALING_FACTOR).coerceAtMost(width.toFloat())
        val dstHeight = (defaultPerson.intrinsicHeight * SCALING_FACTOR).coerceAtMost(height.toFloat())

        canvas.translate((width - dstWidth) / 2, (height - dstHeight) / 2)
        defaultPerson.setBounds(0, 0, dstWidth.toInt(), dstHeight.toInt())
        defaultPerson.draw(canvas)
        return bitmap
    }

    /** 瓦片底色位图(旧位图池 createOrReuseBitmap(w,h,bgColor) 的预填底色语义)。 */
    private fun createTileBitmap(
        context: Context,
        width: Int,
        height: Int,
        identifier: String?,
    ): Bitmap {
        val bitmap = createBitmap(width, height)
        bitmap.eraseColor(getTileBackgroundColor(context, identifier))
        return bitmap
    }

    /**
     * 瓦片底色(旧 AvatarRequest.getBackgroundColor 逐行同位):identifier 哈希取
     * letter_tile_colors(受 R.bool.contact_colors 门控),否则 primary_color。
     * 旧 TypedArray 随请求常驻不回收,此处按调用获取+recycle(取值语义不变)。
     */
    private fun getTileBackgroundColor(context: Context, identifier: String?): Int {
        val resources = context.resources
        if (!TextUtils.isEmpty(identifier) && resources.getBoolean(R.bool.contact_colors)) {
            val colors = resources.obtainTypedArray(R.array.letter_tile_colors)
            try {
                val index = abs(identifier!!.hashCode()) % colors.length()
                return colors.getColor(index, resources.getColor(R.color.primary_color))
            } finally {
                colors.recycle()
            }
        }
        return resources.getColor(R.color.primary_color)
    }

    private const val TAG = LogUtil.BUGLE_IMAGE_TAG
}
