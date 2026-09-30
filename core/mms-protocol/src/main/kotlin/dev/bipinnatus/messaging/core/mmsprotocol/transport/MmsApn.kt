package dev.bipinnatus.messaging.core.mmsprotocol.transport

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.provider.Telephony
import android.text.TextUtils
import android.util.Log
import java.net.URI
import java.net.URISyntaxException

/**
 * HttpMmsTransport 的 APN 条目与供给源(Z1 票面:APN 逐个尝试)。类型收编旧
 * android.support.v7.mms.ApnSettingsLoader.Apn 接口的最小面(getMmsc/getMmsProxy/
 * getMmsProxyPort/setSuccess,ApnSettingsLoader.java:29-55;接口本体保留在 :app 供
 * BugleApnSettingsLoader 实现,本模块以数据类 + 供给源接口承接同样语义)。
 */
data class MmsApn(
    val mmsc: String,
    val mmsProxy: String?,
    val mmsProxyPort: Int,
) {
    /** 旧 Apn.setSuccess 的无操作语义(BugleApnSettingsLoader.BaseApn.setSuccess,:117-119)。 */
    fun setSuccess() = Unit
}

/** APN 供给源(旧 ApnSettingsLoader.get(apnName) 的对位;实现见 [TelephonyCarriersApnSource])。 */
fun interface MmsApnSource {
    fun apns(apnName: String?): List<MmsApn>
}

/**
 * 系统 APN 表(Telephony.Carriers)供给源,移植 BugleApnSettingsLoader.loadFromSystem
 * (BugleApnSettingsLoader.java:178-239;旧本地 XML 分支 loadLocked 只调 loadFromSystem,
 * :178-181 —— 本移植与旧生产路径一致,只查系统表):
 *  - uri 按 subId 归一(:192-197;DEFAULT_SUB_ID=-1 用根 uri,否则 /subId/<id>);
 *  - 查询组合逐级降级(checkCurrent × apnName 四组合,:199-217),首个非空即用;
 *  - SecurityException 直接放行返回空(平台限制 APN 表访问,:218-221);
 *  - 单行 BaseApn 校验(:225-235;from 校验规则 BaseApn.from,:60-89:mms 类型、
 *    非空 mmsc、URI 合法、代理端口解析失败回退 80、trimV4AddrZeros)。
 *
 * 与旧差异(登记):旧 MmsRequest.execute 从 NetworkInfo.getExtraInfo 取 apnName
 * (MmsRequest.java:141)—— requestNetwork 通道拿不到该值,恒传 null(旧 loader 对
 * null apnName 走无 apn 条件查询,:258-265,语义为旧降级路径)。
 */
class TelephonyCarriersApnSource(
    private val appContext: Context,
    private val subId: Int = DEFAULT_SUB_ID,
) : MmsApnSource {

    override fun apns(apnName: String?): List<MmsApn> {
        val result = ArrayList<MmsApn>(1)
        val uri: Uri =
            if (subId != DEFAULT_SUB_ID) {
                Uri.withAppendedPath(Telephony.Carriers.CONTENT_URI, "/subId/" + subId)
            } else {
                Telephony.Carriers.CONTENT_URI
            }
        val cursor: Cursor? = try {
            // 逐组合降级(BugleApnSettingsLoader.java:200-217)
            querySystem(uri, true, apnName)
                ?: querySystem(uri, false, apnName)
                ?: querySystem(uri, true, null)
                ?: querySystem(uri, false, null)
        } catch (e: SecurityException) {
            // Can't access platform APN table, return directly(:218-221)
            return result
        }
        if (cursor == null) {
            return result
        }
        try {
            if (cursor.moveToFirst()) {
                from(
                    cursor.getString(COLUMN_TYPE),
                    cursor.getString(COLUMN_MMSC),
                    cursor.getString(COLUMN_MMSPROXY),
                    cursor.getString(COLUMN_MMSPORT),
                )?.let { result.add(it) }
            }
        } finally {
            cursor.close()
        }
        return result
    }

    /** querySystem(BugleApnSettingsLoader.java:250-292):非空 cursor 或 null。 */
    private fun querySystem(uri: Uri, checkCurrent: Boolean, apnName: String?): Cursor? {
        Log.i(TAG, "Loading APNs from system, checkCurrent=$checkCurrent apnName=$apnName")
        val selectionBuilder = StringBuilder()
        var selectionArgs: Array<String>? = null
        if (checkCurrent) {
            selectionBuilder.append(SELECTION_CURRENT)
        }
        val trimmedApn = apnName?.trim()
        if (!TextUtils.isEmpty(trimmedApn)) {
            if (selectionBuilder.isNotEmpty()) {
                selectionBuilder.append(" AND ")
            }
            selectionBuilder.append(SELECTION_APN)
            selectionArgs = arrayOf(trimmedApn!!)
        }
        return try {
            // 直查 contentResolver(mmslib SqliteWrapper 属 :app 源集不可依赖;其 query
            // 亦只做 SQLiteException 包装,语义由下方 catch 等价承接)。
            val cursor = appContext.contentResolver.query(
                uri,
                APN_PROJECTION,
                selectionBuilder.toString(),
                selectionArgs,
                null,
            )
            if (cursor == null || cursor.count < 1) {
                cursor?.close()
                Log.w(TAG, "Query $uri with apn $apnName and " +
                    (if (checkCurrent) "checking CURRENT" else "not checking CURRENT") +
                    " returned empty")
                return null
            }
            cursor
        } catch (e: SQLiteException) {
            Log.w(TAG, "APN table query exception: $e")
            null
        } catch (e: SecurityException) {
            Log.w(TAG, "Platform restricts APN table access: $e")
            throw e
        }
    }

    companion object {
        private const val TAG: String = "TelephonyCarriersApn"

        /** 旧 MmsManager.DEFAULT_SUB_ID(MmsManager.java:34)。 */
        const val DEFAULT_SUB_ID: Int = -1

        /** APN_TYPE_ALL / APN_TYPE_MMS(BugleApnSettingsLoader.java:126-128)。 */
        const val APN_TYPE_ALL: String = "*"
        const val APN_TYPE_MMS: String = "mms"

        private val APN_PROJECTION = arrayOf(
            Telephony.Carriers.TYPE,
            Telephony.Carriers.MMSC,
            Telephony.Carriers.MMSPROXY,
            Telephony.Carriers.MMSPORT,
        )
        private const val COLUMN_TYPE: Int = 0
        private const val COLUMN_MMSC: Int = 1
        private const val COLUMN_MMSPROXY: Int = 2
        private const val COLUMN_MMSPORT: Int = 3

        private const val SELECTION_APN: String = Telephony.Carriers.APN + "=?"
        private const val SELECTION_CURRENT: String = Telephony.Carriers.CURRENT + " IS NOT NULL"

        /**
         * BaseApn.from(BugleApnSettingsLoader.java:60-89):类型须含 mms(或空=ALL),
         * mmsc 非空且合法 URI,IPv4 前导零清洗;代理端口解析失败回退 80。
         */
        fun from(types: String?, mmscIn: String?, proxyIn: String?, portIn: String?): MmsApn? {
            if (!isValidApnType(trimWithNullCheck(types), APN_TYPE_MMS)) {
                return null
            }
            var mmsc = trimWithNullCheck(mmscIn) ?: return null
            mmsc = trimV4AddrZeros(mmsc) ?: return null
            try {
                URI(mmsc)
            } catch (e: URISyntaxException) {
                return null
            }
            var mmsProxy: String? = trimWithNullCheck(proxyIn)
            var mmsProxyPort = 80
            if (!TextUtils.isEmpty(mmsProxy)) {
                mmsProxy = trimV4AddrZeros(mmsProxy)
                val portString = trimWithNullCheck(portIn)
                if (portString != null) {
                    mmsProxyPort = try {
                        portString.toInt()
                    } catch (e: NumberFormatException) {
                        // Ignore, just use 80 to try(:83-85)
                        80
                    }
                }
            }
            return MmsApn(mmsc, mmsProxy, mmsProxyPort)
        }

        /** isValidApnType(:341-352):空 types 视为 ALL。 */
        fun isValidApnType(types: String?, requestType: String): Boolean {
            if (TextUtils.isEmpty(types)) {
                return true
            }
            for (t in types!!.split(",")) {
                if (t == requestType || t == APN_TYPE_ALL) {
                    return true
                }
            }
            return false
        }

        private fun trimWithNullCheck(value: String?): String? = value?.trim()

        /** trimV4AddrZeros(:307-332):IPv4 前导零清洗(避免八进制误读)。 */
        private fun trimV4AddrZeros(addr: String?): String? {
            if (addr == null) {
                return null
            }
            val octets = addr.split("\\.".toRegex())
            if (octets.size != 4) {
                return addr
            }
            val builder = StringBuilder(16)
            for (i in 0..3) {
                try {
                    if (octets[i].length > 3) {
                        return addr
                    }
                    builder.append(octets[i].toInt())
                } catch (e: NumberFormatException) {
                    return addr
                }
                if (i < 3) {
                    builder.append('.')
                }
            }
            return builder.toString()
        }
    }
}
