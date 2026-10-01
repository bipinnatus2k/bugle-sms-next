package dev.bipinnatus.messaging.core.data.mms

import android.provider.Telephony.Mms
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * V 评审防漂移测试:网关的 wap push 去重 selection 必须与旧资产
 * `src/com/android/messaging/sms/MmsUtils.java:1849-1851` 的
 * DUP_NOTIFICATION_QUERY_SELECTION **真实原句**逐字符一致(括号平衡)。
 *
 * 背景(Z2 回归):移植时误抄为少右括号的病态串
 * `((m_type=?) OR (m_type=?) AND (exp>?) AND (t_id=?)`——误把 MmsUtils.java:1846
 * *注释行*的失衡括号当成了常量本体(注释行尾确多一个 `)`,但 :1850-1851 的常量是
 * 平衡的)→ SQLite 编译必败 → catch 归 0 → **去重静默禁用**。本测试把网关串与
 * 摘录常量两侧都钉死,任何一侧再漂移即红。
 *
 * 摘录口径:按 MmsUtils.java:1850-1851 的**源码字面**(引用同一组 `Mms.*` 列名常量)
 * 重建,而非手抄解析后的列名——MmsUtils.java:1846 注释里的 `t_id` 是注释者的简写,
 * 实际常量 [Mms.TRANSACTION_ID] = "tr_id"(旧码与网关同引用该常量,解析后原句为
 * `((m_type=?) OR (m_type=?)) AND (exp>?) AND (tr_id=?)`)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MmsTelephonyGatewayDedupSqlTest {

    /**
     * 摘录自 MmsUtils.java:1850-1851(逐字符照抄该两行的源码表达式):
     *
     * ```
     * "((" + Mms.MESSAGE_TYPE + "=?) OR (" + Mms.MESSAGE_TYPE + "=?)) AND ("
     *         + Mms.EXPIRY + ">?) AND (" + Mms.TRANSACTION_ID + "=?)"
     * ```
     */
    private val legacyOriginalExcerpt: String =
        "((" + Mms.MESSAGE_TYPE + "=?) OR (" + Mms.MESSAGE_TYPE + "=?)) AND (" +
            Mms.EXPIRY + ">?) AND (" + Mms.TRANSACTION_ID + "=?)"

    /** 上式的解析形态(代入常量值;括号平衡 + 4 绑定参数,回归的病根校验)。 */
    private val legacyOriginalResolved: String =
        "((m_type=?) OR (m_type=?)) AND (exp>?) AND (tr_id=?)"

    @Test
    fun gatewaySelection_matchesLegacyOriginalVerbatim() {
        assertEquals(
            legacyOriginalExcerpt,
            MmsTelephonyGatewayImpl.DUP_NOTIFICATION_QUERY_SELECTION,
        )
    }

    @Test
    fun gatewaySelection_isBalanced_andBindsFourArgs() {
        val sql = MmsTelephonyGatewayImpl.DUP_NOTIFICATION_QUERY_SELECTION
        // 摘录常量的解析形态钉死(列名契约:m_type/exp/tr_id;1846 注释的 t_id 为简写)。
        assertEquals(legacyOriginalResolved, sql)
        assertEquals("tr_id", Mms.TRANSACTION_ID)
        // 括号平衡(回归的病根:病态串少一个右括号,SQLite 编译必败)。
        assertEquals(sql.count { it == '(' }, sql.count { it == ')' })
        // 4 个绑定参数,与 selectionArgs(m_type×2 / exp / tr_id)一一对应。
        assertEquals(4, Regex("\\?").findAll(sql).count())
    }
}
