package dev.bipinnatus.messaging.core.domain

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/**
 * 头像协议 `icon` 串解析出的**一位**成员形状。
 * name = 首字母兜底该用的显示名（可为 null）；photoUri = 该交给图片加载器的串（可为 null）。
 * 二者可同时为 null（= 无照片无姓名的成员，渲染成人像字形）。
 */
data class AvatarTile(
    val name: String?,
    val photoUri: String?,
)

/**
 * 会话列表 `icon` 列 → 成员头像投影(规格 ②b §5)。
 *
 * **总数性契约**:任何输入都不抛、返回值长度恒 ≥ 1——调用点无条件逐个渲染,不需要防御分支。
 * `icon` 为 null/空白 → `[(fallbackName, null)]`;不是协议串 → `[(fallbackName, icon)]`
 * (裸照片 uri,1:1 会话的主形态);`messaging://avatar/g?…` → 按 `p` 顺序逐个成员解析,
 * 此时 `fallbackName` **不参与**(成员级解析没有会话名可用,见 [memberOf] 的裸照片分支)。
 *
 * provenance = `current-code`,协议由本仓**写侧**自己产出并落 `icon` 列:
 * `SyncConversationOrchestrator.kt` 的 `builder.appendQueryParameter("p", individual(p).toString())`
 * 与 `values.put("icon", createAvatarUri(participants).toString())`;视图直出证据是
 * `LegacySchemaSql.kt` 的 `"conversations.icon as icon, "`;域模型 carrying 它是
 * `ConversationListItem.kt` 的 `val icon: String? = null`。存量 `g` 串**不会被迁移改写**:
 * `BugleDatabase.kt` 的 v3→v4 回填条件带单参与者计数限定
 * (`"WHERE (SELECT COUNT(*) FROM conversation_participants cp2 "`),而
 * `IconBackfillMigrationTest.kt` 用 `messaging://avatar/g?p=a&p=b` 断言锁死了这一语义,
 * 所以解析器必须长期支持 `g` 形态而不能指望数据面救场。
 *
 * 解析**不用** Android 的 Uri 类型(本模块是零 Android 的 `kotlin("jvm")`),也**不用** JDK 的
 * 表单语义解码器(它把 `+` 解成空格,而号码里的 `+` 是字面量——D3/R-P2,见 [percentDecode])。
 *
 * @param icon 会话 `icon` 列原值;null / 空白 = 没有头像数据。
 * @param fallbackName 会话显示名,只在"整串不是协议串"或"协议里没有任何可用成员"时用作兜底显示名。
 */
fun avatarTilesOf(icon: String?, fallbackName: String?): List<AvatarTile> {
    if (icon == null || icon.isBlank()) {
        return listOf(AvatarTile(name = fallbackName, photoUri = null))
    }
    if (!icon.startsWith(AVATAR_PREFIX)) {
        return listOf(AvatarTile(name = fallbackName, photoUri = icon))
    }
    return membersOf(icon = icon, fallbackName = fallbackName)
}

/**
 * 协议分派(§5.5):`g` 型把每个 `p` 参数**先解码**再逐个交给成员级解析;其它型整串交给
 * [memberOf]。群聊里一个可用成员都没有(`$AV/g` 无 `p`、或 `p=` 空值)时退回
 * `[(fallbackName, null)]`——[avatarTilesOf] 的"≥1"契约在这一层落地。
 */
private fun membersOf(icon: String, fallbackName: String?): List<AvatarTile> {
    val body = icon.substring(AVATAR_PREFIX.length)
    val type = body.substringBefore(QUERY_MARKER)
    if (type != GROUP_TYPE) return listOf(memberOf(icon))
    val query = body.substringAfter(QUERY_MARKER, missingDelimiterValue = "")
    val members = valuesOf(query = query, key = QUERY_PARAMETER_P)
        .map(::percentDecode)
        .filter { it.isNotBlank() }
        .map(::memberOf)
    return members.ifEmpty { listOf(AvatarTile(name = fallbackName, photoUri = null)) }
}

/**
 * 成员级解析:入参是**已解码**的单个成员串。协议串按类型段分派,非协议串即裸照片 uri
 * (此时姓名只能是 null——成员级没有会话名可用)。`g` 型出现在成员位置**不再递归**:写侧
 * 不会产生这种形态,按协议里的"无身份"处理(§5.4 T12)。
 *
 * 每型都不解析 `i` 参数:`l` 型的首字母由 `n` 出,`d` 型的 `i` 是号码/email,
 * 拿它当姓名会显示 "F" 一类的错字,与 legacy 的人像兜底不一致(§5.4 表下注)。
 */
private fun memberOf(raw: String): AvatarTile {
    if (!raw.startsWith(AVATAR_PREFIX)) return AvatarTile(name = null, photoUri = raw)
    val body = raw.substring(AVATAR_PREFIX.length)
    val type = body.substringBefore(QUERY_MARKER)
    val query = body.substringAfter(QUERY_MARKER, missingDelimiterValue = "")
    return when (type) {
        // 首字母 tile:有姓名无照片(§5.4 T3)。
        LETTER_TYPE -> AvatarTile(name = tileNameOf(query), photoUri = null)
        // 号码/email tile:无姓名无照片 → 渲染成人像字形(§5.4 T4)。
        IDENTIFIER_TYPE -> AvatarTile(name = null, photoUri = null)
        // legacy 包装形态:`m` 是照片,`f` 是兜底 tile;`f` 缺失时不臆造姓名(T5/T6)。
        RESOURCE_TYPE -> {
            val photo = valuesOf(query = query, key = QUERY_PARAMETER_M)
                .firstOrNull()
                ?.let(::percentDecode)
                ?.takeIf { it.isNotBlank() }
            val fallback = valuesOf(query = query, key = QUERY_PARAMETER_F)
                .firstOrNull()
                ?.let(::percentDecode)
            // 兜底 tile 的名字就是本成员的兜底名;兜底本身是 d/b/未知型时即为 null(T5 末注)。
            AvatarTile(name = fallback?.let(::memberOf)?.name, photoUri = photo)
        }
        // 默认背景盘 b、SIM 选择器 s、未知型:一律"无身份",不当照片去试(T10/T11)。
        else -> AvatarTile(name = null, photoUri = null)
    }
}

/**
 * 取 `n` 参数并解码为显示名。解出空串/空白按 null 处理(§5.5 末条)——与
 * `ChatAvatar` 那边"空名不出首字母"的判定同语义,避免把空名当名字传下去。
 */
private fun tileNameOf(query: String): String? =
    valuesOf(query = query, key = QUERY_PARAMETER_N)
        .firstOrNull()
        ?.let(::percentDecode)
        ?.takeIf { it.isNotBlank() }

/**
 * 手写 `%XX` 解码(§5.5 的 R-P1–R-P3,**不用** JDK 表单解码器,见 [avatarTilesOf] 的说明):
 *  - R-P1 逐字符扫描;连续的 `%XX` 归进同一个 UTF-8 字节缓冲统一解码(多字节字形才拼得回来)。
 *  - R-P2 `+` **保持字面量**——存量数据里就有 `messaging://avatar/d?i=%2B861000`
 *    (`IconBackfillMigrationTest.kt`)这种形态,号码的 `+` 不是空格的编码态。
 *  - R-P3 `%` 后不足两位、非十六进制、或 UTF-8 字节序列非法 → 原样保留该 `%` 及其后字符,
 *    继续扫描,**不抛**([avatarTilesOf] 的总数性靠这一条兜住脏数据)。
 */
private fun percentDecode(value: String): String {
    val decoded = StringBuilder(value.length)
    val pendingBytes = mutableListOf<Byte>()
    val pendingRaw = StringBuilder()

    // 局部函数:规格 ②b §5.1 钉死了本文件的顶层声明顺序,这里只补两段内部动作
    // (十六进制位值 + 转义字节游程收尾)。
    fun hexValueOf(ch: Char): Int? = HEX_DIGITS.indexOf(ch.uppercaseChar()).takeIf { it >= 0 }

    fun flushPendingRun() {
        if (pendingBytes.isEmpty()) return
        val asUtf8 = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(pendingBytes.toByteArray())).toString()
        } catch (_: CharacterCodingException) {
            pendingRaw.toString() // R-P3:非法字节序列原样输出
        }
        decoded.append(asUtf8)
        pendingBytes.clear()
        pendingRaw.setLength(0)
    }

    var index = 0
    while (index < value.length) {
        val ch = value[index]
        val high = value.getOrNull(index + 1)?.let(::hexValueOf)
        val low = value.getOrNull(index + 2)?.let(::hexValueOf)
        if (ch == PERCENT_SIGN && high != null && low != null) {
            pendingBytes.add((high * HEX_RADIX + low).toByte())
            pendingRaw.append(ch).append(value[index + 1]).append(value[index + 2])
            index += PERCENT_TRIPLET_LENGTH
        } else {
            flushPendingRun()
            decoded.append(ch)
            index++
        }
    }
    flushPendingRun()
    return decoded.toString()
}

/**
 * 当前层的查询串切分(§5.5):按 `&` 切项,每项按**第一个** `=` 分键值,键须逐字等于 [key]。
 * 同键多次出现全部按顺序收集(调用点对 `p` 取全量、对 `n`/`m`/`f` 取首个)。
 *
 * 只在**当前层**切分是安全的,因为写侧用 `Uri.Builder.appendQueryParameter` 把内层串完整
 * percent-encode 了(§5.6;这条由 `:core:data` 的 `AvatarProtocolRoundTripTest` 以真
 * `Uri.Builder` 造串证明,不靠注释自证)。
 */
private fun valuesOf(query: String, key: String): List<String> =
    query.split(QUERY_DELIMITER)
        .filter { it.startsWith(key + VALUE_DELIMITER) }
        .map { it.substringAfter(VALUE_DELIMITER) }

/** 头像协议的前缀 = scheme + authority + 路径分隔(§5.3:**只判 scheme 会把第三方 scheme 当协议**）。 */
private const val AVATAR_PREFIX = "messaging://avatar/"

/** 类型段:群聊,成员逐个内嵌在 `p` 参数里(`SyncConversationOrchestrator.kt` 的 `.appendPath("g")`)。 */
private const val GROUP_TYPE = "g"

/** 类型段:首字母 tile(`.appendPath("l")` + `n`/`i`)。 */
private const val LETTER_TYPE = "l"

/** 类型段:号码/email 标识 tile(`.appendPath("d")` + `i`)。 */
private const val IDENTIFIER_TYPE = "d"

/** 类型段:照片 + 兜底的包装形态(legacy 的 `r?m=…&f=…`,§5.4 T5/T6)。 */
private const val RESOURCE_TYPE = "r"

private const val QUERY_PARAMETER_P = "p"
private const val QUERY_PARAMETER_N = "n"

private const val QUERY_PARAMETER_M = "m"
private const val QUERY_PARAMETER_F = "f"

/** 类型段与查询串的分隔符(`.appendPath("g")` 之后紧跟的那个 `?`)。 */
private const val QUERY_MARKER = '?'

/** 查询串的分隔字符:项之间 `&`,键值之间第一个 `=`。 */
private const val QUERY_DELIMITER = '&'
private const val VALUE_DELIMITER = '='

private const val PERCENT_SIGN = '%'
private const val HEX_RADIX = 16
private const val PERCENT_TRIPLET_LENGTH = 3

/** `%XX` 的十六进制字符集(大小写都接受)。 */
private const val HEX_DIGITS = "0123456789ABCDEF"
