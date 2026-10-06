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
package dev.bipinnatus.messaging.feature.contactpicker

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import kotlinx.coroutines.flow.Flow

/**
 * 静态列表分页源(S10/T10.3 测试替身,conversationlist/conversation 模块同款):
 * 把固定 List 以分页形态供给 Pager/collectAsLazyPagingItems,单页全量,支持
 * Refresh/Append 切片。
 */
class StaticPagingSource<T : Any>(private val items: List<T>) : PagingSource<Int, T>() {
    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, T> {
        val start = params.key ?: 0
        val end = (start + params.loadSize).coerceAtMost(items.size)
        return PagingSource.LoadResult.Page(
            data = items.subList(start, end),
            prevKey = if (start == 0) null else start,
            nextKey = if (end < items.size) end else null,
        )
    }

    override fun getRefreshKey(state: PagingState<Int, T>): Int? = null
}

/** 固定 List → PagingData 流(测试替身;每次收集新代际、新源,与生产 Pager 同构)。 */
fun <T : Any> staticPagedFlow(items: List<T>, pageSize: Int = 10): Flow<PagingData<T>> =
    Pager(PagingConfig(pageSize = pageSize, enablePlaceholders = false)) {
        StaticPagingSource(items)
    }.flow
