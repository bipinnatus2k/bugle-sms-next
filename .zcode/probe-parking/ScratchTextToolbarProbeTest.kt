package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuComponent
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuData
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSeparator
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuDropdownProvider
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.util.fastForEach
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ③-r2 PT-A 一次性探针(G16 的形状:交付时删净)。
 *
 * 量的是"能不能测",不是"好不好看":
 *  1. `TextToolbar` 在 ui 1.12.1 有没有"往菜单里加项"的钩子;
 *  2. `SelectionContainer` 选中时到底交出哪几只回调(源码里 `SelectionManager` 只传 copy / selectAll);
 *  3. 长按选中这条**手势路**在本工具链走不走得通(magnifier 前科);
 *  4. 自定义 toolbar 经 `LocalTextToolbar` 提供后,popup 里的那份 `SelectionContainer` 认不认;
 *  5. 若改成"我们自己画菜单",这条形状有没有测试脸。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScratchTextToolbarProbeTest {

    @get:Rule
    val compose = createComposeRule()

    /** 只覆盖 5 参 `showMenu`:6 参重载在接口里有默认实现,会转调到 5 参(编译实测)。 */
    private class Recording : TextToolbar {
        var shows = 0
        var hides = 0
        var rect: Rect? = null
        var copy: (() -> Unit)? = null
        var paste: (() -> Unit)? = null
        var cut: (() -> Unit)? = null
        var selectAll: (() -> Unit)? = null
        override var status: TextToolbarStatus = TextToolbarStatus.Hidden
            private set

        override fun showMenu(
            rect: Rect,
            onCopyRequested: (() -> Unit)?,
            onPasteRequested: (() -> Unit)?,
            onCutRequested: (() -> Unit)?,
            onSelectAllRequested: (() -> Unit)?,
        ) {
            shows++
            this.rect = rect
            copy = onCopyRequested
            paste = onPasteRequested
            cut = onCutRequested
            selectAll = onSelectAllRequested
            status = TextToolbarStatus.Shown
        }

        override fun hide() {
            hides++
            status = TextToolbarStatus.Hidden
        }
    }

    @Composable
    private fun selectableBody(tag: String) {
        SelectionContainer {
            Text(text = "probe selectable body", modifier = Modifier.testTag(tag))
        }
    }

    /** PT-A1:根组合里长按可选正文——手势路本身能不能活(magnifier 会不会打死整轮)。 */
    @Test
    fun probeA1_longPressOnSelectableText() {
        val toolbar = Recording()
        compose.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalTextToolbar provides toolbar) {
                    selectableBody("root_selectable")
                }
            }
        }
        compose.waitForIdle()

        var crash: String? = null
        try {
            compose.onNodeWithTag("root_selectable").performTouchInput { longClick() }
            compose.waitForIdle()
        } catch (t: Throwable) {
            crash = "${t::class.java.name}: ${t.message?.take(120)}"
        }
        println(
            "PT-A1 crash=$crash shows=${toolbar.shows} hides=${toolbar.hides} status=${toolbar.status} " +
                "copy=${toolbar.copy != null} selectAll=${toolbar.selectAll != null} " +
                "paste=${toolbar.paste != null} cut=${toolbar.cut != null} rect=${toolbar.rect}",
        )
    }

    /** PT-A2:`DropdownMenu` 里的可选正文——locals 进不进得去 popup,菜单起不起得来。 */
    @Test
    fun probeA2_selectableTextInsideDropdownMenu() {
        val toolbar = Recording()
        var expanded by mutableStateOf(false)
        compose.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalTextToolbar provides toolbar) {
                    Box(modifier = Modifier.testTag("open_anchor").clickable { expanded = true }) {
                        Text(text = "open menu")
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        DropdownMenuItem(text = { Text("item one") }, onClick = {})
                        selectableBody("popup_selectable")
                    }
                }
            }
        }
        compose.onNodeWithTag("open_anchor").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("item one").assertExists()

        var crash: String? = null
        try {
            compose.onNodeWithTag("popup_selectable").performTouchInput { longClick() }
            compose.waitForIdle()
        } catch (t: Throwable) {
            crash = "${t::class.java.name}: ${t.message?.take(120)}"
        }
        println(
            "PT-A2 crash=$crash shows=${toolbar.shows} status=${toolbar.status} " +
                "copy=${toolbar.copy != null} selectAll=${toolbar.selectAll != null}",
        )
    }

    /**
     * PT-A3:**程序化**走 toolbar 这条路——把 `showMenu` 当入站事件,看"我们自画的菜单"有没有测试脸。
     * 这一条若绿,③-r2 的选择菜单面就有了不依赖手势的锁。
     */
    @Test
    fun probeA3_ownMenuDrivenByToolbarCallbackHasATestFace() {
        val toolbar = Recording()
        val fired = mutableListOf<String>()
        toolbar.copy = { fired += "copy" }
        toolbar.selectAll = { fired += "select-all" }
        val open = mutableStateOf(false)

        compose.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalTextToolbar provides toolbar) {
                    Text(text = "anchor")
                    DropdownMenu(expanded = open.value, onDismissRequest = { open.value = false }) {
                        DropdownMenuItem(text = { Text("menu Copy") }, onClick = { fired += "ui-copy" })
                        DropdownMenuItem(
                            text = { Text("menu SelectAll") },
                            onClick = { fired += "ui-select-all" },
                        )
                    }
                }
            }
        }
        // 不碰手势:直接喂 toolbar 的入站事件,等价于 SelectionManager 那一次调用。
        toolbar.showMenu(
            Rect(0f, 0f, 10f, 10f),
            { fired += "copy" },
            null,
            null,
            { fired += "select-all" },
        )
        open.value = true
        compose.waitForIdle()

        compose.onAllNodesWithText("menu ", substring = true).assertCountEquals(2)
        compose.onNodeWithText("menu Copy").performClick()
        compose.onNodeWithText("menu SelectAll").performClick()
        compose.waitForIdle()
        println("PT-A3 fired=$fired toolbarShows=${toolbar.shows}")
        assertTrue(fired.contains("ui-copy") && fired.contains("ui-select-all"))
    }

    /**
     * PT-A4:**新文本上下文菜单 API**(foundation 1.12.1 的 `ComposeFoundationFlags.isNewContextMenuEnabled`)
     * 这条路能不能编译、能不能在 Robolectric 里被观测到。
     *
     * 源码面(foundation 1.12.1 sources jar,不是记忆):
     *  - `CommonContextMenuArea(manager)` 里 `if (ComposeFoundationFlags.isNewContextMenuEnabled)`
     *    走 `ProvideDefaultPlatformTextContextMenuProviders`,否则走"no public APIs"的旧菜单;
     *  - `SelectionManager.updateSelectionToolbar()` 在 flag 为真时改调 `toolbarRequester.show()`,
     *    **不再**调 `textToolbar.showMenu(...)`;
     *  - 加项的公开面 = `Modifier.appendTextContextMenuComponents { item(key, label, leadingIcon, onClick) }`
     *    + 过滤面 `Modifier.filterTextContextMenuComponents { … }`;
     *  - 换外观的公开面 = `LocalTextContextMenuDropdownProvider` / `LocalTextContextMenuToolbarProvider`。
     */
    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun probeA4_newContextMenuFlagAndAppendItemApi() {
        val previous = ComposeFoundationFlags.isNewContextMenuEnabled
        ComposeFoundationFlags.isNewContextMenuEnabled = true
        try {
            val provider = RecordingProvider()
            val toolbar = Recording()
            compose.setContent {
                Box(modifier = Modifier.fillMaxSize()) {
                    CompositionLocalProvider(
                        LocalTextContextMenuToolbarProvider provides provider,
                        LocalTextContextMenuDropdownProvider provides provider,
                        LocalTextToolbar provides toolbar,
                    ) {
                        SelectionContainer(
                            modifier = Modifier.appendTextContextMenuComponents {
                                item(key = ProbeKey, label = "probe 多选") { /* onClick */ }
                            },
                        ) {
                            Text(text = "probe selectable body", modifier = Modifier.testTag("flag_selectable"))
                        }
                    }
                }
            }
            compose.waitForIdle()
            // 组合面先自证:flag 打开后 SelectionContainer 仍能挂上,节点可命中。
            compose.onNodeWithTag("flag_selectable").assertExists()
            println(
                "PT-A4 composed ok. providerShown=${provider.shown} toolbarShows=${toolbar.shows} " +
                    "components=${provider.components.size}",
            )

            var crash: String? = null
            try {
                compose.onNodeWithTag("flag_selectable").performTouchInput { longClick() }
                compose.waitForIdle()
            } catch (t: Throwable) {
                crash = "${t::class.java.name}: ${t.message?.take(120)}"
            }
            println(
                "PT-A4 afterLongPress crash=$crash providerShown=${provider.shown} " +
                    "toolbarShows=${toolbar.shows} components=${provider.components.map { it.toString() }}",
            )
        } finally {
            ComposeFoundationFlags.isNewContextMenuEnabled = previous
        }
    }

    private data object ProbeKey

    /** 记录用的 provider:只想知道"菜单开没开、项集长什么样"。 */
    private class RecordingProvider : TextContextMenuProvider {
        var shown = 0
        var components: List<TextContextMenuComponent> = emptyList()

        override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
            shown++
            components = dataProvider.data().components
        }
    }

    /**
     * PT-A5:**默认 flag(不写它)**+ 我们的 provider,装在 `DropdownMenu` 弹窗**里**的
     * `SelectionContainer` 上——长按能不能走到 provider。
     *
     * 量的是"浮层改样式之后,选择菜单还接不接得上":m3 弹窗是独立 popup 窗口,
     * local 能不能穿进去、平台 ActionMode 会不会把 provider 顶掉,都在这里读。
     */
    @Test
    fun probeA5_providerInstalledAtRootReachesSelectionContainerInsideDropdownMenu() {
        val provider = RecordingProvider()
        var expanded by mutableStateOf(false)
        compose.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                CompositionLocalProvider(
                    LocalTextContextMenuToolbarProvider provides provider,
                    LocalTextContextMenuDropdownProvider provides provider,
                ) {
                    Box(modifier = Modifier.testTag("a5_anchor").clickable { expanded = true }) {
                        Text(text = "open menu")
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        DropdownMenuItem(text = { Text("a5 item") }, onClick = {})
                        selectableBody("a5_popup_selectable")
                    }
                }
            }
        }
        compose.onNodeWithTag("a5_anchor").performClick()
        compose.waitForIdle()

        var crash: String? = null
        try {
            compose.onNodeWithTag("a5_popup_selectable").performTouchInput { longClick() }
            compose.waitForIdle()
        } catch (t: Throwable) {
            crash = "${t::class.java.name}: ${t.message?.take(120)}"
        }
        println(
            "PT-A5 crash=$crash providerShown=${provider.shown} " +
                "components=${provider.components.map { it.toString() }}",
        )
    }

    /**
     * PT-A6:**自己画的菜单**由 provider 渲染 + 逐项派发 `onClick` 的形状有没有测试脸。
     *
     * 公开面(foundation 1.12.1 sources jar):`TextContextMenuData(components)` 构造公开、
     * `TextContextMenuItem(key, label, leadingIcon, onClick)` 构造公开、`TextContextMenuProvider`
     * / `TextContextMenuDataProvider` 接口公开。这里不碰手势:自己 `LaunchedEffect` 里调
     * provider,等价于 `SelectionManager` 那一次 `toolbarRequester.show()`。
     */
    @Test
    fun probeA6_ownProviderRendersComponentsAndDispatchesClicks() {
        val provider = MenuProvider()
        val fired = mutableListOf<String>()
        val data = TextContextMenuData(
            components = listOf(
                TextContextMenuItem(key = Any(), label = "a6 复制") { fired += "copy" },
                TextContextMenuItem(key = Any(), label = "a6 全选") { fired += "select-all" },
                TextContextMenuSeparator,
                TextContextMenuItem(key = ProbeKey, label = "a6 多选") { fired += "multi"; close() },
            ),
        )

        compose.setContent {
            LaunchedEffect(Unit) { provider.showTextContextMenu(FakeDataProvider(data)) }
            val components = provider.components
            DropdownMenu(expanded = components != null, onDismissRequest = { provider.close() }) {
                components?.fastForEach { component ->
                    if (component is TextContextMenuItem) {
                        DropdownMenuItem(
                            text = { Text(component.label) },
                            onClick = { provider.invoke(component) },
                        )
                    } else {
                        DropdownMenuItem(text = { Text("a6 分隔") }, onClick = {})
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("a6 复制").assertExists()
        compose.onNodeWithText("a6 多选").assertExists()
        // 不关菜单的项:onClick 落地,菜单仍在。
        compose.onNodeWithText("a6 复制").performClick()
        compose.waitForIdle()
        val stillOpen = provider.components != null
        compose.onNodeWithText("a6 全选").assertExists()
        // 关菜单的项:onClick 收到 session 接收者,close() 让 provider 挂起的协程返回。
        compose.onNodeWithText("a6 多选").performClick()
        compose.waitForIdle()
        val menuGoneAfterClose = provider.components == null
        println(
            "PT-A6 opens=${provider.opens} fired=$fired stillOpenAfterNonClosingClick=$stillOpen " +
                "menuGoneAfterClose=$menuGoneAfterClose componentsAfterClose=${provider.components}",
        )
        assertTrue(fired.contains("copy") && fired.contains("multi"))
        assertTrue("onClick 不调 close() 时菜单必须留着", stillOpen)
        assertTrue("session.close() 必须让菜单收起", menuGoneAfterClose)
    }

    /**
     * PT-A7:对照 A5——**同一形状但不在 popup 里**,默认 flag(不写它)、也不 append。
     * 若这里项集非空而 A5 为空,那"菜单里没项"就是 m3 弹窗窗口造成的,不是 flag 也不是手势路。
     */
    @Test
    fun probeA7_rootCompositionControlForEmptyComponentsInPopup() {
        val provider = RecordingProvider()
        compose.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                CompositionLocalProvider(
                    LocalTextContextMenuToolbarProvider provides provider,
                    LocalTextContextMenuDropdownProvider provides provider,
                ) {
                    selectableBody("a7_root_selectable")
                }
            }
        }
        compose.waitForIdle()
        var crash: String? = null
        try {
            compose.onNodeWithTag("a7_root_selectable").performTouchInput { longClick() }
            compose.waitForIdle()
        } catch (t: Throwable) {
            crash = "${t::class.java.name}: ${t.message?.take(120)}"
        }
        println(
            "PT-A7 crash=$crash providerShown=${provider.shown} " +
                "components=${provider.components.map { it.toString() }}",
        )
    }

    /** 自绘菜单的 provider:挂起直到 session 关闭(照 internal 的 BasicTextContextMenuProvider 的形状)。 */
    private class MenuProvider : TextContextMenuProvider {
        var opens = 0
        var components: List<TextContextMenuComponent>? by mutableStateOf(null)
        private val closed = Channel<Unit>()
        private var session: TextContextMenuSession? = null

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
            closed.receive()
            components = null
            session = null
        }

        fun invoke(item: TextContextMenuItem) {
            val localSession = session ?: return
            item.onClick(localSession)
        }

        fun close() {
            session?.close()
        }
    }

    /** 手搓的 data provider:只有 `data()` 被我们的菜单读到,另两只给常量。 */
    private class FakeDataProvider(private val data: TextContextMenuData) : TextContextMenuDataProvider {
        override fun position(destinationCoordinates: LayoutCoordinates): Offset = Offset.Zero

        override fun contentBounds(destinationCoordinates: LayoutCoordinates): Rect = Rect.Zero

        override fun data(): TextContextMenuData = data
    }
}
