package dev.bipinnatus.messaging.feature.mediapicker

import org.junit.Assert.assertEquals
import org.junit.Test

/** 多选规则(纯逻辑;legacy 阈值语义见 MediaSelection KDoc)。 */
class MediaSelectionTest {

    private fun item(uri: String, contentType: String = "image/jpeg") =
        MediaPickerItem(uri, contentType)

    @Test
    fun acceptsUpToLimit_thenRejectsEleventh() {
        val selected = (1..10).map { item("content://img/$it") }
        assertEquals(
            MediaSelection.AddResult.TooManyAttachments,
            MediaSelection.canAdd(selected, item("content://img/11")),
        )
    }

    @Test
    fun acceptsNine_thenTenthAccepted() {
        val selected = (1..9).map { item("content://img/$it") }
        assertEquals(
            MediaSelection.AddResult.Accepted,
            MediaSelection.canAdd(selected, item("content://img/10")),
        )
    }

    @Test
    fun rejectsDuplicateUri() {
        val selected = listOf(item("content://img/1"))
        assertEquals(
            MediaSelection.AddResult.Duplicate,
            MediaSelection.canAdd(selected, item("content://img/1")),
        )
    }

    @Test
    fun acceptsFirstVideo_rejectsSecond() {
        // 首个视频入空集 → 接受。
        assertEquals(
            MediaSelection.AddResult.Accepted,
            MediaSelection.canAdd(emptyList(), item("content://v/1", "video/mp4")),
        )
        // 已有 1 视频:legacy MmsUtils.MAX_VIDEO_ATTACHMENT_COUNT = 1 → 拒。
        val one = listOf(item("content://v/1", "video/mp4"))
        assertEquals(
            MediaSelection.AddResult.TooManyVideos,
            MediaSelection.canAdd(one, item("content://v/2", "video/mp4")),
        )
    }

    @Test
    fun countLimitGatesBeforeVideoLimit() {
        // 10 张图 + 第 11 项是视频:总数门先生效(旧 reachedLimit 判定在前)。
        val selected = (1..10).map { item("content://img/$it") }
        assertEquals(
            MediaSelection.AddResult.TooManyAttachments,
            MediaSelection.canAdd(selected, item("content://v/1", "video/mp4")),
        )
    }

    @Test
    fun videoPlusImages_mixedBatchRespectsBothGates() {
        // 已满(1 视频 + 9 图 = 10):总数门优先(旧 addOnePendingAttachment 的
        // reachedLimit 先判),图和视频都被总数门拒。
        val selected = listOf(item("content://v/1", "video/mp4")) +
            (1..9).map { item("content://img/$it") }
        assertEquals(
            MediaSelection.AddResult.TooManyAttachments,
            MediaSelection.canAdd(selected, item("content://img/10")),
        )
        assertEquals(
            MediaSelection.AddResult.TooManyAttachments,
            MediaSelection.canAdd(selected, item("content://v/2", "video/mp4")),
        )
        // 未满(1 视频 + 8 图):视频门独立生效。
        val notFull = listOf(item("content://v/1", "video/mp4")) +
            (1..8).map { item("content://img/$it") }
        assertEquals(
            MediaSelection.AddResult.TooManyVideos,
            MediaSelection.canAdd(notFull, item("content://v/2", "video/mp4")),
        )
    }

    @Test
    fun clipToAcceptable_dropsDuplicates_andClipsAtLimit() {
        val selected = listOf(item("content://img/1"))
        val candidates = listOf(
            item("content://img/1"), // 重复 → 丢
            item("content://img/2"),
            item("content://img/3"),
        )
        val accepted = MediaSelection.clipToAcceptable(selected, candidates)
        assertEquals(
            listOf(item("content://img/2"), item("content://img/3")),
            accepted,
        )
    }

    @Test
    fun clipToAcceptable_stopsAtLimit() {
        val selected = emptyList<MediaPickerItem>()
        val candidates = (1..15).map { item("content://img/$it") }
        val accepted = MediaSelection.clipToAcceptable(selected, candidates)
        assertEquals(MediaSelection.MAX_ATTACHMENTS, accepted.size)
    }

    @Test
    fun isVideo_prefixSemantics() {
        assertEquals(true, MediaSelection.isVideo("video/mp4"))
        assertEquals(false, MediaSelection.isVideo("image/jpeg"))
        assertEquals(false, MediaSelection.isVideo("audio/3gpp"))
    }
}
