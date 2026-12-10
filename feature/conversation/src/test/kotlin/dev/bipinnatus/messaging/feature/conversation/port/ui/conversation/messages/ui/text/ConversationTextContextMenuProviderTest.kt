package dev.bipinnatus.messaging.feature.conversation.port.ui.conversation.messages.ui.text

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuComponent
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuData
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 自绘文本菜单 provider 的点击分发回归:平台菜单在 foundation 1.12.1 的
 * `onActionItemClicked` 是 stub(真机 Select message 无反应),自绘 popup 必须把
 * 项点击回调出去。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConversationTextContextMenuProviderTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `popup dispatches item clicks`() {
        val host = ConversationTextContextMenuHostState()
        val provider = ConversationTextContextMenuProvider(host)
        var selectedClicks = 0

        val item = TextContextMenuItem(
            key = "select-message",
            label = "Select message",
            leadingIcon = 0,
        ) {
            selectedClicks++
        }
        val data = TextContextMenuData(components = listOf<TextContextMenuComponent>(item))

        compose.setContent {
            Box {
                LaunchedEffect(provider) {
                    provider.showTextContextMenu(FakeProvider(data))
                }
                ConversationTextContextMenuPopup(host = host)
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Select message").performClick()
        compose.waitForIdle()

        assertEquals(1, selectedClicks)
    }

    private class FakeProvider(
        private val data: TextContextMenuData,
    ) : TextContextMenuDataProvider {
        override fun position(destinationCoordinates: LayoutCoordinates): Offset = Offset.Zero

        override fun contentBounds(destinationCoordinates: LayoutCoordinates): Rect = Rect.Zero

        override fun data(): TextContextMenuData = data
    }
}
