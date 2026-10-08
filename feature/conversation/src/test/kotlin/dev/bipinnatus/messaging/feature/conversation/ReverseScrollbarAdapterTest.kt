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
package dev.bipinnatus.messaging.feature.conversation

import io.github.oikvpqya.compose.fastscroller.ScrollbarAdapter
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * ReverseScrollbarAdapter 的方向翻转不变量(fastscroll + reverseLayout 修复的锚):
 * 进度轴从"布局起点"(reverseLayout = 视觉底部 = 最新端)翻转为从顶(最旧端)度量,
 * scrollTo 对称取反,尺寸/视口原样透传。
 */
class ReverseScrollbarAdapterTest {

    /** 记录型替身:offset 可推,scrollTo 记流入参。 */
    private class FakeAdapter : ScrollbarAdapter {
        override var scrollOffset: Double = 0.0
        override var contentSize: Double = 1000.0
        override var viewportSize: Double = 400.0
        val scrollToInputs = mutableListOf<Double>()

        override suspend fun scrollTo(scrollOffset: Double) {
            scrollToInputs += scrollOffset
            this.scrollOffset = scrollOffset
        }
    }

    @Test
    fun scrollOffset_invertsAroundMax() {
        // max = 1000 − 400 = 600:delegate 0(布局起点 = 最新端)→ 适配器 600(顶)。
        val delegate = FakeAdapter()
        val adapter = ReverseScrollbarAdapter(delegate)

        delegate.scrollOffset = 0.0
        assertEquals(600.0, adapter.scrollOffset, 0.0)
        delegate.scrollOffset = 600.0
        assertEquals(0.0, adapter.scrollOffset, 0.0)
        delegate.scrollOffset = 150.0
        assertEquals(450.0, adapter.scrollOffset, 0.0)
    }

    @Test
    fun scrollTo_invertsAroundMax() = runTest {
        val delegate = FakeAdapter()
        val adapter = ReverseScrollbarAdapter(delegate)

        adapter.scrollTo(450.0)

        assertEquals(listOf(150.0), delegate.scrollToInputs)
    }

    @Test
    fun sizes_passThrough() {
        val delegate = FakeAdapter()
        val adapter = ReverseScrollbarAdapter(delegate)

        assertEquals(1000.0, adapter.contentSize, 0.0)
        assertEquals(400.0, adapter.viewportSize, 0.0)
    }

    @Test
    fun degenerateContent_smallerThanViewport_clampsToZero() {
        // content < viewport 时 max 取 0(coerceAtLeast),进度轴不出现负值。
        val delegate = FakeAdapter()
        val adapter = ReverseScrollbarAdapter(delegate)
        delegate.contentSize = 300.0
        delegate.viewportSize = 400.0

        assertEquals(0.0, adapter.scrollOffset, 0.0)
    }
}
