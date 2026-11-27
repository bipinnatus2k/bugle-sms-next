package dev.bipinnatus.messaging.core.chatui

import android.content.res.Resources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuComponent
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuData
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSeparator
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEach
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ③-r2 PT-T 一次性探针(交付删净):要交付的**那只自绘 provider** 的两块地基——
 *  1. 项集能不能**就地渲染进浮层自己的那一个窗口**(而不是再开第二个 popup,那会让
 *     "点外关闭"互相把对方关掉);
 *  2. 默认项带的 `leadingIcon` 是**框架 drawable id**(PT-A7 读数 16843538 / 16843646),
 *     `painterResource(id)` 在本工具链能不能解析。解析不了就只能画文字项。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScratchInlineContextMenuProbeTest {

    @get:Rule
    val compose = createComposeRule()

    /** 交付形状的最小等价物:provider 只置状态,菜单在同一个 `DropdownMenu` 里就地渲染。 */
    private class InlineProvider : TextContextMenuProvider {
        var components: List<TextContextMenuComponent>? by mutableStateOf(null)
            private set
        var opens = 0
        private var session: TextContextMenuSession? = null
        private val closed = Channel<Unit>()

        override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
            opens++
            val localSession =
                object : TextContextMenuSession {
                    override fun close() {
                        closed.trySend(Unit)
                    }
                }
            session = localSession
            components = dataProvider.data().components
            try {
                closed.receive()
            } finally {
                components = null
                session = null
            }
        }

        fun invoke(item: TextContextMenuItem) {
            val localSession = session ?: return
            item.onClick(localSession)
        }
    }

    private class FakeData(private val data: TextContextMenuData) : TextContextMenuDataProvider {
        override fun position(destinationCoordinates: LayoutCoordinates): Offset = Offset.Zero

        override fun contentBounds(destinationCoordinates: LayoutCoordinates): Rect = Rect.Zero

        override fun data(): TextContextMenuData = data
    }

    /** PT-T1:项集就地渲染进同一个窗口 —— 正文节点 + 选择菜单项 + 浮层动作项同时在场。 */
    @Test
    fun probeT1_selectionItemsRenderInlineInTheSameWindow() {
        val provider = InlineProvider()
        val fired = mutableListOf<String>()
        val selectionData = TextContextMenuData(
            components = listOf(
                TextContextMenuItem(key = Any(), label = "t1 Copy", leadingIcon = 0) { fired += "sys-copy" },
                TextContextMenuItem(key = Any(), label = "t1 Select all", leadingIcon = 0) {
                    fired += "sys-select-all"
                },
                TextContextMenuSeparator,
            ),
        )
        var expanded by mutableStateOf(false)

        compose.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.testTag("t1_anchor").clickable { expanded = true }) {
                    Text(text = "open")
                }
                LaunchedEffect(provider) { provider.showTextContextMenu(FakeData(selectionData)) }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    SelectionContainer {
                        Text(text = "t1 body text", modifier = Modifier.testTag("t1_body"))
                    }
                    provider.components?.fastForEach { component ->
                        when (component) {
                            is TextContextMenuItem -> DropdownMenuItem(
                                text = { Text(text = component.label) },
                                onClick = { provider.invoke(component) },
                            )
                            else -> HorizontalDivider()
                        }
                    }
                    DropdownMenuItem(
                        text = { Text(text = "t1 浮层动作") },
                        onClick = { fired += "overlay-action" },
                    )
                }
            }
        }
        compose.onNodeWithTag("t1_anchor").performClick()
        compose.waitForIdle()

        compose.onNodeWithTag("t1_body").assertExists()
        compose.onNodeWithText("t1 Copy").assertExists()
        compose.onNodeWithText("t1 Select all").assertExists()
        compose.onNodeWithText("t1 浮层动作").assertExists()
        compose.onNodeWithText("t1 Copy").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("t1 浮层动作").performClick()
        compose.waitForIdle()
        println(
            "PT-T1 opens=${provider.opens} fired=$fired bodyStillFindable=" +
                "${runCatching { compose.onNodeWithTag("t1_body").assertExists() }.isSuccess}",
        )
        assertTrue(fired.contains("sys-copy") && fired.contains("overlay-action"))
    }

    /** PT-T2:框架 drawable id 能不能被 `painterResource` 解析(PT-A7 读到的那两个数)。 */
    @Test
    fun probeT2_frameworkDrawableIdsResolveThroughPainterResource() {
        val copyId = 16843538
        val selectAllId = 16843646
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val names =
            listOf(copyId, selectAllId).joinToString(" ") { id ->
                "$id=${runCatching { Resources.getSystem().getResourceName(id) }.getOrElse { "unknown" }}"
            }
        var crash: String? = null
        compose.setContent {
            DropdownMenu(expanded = true, onDismissRequest = {}) {
                DropdownMenuItem(
                    text = { Text(text = "t2 item") },
                    onClick = {},
                    leadingIcon = {
                        Icon(
                            painter = painterResource(copyId),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                )
            }
        }
        runCatching { compose.waitForIdle() }
            .onFailure { crash = "${it::class.java.name}: ${it.message?.take(140)}" }
        runCatching { context.getString(android.R.string.copy) }
            .onFailure { crash = "$crash | getString=${it::class.java.simpleName}" }
        println(
            "PT-T2 crash=$crash names=$names copyLabel=${runCatching { context.getString(android.R.string.copy) }.getOrNull()} " +
                "selectAllLabel=${runCatching { context.getString(android.R.string.selectAll) }.getOrNull()}",
        )
        compose.onNodeWithText("t2 item").assertExists()
        assertEquals(null, crash)
    }
}
