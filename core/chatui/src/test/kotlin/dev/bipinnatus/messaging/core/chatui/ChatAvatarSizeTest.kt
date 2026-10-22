package dev.bipinnatus.messaging.core.chatui

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.bipinnatus.messaging.core.designsystem.MessagingAvatarSize
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 度量契约测试(规格 ② 9.2)——本票的主证据。
 *
 * 断言对象只有一条:调用点经 `size =` 请求的直径,就是渲染出来的直径。旧头像组件把
 * 44/40dp 的请求覆盖成内部硬编码的 28/37dp,这几条用例就是那件事的反证。
 * 断言一律走 `assertWidthIsEqualTo` / `assertHeightIsEqualTo`(按节点自身 density 换算,
 * 容差 0.5dp),不手写 px 换算、不断言像素或颜色。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatAvatarSizeTest {

    @get:Rule
    val compose = createComposeRule()

    private fun assertAvatarSize(
        name: String?,
        photoUri: String?,
        size: Dp,
    ) {
        compose.setContent {
            ChatAvatar(
                name = name,
                photoUri = photoUri,
                size = size,
                modifier = Modifier.testTag("avatar"),
            )
        }
        compose.onNodeWithTag("avatar")
            .assertWidthIsEqualTo(size)
            .assertHeightIsEqualTo(size)
    }

    /** B2 镂空首字母圆盘 @ list 档。 */
    @Test
    fun listTierIsHonouredForInitials() {
        assertAvatarSize(name = "Ada Lovelace", photoUri = null, size = MessagingAvatarSize.list)
        compose.onNodeWithTag("avatar")
            .assertWidthIsEqualTo(44.dp)
            .assertHeightIsEqualTo(44.dp)
    }

    /** B2 镂空首字母圆盘 @ picker 档。 */
    @Test
    fun pickerTierIsHonouredForInitials() {
        assertAvatarSize(name = "Ada Lovelace", photoUri = null, size = MessagingAvatarSize.picker)
        compose.onNodeWithTag("avatar")
            .assertWidthIsEqualTo(40.dp)
            .assertHeightIsEqualTo(40.dp)
    }

    /** B2 镂空首字母圆盘 @ chip 档(规格 ② 新增档,18dp)。 */
    @Test
    fun chipTierIsHonouredForInitials() {
        assertAvatarSize(name = "Ada Lovelace", photoUri = null, size = MessagingAvatarSize.chip)
        compose.onNodeWithTag("avatar")
            .assertWidthIsEqualTo(18.dp)
            .assertHeightIsEqualTo(18.dp)
    }

    /** B3 通用人像字形:旧实现这里会缩成 28dp,现必须停在请求档。 */
    @Test
    fun numberNameKeepsRequestedSize() {
        assertAvatarSize(name = "+86 139 6000 3000", photoUri = null, size = MessagingAvatarSize.list)
        compose.onNodeWithTag("avatar")
            .assertWidthIsEqualTo(44.dp)
            .assertHeightIsEqualTo(44.dp)
    }

    /** B3 通用人像字形(name 为 null)。 */
    @Test
    fun nullNameKeepsRequestedSize() {
        assertAvatarSize(name = null, photoUri = null, size = MessagingAvatarSize.list)
        compose.onNodeWithTag("avatar")
            .assertWidthIsEqualTo(44.dp)
            .assertHeightIsEqualTo(44.dp)
    }

    /**
     * B1 照片分支:Robolectric 下 Coil 解析不了这个 URI,落在 loading 还是 error 槽
     * **不确定**,所以只断言外框度量、不断言渲染了哪一种(规格 ② 9.2 末注)。
     */
    @Test
    fun photoBranchKeepsRequestedSizeEvenWhenLoadCannotResolve() {
        assertAvatarSize(
            name = "Ada Lovelace",
            photoUri = "content://unresolvable/avatar.png",
            size = MessagingAvatarSize.picker,
        )
        compose.onNodeWithTag("avatar")
            .assertWidthIsEqualTo(40.dp)
            .assertHeightIsEqualTo(40.dp)
    }
}
