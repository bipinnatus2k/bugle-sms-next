package dev.bipinnatus.messaging.core.data

import android.net.Uri
import dev.bipinnatus.messaging.core.domain.AvatarTile
import dev.bipinnatus.messaging.core.domain.avatarTilesOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 头像协议**往返测试**(规格 ②b §10.3,§5.6 的唯一正确性证明)。
 *
 * 解析器靠"外层按 `&` 切分、内层值整体是 percent-encoded"这一前提工作;那个前提是
 * `android.net.Uri` 的框架行为,注释里说多少遍都不算数。本类用与写侧
 * `SyncConversationOrchestrator.kt` 的 `createAvatarUri` **逐字同构**的
 * `Uri.Builder().scheme("messaging").authority("avatar").appendPath("g")`
 * `+ appendQueryParameter("p", …)` 造串,再喂给 `:core:domain` 的 [avatarTilesOf],
 * 断言成员逐一还原。它红 = 解析策略要改(例如改成整串扫描),**不得**靠放宽断言让它绿。
 *
 * 落 `:core:data` 是因为那里才有真的 `android.net.Uri`;解析器本身住在零 Android 的
 * `:core:domain`(规格 ②b D3)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AvatarProtocolRoundTripTest {

    /** 写侧 `individual()` 的 letter tile 分支:`.appendPath("l")` + `n` + `i`。 */
    private fun letterTile(name: String, identifier: String): String =
        Uri.Builder()
            .scheme(SCHEME)
            .authority(AUTHORITY)
            .appendPath("l")
            .appendQueryParameter("n", name)
            .appendQueryParameter("i", identifier)
            .build()
            .toString()

    /** 写侧的群聊分支:`.appendPath("g")` + 每个成员一条 `p`。 */
    private fun groupOf(vararg members: String): String {
        val builder = Uri.Builder().scheme(SCHEME).authority(AUTHORITY).appendPath("g")
        for (member in members) {
            builder.appendQueryParameter("p", member)
        }
        return builder.build().toString()
    }

    private fun tilesOf(icon: String?) = avatarTilesOf(icon, CONVERSATION_NAME)

    /**
     * 照片成员 + 首字母成员:两条 `p` 逐一还原,顺序即写侧顺序(D9)。
     * 照片成员在协议里**只有照片**(写侧的 `-> photo` 分支丢了姓名),所以还原出的
     * `name` 是 null——成员级解析没有会话名可用(§5.3 的"fallbackName 不参与")。
     */
    @Test
    fun groupOfPhotoAndLetterMembers_roundTrips() {
        val photo = "content://com.android.contacts/contacts/photo/1"
        val alice = letterTile(name = "Alice", identifier = "a")
        val group = groupOf(photo, alice)

        // 框架把内层串的 `:` `/` `?` `&` `=` 全编码了:成员串里的 `&i=` 在这一层是 `%26`,
        // 于是外层查询串按 `&` 切恰好得到两条 `p` —— 这就是 §5.6 要求证明的前提。
        assertTrue("inner separators must be percent-encoded: <$group>", group.contains("%26"))
        assertEquals(2, group.substringAfter('?').split('&').count { it.startsWith("p=") })

        assertEquals(
            listOf(
                AvatarTile(name = null, photoUri = photo),
                AvatarTile(name = "Alice", photoUri = null),
            ),
            tilesOf(group),
        )
    }

    /** 姓名里的空格与 `&` 各一例:编码后仍逐字还原(T13/T14 的真框架版)。 */
    @Test
    fun memberNameWithSpaceAndAmpersand_roundTrips() {
        val withSpace = letterTile(name = "Alice Smith", identifier = "lookup key 1")
        val withAmpersand = letterTile(name = "A&B", identifier = "b")
        val group = groupOf(withSpace, withAmpersand)

        assertEquals(
            listOf(
                AvatarTile(name = "Alice Smith", photoUri = null),
                AvatarTile(name = "A&B", photoUri = null),
            ),
            tilesOf(group),
        )
    }

    /**
     * D3 的表单解码陷阱:`+` 是号码的合法组成,解码后**不得**变成空格。
     *
     * 写侧对 `d` 型成员只发 `i=<号码>`,而 §5.4 T4 规定 `d` 型"无身份"(`i` 不参与渲染),
     * 所以 `d` 形态自身的往返结果里没有任何字符串可断言——这一条因此按两个出口来裁判:
     *  ① 框架确实把号码里的 `+` 编成了 `%2B`(串里没有裸 `+`),且 `d` 型成员往返后仍是
     *     "无身份"一格(没有因为解码而多出一格、也没有抛);
     *  ② 同一个号码值走 `l` 型的 `n` 时,解出来的姓名保持字面 `+`——既覆盖编码态 `%2B`,
     *     也覆盖存量库里**裸 `+`** 的形态(表单解码器会把后者换成空格)。
     */
    @Test
    fun plusInDestination_survivesDecoding() {
        val destinationTile = Uri.Builder()
            .scheme(SCHEME)
            .authority(AUTHORITY)
            .appendPath("d")
            .appendQueryParameter("i", "+8613800001111")
            .build()
            .toString()
        assertTrue("the framework must encode '+' as %2B: <$destinationTile>", destinationTile.contains("%2B"))

        val group = groupOf(destinationTile)
        assertEquals(listOf(AvatarTile(name = null, photoUri = null)), tilesOf(group))

        assertEquals(
            listOf(AvatarTile(name = "+8613800001111", photoUri = null)),
            tilesOf("messaging://avatar/l?n=%2B8613800001111&i=x"),
        )
        assertEquals(
            listOf(AvatarTile(name = "Bob+Smith", photoUri = null)),
            tilesOf("messaging://avatar/l?n=Bob+Smith&i=b"),
        )
    }

    private companion object {
        const val SCHEME = "messaging"
        const val AUTHORITY = "avatar"
        const val CONVERSATION_NAME = "Alice, Bob"
    }
}
