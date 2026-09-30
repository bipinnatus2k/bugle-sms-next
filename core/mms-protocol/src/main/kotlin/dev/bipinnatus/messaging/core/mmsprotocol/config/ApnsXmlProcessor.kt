package dev.bipinnatus.messaging.core.mmsprotocol.config

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.IOException

/**
 * mms_config.xml 解析器的 Kotlin 移植(phase-4 Z1)。原 ApnsXmlProcessor 是
 * com.android.messaging.sms 的**包私有**类(ApnsXmlProcessor.java:36),:core:mms-protocol
 * 无法引用且 src 树零改动红线禁止提公开性,故按"资产收编"移植 —— 逐段对照:
 *  - 顶层 tag 判定 "mms_config"(:82-103 process);
 *  - mcc/mnc 属性 canonicalize(:149-155 processMmsConfig,canonicalizeMccMnc 移植自
 *    PhoneUtils.canonicalizeMccMnc:格式 "%03d%03d",非法时原样拼接);
 *  - 键值对 `<type name="key">value</type>` 解析(:178-198 processMmsConfigKeyValue,
 *    type 即标签名 int/bool/string);
 *  - 空白 TEXT 事件跳过(:156-170 processMmsConfig)。
 *  旧 apns.xml 分支(ApnsXmlProcessor.java:89-97 只认 mms_config 顶层)不存在,与旧一致。
 */
class ApnsXmlProcessor private constructor(private val input: XmlPullParser) {

    /** 单条 mms_config 键值回调(签名与旧 MmsConfigHandler.process 一致,:37-39)。 */
    fun interface MmsConfigHandler {
        fun process(mccMnc: String, key: String?, value: String?, type: String)
    }

    private var handler: MmsConfigHandler? = null

    fun setMmsConfigHandler(handler: MmsConfigHandler): ApnsXmlProcessor = apply {
        this.handler = handler
    }

    /** 逐事件推进到目标事件或文档尾(移植 advanceToNextEvent,:72-80)。 */
    private fun advanceToNextEvent(eventType: Int): Int {
        while (true) {
            val nextEvent = input.next()
            if (nextEvent == eventType || nextEvent == XmlPullParser.END_DOCUMENT) {
                return nextEvent
            }
        }
    }

    /** 移植 process(:82-103):首个 start tag 决定分支,只处理 mms_config 顶层。 */
    @Throws(IOException::class, XmlPullParserException::class)
    fun process() {
        if (advanceToNextEvent(XmlPullParser.START_TAG) != XmlPullParser.START_TAG) {
            throw XmlPullParserException("ApnsXmlProcessor: expecting start tag")
        }
        val tagName = input.name
        if (TAG_MMS_CONFIG == tagName) {
            processMmsConfig()
        }
    }

    /** 移植 processMmsConfig(:149-171):读 mcc/mnc 属性,遍历键值子标签。 */
    @Throws(IOException::class, XmlPullParserException::class)
    private fun processMmsConfig() {
        val canonicalMccMnc = canonicalizeMccMnc(
            input.getAttributeValue(null, "mcc"),
            input.getAttributeValue(null, "mnc"),
        )
        while (true) {
            var nextEvent: Int
            // Skipping spaces(旧码 while (nextEvent = next()) == TEXT 空转,:158-160)
            while (input.next().also { nextEvent = it } == XmlPullParser.TEXT) {
            }
            when (nextEvent) {
                XmlPullParser.START_TAG -> processMmsConfigKeyValue(canonicalMccMnc)
                XmlPullParser.END_TAG -> return
                else -> throw XmlPullParserException("ApnsXmlProcessor: expecting start or end tag")
            }
        }
    }

    /** 移植 processMmsConfigKeyValue(:178-198):type=标签名,key=name 属性,value=TEXT。 */
    @Throws(IOException::class, XmlPullParserException::class)
    private fun processMmsConfigKeyValue(mccMnc: String) {
        val key = input.getAttributeValue(null, "name")
        val type = input.name
        var nextEvent = input.next()
        var value: String? = null
        if (nextEvent == XmlPullParser.TEXT) {
            value = input.text
            nextEvent = input.next()
        }
        if (nextEvent != XmlPullParser.END_TAG) {
            throw XmlPullParserException("ApnsXmlProcessor: expecting end tag")
        }
        handler?.process(mccMnc, key, value, type)
    }

    companion object {
        private const val TAG_MMS_CONFIG: String = "mms_config" // ApnsXmlProcessor.java:43

        /** ApnsXmlProcessor.get(:57-60)。 */
        @JvmStatic
        fun get(parser: XmlPullParser): ApnsXmlProcessor = ApnsXmlProcessor(parser)

        /**
         * PhoneUtils.canonicalizeMccMnc 的移植:格式 "%03d%03d";数字解析失败(含 null,
         * Integer.parseInt(null) 一样抛 NumberFormatException)时 mcc+mnc 原样拼接
         * (旧码 LogUtil 后 return mcc + mnc)。
         */
        fun canonicalizeMccMnc(mcc: String?, mnc: String?): String {
            return try {
                String.format(
                    java.util.Locale.getDefault(), "%03d%03d",
                    Integer.parseInt(mcc), Integer.parseInt(mnc),
                )
            } catch (e: NumberFormatException) {
                // Return invalid as is(旧码同语义)
                (mcc ?: "") + (mnc ?: "")
            }
        }
    }
}
