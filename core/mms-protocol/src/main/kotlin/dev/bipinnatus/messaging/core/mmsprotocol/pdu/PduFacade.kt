package dev.bipinnatus.messaging.core.mmsprotocol.pdu

import android.content.Context
import android.net.Uri
import android.support.v7.mms.pdu.AcknowledgeInd
import android.support.v7.mms.pdu.CharacterSets
import android.support.v7.mms.pdu.ContentType
import android.support.v7.mms.pdu.EncodedStringValue
import android.support.v7.mms.pdu.GenericPdu
import android.support.v7.mms.pdu.InvalidHeaderValueException
import android.support.v7.mms.pdu.NotificationInd
import android.support.v7.mms.pdu.NotifyRespInd
import android.support.v7.mms.pdu.PduBody
import android.support.v7.mms.pdu.PduHeaders
import android.support.v7.mms.pdu.PduPart
import android.support.v7.mms.pdu.PduParser
import android.support.v7.mms.pdu.RetrieveConf
import android.support.v7.mms.pdu.SendConf
import android.support.v7.mms.pdu.SendReq
import android.text.TextUtils
import android.util.Log
import com.android.messaging.mmslib.pdu.PduComposer
import java.io.FileNotFoundException
import java.util.Locale

/** PDU 落库接缝(见 [PduFacade.persistToTelephony] KDoc:为何 mmslib PduPersister 不入模块)。 */
fun interface PduPersisterBridge {
    /** 语义 = mmslib PduPersister.persist(pdu, uri, subId, subPhoneNumber, preOpenedFiles)。 */
    fun persist(pdu: GenericPdu, uri: Uri, subId: Int, subPhoneNumber: String?): Uri?
}

/**
 * 组入 SendReq 的一个 part(Z1 票面 composeSendReq 的 parts 元素)。纯数据:
 * 大件(视频/名片/音频等)按旧码以 [dataUri] 交 PduComposer 流式读取(PduPart.dataUri);
 * 文本/已定尺寸图片直接携带 [data] 字节。图片按预算缩放(ImageResizer,依赖 :app 的
 * ImageUtils)不随迁,由 Z2 装配层在入参前完成(差异登记于 z1-report)。
 */
class MmsPart(
    val contentType: String,
    val data: ByteArray? = null,
    val dataUri: Uri? = null,
)

/**
 * composeSendReq 的杂项头配置。默认值 = 旧 MmsUtils 常量:
 * DEFAULT_EXPIRY_TIME_IN_SECONDS(7 天)/ DEFAULT_PRIORITY(PRIORITY_NORMAL)/
 * DEFAULT_DELIVERY_REPORT_MODE / DEFAULT_READ_REPORT_MODE(false)——MmsUtils.java:91-94。
 */
class SendReqConfig(
    val timestampMillis: Long,
    /** 本机号码(旧 PhoneUtils.get(subId).getCanonicalForSelf(true) 的调用方预取值)。 */
    val selfNumber: String? = null,
    val expirySeconds: Long = DEFAULT_EXPIRY_TIME_IN_SECONDS,
    val priority: Int = PduHeaders.PRIORITY_NORMAL,
    val deliveryReport: Boolean = DEFAULT_DELIVERY_REPORT_MODE,
    val readReport: Boolean = DEFAULT_READ_REPORT_MODE,
) {
    companion object {
        const val DEFAULT_EXPIRY_TIME_IN_SECONDS: Long = 7 * 24 * 60 * 60
        const val DEFAULT_DELIVERY_REPORT_MODE: Boolean = false
        const val DEFAULT_READ_REPORT_MODE: Boolean = false
    }
}

/**
 * PDU 编解码门面(phase-4 Z1 票面 ①):Kotlin 门面包住原样保留的 PDU 编解码资产
 * (android.support.v7.mms.pdu 包 + mmslib PduComposer,经本模块 sourceSets 编入,
 * Java 文件零改动)。**零语义漂移**纪律:每个方法在 KDoc 标注被委托的旧码方法+行号。
 *
 * 不在本门面的旧逻辑(接收编排,归 Z2):notification 落库前的 transId→contentLocation
 * 追加(MmsUtils.processReceivedPdu,MmsUtils.java:1915-1928)与去重查询(:1849-1885)、
 * 下载回执选择(notify vs ack,MmsUtils.insertDownloadedMessageAndSendResponse
 * MmsUtils.java:1674-1686)、视频/音频时长嗅探(MediaMetadataRetrieverWrapper,
 * :389-407)——门面以参数注入时长。
 *
 * @param context                      应用 Context(PduComposer 组包时按 dataUri 经
 *                                     ContentResolver 读部件流)。
 * @param supportMmsContentDisposition 按订阅的解析开关(旧 MmsConfig.get(subId)
 *   .getSupportMmsContentDisposition,PduParser 的 parseContentDisposition 实参;
 *   生产装配接 MmsConfigStore)。
 * @param persisterBridge              PDU 落库接缝(生产装配接 mmslib PduPersister;
 *   null 时 [persistToTelephony] 返回 null 并记日志)。
 */
class PduFacade(
    context: Context,
    private val supportMmsContentDisposition: (subId: Int) -> Boolean = { true },
    private val persisterBridge: PduPersisterBridge? = null,
    /** 视频/音频 part 的时长(ms;SMIL dur 用,见 buildPduBody 差异注记)。 */
    private val mediaDurationMs: (MmsPart) -> Int = { DEFAULT_DURATION_MS },
) {
    private val appContext: Context = context.applicationContext

    // ------------------------------------------------------------------
    // 组包(compose)
    // ------------------------------------------------------------------

    /**
     * 组任意 PDU 为字节。委托旧码:MmsSender.writePduToTempFile 的
     * `new PduComposer(context, pdu).make()`(MmsSender.java:177);null = 组包失败
     * (旧码对 null 抛 MmsFailureException(MMS_REQUEST_NO_RETRY),:178-181;此处按
     * 门面约定返回 null,调用方按 NO_RETRY 语义处置)。
     */
    fun compose(pdu: GenericPdu): ByteArray? = PduComposer(appContext, pdu).make()

    /**
     * 组 M-Send.req 为字节(Z1 票面 composeSendReq)。委托旧码:
     * MmsUtils.createSendReq(MmsUtils.java:2068-2107)+ createMmsSendReq 的收件人清洗
     * (MmsUtils.java:2007-2041)+ makePduBody 的 SMIL 组体(MmsUtils.java:276-387)。
     *
     * @return M-Send.req 字节;组包失败(InvalidHeaderValue/OOM)→ null(旧
     *   createMmsSendReq catch 后返回 null,MmsUtils.java:2030-2040);收件人空 →
     *   IllegalArgumentException(旧码同抛,MmsUtils.java:2012-2014)。
     */
    fun composeSendReq(
        subId: Int,
        recipients: List<String>,
        subject: String?,
        parts: List<MmsPart>,
        config: SendReqConfig,
    ): ByteArray? = try {
        compose(prepareSendReq(recipients, subject, parts, config))
    } catch (e: InvalidHeaderValueException) {
        Log.e(TAG, "InvalidHeaderValue creating sendReq PDU")
        null
    } catch (e: OutOfMemoryError) {
        Log.e(TAG, "Out of memory error creating sendReq PDU")
        null
    }

    /**
     * 组 M-Send.req 的 PDU 对象(Z2 起 public;引擎发送通道需要先 persist 落 telephony
     * 镜像再 compose 字节,见 SendQueueEngine 的 MMS 发送车道)。委托旧码与
     * [composeSendReq] 完全同源(收件人清洗 createMmsSendReq,MmsUtils.java:2007-2041;
     * 头组 createSendReq,:2068-2107;体 makePduBody,:276-387)。
     *
     * @throws IllegalArgumentException 收件人空(旧码同抛,MmsUtils.java:2012-2014)。
     * @throws InvalidHeaderValueException 头值非法(旧码 catch 后返回 null 的异常面)。
     */
    fun prepareSendReq(
        recipients: List<String>,
        subject: String?,
        parts: List<MmsPart>,
        config: SendReqConfig,
    ): SendReq {
        require(recipients.isNotEmpty()) { "MMS sendReq no recipient" } // MmsUtils.java:2012-2014
        // 收件人清洗(createMmsSendReq,MmsUtils.java:2018-2028):email 不剥分隔符,
        // 其余 stripPhoneNumberSeparators(只留字母数字与 * # +,:2047-2060)。
        val recipientsCopy = Array(recipients.size) { i ->
            val recipient = recipients[i]
            if (isEmailAddress(recipient)) recipient else stripPhoneNumberSeparators(recipient)
        }
        val req = SendReq()
        // From,per spec(:2075-2079)
        val lineNumber = config.selfNumber
        if (!TextUtils.isEmpty(lineNumber)) {
            req.setFrom(EncodedStringValue(lineNumber))
        }
        // To(:2081-2084)
        val encodedNumbers = EncodedStringValue.encodeStrings(recipientsCopy)
        if (encodedNumbers != null) {
            req.setTo(encodedNumbers)
        }
        // Subject(:2086-2088)
        if (!TextUtils.isEmpty(subject)) {
            req.setSubject(EncodedStringValue(subject))
        }
        // Date(:2090)秒精度
        req.setDate(config.timestampMillis / 1000L)
        // Body + Message size(:2092-2095)
        val body = buildPduBody(parts)
        req.setBody(body.pduBody)
        req.setMessageSize(body.messageSize.toLong())
        // Message class(:2097)
        req.setMessageClass(PduHeaders.MESSAGE_CLASS_PERSONAL_STR.toByteArray())
        // Expiry / Priority / DR / RR(:2099-2105)
        req.setExpiry(config.expirySeconds)
        req.setPriority(config.priority)
        req.setDeliveryReport(
            if (config.deliveryReport) PduHeaders.VALUE_YES else PduHeaders.VALUE_NO,
        )
        req.setReadReport(
            if (config.readReport) PduHeaders.VALUE_YES else PduHeaders.VALUE_NO,
        )
        return req
    }

    /**
     * 组 NotifyRespInd(M-NotifyResp.ind)为字节。委托旧码:MmsSender
     * .sendNotifyResponseForMmsDownload 的 PDU 构造(MmsSender.java:91-92:
     * `new NotifyRespInd(PduHeaders.CURRENT_MMS_VERSION, transactionId, status)`)。
     */
    fun composeNotifyResp(transactionId: ByteArray, status: Int): ByteArray? =
        compose(NotifyRespInd(PduHeaders.CURRENT_MMS_VERSION, transactionId, status))

    /**
     * 组 AcknowledgeInd(M-Acknowledge.ind)为字节。委托旧码:MmsSender
     * .sendAcknowledgeForMmsDownload 的 PDU 构造(MmsSender.java:115-119:version +
     * transactionId + From=selfNumber)。
     */
    fun composeAcknowledgeInd(transactionId: ByteArray, selfNumber: String?): ByteArray? {
        val acknowledgeInd = AcknowledgeInd(PduHeaders.CURRENT_MMS_VERSION, transactionId)
        if (!TextUtils.isEmpty(selfNumber)) {
            acknowledgeInd.setFrom(EncodedStringValue(selfNumber))
        }
        return compose(acknowledgeInd)
    }

    // ------------------------------------------------------------------
    // 解包(parse)
    // ------------------------------------------------------------------

    /**
     * 解析 M-Retrieve.conf。委托旧码:MmsSender.parseRetrieveConf(MmsSender.java:264-281:
     * PduParser 以按订阅 contentDisposition 开关解析 + RetrieveConf 类型检查;null/非
     * RetrieveConf → null)。
     */
    fun parseRetrieveConf(data: ByteArray?, subId: Int): RetrieveConf? {
        if (data != null) {
            val pdu = PduParser(data, supportMmsContentDisposition(subId)).parse()
            if (pdu != null) {
                if (pdu is RetrieveConf) {
                    return pdu
                }
                Log.e(TAG, "PduFacade: downloaded pdu not RetrieveConf: " + pdu.javaClass.name)
            } else {
                Log.e(TAG, "PduFacade: downloaded pdu could not be parsed (invalid)")
            }
        } else {
            Log.e(TAG, "PduFacade: downloaded pdu is empty")
        }
        return null
    }

    /** 解析 M-Send.conf。委托旧码:MmsSender.parseSendConf(MmsSender.java:215-232)。 */
    fun parseSendConf(data: ByteArray?, subId: Int): SendConf? {
        if (data != null) {
            val pdu = PduParser(data, supportMmsContentDisposition(subId)).parse()
            if (pdu != null) {
                if (pdu is SendConf) {
                    return pdu
                }
                Log.e(TAG, "PduFacade: send response not SendConf")
            } else {
                Log.e(TAG, "PduFacade: send invalid response")
            }
        }
        // Empty or invalid response(旧码注释,:230-231)
        return null
    }

    /**
     * 解析 WAP push 的 M-Notification.ind。委托旧码:MmsUtils.processReceivedPdu 的
     * 解析段(MmsUtils.java:1893-1900:PduParser(pushData, 按订阅 contentDisposition)
     * .parse();null → "Invalid PUSH data")— 类型收窄为 NotificationInd(旧 switch 的
     * MESSAGE_TYPE_NOTIFICATION_IND 分支,:1912-1946;其余类型旧码走告警分支,同样
     * 不产出 NotificationInd)。
     *
     * @param subId 按订阅解析开关的取键(默认 -1 → MmsConfigStore 归一化默认订阅)。
     */
    fun parseNotificationInd(
        pushData: ByteArray,
        subId: Int = DEFAULT_SELF_SUB_ID,
    ): NotificationInd? {
        val pdu = try {
            PduParser(pushData, supportMmsContentDisposition(subId)).parse()
        } catch (e: RuntimeException) {
            // 旧 processReceivedPdu 不防御 RuntimeException;此处按
            // parsePduForAnyCarrier(MmsUtils.java:1753-1771)的防御记 debug 并按解析
            // 失败处置,避免畸形 push 崩进程(收编差异,登记 z1-report)。
            Log.d(TAG, "parseNotificationInd: failed to parse PDU", e)
            null
        }
        if (pdu == null) {
            Log.e(TAG, "Invalid PUSH data")
            return null
        }
        return pdu as? NotificationInd
    }

    // ------------------------------------------------------------------
    // 落库(persist)
    // ------------------------------------------------------------------

    /**
     * PDU 落 telephony 镜像库。语义 = 旧调用点的 `PduPersister.getPduPersister(context)
     * .persist(pdu, uri, subId, subPhoneNumber, null)`(MmsUtils.insertSendReq,
     * MmsUtils.java:899-908;insertReceivedMmsMessage,:924-932;processReceivedPdu,
     * :1933-1934),异常 → 记日志返回 null(旧 insertSendReq 的 MmsException catch,
     * MmsUtils.java:914-917)。
     *
     * **为何走接缝**:mmslib PduPersister 依赖 :app 的 Assert/LogUtil/UriUtil/MmsSmsUtils
     * (PduPersister.java:65-68),无法随 v7 pdu + PduComposer 一起编入本模块(src 树
     * 零改动红线禁止搬移/改写);桥接实现由 :app 装配侧供给(Z2 集成清单)。
     */
    fun persistToTelephony(
        pdu: GenericPdu,
        uri: Uri,
        subId: Int,
        subPhoneNumber: String?,
    ): Uri? {
        val bridge = persisterBridge
        if (bridge == null) {
            Log.w(TAG, "persistToTelephony: no PduPersisterBridge wired; pdu not persisted")
            return null
        }
        return try {
            bridge.persist(pdu, uri, subId, subPhoneNumber)
        } catch (e: Exception) {
            Log.e(TAG, "PduFacade: persist mms message failure $e", e)
            null
        }
    }

    // ------------------------------------------------------------------
    // SMIL 组体(makePduBody 的移植)
    // ------------------------------------------------------------------

    private class BodyInfo(val pduBody: PduBody, val messageSize: Int)

    /**
     * MmsUtils.makePduBody(MmsUtils.java:276-387)的移植:part 按类型分类命名
     * (image/video/vcard/audio/text)、SMIL par 片段拼装、模板选择(getSmilTemplate,
     * :573-582)、smil part 恒插 index 0(addSmilPart,:562-571)。
     * 差异(登记):图片按预算缩放(:280-303 的 byteBudget/bytesPerImage + addPicturePart
     * 的 ImageResizer)依赖 :app ImageUtils,不随迁——入参图片假定已定尺寸;视频时长
     * 经 [mediaDurationMs] 注入(旧 getMediaDurationMs,:389-407);gif 嗅探按
     * contentType 判定(旧 ImageUtils.isGif 以流嗅探,:326-327)。
     */
    private fun buildPduBody(parts: List<MmsPart>): BodyInfo {
        val pb = PduBody()
        var totalLength = 0
        var hasVisualAttachment = false
        var hasNonVisualAttachment = false
        var index = 0
        val smilBody = StringBuilder()
        for (part in parts) {
            if (ContentType.TEXT_PLAIN == part.contentType) {
                // 文本 part 对应旧消息文本槽(循环外处理,:369-376)。
                continue
            }
            val contentType = part.contentType
            when {
                ContentType.isImageType(contentType) -> {
                    // srcName(:317-330):mime 有扩展名用之;否则 gif 判定后命名,余者 jpg。
                    val extension = ContentType.getExtensionFromMimeType(contentType)
                    val srcName: String = if (extension != null) {
                        String.format(Locale.getDefault(), "image%06d.%s", index, extension)
                    } else {
                        val isGif = ContentType.IMAGE_GIF == contentType
                        String.format(
                            Locale.getDefault(),
                            if (isGif) "image%06d.gif" else "image%06d.jpg", index,
                        )
                    }
                    smilBody.append(String.format(sSmilImagePart, srcName))
                    totalLength += addDataPart(pb, index, part, srcName, contentType)
                    hasVisualAttachment = true
                }
                ContentType.isVideoType(contentType) -> {
                    // (:335-342)3g2 兜底由入参 contentType 决定,默认扩展名 mp4。
                    val extension = ContentType.getExtensionFromMimeType(contentType)
                    val srcName = String.format(
                        Locale.getDefault(), "video%06d.%s", index, extension ?: "mp4",
                    )
                    totalLength += addDataPart(pb, -1, part, srcName, contentType)
                    smilBody.append(
                        String.format(
                            Locale.getDefault(), sSmilVideoPart, srcName, mediaDurationMs(part),
                        ),
                    )
                    hasVisualAttachment = true
                }
                ContentType.isVCardType(contentType) -> {
                    // (:343-347)
                    val srcName = String.format(Locale.getDefault(), "contact%06d.vcf", index)
                    totalLength += addDataPart(pb, -1, part, srcName, contentType)
                    smilBody.append(String.format(sSmilPart, srcName))
                    hasNonVisualAttachment = true
                }
                ContentType.isAudioType(contentType) -> {
                    // (:348-356)默认扩展名 amr。
                    val extension = ContentType.getExtensionFromMimeType(contentType)
                    val srcName = String.format(
                        Locale.getDefault(), "recording%06d.%s", index, extension ?: "amr",
                    )
                    totalLength += addDataPart(pb, -1, part, srcName, contentType)
                    smilBody.append(
                        String.format(
                            Locale.getDefault(), sSmilAudioPart, srcName, mediaDurationMs(part),
                        ),
                    )
                    hasNonVisualAttachment = true
                }
                else -> {
                    // 兜底分支(:357-361)
                    val srcName = String.format(Locale.getDefault(), "other%06d.dat", index)
                    totalLength += addDataPart(pb, -1, part, srcName, contentType)
                    smilBody.append(String.format(sSmilPart, srcName))
                }
            }
            index++
        }
        // 文本(MmsUtils.java:369-376):text.%06d.txt(index 取附件计数起),UTF-8。
        var hasText = false
        for (part in parts) {
            if (ContentType.TEXT_PLAIN == part.contentType) {
                val srcName = String.format(Locale.getDefault(), "text.%06d.txt", index++)
                totalLength += addDataPart(pb, -1, part, srcName, ContentType.TEXT_PLAIN)
                smilBody.append(String.format(sSmilTextPart, srcName))
                hasText = true
            }
        }
        addSmilPart(
            pb,
            getSmilTemplate(hasVisualAttachment, hasNonVisualAttachment, hasText),
            smilBody.toString(),
        )
        return BodyInfo(pb, totalLength)
    }

    /**
     * 通用 part 组装:addTextPart(MmsUtils.java:419-437,text 部分先设 charset=UTF-8)
     * + addPartForUri 的 dataUri 分支(:501-510)+ setPartContentLocationAndId(:409-417)。
     * index >= 0 时按旧 addPicturePart 的 addPart(index, part) 语义插入(:494;-1 追加)。
     * 返回计入 messageSize 的字节数;dataUri 部件经 ContentResolver 探测长度
     * (MmsUtils.getDataLength,:584-605,取 available())。
     */
    private fun addDataPart(
        pb: PduBody,
        index: Int,
        part: MmsPart,
        srcName: String,
        contentType: String,
    ): Int {
        val pduPart = PduPart()
        val data = part.data
        val size: Int
        if (data != null) {
            if (ContentType.TEXT_PLAIN == contentType) {
                pduPart.setCharset(CharacterSets.UTF_8) // addTextPart :424
            }
            pduPart.setContentType(contentType.toByteArray()) // addTextPart :427 / addPartForUri :505
            pduPart.setData(data) // addTextPart :432
            size = data.size // addTextPart 的返回语义(:436)
        } else {
            val uri = part.dataUri ?: throw IllegalArgumentException("MmsPart needs data or dataUri")
            pduPart.setDataUri(uri) // addPartForUri :504
            pduPart.setContentType(contentType.toByteArray())
            size = dataLengthOf(uri)
        }
        setPartContentLocationAndId(pduPart, srcName)
        if (index >= 0) {
            pb.addPart(index, pduPart)
        } else {
            pb.addPart(pduPart)
        }
        return size
    }

    /** MmsUtils.getDataLength(MmsUtils.java:584-605)的收缩版:打开失败/空 → 0。 */
    private fun dataLengthOf(uri: Uri): Int {
        return try {
            appContext.contentResolver.openInputStream(uri)?.use { it.available() } ?: 0
        } catch (e: FileNotFoundException) {
            Log.e(TAG, "getDataLength couldn't open: $uri", e)
            0
        } catch (e: java.io.IOException) {
            Log.e(TAG, "getDataLength couldn't stream: $uri", e)
            0
        }
    }

    /** MmsUtils.setPartContentLocationAndId(MmsUtils.java:409-417)。 */
    private fun setPartContentLocationAndId(part: PduPart, srcName: String) {
        part.setContentLocation(srcName.toByteArray())
        val dot = srcName.lastIndexOf(".")
        val contentId = if (dot == -1) srcName else srcName.substring(0, dot)
        part.setContentId(contentId.toByteArray())
    }

    /** MmsUtils.addSmilPart(MmsUtils.java:562-571):smil part 恒为 body 首个 part。 */
    private fun addSmilPart(pb: PduBody, smilTemplate: String, smilBody: String) {
        val smilPart = PduPart()
        smilPart.setContentId("smil".toByteArray())
        smilPart.setContentLocation("smil.xml".toByteArray())
        smilPart.setContentType(ContentType.APP_SMIL.toByteArray())
        smilPart.setData(String.format(smilTemplate, smilBody).toByteArray())
        pb.addPart(0, smilPart)
    }

    /** MmsUtils.getSmilTemplate(MmsUtils.java:573-582)。 */
    private fun getSmilTemplate(
        hasVisualAttachments: Boolean,
        hasNonVisualAttachments: Boolean,
        hasText: Boolean,
    ): String = when {
        hasVisualAttachments -> if (hasText) sSmilVisualAttachmentsWithText else sSmilVisualAttachmentsOnly
        hasNonVisualAttachments -> if (hasText) sSmilNonVisualAttachmentsWithText else sSmilNonVisualAttachmentsOnly
        else -> sSmilTextOnly
    }

    // ------------------------------------------------------------------
    // 收件人清洗(createMmsSendReq 段)
    // ------------------------------------------------------------------

    /** MmsUtils.stripPhoneNumberSeparators(MmsUtils.java:2047-2060):只留字母数字与 + * #。 */
    private fun stripPhoneNumberSeparators(phoneNumber: String?): String? {
        if (phoneNumber == null) {
            return null
        }
        val len = phoneNumber.length
        val ret = StringBuilder(len)
        for (i in 0 until len) {
            val c = phoneNumber[i]
            if (c.isLetterOrDigit() || c == '+' || c == '*' || c == '#') {
                ret.append(c)
            }
        }
        return ret.toString()
    }

    /**
     * 旧 EmailAddress.isValidEmail 的保守移植(EmailAddress.java:40-42 为自定义解析器,
     * 属 :app;门面以严格正则近似,仅用于决定是否跳过分隔符剥除——差异登记于
     * z1-report:边界格式下新旧判定可能不同,但两类输入均不进入真实发送面)。
     */
    private fun isEmailAddress(text: String): Boolean = EMAIL_PATTERN.matcher(text).matches()

    companion object {
        private const val TAG: String = "PduFacade"

        /** 旧 ParticipantData.DEFAULT_SELF_SUB_ID = MmsManager.DEFAULT_SUB_ID = -1。 */
        const val DEFAULT_SELF_SUB_ID: Int = -1

        /** 旧 DEFAULT_DURATION(MmsUtils.java:132)= 5000ms(SMIL par/video/audio dur)。 */
        const val DEFAULT_DURATION_MS: Int = 5000

        private val EMAIL_PATTERN =
            java.util.regex.Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

        // ---- SMIL 模板(MmsUtils.java:188-271,逐字移植;DEFAULT_DURATION 内联为 5000) ----
        private const val sSmilImagePart: String =
            "<par dur=\"5000ms\">" +
                "<img src=\"%s\" region=\"Image\" />" +
            "</par>"
        private const val sSmilVideoPart: String =
            "<par dur=\"%2\$dms\">" +
                "<video src=\"%1\$s\" dur=\"%2\$dms\" region=\"Image\" />" +
            "</par>"
        private const val sSmilAudioPart: String =
            "<par dur=\"%2\$dms\">" +
                    "<audio src=\"%1\$s\" dur=\"%2\$dms\" />" +
            "</par>"
        private const val sSmilTextPart: String =
            "<par dur=\"5000ms\">" +
                "<text src=\"%s\" region=\"Text\" />" +
            "</par>"
        private const val sSmilPart: String =
            "<par dur=\"5000ms\">" +
                "<ref src=\"%s\" />" +
            "</par>"
        private const val sSmilTextOnly: String =
            "<smil>" +
                "<head>" +
                    "<layout>" +
                        "<root-layout/>" +
                        "<region id=\"Text\" top=\"0\" left=\"0\" " +
                          "height=\"100%%\" width=\"100%%\"/>" +
                    "</layout>" +
                "</head>" +
                "<body>" +
                       "%s" +
                "</body>" +
            "</smil>"
        private const val sSmilVisualAttachmentsOnly: String =
            "<smil>" +
                "<head>" +
                    "<layout>" +
                        "<root-layout/>" +
                        "<region id=\"Image\" fit=\"meet\" top=\"0\" left=\"0\" " +
                          "height=\"100%%\" width=\"100%%\"/>" +
                    "</layout>" +
                "</head>" +
                "<body>" +
                       "%s" +
                "</body>" +
            "</smil>"
        private const val sSmilVisualAttachmentsWithText: String =
            "<smil>" +
                "<head>" +
                    "<layout>" +
                        "<root-layout/>" +
                        "<region id=\"Image\" fit=\"meet\" top=\"0\" left=\"0\" " +
                          "height=\"80%%\" width=\"100%%\"/>" +
                        "<region id=\"Text\" top=\"80%%\" left=\"0\" height=\"20%%\" " +
                          "width=\"100%%\"/>" +
                    "</layout>" +
                "</head>" +
                "<body>" +
                       "%s" +
                "</body>" +
            "</smil>"
        private const val sSmilNonVisualAttachmentsOnly: String =
            "<smil>" +
                "<head>" +
                    "<layout>" +
                        "<root-layout/>" +
                    "</layout>" +
                "</head>" +
                "<body>" +
                       "%s" +
                "</body>" +
            "</smil>"
        private const val sSmilNonVisualAttachmentsWithText: String = sSmilTextOnly
    }
}
