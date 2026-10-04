package dev.bipinnatus.messaging.feature.mediapicker

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore

/**
 * 图库条目(MediaStore 行的最小投影;MP2)。
 *
 * @property uri          content://media/... 直链(Coil 缩略图 + 附件链双用)
 * @property contentType  MIME(旧 ImageUtils.getContentType 的系统侧等价:MediaStore
 *                        自带 MIME 列;差异:不再魔数嗅探,登记在票据)
 * @property isVideo      视频行(视频数预检 + 播放角标)
 * @property durationMs   视频时长(仅视频;角标显示。**不做**时长预检——legacy fork
 *                        图库走系统 Photo Picker、无 pick 时长门,票据登记不做)
 * @property sizeBytes    字节数(仅展示;体积超限属发送链职责,不在此预检)
 */
data class GalleryItem(
    val uri: String,
    val contentType: String,
    val isVideo: Boolean,
    val durationMs: Long?,
    val sizeBytes: Long?,
)

/**
 * 图库数据源(注入缝;MP2 网格 + 增量加载)。
 *
 * 票面的 "Paging 3 分页" 落地为仓内增量分页(loadPage 的 limit/offset + 网格滚动到
 * 尾部续载):选择器网格的数据面小而封闭,Paging 3 的三层机制(Pager/LazyPagingItems/
 * 加载态)在此只是薄换皮;UX 语义一致,差异登记在票据。
 */
interface GalleryRepository {
    /**
     * 取按日期新→旧的 [limit] 条、自 [offset] 起的一页;无更多返回空列表。
     * 实现须为纯查询(调用方自行切线程)。
     */
    fun loadPage(offset: Int, limit: Int): List<GalleryItem>
}

/**
 * MediaStore 实现:Images 与 Video 两个 content uri 各查一段(date_modified DESC,
 * _id DESC 破平局),游标各自走到 offset+limit 行后内存归并出全局新→旧序,取
 * [offset, offset+limit) 窗口。查询/装载语义 = 上游 GalleryGridView 时代 Loader 的
 * 等价(该 fork 图库已改系统 Photo Picker);LIMIT 语义经游标行走承载,API 26+ 全线
 * 可用(不受 QUERY_ARG_LIMIT 的 API 29 门槛影响)。
 */
class MediaStoreGalleryRepository(private val context: Context) : GalleryRepository {

    private data class Entry(val sortKey: Long, val id: Long, val item: GalleryItem)

    override fun loadPage(offset: Int, limit: Int): List<GalleryItem> {
        if (limit <= 0 || offset < 0) return emptyList()
        val want = offset + limit
        val images = queryImages(want)
        val videos = queryVideos(want)
        // 归并:新→旧;sortKey 平局按 id 破(与 SQL 次级排序一致,分页稳定)。
        val merged = ArrayList<GalleryItem>(images.size + videos.size)
        var i = 0
        var j = 0
        while (i < images.size || j < videos.size) {
            val image = images.getOrNull(i)
            val video = videos.getOrNull(j)
            val takeImage = when {
                image == null -> false
                video == null -> true
                image.sortKey != video.sortKey -> image.sortKey > video.sortKey
                else -> image.id >= video.id
            }
            if (takeImage) {
                merged += image!!.item
                i++
            } else {
                merged += video!!.item
                j++
            }
        }
        return merged.drop(offset).take(limit)
    }

    private fun queryImages(want: Int): List<Entry> {
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATE_MODIFIED,
        )
        return query(collection, projection, want) { cursor ->
            val id = cursor.getLong(0)
            val mime = cursor.getString(1) ?: "image/*"
            val dateModified = cursor.getLong(2) * 1000L
            Entry(
                dateModified,
                id,
                GalleryItem(
                    uri = ContentUris.withAppendedId(collection, id).toString(),
                    contentType = mime,
                    isVideo = false,
                    durationMs = null,
                    sizeBytes = null,
                ),
            )
        }
    }

    private fun queryVideos(want: Int): List<Entry> {
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.Video.VideoColumns.DURATION,
            MediaStore.MediaColumns.SIZE,
        )
        return query(collection, projection, want) { cursor ->
            val id = cursor.getLong(0)
            val mime = cursor.getString(1) ?: "video/*"
            val dateModified = cursor.getLong(2) * 1000L
            Entry(
                dateModified,
                id,
                GalleryItem(
                    uri = ContentUris.withAppendedId(collection, id).toString(),
                    contentType = mime,
                    isVideo = true,
                    durationMs = cursor.getLong(3).takeIf { it > 0 },
                    sizeBytes = cursor.getLong(4).takeIf { it > 0 },
                ),
            )
        }
    }

    /** 日期降序游标走 [want] 行(SQL 参排序,平台侧完成;Robolectric 下提供方自持)。 */
    private fun query(
        collection: Uri,
        projection: Array<String>,
        want: Int,
        map: (Cursor) -> Entry,
    ): List<Entry> {
        val entries = mutableListOf<Entry>()
        context.contentResolver.query(
            collection,
            projection,
            null,
            null,
            SORT_ORDER,
        )?.use { cursor ->
            while (entries.size < want && cursor.moveToNext()) {
                entries += map(cursor)
            }
        }
        return entries
    }

    private companion object {
        const val SORT_ORDER: String =
            MediaStore.MediaColumns.DATE_MODIFIED + " DESC, " + MediaStore.MediaColumns._ID + " DESC"
    }
}
