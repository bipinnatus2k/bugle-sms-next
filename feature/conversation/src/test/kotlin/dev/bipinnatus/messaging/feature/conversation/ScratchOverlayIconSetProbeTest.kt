package dev.bipinnatus.messaging.feature.conversation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.ui.graphics.vector.ImageVector
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * ③-r2 PT-F1 一次性探针(交付删净):浮层五项要用的图标名**逐个编译实测**。
 *
 * `:core:chatui` 只有 material-icons-**core**(③-r2 实测:`Icons.Filled.ContentCopy` 在那边
 * `Unresolved reference 'ContentCopy'`),而 `:feature:conversation` 有 extended
 * (`build.gradle.kts` 的 `libs.androidx.compose.material.icons.extended`)。图标由调用点传进
 * 组件,所以本票只允许使用**这一条实测存在**的名字。
 */
class ScratchOverlayIconSetProbeTest {

    @Test
    fun probeF1_theFiveIconSymbolsUsedByTheOverlayResolve() {
        val named: List<Pair<String, ImageVector>> = listOf(
            "select" to Icons.Filled.SelectAll,
            "select-alt" to Icons.Filled.CheckCircle,
            "select-alt2" to Icons.Filled.Done,
            "copy" to Icons.Filled.ContentCopy,
            "details" to Icons.Filled.Info,
            "delete" to Icons.Filled.DeleteOutline,
            "forward" to Icons.AutoMirrored.Filled.Forward,
        )
        println("PT-F1 resolved=" + named.joinToString(",") { it.first })
        assertEquals(7, named.size)
    }
}
