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
package dev.bipinnatus.messaging.feature.conversationlist

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.bipinnatus.messaging.core.domain.Participant
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 冒烟:拉黑列表屏在 Robolectric + Compose 下可渲染(S7a P3):行 = 名字 + UNBLOCK 提示
 * (旧 blocked_participant_list_item_view 结构),点行即解拉黑(旧
 * BlockedParticipantListItemView.java:39),空态(已装载)触发 onEmptyList(旧 finish 语义)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BlockedParticipantsScreenSmokeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun participant(id: String, name: String) = Participant(
        id = id,
        normalizedDestination = "+86130000000$id",
        displayDestination = null,
        fullName = name,
        subscriptionId = -2,
        blocked = true,
    )

    @Test
    fun rendersRows_andUnblocksOnRowClick() {
        val unblocked = mutableListOf<String>()
        composeRule.setContent {
            BlockedParticipantsScreen(
                state = BlockedParticipantsUiState(
                    loaded = true,
                    items = listOf(participant("1", "Alice"), participant("2", "Bob")),
                ),
                onUnblock = { unblocked += it.id },
                onEmptyList = {},
                onBack = {},
            )
        }

        composeRule.onNodeWithText("Alice").assertExists()
        composeRule.onNodeWithText("Bob").assertExists()
        composeRule.onNodeWithTag("blocked_participant_1").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("1"), unblocked)
    }

    @Test
    fun loadedEmptyStateTriggersEmptyCallback() {
        var emptyFired = false
        composeRule.setContent {
            BlockedParticipantsScreen(
                state = BlockedParticipantsUiState(loaded = true, items = emptyList()),
                onUnblock = {},
                onEmptyList = { emptyFired = true },
                onBack = {},
            )
        }
        composeRule.waitForIdle()
        assertEquals(true, emptyFired)
    }
}
