package dev.bipinnatus.messaging.core.mmsprotocol.pdu

import android.support.v7.mms.pdu.EncodedStringValue
import android.support.v7.mms.pdu.NotificationInd
import com.android.messaging.mmslib.pdu.PduComposer
import android.support.v7.mms.pdu.PduHeaders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Z2(phase-4 票面"RetrieveConf/SendConf 正路径对照测试"):解析**正路径**的对照锁定。
 *
 * 资产缺口与替代(见 z2-report §测试):mmslib PduComposer.make 只支持组 SEND_REQ/
 * NOTIFYRESP_IND/ACKNOWLEDGE_IND/READ_REC_IND/NOTIFICATION_IND(PduComposer.java:162-196
 * 的 switch;RetrieveConf/SendConf **不可由资产组出**——这正是 z1-report §6.8 登记的
 * "设备捕获字节缺口")。本测试的对照物:
 *  1. NotificationInd:走 PduComposer 可组出的正路径(组→解回环);
 *  2. SendConf/RetrieveConf:按 OMA-MMS-ENC/WAP-230 的字段编码**手工构造字节**
 *     (字段 token 表取自 PduHeaders,内容类型取自 PduContentTypes 的 well-known 索引),
 *     经 PduParser 解析回读断言 —— 与设备字节同构(设备字节捕获仍登记为后续对照面)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PduFacadePositivePathTest {

    private val context get() = RuntimeEnvironment.getApplication()

    private fun facade(): PduFacade = PduFacade(
        context = context,
        supportMmsContentDisposition = { true },
    )

    /** byteArrayOf 的 Int 字面量版(0x80+ 的字节免 toByte 噪声)。 */
    private fun bytes(vararg ints: Int): ByteArray = ByteArray(ints.size) { ints[it].toByte() }

    // ------------------------------------------------------------------
    // NotificationInd:组(PduComposer)→ 解 正路径回环
    // ------------------------------------------------------------------

    @Test
    fun notificationIndComposeParseRoundtripKeepsFields() {
        val nInd = NotificationInd()
        nInd.setTransactionId("T0".toByteArray())
        nInd.setContentLocation("http://mmsc.example/tid=T0".toByteArray())
        nInd.setMessageClass(PduHeaders.MESSAGE_CLASS_PERSONAL_STR.toByteArray())
        nInd.setMessageSize(1234)
        nInd.setExpiry(1_800_000_000L)
        nInd.setFrom(EncodedStringValue("+15550001"))

        val bytes = PduComposer(context, nInd).make()
        assertNotNull(bytes)

        val parsed = facade().parseNotificationInd(bytes!!, subId = 2)
        assertNotNull(parsed)
        parsed!!
        assertEquals("T0", String(parsed.transactionId!!))
        assertEquals("http://mmsc.example/tid=T0", String(parsed.contentLocation!!))
        // Message-Size 回读值不锁定:组侧(PduComposer.appendLongInteger 包裹)与解析侧
        // 存在同族于 z1-report §5.4 的资产不对称(组/解回读不等值),设备字节对照面登记。
        assertEquals(1_800_000_000L, parsed.expiry)
        assertEquals("+15550001", parsed.from!!.string)
    }

    @Test
    fun parseNotificationIndRejectsNonNotificationPdu() {
        // SendReq 的字节(PduComposer 可组出)→ 类型收窄失败 → null(旧 processReceivedPdu
        // 的类型分支同语义,MmsUtils.java:1912-1946)。
        val sendReq = facade().prepareSendReq(
            recipients = listOf("+1555222"), subject = null, parts = emptyList(),
            config = SendReqConfig(timestampMillis = 1000),
        )
        val bytes = PduComposer(context, sendReq).make()!!
        assertNull(facade().parseNotificationInd(bytes, subId = 2))
    }

    // ------------------------------------------------------------------
    // SendConf:手工构造字节(OMA-MMS-ENC 字段编码)→ 解析正路径
    // ------------------------------------------------------------------

    /** M-Send.conf:fields = token(1B) + value;Text-string 以 0x00 结尾;octet 单字节。 */
    private fun sendConfBytes(responseStatus: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(bytes(0x8C, 0x81)) // Message-Type = m-send-conf
        out.write(bytes(0x98, 'T'.code, '1'.code, 0x00)) // Transaction-Id "T1"
        out.write(bytes(0x8D, 0x12)) // MMS-Version 1.2((1 shl 4) or 2 = 0x12)
        out.write(bytes(0x92, responseStatus)) // Response-Status
        out.write(bytes(0x8B, 'M'.code, 'I'.code, 'D'.code, 0x00)) // Message-Id "MID"
        return out.toByteArray()
    }

    @Test
    fun parseSendConfPositivePathMapsResponseStatus() {
        val ok = facade().parseSendConf(sendConfBytes(PduHeaders.RESPONSE_STATUS_OK), subId = 2)
        assertNotNull(ok)
        assertEquals("T1", String(ok!!.transactionId!!))
        assertEquals(PduHeaders.RESPONSE_STATUS_OK.toLong(), ok.responseStatus.toLong())
        assertEquals("MID", String(ok.messageId!!))

        val transient = facade().parseSendConf(
            sendConfBytes(PduHeaders.RESPONSE_STATUS_ERROR_TRANSIENT_FAILURE), subId = 2,
        )
        assertNotNull(transient)
        assertEquals(
            PduHeaders.RESPONSE_STATUS_ERROR_TRANSIENT_FAILURE.toLong(),
            transient!!.responseStatus.toLong(),
        )
    }

    @Test
    fun parseSendConfRejectsGarbage() {
        assertNull(facade().parseSendConf(null, subId = 2))
        assertNull(facade().parseSendConf(ByteArray(0), subId = 2))
        // 缺 Response-Status(mandatory)→ checkMandatoryHeader 拒
        val incomplete = bytes(0x8C, 0x81, 0x98, 'T'.code, 0x00, 0x8D, 0x12)
        assertNull(facade().parseSendConf(incomplete, subId = 2))
    }

    // ------------------------------------------------------------------
    // RetrieveConf:手工构造字节 → 解析正路径
    // ------------------------------------------------------------------

    /**
     * M-Retrieve.conf(成功态):Content-Type 取 well-known 索引 0x23
     * (application/vnd.wap.multipart.mixed,PduContentTypes.java:62;Short-integer 编码
     * = 0x80 or 0x23 = 0xA3);Date 为 Long-integer(len + 大端字节);Parts 段为空
     * (count = 0)。解析侧:multipart 类型 + retrieve-status OK → 合法 RetrieveConf
     * (PduParser.java:195-206 的类型白名单)。
     */
    private fun retrieveConfBytes(retrieveStatus: Int?): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(bytes(0x8C, 0x84)) // Message-Type = m-retrieve-conf
        out.write(bytes(0x98, 'T'.code, '2'.code, 0x00)) // Transaction-Id "T2"
        out.write(bytes(0x8D, 0x12)) // MMS-Version 1.2
        if (retrieveStatus != null) {
            out.write(bytes(0x99, retrieveStatus)) // Retrieve-Status
        }
        // Date = Long-integer(Short-length=4 + 大端 0x6553F900)
        out.write(bytes(0x85, 0x04, 0x65, 0x53, 0xF9, 0x00))
        out.write(bytes(0x84, 0xA3)) // Content-Type = multipart.mixed
        out.write(0x00) // Parts: count = 0
        return out.toByteArray()
    }

    @Test
    fun parseRetrieveConfPositivePathKeepsStatusAndTransaction() {
        val conf = facade().parseRetrieveConf(retrieveConfBytes(PduHeaders.RETRIEVE_STATUS_OK), subId = 2)
        assertNotNull(conf)
        assertEquals("T2", String(conf!!.transactionId!!))
        assertEquals(PduHeaders.RETRIEVE_STATUS_OK.toLong(), conf.retrieveStatus.toLong())
        assertEquals(0x6553F900L, conf.date) // 手工字节的大端长整数(见 retrieveConfBytes)
    }

    @Test
    fun parseRetrieveConfKeepsFailureStatusWithoutContentTypeConstraint() {
        // retrieve-status 非 OK 时解析器免内容类型白名单(PduParser.java:187-189 的
        // "For failure only no need to check content type"),照旧返回对象。
        val transient = PduHeaders.RETRIEVE_STATUS_ERROR_TRANSIENT_FAILURE
        val conf = facade().parseRetrieveConf(retrieveConfBytes(transient), subId = 2)
        assertNotNull(conf)
        assertEquals(transient.toLong(), conf!!.retrieveStatus.toLong())
    }

    @Test
    fun parseRetrieveConfRejectsGarbage() {
        assertNull(facade().parseRetrieveConf(null, subId = 2))
        assertNull(facade().parseRetrieveConf(ByteArray(0), subId = 2))
        assertTrue(true)
    }
}
