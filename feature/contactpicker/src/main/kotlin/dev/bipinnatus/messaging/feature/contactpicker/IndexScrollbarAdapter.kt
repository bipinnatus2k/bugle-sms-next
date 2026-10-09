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

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.oikvpqya.compose.fastscroller.ScrollbarAdapter
import kotlin.math.roundToInt

/**
 * 行号比例制快滚条适配器(联系人列表专用;2026-10-10 漂移二轮修复)。
 *
 * fastscroller 自带的 LazyListScrollbarAdapter 以 `可见行平均高度 × 总行数` 估算
 * contentSize——选人页有矮分节标题(常联系人/全部联系人)与姓名可换行的变高行,
 * 滚动中平均行高随可见内容重算,contentSize 漂移 → thumb 反复重定位(真机"滚动
 * 漂移")。占位符(行数分母稳定)治不了这个平均高度项。
 *
 * 本适配器把进度轴定义在**行号空间**而非像素空间:scrollOffset = 首可见行号,
 * contentSize = 总行数(占位符下 = 全量,稳定),viewportSize = 可见行数——
 * thumb 几何仍是库的标准映射(thumbSize = track × visible/total),但三个输入
 * 全是整数计数,无任何估算项,**零漂移**。跳转 scrollTo = scrollToItem(行号),
 * 未装载区域由 paging 的 jumpThreshold + anchor refresh 环绕落点装载。
 */
internal class IndexScrollbarAdapter(
    private val listState: LazyListState,
) : ScrollbarAdapter {

    override val scrollOffset: Double
        get() = listState.layoutInfo.visibleItemsInfo.firstOrNull()?.index?.toDouble() ?: 0.0

    override val contentSize: Double
        get() = listState.layoutInfo.totalItemsCount.toDouble()

    override val viewportSize: Double
        get() = listState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1).toDouble()

    override suspend fun scrollTo(scrollOffset: Double) {
        val total = listState.layoutInfo.totalItemsCount
        if (total <= 0) return
        listState.scrollToItem(scrollOffset.roundToInt().coerceIn(0, total - 1))
    }
}

/** [IndexScrollbarAdapter] 的 remember 面。 */
@Composable
internal fun rememberIndexScrollbarAdapter(listState: LazyListState): ScrollbarAdapter =
    remember(listState) { IndexScrollbarAdapter(listState) }
