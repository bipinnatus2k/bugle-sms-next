package dev.bipinnatus.messaging.feature.conversation.port.util

import android.media.MediaMetadataRetriever
import android.net.Uri
import java.io.IOException

/**
 * 移植兼容:上游 `UriUtil.getMediaDurationMs`。其余 legacy 方法由适配层按需补。
 */
internal object UriUtil {
    fun getMediaDurationMs(uri: Uri): Int {
        val retriever = MediaMetadataRetrieverWrapper()

        return try {
            retriever.setDataSource(uri)
            retriever.extractInteger(MediaMetadataRetriever.METADATA_KEY_DURATION, 0)
        } catch (e: IOException) {
            LogUtil.e("UriUtil", "Unable to extract duration from media file: $uri (${e.message})")
            0
        } finally {
            retriever.release()
        }
    }
}
