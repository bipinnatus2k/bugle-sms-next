package dev.bipinnatus.messaging.core.data.contacts

import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import dev.bipinnatus.messaging.core.domain.ContactEntry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * S10/T10.3:自写 ContentResolver 分页源的窗口推进(行装载经构造注入,纯 JVM 可测;
 * LIMIT 参数的真实透传由 ContactsContract 提供方契约保证,Robolectric 侧不假造)。
 */
class ContactsPagingSourceTest {

    private fun rows(count: Long) = (1..count).map {
        ContactEntry(it, "lk-$it", "n$it", "+8610000$it", null)
    }

    @Test
    fun load_pagesFollowOffsetWindowing_shortPageEnds() = runTest {
        val all = rows(5)
        val source = ContactsPagingSource { offset, limit -> all.drop(offset).take(limit) }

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
    fun refreshKey_returnsAnchorOffset_directly() {
        // OFFSET 源任意键都是合法起点(S10 复审定案):refresh 直接回锚 anchorPosition,
        // 从该行起重开窗口——向上滚动无缺口,与 prevKey=null 的"无 Prepend"配套。
        val source = ContactsPagingSource { _, _ -> emptyList() }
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
        val source = ContactsPagingSource { _, _ -> emptyList() }
        val state = PagingState(
            pages = emptyList<PagingSource.LoadResult.Page<Int, ContactEntry>>(),
            anchorPosition = null,
            config = PagingConfig(pageSize = 60),
            leadingPlaceholderCount = 0,
        )
        assertNull(source.getRefreshKey(state))
    }
}
