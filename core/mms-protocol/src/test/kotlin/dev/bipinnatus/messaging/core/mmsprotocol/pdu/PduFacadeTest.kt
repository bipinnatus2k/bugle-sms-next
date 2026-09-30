package dev.bipinnatus.messaging.core.mmsprotocol.pdu

import android.net.Uri
import android.support.v7.mms.pdu.CharacterSets
import android.support.v7.mms.pdu.ContentType
import android.support.v7.mms.pdu.GenericPdu
import android.support.v7.mms.pdu.NotificationInd
import android.support.v7.mms.pdu.NotifyRespInd
import android.support.v7.mms.pdu.PduHeaders
import android.support.v7.mms.pdu.PduParser
import android.support.v7.mms.pdu.RetrieveConf
import android.support.v7.mms.pdu.SendReq
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.nio.charset.StandardCharsets
import kotlin.text.Charsets
import org.junit.Test

/**
 * Z1:PduFacade 的组→解回环与旧码语义锚定测试。资产(mmslib PduComposer /
 * android.support.v7.mms.pdu)经模块编译直接驱动 —— 回环"组(SendReq)→解(PduParser)
 * 断言关键字段"对应票面验收;SMIL 断言锚定 MmsUtils.makePduBody 的模板选择
 * (MmsUtils.java:573-582)与命名规则(:317-376)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PduFacadeTest {

    private val context get() = RuntimeEnvironment.getApplication()

    private fun facade(): PduFacade = PduFacade(
        context = context,
        supportMmsContentDisposition = { true },
    )

    private fun config(ts: Long = 1_700_000_000_000L) = SendReqConfig(
        timestampMillis = ts,
        selfNumber = "+15550001",
    )

    /**
     * 地址回环规整:PduComposer.appendAddressType 对电话号码地址序列化时追加
     * "/TYPE=PLMN"(PduComposer.java:69, 475-479),解析侧原样读回 —— 断言前剥离。
     */
    private fun android.support.v7.mms.pdu.EncodedStringValue.addr(): String =
        string.removeSuffix("/TYPE=PLMN")

    // ---- 回环:组 SendReq → 解 → 关键字段 ----

    @Test
    fun sendReqComposeParseRoundtripKeepsHeaderFields() {
        val image = MmsPart(contentType = "image/jpeg", data = byteArrayOf(1, 2, 3, 4))
        val text = MmsPart(contentType = ContentType.TEXT_PLAIN, data = "hello".toByteArray())
        val bytes = facade().composeSendReq(
            subId = 1,
            recipients = listOf("+1555222"),
            subject = "subj",
            parts = listOf(image, text),
            config = config(),
        )
        assertNotNull(bytes)

        val parsed = PduParser(bytes, true).parse()
        assertTrue(parsed is SendReq)
        val req = parsed as SendReq

        assertEquals("+1555222", req.to[0].addr())
        assertEquals("subj", req.subject!!.addr())
        assertEquals("+15550001", req.from!!.addr())
        assertEquals(1_700_000_000L, req.date) // createSendReq 的秒精度(MmsUtils.java:2090)
        assertEquals(PduHeaders.MESSAGE_CLASS_PERSONAL_STR, String(req.messageClass)) // :2097
        assertEquals(PduHeaders.PRIORITY_NORMAL.toLong(), req.priority.toLong()) // :2101
        assertEquals(PduHeaders.VALUE_NO.toLong(), req.deliveryReport.toLong()) // :2103
        assertEquals(PduHeaders.VALUE_NO.toLong(), req.readReport.toLong()) // :2105
        // Message-Size 线上值:makeSendReqPdu 只组 type/tid/version/date/from/to/subject/
        // content-type/body —— setMessageSize 被资产**静默丢弃**(解析回读 -1)。旧码
        // createSendReq+PduComposer 的线上输出逐字节一致(零漂移,资产固有属性)。
        assertEquals(-1L, req.messageSize)
    }

    @Test
    fun composedBodyHasSmilFirstImageNamedAndTextCharsetUtf8() {
        val image = MmsPart(contentType = "image/jpeg", data = ByteArray(16) { it.toByte() })
        val text = MmsPart(contentType = ContentType.TEXT_PLAIN, data = "body".toByteArray())
        val bytes = facade().composeSendReq(
            subId = 1, recipients = listOf("+1555222"), subject = null,
            parts = listOf(image, text), config = config(),
        )
        val req = PduParser(bytes, true).parse() as SendReq
        val body = req.body

        assertEquals(3, body.partsNum) // smil + image + text
        // smil 恒为首 part(MmsUtils.addSmilPart,pb.addPart(0, …):570)。
        assertEquals(ContentType.APP_SMIL, String(body.getPart(0).contentType))
        // 命名规则:image%06d.ext(mime→扩展名,MmsUtils.java:319-320)。
        val imagePart = (1 until body.partsNum).map(body::getPart)
            .first { ContentType.IMAGE_JPEG == String(it.contentType) }
        assertEquals("image000000.jpg", String(imagePart.contentLocation))
        // 组侧 Content-Id 无尖括号(setPartContentLocationAndId :414-416);解析侧按 WSP
        // Quoted-string 带尖括号回读。
        assertEquals("<image000000>", String(imagePart.contentId))
        // 文本 part:charset=UTF-8(addTextPart :424),命名 text.%06d.txt(:370)。
        val textPart = (1 until body.partsNum).map(body::getPart)
            .first { ContentType.TEXT_PLAIN == String(it.contentType) }
        assertEquals("text.000001.txt", String(textPart.contentLocation)) // index=附件数
        assertEquals(CharacterSets.UTF_8.toLong(), textPart.charset.toLong())
    }

    @Test
    fun smilTemplateSelectionFollowsAttachmentKinds() {
        val f = facade()
        fun smilOf(parts: List<MmsPart>): String {
            val bytes = f.composeSendReq(
                subId = 1, recipients = listOf("+1"), subject = null,
                parts = parts, config = config(),
            )
            val body = (PduParser(bytes, true).parse() as SendReq).body
            for (i in 0 until body.partsNum) {
                val p = body.getPart(i)
                if (ContentType.APP_SMIL == String(p.contentType)) {
                    return String(p.data!!, Charsets.ISO_8859_1)
                }
            }
            throw AssertionError("no smil part")
        }
        // 纯文本 → TextOnly 模板(只有 Text region)。
        val textOnly = smilOf(listOf(MmsPart(ContentType.TEXT_PLAIN, "t".toByteArray())))
        assertTrue(textOnly.contains("<region id=\"Text\""))
        assertTrue(!textOnly.contains("Image"))
        // 图 + 文 → VisualWithText 模板(Image 80% + Text 20%)。
        val visualWithText = smilOf(
            listOf(
                MmsPart("image/jpeg", ByteArray(4)),
                MmsPart(ContentType.TEXT_PLAIN, "t".toByteArray()),
            ),
        )
        assertTrue(visualWithText.contains("height=\"80%%\"".replace("%%", "%")))
        assertTrue(visualWithText.contains("region id=\"Text\""))
        assertTrue(visualWithText.contains("image000000.jpg"))
        assertTrue(visualWithText.contains("text.000001.txt"))
        // 仅图(无文本)→ VisualOnly(无 Text region)。
        val visualOnly = smilOf(listOf(MmsPart("image/jpeg", ByteArray(4))))
        assertTrue(visualOnly.contains("region id=\"Image\""))
        assertTrue(!visualOnly.contains("region id=\"Text\""))
    }

    @Test
    fun recipientsAreStrippedExceptEmails() {
        val bytes = facade().composeSendReq(
            subId = 1,
            recipients = listOf("(555) 123-4567", "user@example.co"),
            subject = null,
            parts = listOf(MmsPart(ContentType.TEXT_PLAIN, "x".toByteArray())),
            config = config(),
        )
        val req = PduParser(bytes, true).parse() as SendReq
        assertEquals(2, req.to.size)
        assertEquals("5551234567", req.to[0].addr()) // stripPhoneNumberSeparators :2047-2060
        assertEquals("user@example.co", req.to[1].addr()) // email 不剥(:2022-2024)
    }

    @Test
    fun emptyRecipientsThrows() {
        assertThrows(IllegalArgumentException::class.java) {
            facade().composeSendReq(
                subId = 1, recipients = emptyList(), subject = null,
                parts = emptyList(), config = config(),
            )
        }
    }

    @Test
    fun dataUriPartIsStreamedByComposerAndCounted() {
        // dataUri 部件交 PduComposer 流式读取;messageSize 计入 dataLengthOf(getDataLength 收编)。
        val tmp = File.createTempFile("z1video", ".3gp", context.cacheDir)
        val payload = ByteArray(64) { (it * 3).toByte() }
        tmp.writeBytes(payload)
        val bytes = facade().composeSendReq(
            subId = 1,
            recipients = listOf("+1"),
            subject = null,
            parts = listOf(MmsPart("video/3gpp", dataUri = Uri.fromFile(tmp))),
            config = config(),
        )
        val req = PduParser(bytes, true).parse() as SendReq
        // dataUri 部件由 PduComposer 经 ContentResolver 流式读取(组包成功 + 部件字节
        // 见 body;Message-Size 同上被资产丢弃)。BodyInfo 的长度计数与旧
        // getMediaFileSize/getDataLength 同槽位(线上同样被丢弃,不另行断言)。
        val body = req.body
        assertEquals(2, body.partsNum) // smil + video
        // 扩展名由 MimeTypeMap 决定(android MimeUtils:video/3gpp → "3gpp"),与旧码
        // getExtensionFromMimeType 路径一致。
        assertEquals("video000000.3gpp", String(body.getPart(1).contentLocation))
    }

    // ---- NotifyResp / Acknowledge ----

    @Test
    fun notifyRespComposesAndParses() {
        val bytes = facade().composeNotifyResp(
            transactionId = "TID42".toByteArray(),
            status = PduHeaders.STATUS_RETRIEVED,
        )
        assertNotNull(bytes)
        val parsed = PduParser(bytes, true).parse()
        assertTrue(parsed is NotifyRespInd)
        val resp = parsed as NotifyRespInd
        assertEquals("TID42", String(resp.transactionId))
        assertEquals(PduHeaders.STATUS_RETRIEVED.toLong(), resp.status.toLong())
        assertEquals(PduHeaders.CURRENT_MMS_VERSION.toLong(), resp.mmsVersion.toLong())
    }

    @Test
    fun acknowledgeIndComposesAndParses() {
        val bytes = facade().composeAcknowledgeInd("TID77".toByteArray(), "+15550001")
        val parsed = PduParser(bytes, true).parse()
        assertTrue(parsed is android.support.v7.mms.pdu.AcknowledgeInd)
        val ack = parsed as android.support.v7.mms.pdu.AcknowledgeInd
        assertEquals("TID77", String(ack.transactionId))
        // From 不做回环断言:旧 makeAckInd 不组 From 头(PduComposer.makeAckInd 只写
        // type/tid/version/report-allowed)——旧码 setFrom 同样被资产丢弃,门面照旧设置。
    }

    // ---- parse NotificationInd / RetrieveConf / SendConf ----

    @Test
    fun notificationIndComposeParseRoundtrip() {
        val nInd = NotificationInd()
        nInd.transactionId = "NTID".toByteArray()
        nInd.contentLocation = "http://mmsc.example/m1".toByteArray()
        nInd.from = android.support.v7.mms.pdu.EncodedStringValue("+15550001")
        nInd.messageSize = 123L
        nInd.expiry = 456L
        nInd.messageClass = "personal".toByteArray()
        val bytes = facade().compose(nInd)
        assertNotNull(bytes)
        val parsed = facade().parseNotificationInd(bytes!!, subId = 5)
        assertNotNull(parsed)
        assertEquals("NTID", String(parsed!!.transactionId))
        assertEquals("http://mmsc.example/m1", String(parsed.contentLocation))
    }

    @Test
    fun parseRejectsNullGarbageAndWrongTypes() {
        val f = facade()
        assertNull(f.parseNotificationInd(byteArrayOf(0x00, 0x01), subId = 1)) // 畸形 → null
        val sendReqBytes = f.composeSendReq(
            subId = 1, recipients = listOf("+1"), subject = null,
            parts = listOf(MmsPart(ContentType.TEXT_PLAIN, "x".toByteArray())),
            config = config(),
        )!!
        assertNull(f.parseNotificationInd(sendReqBytes)) // SendReq 不是 NotificationInd
        assertNull(f.parseRetrieveConf(sendReqBytes, subId = 1)) // SendReq 不是 RetrieveConf
        assertNull(f.parseRetrieveConf(null, subId = 1)) // 空输入(MmsSender.java:279)
        assertNull(f.parseSendConf(null, subId = 1)) // MmsSender.java:229-231
        assertNull(f.parseSendConf(ByteArray(0), subId = 1)) // 空输入(null/empty → null)
        // 注:真机/Robolectric 下畸形非空字节会让 PduParser 抛异常(旧 parseSendConf 无
        // catch,门面同零防御)——异常面由 isWrongApnResponse 的调用侧承接。
    }

    // ---- persistToTelephony 接缝 ----

    @Test
    fun persistDelegatesToBridgeAndReturnsUri() {
        val captured = ArrayList<GenericPdu>()
        val target = Uri.parse("content://mms/inbox")
        val f = PduFacade(
            context = context,
            persisterBridge = { pdu, uri, subId, subPhone ->
                captured.add(pdu)
                assertEquals(target, uri)
                assertEquals(7, subId)
                assertEquals("+15550001", subPhone)
                Uri.parse("content://mms/99")
            },
        )
        val nInd = NotificationInd()
        nInd.transactionId = "X".toByteArray()
        assertEquals(Uri.parse("content://mms/99"), f.persistToTelephony(nInd, target, 7, "+15550001"))
        assertEquals(1, captured.size)
    }

    @Test
    fun persistWithoutBridgeReturnsNullLikeOldCatch() {
        val nInd = NotificationInd()
        nInd.transactionId = "X".toByteArray()
        // 无桥(生产默认,见 PduFacade.persistToTelephony KDoc)→ null(旧 catch → null,
        // MmsUtils.java:914-917)。
        assertNull(facade().persistToTelephony(nInd, Uri.parse("content://mms/inbox"), 1, null))
    }
}
