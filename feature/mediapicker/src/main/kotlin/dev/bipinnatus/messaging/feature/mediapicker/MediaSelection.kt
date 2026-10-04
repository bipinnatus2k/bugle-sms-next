package dev.bipinnatus.messaging.feature.mediapicker

/**
 * 待发附件的最小引用面(与 :core:domain OutgoingAttachment 同形;本模块不依赖
 * domain,由会话屏做一一映射)。
 */
data class MediaPickerItem(
    val uri: String,
    val contentType: String,
)

/**
 * 多选规则(纯逻辑,Robolectric 可测)。阈值语义逐条对齐 legacy:
 *  - 附件总数上限 [MAX_ATTACHMENTS] = 10(旧 BugleGservicesKeys
 *    .MMS_ATTACHMENT_LIMIT_DEFAULT,DraftMessageData.getAttachmentLimit 的唯一来源;
 *    现代 MmsConfigStore 无附件数上限键,同源常量替代,差异已在票据登记);
 *    旧语义 "Never go over the limit"(DraftMessageData
 *    .addOnePendingAttachmentNoNotify:reachedLimit → 销毁不入队);
 *  - 同 uri 去重(旧 containsAttachment(pendingAttachment.getContentUri()) 同门);
 *  - 视频数上限 [MAX_VIDEOS] = 1(旧 MmsUtils.MAX_VIDEO_ATTACHMENT_COUNT = 1,
 *    DraftMessageData.CheckDraftForSendTask.onPreExecute 的
 *    RESULT_VIDEO_ATTACHMENT_LIMIT_EXCEEDED 门槛;旧在发送前检查,本面板在选择时
 *    即拦截,阈值同源、时机前移,差异已登记)。
 */
object MediaSelection {

    /** 旧 BugleGservicesKeys.MMS_ATTACHMENT_LIMIT_DEFAULT(BugleGservicesKeys.java:109)。 */
    const val MAX_ATTACHMENTS: Int = 10

    /** 旧 MmsUtils.MAX_VIDEO_ATTACHMENT_COUNT(MmsUtils.java:274)。 */
    const val MAX_VIDEOS: Int = 1

    /** 单项 tryAdd 的判定结果。 */
    sealed class AddResult {
        /** 接受:调用方应把该项加入待发集。 */
        data object Accepted : AddResult()

        /** 同 uri 已在选中集(旧去重门)。 */
        data object Duplicate : AddResult()

        /** 附件总数已达上限(旧 reachedLimit 门)。 */
        data object TooManyAttachments : AddResult()

        /** 视频数已达上限(旧 MAX_VIDEO_ATTACHMENT_COUNT 门)。 */
        data object TooManyVideos : AddResult()
    }

    /** 旧 MessagePartData.isVideo 同语义(contentType 前缀判定)。 */
    fun isVideo(contentType: String): Boolean = contentType.startsWith("video/")

    private fun isVideo(item: MediaPickerItem): Boolean = isVideo(item.contentType)

    /**
     * 判定 [item] 能否加入 [selected](不加不改动;副作用归调用方)。
     * 判定顺序与旧 DraftMessageData 一致:先去重、再总数上限、再视频上限
     * (旧 onPreExecute 的视频门在附件入队之后,此处前移为入队前拦截)。
     */
    fun canAdd(selected: List<MediaPickerItem>, item: MediaPickerItem): AddResult {
        if (selected.any { it.uri == item.uri }) return AddResult.Duplicate
        if (selected.size >= MAX_ATTACHMENTS) return AddResult.TooManyAttachments
        if (isVideo(item) && selected.count { isVideo(it) } >= MAX_VIDEOS) {
            return AddResult.TooManyVideos
        }
        return AddResult.Accepted
    }

    /**
     * 批量结果截断(文档/图库多选回调):逐项按 [canAdd] 判定,**接受的部分**返回;
     * 超限/重复项按旧 "Never go over the limit" 静默丢弃。
     */
    fun clipToAcceptable(
        selected: List<MediaPickerItem>,
        candidates: List<MediaPickerItem>,
    ): List<MediaPickerItem> {
        val accepted = mutableListOf<MediaPickerItem>()
        var current = selected
        for (candidate in candidates) {
            when (canAdd(current, candidate)) {
                AddResult.Accepted -> {
                    accepted += candidate
                    current = current + candidate
                }
                else -> Unit
            }
        }
        return accepted
    }
}
