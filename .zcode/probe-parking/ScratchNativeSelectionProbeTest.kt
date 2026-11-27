package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuComponent
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ③-r2 PT-C 一次性探针:**长按选择这条链在 `@GraphicsMode(NATIVE)` 下还打不死 Robolectric 吗?**
 *
 * PT-A1/A2/A4 三次实测都在长按 `SelectionContainer` 正文时炸在
 * `android.widget.Magnifier$InternalPopupWindow`(`Surface.isValid()` / `Surface.destroy()` on null),
 * 但 PT-A4 同时证明了炸之前 `LocalTextContextMenuToolbarProvider` **已经收到 `showTextContextMenu`**,
 * 也就是项集是可观测量。这一条只问一件事:换 NATIVE 图形模式后手势路能不能活下来 ——
 * 活下来 ③-r2 才有"选中 → 系统菜单出现 → 项集含我们的项"这条真锁。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScratchNativeSelectionProbeTest {

    @get:Rule
    val compose = createComposeRule()

    private class RecordingProvider : TextContextMenuProvider {
        var shown = 0
        var components: List<TextContextMenuComponent> = emptyList()

        override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
            shown++
            components = dataProvider.data().components
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun probeC1_longPressSelectionSurvivesNativeGraphics() {
        val previous = ComposeFoundationFlags.isNewContextMenuEnabled
        ComposeFoundationFlags.isNewContextMenuEnabled = true
        val provider = RecordingProvider()
        try {
            compose.setContent {
                Box(modifier = Modifier.fillMaxSize()) {
                    CompositionLocalProvider(
                        LocalTextContextMenuToolbarProvider provides provider,
                    ) {
                        SelectionContainer {
                            Text(text = "native selectable body", modifier = Modifier.testTag("native_body"))
                        }
                    }
                }
            }
            compose.waitForIdle()

            var crash: String? = null
            try {
                compose.onNodeWithTag("native_body").performTouchInput { longClick() }
                compose.waitForIdle()
            } catch (t: Throwable) {
                crash = "${t::class.java.name}: ${t.message?.take(140)}"
            }
            println(
                "PT-C1 crash=$crash shown=${provider.shown} components=" +
                    provider.components.joinToString { it.toString() },
            )
        } finally {
            ComposeFoundationFlags.isNewContextMenuEnabled = previous
        }
    }
}
