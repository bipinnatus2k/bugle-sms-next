package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuDropdownProvider
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ③-r2 PT-D 一次性探针(交付删净)。
 *
 * **本类必须单独一次 gradle 运行**(`--tests` 只留它):只有没人写过 flag 的 JVM 里读到的
 * 才是工件默认值——同套件里 PT-A4 会临时改这个全局 flag 再还原,顺序不受我们控制。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScratchContextMenuDefaultProbeTest {

    @get:Rule
    val compose = createComposeRule()

    /** PT-D1:工件默认的上下文菜单 flag(未有人写过它)。 */
    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun probeD1_contextMenuFlagDefaults() {
        println(
            "PT-D1 isNewContextMenuEnabled(default)=${ComposeFoundationFlags.isNewContextMenuEnabled} " +
                "isSmartSelectionEnabled=${ComposeFoundationFlags.isSmartSelectionEnabled}",
        )
        assertEquals(
            "foundation 1.12.1 androidMain 的 actual 是 `get() = true`:公开工件默认就走新菜单",
            true,
            ComposeFoundationFlags.isNewContextMenuEnabled,
        )
    }

    /** PT-D2:旧 `TextToolbar` 接口的全部方法名——它有没有"加项"的钩子。 */
    @Test
    fun probeD2_oldTextToolbarSurfaceHasNoItemHook() {
        val names = TextToolbar::class.java.methods.map { it.name }.sorted()
        println("PT-D2 TextToolbar methods=$names")
        assertFalse(
            "接口面只有 showMenu/hide/status,没有任何 add/item 形方法",
            names.any { it.contains("Item", ignoreCase = true) },
        )
    }

    /** PT-D3:两只 provider local 的默认值 = null ⇒ 平台默认由 `SelectionContainer` 自己在内部装上。 */
    @Test
    fun probeD3_providerLocalsDefaultToNull() {
        val seen = mutableListOf<String?>()
        compose.setContent {
            seen += "${LocalTextContextMenuToolbarProvider.current}"
            seen += "${LocalTextContextMenuDropdownProvider.current}"
            seen += "${LocalTextToolbar.current::class.java.name}"
            Text(text = "probe default locals")
        }
        compose.waitForIdle()
        println(
            "PT-D3 toolbarCurrent=${seen[0]} dropdownCurrent=${seen[1]} textToolbarDefault=${seen[2]}",
        )
        assertEquals("LocalTextContextMenuToolbarProvider 未提供时为 null", "null", seen[0])
        assertEquals("LocalTextContextMenuDropdownProvider 未提供时为 null", "null", seen[1])
    }

    /** PT-D4:`TextToolbarStatus` 的枚举面(旧路径唯一的状态观测点)。 */
    @Test
    fun probeD4_textToolbarStatusEnumSurface() {
        println("PT-D4 TextToolbarStatus=${TextToolbarStatus.entries.map { it.name }}")
        assertEquals(listOf("Shown", "Hidden"), TextToolbarStatus.entries.map { it.name })
    }
}
