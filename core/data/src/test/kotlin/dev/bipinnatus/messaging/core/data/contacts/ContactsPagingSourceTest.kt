package dev.bipinnatus.messaging.core.data.contacts

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.testing.asSnapshot
import dev.bipinnatus.messaging.core.domain.ContactEntry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S10/T10.3:自写 ContentResolver 分页源的窗口推进(行装载经构造注入,纯 JVM 可测;
 * LIMIT 参数的真实透传由 ContactsContract 提供方契约保证,Robolectric 侧不假造)。
 * 占位符元数据(itemsBefore/After)为快滚条 × paging 修复的锚(与消息流同解)。
 */
class ContactsPagingSourceTest {

    private fun rows(count: Long) = (1..count).map {
        ContactEntry(it, "lk-$it", "n$it", "+8610000$it", null)
    }

    @Test
    fun load_pagesFollowOffsetWindowing_shortPageEnds() = runTest {
        val all = rows(5)
        val source = ContactsPagingSource { offset, limit ->
            ContactPage(all.drop(offset).take(limit), total = all.size)
        }

        val first = source.load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 2, placeholdersEnabled = false),
        ) as PagingSource.LoadResult.Page
        assertEquals(listOf(1L, 2L), first.data.map { it.contactId })
        assertEquals(2, first.nextKey)

        val second = source.load(
            PagingSource.LoadParams.Append(key = first.nextKey!!, loadSize = 2, placeholdersEnabled = false),
        ) as PagingSource.LoadResult.Page
        assertEquals(listOf(3L, 4L), second.data.map { it.contactId })
        assertEquals(4, second.nextKey)

        val third = source.load(
            PagingSource.LoadParams.Append(key = second.nextKey!!, loadSize = 2, placeholdersEnabled = false),
        ) as PagingSource.LoadResult.Page
        assertEquals(listOf(5L), third.data.map { it.contactId })
        assertNull("短页 = 尽头", third.nextKey)
    }

    @Test
    fun load_fillsPlaceholderMetadata_fromOffsetAndTotal() = runTest {
        // 快滚条适配:itemsBefore = offset,itemsAfter = total − offset − 行数——
        // presenter 由此还原全量行数,thumb 分母不随分页加载进度漂移。
        val all = rows(10)
        val source = ContactsPagingSource { offset, limit ->
            ContactPage(all.drop(offset).take(limit), total = all.size)
        }

        val first = source.load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 4, placeholdersEnabled = true),
        ) as PagingSource.LoadResult.Page
        assertEquals(0, first.itemsBefore)
        assertEquals(6, first.itemsAfter)

        val append = source.load(
            PagingSource.LoadParams.Append(key = first.nextKey!!, loadSize = 4, placeholdersEnabled = true),
        ) as PagingSource.LoadResult.Page
        assertEquals(4, append.itemsBefore)
        assertEquals(2, append.itemsAfter)
    }

    @Test
    fun load_shortPage_clampsItemsAfterToZero() = runTest {
        // 短页 = 尽头:total 由 offset+行数推得,itemsAfter 归零(防御负值)。
        val source = ContactsPagingSource { offset, limit ->
            val window = rows(5).drop(offset).take(limit)
            ContactPage(window, total = offset + window.size)
        }

        val page = source.load(
            PagingSource.LoadParams.Refresh(key = 4, loadSize = 6, placeholdersEnabled = true),
        ) as PagingSource.LoadResult.Page
        assertEquals(1, page.data.size)
        assertEquals(4, page.itemsBefore)
        assertEquals(0, page.itemsAfter)
        assertNull(page.nextKey)
    }

    @Test
    fun refreshKey_returnsAnchorOffset_directly() {
        // OFFSET 源任意键都是合法起点(S10 复审定案):refresh 直接回锚 anchorPosition,
        // 从该行起重开窗口——向上滚动无缺口,与 prevKey=null 的"无 Prepend"配套。
        val source = ContactsPagingSource { _, _ -> ContactPage(emptyList(), total = 0) }
        val state = PagingState(
            pages = listOf(
                PagingSource.LoadResult.Page<Int, ContactEntry>(
                    data = rows(2), prevKey = null, nextKey = 2,
                ),
            ),
            anchorPosition = 130,
            config = PagingConfig(pageSize = 60),
            leadingPlaceholderCount = 0,
        )
        assertEquals(130, source.getRefreshKey(state))
    }

    @Test
    fun refreshKey_nullWithoutAnchor() {
        val source = ContactsPagingSource { _, _ -> ContactPage(emptyList(), total = 0) }
        val state = PagingState(
            pages = emptyList<PagingSource.LoadResult.Page<Int, ContactEntry>>(),
            anchorPosition = null,
            config = PagingConfig(pageSize = 60),
            leadingPlaceholderCount = 0,
        )
        assertNull(source.getRefreshKey(state))
    }

    @Test
    fun jumpingSupported_trueForOffsetSource() {
        // jumpThreshold 的配套契约(PagingSource.open val,缺 true 即收集期 IAE)。
        assertTrue(sourceFor(rows(1)).jumpingSupported)
    }

    @Test
    fun jumpThresholdConfig_collectsThroughPager_regressionForDeviceCrash() = runTest {
        // 真机回归锚(d03c2a6b 引入 jumpThreshold 后选人页启动即 IAE 崩):
        // PagingConfig.jumpThreshold 要求 PagingSource.jumpingSupported=true,该 require
        // 在 PageFetcherSnapshot **收集期**才触发——直接调 load 的单测测不到,必须经
        // Pager 全链路收集。消息流的 Room LimitOffsetPagingSource 自带 true(2.8.5),
        // 本源是手写 OFFSET 源,必须显式声明。
        val all = rows(30)
        val flow = Pager(
            config = PagingConfig(
                pageSize = 10,
                enablePlaceholders = true,
                jumpThreshold = 5 * 10,
            ),
            pagingSourceFactory = { sourceFor(all) },
        ).flow
        val snapshot = flow.asSnapshot()
        assertEquals(30, snapshot.size)
    }

    private fun sourceFor(all: List<ContactEntry>) = ContactsPagingSource { offset, limit ->
        ContactPage(all.drop(offset).take(limit), total = all.size)
    }
}
