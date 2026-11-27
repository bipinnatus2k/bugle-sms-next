package dev.bipinnatus.messaging.core.chatui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ③-r2 PT-S 一次性探针(交付删净):浮层重做要用的 m3 1.4.0 形参,**逐个编译 + 运行验过**。
 * 单独立一个文件,是为了让"某个形参不存在"的编译错不遮盖另一组的读数。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScratchOverlayStyleProbeTest {

    @get:Rule
    val compose = createComposeRule()

    /** PT-S1:`DropdownMenu` 的卡片形参 + `DropdownMenuItem` 的 leadingIcon 形参在不在。 */
    @Test
    fun probeS1_menuAndItemStyleParametersExist() {
        var expanded by mutableStateOf(false)
        val fired = mutableListOf<String>()
        compose.setContent {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier.testTag("s1_anchor").clickable { expanded = true },
                ) {
                    Text(text = "open")
                }
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 3.dp,
                    shadowElevation = 6.dp,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    DropdownMenuItem(
                        text = { Text(text = "s1 复制") },
                        onClick = { fired += "copy" },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                            )
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(text = "s1 多选") },
                        onClick = { fired += "multi" },
                        enabled = true,
                    )
                }
            }
        }
        compose.onNodeWithTag("s1_anchor").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("s1 复制").assertExists()
        compose.onNodeWithText("s1 复制").performClick()
        compose.waitForIdle()
        println("PT-S1 fired=$fired")
        assertTrue(fired.contains("copy"))
    }

    /** PT-S2:`surfaceContainerHigh` 这档色值在 m3 1.4.0 的 ColorScheme 里有没有。 */
    @Test
    fun probeS2_colorSchemeRolesUsedByTheRestyleResolve() {
        val seen = mutableListOf<String>()
        compose.setContent {
            val s = MaterialTheme.colorScheme
            seen += "primary=${s.primary}"
            seen += "onPrimary=${s.onPrimary}"
            seen += "secondaryContainer=${s.secondaryContainer}"
            seen += "onSecondaryContainer=${s.onSecondaryContainer}"
            seen += "primaryContainer=${s.primaryContainer}"
            seen += "onPrimaryContainer=${s.onPrimaryContainer}"
            seen += "surfaceVariant=${s.surfaceVariant}"
            seen += "onSurfaceVariant=${s.onSurfaceVariant}"
            seen += "surfaceContainerHigh=${s.surfaceContainerHigh}"
            seen += "surfaceContainer=${s.surfaceContainer}"
            seen += "outline=${s.outline}"
            Text(text = "s2 roles")
        }
        compose.waitForIdle()
        println("PT-S2 ${seen.joinToString(" ")}")
        assertTrue(seen.size == 11)
    }
}
