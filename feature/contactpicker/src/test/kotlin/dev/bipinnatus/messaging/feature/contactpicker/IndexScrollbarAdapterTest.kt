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

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * IndexScrollbarAdapter 不变量(2026-10-10 联系人快滚条漂移修复的锚):进度轴定义在
 * 行号空间——scrollOffset 恒 = 首可见行号(整数,零估算 → 零漂移),scrollTo 与之
 * 互逆,越界钳到 [0, total−1]。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IndexScrollbarAdapterTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun offsetTracksIndex_scrollToIsInverse() {
        val listState = arrayOf<LazyListState?>(null)
        composeRule.setContent {
            MaterialTheme {
                val state = rememberLazyListState()
                listState[0] = state
                LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
                    items(count = 120, key = { it }) { index ->
                        Text(text = "row $index", modifier = Modifier.height(60.dp))
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val adapter = IndexScrollbarAdapter(listState[0]!!)
        val total = listState[0]!!.layoutInfo.totalItemsCount
        assertTrue("测试前提:列表可滚(total=$total)", total == 120)

        // 顶部:offset = 0。
        assertEquals(0.0, adapter.scrollOffset, 0.0)

        // scrollTo 半程 → 首可见行号即目标;scrollOffset 与之互逆(零漂移不变量)。
        composeRule.runOnIdle { runBlocking { adapter.scrollTo(60.0) } }
        composeRule.waitForIdle()
        assertEquals(60.0, adapter.scrollOffset, 0.0)

        // scrollTo 越界 → 钳到尾部(首个可见 = total − 可见行数)。
        composeRule.runOnIdle { runBlocking { adapter.scrollTo(adapter.contentSize + 999) } }
        composeRule.waitForIdle()
        val visible = listState[0]!!.layoutInfo.visibleItemsInfo.size
        assertEquals((total - visible).toDouble(), adapter.scrollOffset, 0.0)
    }
}
