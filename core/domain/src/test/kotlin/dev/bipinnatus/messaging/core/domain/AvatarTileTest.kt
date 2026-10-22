package dev.bipinnatus.messaging.core.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * 头像协议解析器的形态表测试(规格 ②b §10.1)。
 *
 * §5.4 的 T1–T16 **逐条**一个用例(每条的 KDoc 标了自己在 §5.4 表的行号),再加 R-P1 的
 * 多字节用例与 §10.1 的两条总数性,共 20 个。
 * 纯 JUnit4:本模块零 Android,`icon` 列的协议串在这里永远是手写字面量——真 `Uri.Builder`
 * 造串的往返证明在 `:core:data` 的 `AvatarProtocolRoundTripTest`(§5.6/§10.3)。
 */
class AvatarTileTest {

    private fun tilesOf(icon: String?) = avatarTilesOf(icon, CONVERSATION_NAME)

    /** T1:`icon` 为 null 时保留会话名首字母兜底(与迁移前的渲染结果等价)。 */
    @Test
    fun nullIconFallsBackToConversationName() {
        assertEquals(listOf(AvatarTile(name = CONVERSATION_NAME, photoUri = null)), tilesOf(null))
    }

    /** T1:`icon` 为空串/纯空白同样落会话名兜底,不当照片串传下去。 */
    @Test
    fun blankIconFallsBackToConversationName() {
        for (icon in listOf("", "   ")) {
            assertEquals(
                "blank icon must fall back to the conversation name: <$icon>",
                listOf(AvatarTile(name = CONVERSATION_NAME, photoUri = null)),
                tilesOf(icon),
            )
        }
    }

    /** T2:裸照片 uri(1:1 会话的主形态)原样交给图片加载器。 */
    @Test
    fun barePhotoUriPassesThroughUnchanged() {
        val photo = "$CONTACTS/photo/9"
        assertEquals(listOf(AvatarTile(name = CONVERSATION_NAME, photoUri = photo)), tilesOf(photo))
    }

    /** T3:`l` 型只出姓名,`i`(lookupKey)不参与渲染。 */
    @Test
    fun letterTileYieldsNameWithoutPhoto() {
        assertEquals(listOf(AvatarTile(name = "Alice", photoUri = null)), tilesOf("$AV/l?n=Alice&i=alice-key"))
    }

    /** T4:`d` 型的 `i` 是号码/email,按"无身份"处理(不拿它当姓名出首字母)。 */
    @Test
    fun destinationTileYieldsNoIdentity() {
        assertEquals(listOf(AvatarTile(name = null, photoUri = null)), tilesOf("$AV/d?i=%2B8613800001111"))
    }

    /**
     * T5:`r` 包装形态——`m` 是照片,`f` 兜底 tile 的姓名就是本成员的兜底姓名。
     * 写侧若用 `Uri.Builder` 则 `f` 是 percent-encoded 的;存量手写串里也见过未编码的形态,
     * 两种读法都必须还原出 "Bob"(外层按 `&` 切分时,未编码的内层 `&i=b` 会被切掉,余下的
     * `f` 值仍是完整可解析的 `l` 型串)。
     */
    @Test
    fun resourceTilePairsPhotoWithFallbackName() {
        val photo = "$CONTACTS/photo/1"
        val bobTile = "$AV/l?n=Bob&i=b"
        assertEquals(
            listOf(AvatarTile(name = "Bob", photoUri = photo)),
            tilesOf("$AV/r?m=$photo&f=messaging%3A%2F%2Favatar%2Fl%3Fn%3DBob%26i%3Db"),
        )
        assertEquals(listOf(AvatarTile(name = "Bob", photoUri = photo)), tilesOf("$AV/r?m=$photo&f=$bobTile"))
        // T5 末注:`f` 为 d 型时没有姓名可用 → null。
        assertEquals(
            listOf(AvatarTile(name = null, photoUri = photo)),
            tilesOf("$AV/r?m=$photo&f=messaging%3A%2F%2Favatar%2Fd%3Fi%3D%2B861000"),
        )
    }

    /** T6:`r` 缺 `f` 时不臆造会话名(成员级没有 fallbackName 可用)。 */
    @Test
    fun resourceTileWithoutFallbackYieldsPhotoOnly() {
        val photo = "$CONTACTS/photo/1"
        assertEquals(listOf(AvatarTile(name = null, photoUri = photo)), tilesOf("$AV/r?m=$photo"))
    }

    /**
     * T7(主用例):群聊按 `p` 的出现顺序逐个还原,每个 `p` 先解码再做**成员级**解析。
     * 裸照片成员的名字是 null 而不是会话名——§5.3 明言群聊行 `fallbackName` 不参与,
     * §5.1 钉的成员级签名 `memberOf(raw: String)` 也没有它可用。
     */
    @Test
    fun groupUriWithPhotoAndLetterMembersYieldsBoth() {
        val photo = "$CONTACTS/photo/9"
        val group = "$AV/g?p=" +
            "content%3A%2F%2Fcom.android.contacts%2Fcontacts%2Fphoto%2F9" +
            "&p=messaging%3A%2F%2Favatar%2Fl%3Fn%3DAlice%26i%3Dalice-key"
        assertEquals(
            listOf(
                AvatarTile(name = null, photoUri = photo),
                AvatarTile(name = "Alice", photoUri = null),
            ),
            tilesOf(group),
        )
    }

    /** T8:退化群聊(无 `p` / `p=` 空值)不返回空列表,落会话名兜底。 */
    @Test
    fun groupUriWithoutUsableMembersFallsBackToConversationName() {
        val fallback = listOf(AvatarTile(name = CONVERSATION_NAME, photoUri = null))
        assertEquals(fallback, tilesOf("$AV/g"))
        assertEquals(fallback, tilesOf("$AV/g?p="))
    }

    /** T9:解析器不截断——5 位成员全返回,截断是 UI 的 maxLayers(D6)。 */
    @Test
    fun groupUriKeepsEveryMemberWithoutTruncating() {
        val group = "$AV/g?" + (1..5).joinToString(separator = "&") { index ->
            "p=$AV%2Fl%3Fn%3DMember$index"
        }
        val tiles = tilesOf(group)
        assertEquals(5, tiles.size)
        assertEquals(
            listOf("Member1", "Member2", "Member3", "Member4", "Member5"),
            tiles.map { it.name },
        )
    }

    /** T10:`b` 是协议里的"无身份"背景盘。 */
    @Test
    fun backgroundTileYieldsNoIdentity() {
        assertEquals(listOf(AvatarTile(name = null, photoUri = null)), tilesOf("$AV/b"))
    }

    /** T11:SIM 选择器形态不该出现在 `conversations.icon`,落"无身份"而不是当照片去试。 */
    @Test
    fun subscriptionTileYieldsNoIdentity() {
        assertEquals(listOf(AvatarTile(name = null, photoUri = null)), tilesOf("$AV/s?i=1&c=-12345&s=true&g=false"))
    }

    /** T12:群聊套群聊只递归一层——解码后的成员仍是 `g` 型时不再进去。 */
    @Test
    fun nestedGroupMemberYieldsNoIdentity() {
        assertEquals(
            listOf(AvatarTile(name = null, photoUri = null)),
            tilesOf("$AV/g?p=$AV%2Fg%3Fp%3Dx"),
        )
    }

    /** T13:`%20` 必须还原成空格。 */
    @Test
    fun letterTileNameWithEncodedSpaceIsRestored() {
        assertEquals(listOf(AvatarTile(name = "Alice Smith", photoUri = null)), tilesOf("$AV/l?n=Alice%20Smith&i=a"))
    }

    /** T14:内层的 `&` 是编码态,外层切分不会把它当分隔符。 */
    @Test
    fun letterTileNameWithEncodedAmpersandIsRestored() {
        assertEquals(listOf(AvatarTile(name = "A&B", photoUri = null)), tilesOf("$AV/l?n=A%26B&i=a"))
    }

    /** T15(R-P3):非法 `%` 序列原样保留,不抛。 */
    @Test
    fun invalidEscapeSequenceIsKeptVerbatim() {
        assertEquals(listOf(AvatarTile(name = "%ZZ", photoUri = null)), tilesOf("$AV/l?n=%ZZ"))
        // `%` 后不足两位同理:尾巴上的孤立 `%` 也原样留着。
        assertEquals(listOf(AvatarTile(name = "A%", photoUri = null)), tilesOf("$AV/l?n=A%"))
    }

    /** T16:authority 不是 `avatar` 的 `messaging:` 串按裸照片处理(§5.3 的前缀判定)。 */
    @Test
    fun otherAuthorityIsTreatedAsBarePhotoUri() {
        val foreign = "messaging://other/x"
        assertEquals(listOf(AvatarTile(name = CONVERSATION_NAME, photoUri = foreign)), tilesOf(foreign))
    }

    /**
     * R-P1 的"连续 `%XX` 归入一个 UTF-8 字节缓冲统一解码":多字节字形的三个字节
     * 分属三个转义项,必须拼回一个字而不是三个替换符。
     */
    @Test
    fun multiByteUtf8NameDecodesAsOneRun() {
        // "李" 的 UTF-8 编码 = E6 9D 8E。
        assertEquals(listOf(AvatarTile(name = "李雷", photoUri = null)), tilesOf("$AV/l?n=%E6%9D%8E%E9%9B%B7"))
    }

    /** §10.1 总数性一:任意脏输入都不抛,且返回值恒 ≥1。 */
    @Test
    fun arbitraryGarbageNeverThrows() {
        val cases = mutableListOf<String?>(
            "///??&%=",
            AV,                       // 无类型段(连斜杠都没有)
            "%n",
            "$AV/",                   // 有前缀但类型段为空
            "$AV/g?p=%",              // 截断的转义
            "$AV/r?f=",               // 只有空兜底
            "$AV/l",                  // 无查询串的类型段
        )
        cases += buildString {
            val random = Random(SEED_FOR_GARBAGE)
            while (length < GARBAGE_LENGTH) {
                append(GARBAGE_ALPHABET[random.nextInt(GARBAGE_ALPHABET.length)])
            }
        }
        for (icon in cases) {
            val tiles = avatarTilesOf(icon, CONVERSATION_NAME)
            assertTrue("input <$icon> must still yield at least one tile", tiles.isNotEmpty())
        }
    }

    /** §10.1 总数性二:锁住"无 icon 时用会话名出首字母"——D5/I3 的域侧保证。 */
    @Test
    fun nullIconKeepsConversationInitial() {
        assertEquals(listOf(AvatarTile(name = "Alice, Bob", photoUri = null)), avatarTilesOf(null, "Alice, Bob"))
    }

    private companion object {
        /** §5.4 表里的 `AV`。 */
        const val AV = "messaging://avatar"

        /** 1:1 会话有照片时写侧落的那类通讯录照片串(T2 主形态)。 */
        const val CONTACTS = "content://com.android.contacts/contacts"

        /** 群聊会话名——它**不该**渗进成员级解析,故各用例都拿它当"是否被误用"的探针。 */
        const val CONVERSATION_NAME = "Alice, Bob"

        const val SEED_FOR_GARBAGE = 20261022
        const val GARBAGE_LENGTH = 200
        const val GARBAGE_ALPHABET = "messaging://avatar/g?p&n=id%20%=+&/,?;()中😀"
    }
}
