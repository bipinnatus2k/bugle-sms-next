package dev.bipinnatus.messaging.feature.conversation.port.util

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.IOException

/**
 * 移植兼容:上游 `MediaMetadataRetrieverWrapper`(81 行 Java)的 Kotlin 等价实现。
 *
 * 只保留页面实际使用的方法(`setDataSource` / `getFrameAtTime` / `extractInteger` /
 * `release`);数据源经 [PortAppContext] 取 ContentResolver,替代 legacy `Factory`。
 */
internal class MediaMetadataRetrieverWrapper {
    private val retriever = MediaMetadataRetriever()

    @Throws(IOException::class)
    fun setDataSource(uri: Uri) {
        val fd = PortAppContext.require().contentResolver.openAssetFileDescriptor(uri, "r")
            ?: throw IOException("openAssetFileDescriptor returned null for $uri")
        try {
            retriever.setDataSource(fd.fileDescriptor)
        } catch (e: RuntimeException) {
            release()
            throw IOException(e)
        } finally {
            fd.close()
        }
    }

    fun extractInteger(key: Int, defaultValue: Int): Int {
        val value = retriever.extractMetadata(key)
        return if (value.isNullOrEmpty()) defaultValue else value.toIntOrNull() ?: defaultValue
    }

    fun extractMetadata(key: Int): String? {
        return retriever.extractMetadata(key)
    }

    val frameAtTime: Bitmap?
        get() = retriever.getFrameAtTime()

    fun getFrameAtTime(timeUs: Long): Bitmap? {
        return retriever.getFrameAtTime(timeUs)
    }

    fun release() {
        try {
            retriever.release()
        } catch (e: RuntimeException) {
            LogUtil.e("MediaMetadataRetrieverWrapper", "release failed: ${e.message}")
        }
    }
}
